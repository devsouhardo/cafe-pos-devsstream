package com.devsstream.cafepos.data.order

import androidx.room.withTransaction
import com.devsstream.cafepos.data.CafePosDatabase
import com.devsstream.cafepos.data.time.ServerClock
import com.devsstream.cafepos.domain.CardResult
import com.devsstream.cafepos.domain.OrderStatus
import com.devsstream.cafepos.domain.PaymentStatus
import com.devsstream.cafepos.domain.PricedOrder
import com.devsstream.cafepos.domain.Tender
import com.devsstream.cafepos.domain.businessDate
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Saves orders and their payments. See decision D3.
 *
 * Each function is one transaction, so what it returns is already on disk. An event that no longer
 * applies, such as a second tap, changes nothing. An order is paid once it has a receipt number.
 */
@Singleton
class OrderRepository @Inject constructor(
    private val database: CafePosDatabase,
    private val clock: ServerClock,
) {
    private val dao = database.orderDao()

    /**
     * Takes cash for what is still due on [order], which is the order as the cashier sees it: from
     * [newOrder], or as last saved. Cash is the last tender, so [tendered] must cover all of it. See
     * decision D4. Returns the order as it is now, or null when it is still unsaved because server
     * time is not known.
     */
    suspend fun payCash(order: OrderWithDetails, tendered: Long): OrderWithDetails? {
        require(tendered >= order.due) { "$tendered in cash does not cover ${order.due}" }
        return database.withTransaction {
            val payment = addPayment(order) { orderId, now ->
                PaymentEntity(
                    orderId = orderId,
                    tender = Tender.CASH,
                    status = PaymentStatus.APPROVED,
                    amount = order.due,
                    createdAt = now,
                    cashTendered = tendered,
                )
            }
            if (payment != null) finishIfCovered(order.order.clientOrderId, payment.createdAt)
            dao.find(order.order.clientOrderId)
        }
    }

    /**
     * Saves a card payment that is about to be charged. Charge the terminal with its cardRef only
     * after this returns, and never when it returns null: then a card is unresolved, [order] is out
     * of date, or server time is not known.
     */
    suspend fun startCard(order: OrderWithDetails, amount: Long): PaymentEntity? {
        require(amount in 1..order.due) { "Cannot charge $amount when ${order.due} is due" }
        return database.withTransaction {
            addPayment(order) { orderId, now ->
                PaymentEntity(
                    orderId = orderId,
                    tender = Tender.CARD,
                    status = PaymentStatus.PENDING,
                    amount = amount,
                    createdAt = now,
                    cardRef = UUID.randomUUID().toString(),
                )
            }
        }
    }

    /**
     * Saves what the terminal said about [cardRef]. The first approval or decline is final. An
     * approval is kept even without server time; the order then waits for [finish].
     */
    suspend fun settleCard(cardRef: String, result: CardResult): OrderWithDetails =
        database.withTransaction {
            val payment = checkNotNull(dao.findPayment(cardRef)) { "No payment has card ref $cardRef" }
            val clientOrderId = dao.clientOrderId(payment.orderId)
            if (payment.isUnresolved) {
                dao.update(
                    when (result) {
                        is CardResult.Approved ->
                            payment.copy(status = PaymentStatus.APPROVED, cardAuthCode = result.authCode)
                        is CardResult.Declined ->
                            payment.copy(status = PaymentStatus.DECLINED, declineReason = result.reason)
                        CardResult.Unknown -> payment.copy(status = PaymentStatus.UNKNOWN)
                    },
                )
                finishIfCovered(clientOrderId, clock.now())
            }
            checkNotNull(dao.find(clientOrderId))
        }

    /**
     * Gives up on [order]. Returns false, and changes nothing, when it is paid or when a card payment
     * was approved or may still be, because the terminal has no refund.
     */
    suspend fun cancel(order: OrderWithDetails): Boolean = database.withTransaction {
        val saved = dao.find(order.order.clientOrderId) ?: return@withTransaction true
        if (saved.order.status != OrderStatus.AWAITING_PAYMENT || !saved.hasOnlyDeclines) {
            return@withTransaction false
        }
        dao.update(saved.order.copy(status = OrderStatus.CANCELLED))
        true
    }

    /**
     * The order to go on with after the app was closed: [openOrderId], the one that was on screen, or
     * else the oldest one whose payment was interrupted. Null when there is nothing to go on with.
     */
    suspend fun resume(openOrderId: String?): OrderWithDetails? =
        openOrderId?.let { dao.find(it) }?.takeIf { it.order.status != OrderStatus.CANCELLED }
            ?: dao.findUnfinished().firstOrNull()

    /** Gives a fully covered order its receipt if it had to wait for server time. */
    suspend fun finish(clientOrderId: String): OrderWithDetails? = database.withTransaction {
        finishIfCovered(clientOrderId, clock.now())
        dao.find(clientOrderId)
    }

    /**
     * Adds [sales] that were paid, at their createdAt, and synced before they reached this phone. Each
     * gets the next receipt of its day, in the order given. One whose client id is already saved is
     * skipped and takes no number.
     */
    suspend fun addSynced(sales: List<OrderWithDetails>) = database.withTransaction {
        for (sale in sales) {
            if (dao.find(sale.order.clientOrderId) != null) continue
            val orderId = insert(sale.copy(order = sale.order.paid(sale.order.createdAt, OrderStatus.SYNCED)))
            sale.payments.forEach { dao.insert(it.copy(orderId = orderId)) }
        }
    }

    /** Also saves the order itself when this is its first payment. */
    private suspend fun addPayment(
        seen: OrderWithDetails,
        create: (orderId: Long, now: Long) -> PaymentEntity,
    ): PaymentEntity? {
        val now = clock.now() ?: return null
        val saved = dao.find(seen.order.clientOrderId)
        val current = saved ?: seen
        if (
            current.order.status != OrderStatus.AWAITING_PAYMENT ||
            current.payments.toSet() != seen.payments.toSet() ||
            current.payments.any { it.isUnresolved } ||
            current.isCovered
        ) {
            return null
        }
        val payment = create(saved?.order?.id ?: insert(seen), now)
        return payment.copy(id = dao.insert(payment))
    }

    private suspend fun insert(order: OrderWithDetails): Long {
        val orderId = dao.insert(order.order)
        order.lines.forEach { (line, options) ->
            val lineId = dao.insert(line.copy(orderId = orderId))
            dao.insertOptions(options.map { it.copy(lineId = lineId) })
        }
        return orderId
    }

    private suspend fun finishIfCovered(clientOrderId: String, now: Long?) {
        val saved = dao.find(clientOrderId) ?: return
        if (now == null || saved.order.status != OrderStatus.AWAITING_PAYMENT || saved.due > 0) return
        dao.update(saved.order.paid(now, OrderStatus.PENDING_SYNC))
    }

    /**
     * Takes the next receipt of the day. Save the result in the same transaction: those that write run
     * one at a time, so two orders cannot read the same last receipt.
     */
    private suspend fun OrderEntity.paid(at: Long, status: OrderStatus): OrderEntity {
        val date = businessDate(at)
        return copy(
            status = status,
            paidAt = at,
            businessDate = date,
            receiptSequence = (dao.lastReceiptSequence(date) ?: 0) + 1,
        )
    }
}

