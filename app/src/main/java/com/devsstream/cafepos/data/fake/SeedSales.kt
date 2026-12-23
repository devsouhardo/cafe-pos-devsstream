package com.devsstream.cafepos.data.fake

import com.devsstream.cafepos.data.order.OrderRepository
import com.devsstream.cafepos.data.order.OrderWithDetails
import com.devsstream.cafepos.data.order.PaymentEntity
import com.devsstream.cafepos.data.order.newOrder
import com.devsstream.cafepos.domain.OrderLine
import com.devsstream.cafepos.domain.PaymentStatus
import com.devsstream.cafepos.domain.Selection
import com.devsstream.cafepos.domain.Tender
import com.devsstream.cafepos.domain.priceOrder
import javax.inject.Inject

/** The Appendix B sales of 20 November 2026, priced by the same engine as checkout. See decision D6. */
class SeedSales @Inject constructor(private val orders: OrderRepository) {

    /** Safe to call on every start: sales that are already saved are left alone. */
    suspend fun load() = orders.addSynced(ROWS.sortedBy { it.time }.map { it.toSale() })
}

/** One row of the Appendix B table. */
private class SeedRow(
    val id: String,
    val time: Long,
    val lines: List<OrderLine>,
    val coupon: String? = null,
    /** The part paid by card, given the payable. Cash covers the rest. */
    val card: (payable: Long) -> Long,
)

private val allByCard = { payable: Long -> payable }
private val allInCash = { _: Long -> 0L }

private val ROWS = listOf(
    SeedRow("O1", at(8, 40), listOf(line("americano", 1, "regular"), line("croissant", 1)), card = allInCash),
    SeedRow("O2", at(15, 10), listOf(line("latte", 2, "large", "oat" to 1), line("brownie", 3)), card = allByCard),
    SeedRow(
        id = "O3",
        time = at(16, 59),
        lines = listOf(line("iced-tea", 3, "large"), line("chicken-sandwich", 2)),
        coupon = "DEVS10",
        card = { 500_00 },
    ),
    SeedRow(
        id = "O4",
        time = at(17, 0),
        lines = listOf(
            line("americano", 1, "large", "oat" to 1, "shot" to 2, "hazelnut" to 1),
            line("veg-wrap", 2),
            line("brownie", 1),
            line("croissant", 2),
        ),
        card = allByCard,
    ),
    SeedRow(
        id = "O5",
        time = at(11, 20),
        lines = listOf(line("latte", 1, "regular", "almond" to 1), line("veg-wrap", 1)),
        coupon = "DEVS10",
        card = allInCash,
    ),
    SeedRow("O6", at(15, 45), listOf(line("croissant", 6), line("americano", 2, "regular")), card = allInCash),
)

private fun SeedRow.toSale(): OrderWithDetails {
    // Always the original catalog, whichever version the server uses now.
    val catalog = fakeCatalog(version = 1)
    val order = newOrder(priceOrder(lines, catalog, coupon, time), catalog.version, createdAt = time)
    val clientOrderId = "seed-20261120-$id"
    val byCard = card(order.order.payable)
    val inCash = order.order.payable - byCard

    fun payment(tender: Tender, amount: Long) =
        PaymentEntity(orderId = 0, tender = tender, status = PaymentStatus.APPROVED, amount = amount, createdAt = time)
    return order.copy(
        order = order.order.copy(clientOrderId = clientOrderId, serverOrderNo = "S-$clientOrderId"),
        payments = listOfNotNull(
            payment(Tender.CARD, byCard).copy(cardRef = "$clientOrderId-card").takeIf { byCard > 0 },
            // Appendix B does not say what was handed over, so there is no change.
            payment(Tender.CASH, inCash).copy(cashTendered = inCash).takeIf { inCash > 0 },
        ),
    )
}

private fun line(productId: String, quantity: Int, size: String? = null, vararg options: Pair<String, Int>) =
    OrderLine(productId, Selection(size, options.toMap()), quantity)

/** A time on 20 November 2026 in Dhaka. */
private fun at(hour: Int, minute: Int): Long = SEED_DAY_START + (hour * 60 + minute) * 60_000L

private const val SEED_DAY_START = 1_795_111_200_000 // 20 Nov 2026 00:00 in Dhaka