/** What approved payments do not cover yet. */
val OrderWithDetails.due: Long
    get() = order.payable - payments.filter { it.status == PaymentStatus.APPROVED }.sumOf { it.amount }

/** Approved payments cover everything. It is paid as soon as it has its receipt. */
val OrderWithDetails.isCovered: Boolean
    get() = due <= 0 && payments.any { it.status == PaymentStatus.APPROVED }

/** True before any payment too. */
val OrderWithDetails.hasOnlyDeclines: Boolean
    get() = payments.all { it.status == PaymentStatus.DECLINED }

/** Money may have been taken, so nothing else can be charged until this is settled. */
val PaymentEntity.isUnresolved: Boolean
    get() = status == PaymentStatus.PENDING || status == PaymentStatus.UNKNOWN

/** Cash to hand back. It is not part of the sale. */
val PaymentEntity.change: Long
    get() = (cashTendered ?: amount) - amount

/**
 * Copies [priced] into an order with a client id of its own. Call it once, when checkout starts.
 * It is saved with its first payment.
 */
fun newOrder(priced: PricedOrder, catalogVersion: Int, createdAt: Long) = OrderWithDetails(
    order = OrderEntity(
        clientOrderId = UUID.randomUUID().toString(),
        status = OrderStatus.AWAITING_PAYMENT,
        catalogVersion = catalogVersion,
        createdAt = createdAt,
        cheapestFreeDiscount = priced.cheapestFreeDiscount,
        happyHourDiscount = priced.happyHourDiscount,
        subtotal = priced.subtotal,
        couponCode = priced.couponCode,
        orderDiscountId = priced.orderDiscountId,
        orderDiscount = priced.orderDiscount,
        vat = priced.vat,
        payable = priced.payable,
    ),
    lines = priced.lines.mapIndexed { position, line ->
        OrderLineWithOptions(
            line = OrderLineEntity(
                orderId = 0,
                position = position,
                productId = line.product.id,
                productName = line.product.name,
                category = line.product.category,
                basePrice = line.product.basePrice,
                size = line.size?.let { OrderLineSize(it.id, it.name, it.extraPrice) },
                quantity = line.quantity,
                unitPrice = line.unitPrice,
                lineTotal = line.lineTotal,
            ),
            options = line.options.map { (option, quantity) ->
                OrderLineOptionEntity(0, option.id, option.name, option.price, quantity)
            },
        )
    },
    payments = emptyList(),
)
