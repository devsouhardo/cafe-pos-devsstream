package com.devsstream.cafepos.data

import android.app.Application
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import com.devsstream.cafepos.data.api.CatalogResponse
import com.devsstream.cafepos.data.api.OrderRequest
import com.devsstream.cafepos.data.catalog.CatalogCache
import com.devsstream.cafepos.data.order.OrderEntity
import com.devsstream.cafepos.data.order.OrderLineEntity
import com.devsstream.cafepos.data.order.OrderLineOptionEntity
import com.devsstream.cafepos.data.order.OrderLineSize
import com.devsstream.cafepos.data.order.PaymentEntity
import com.devsstream.cafepos.data.order.toRequest
import com.devsstream.cafepos.domain.Catalog
import com.devsstream.cafepos.domain.ModifierGroup
import com.devsstream.cafepos.domain.ModifierOption
import com.devsstream.cafepos.domain.OptionRule
import com.devsstream.cafepos.domain.OrderStatus
import com.devsstream.cafepos.domain.PaymentStatus
import com.devsstream.cafepos.domain.Product
import com.devsstream.cafepos.domain.ProductSize
import com.devsstream.cafepos.domain.Promotion
import com.devsstream.cafepos.domain.Tender
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Runs against real SQLite, so the saved schema and the JSON contracts are checked together. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ContractRoundTripTest {

    private val database = Room.inMemoryDatabaseBuilder(
        RuntimeEnvironment.getApplication(),
        CafePosDatabase::class.java,
    ).build()
    private val orders = database.orderDao()

    @After
    fun tearDown() = database.close()

    @Test
    fun `a split payment order survives storage and JSON`() = runTest {
        // TC-10: 1,094 BDT payable, 600 by card, then 500 cash for the remaining 494.
        val orderId = orders.insert(paidOrder())
        val lineId = orders.insert(line(orderId))
        orders.insertOptions(
            listOf(
                OrderLineOptionEntity(lineId, "oat", "Oat", 60_00, 1),
                OrderLineOptionEntity(lineId, "shot", "Extra shot", 50_00, 2),
            ),
        )
        orders.insert(card(orderId, "ref-declined", PaymentStatus.DECLINED))
        orders.insert(card(orderId, "ref-approved", PaymentStatus.APPROVED).copy(cardAuthCode = "AUTH-1"))
        orders.insert(
            PaymentEntity(
                orderId = orderId,
                tender = Tender.CASH,
                status = PaymentStatus.APPROVED,
                amount = 494_00,
                createdAt = PAID_AT,
                cashTendered = 500_00,
            ),
        )

        val sent = Json.encodeToString(orders.find("client-1")!!.toRequest())

        val expected = OrderRequest(
            clientOrderId = "client-1",
            receiptNumber = "T1-20261120-0001",
            catalogVersion = 7,
            createdAt = CREATED_AT,
            paidAt = PAID_AT,
            lines = listOf(
                OrderRequest.Line(
                    productId = "latte",
                    productName = "Latte",
                    category = "BEVERAGE",
                    basePrice = 220_00,
                    size = OrderRequest.Size("large", "Large", 50_00),
                    options = listOf(
                        OrderRequest.Option("oat", "Oat", 60_00, 1),
                        OrderRequest.Option("shot", "Extra shot", 50_00, 2),
                    ),
                    quantity = 2,
                    unitPrice = 430_00,
                    lineTotal = 860_00,
                ),
            ),
            breakdown = OrderRequest.Breakdown(
                cheapestFreeDiscount = 120_00,
                happyHourDiscount = 82_00,
                subtotal = 1_158_00,
                couponCode = "DEVS10",
                orderDiscountId = "C1",
                orderDiscount = 115_80,
                vat = 52_11,
                payable = 1_094_00,
            ),
            payments = listOf(
                OrderRequest.Payment(Tender.CARD, 600_00, null, "ref-approved", "AUTH-1"),
                OrderRequest.Payment(Tender.CASH, 494_00, 500_00, null, null),
            ),
        )
        assertEquals(expected, Json.decodeFromString<OrderRequest>(sent))
    }

    @Test
    fun `a catalog with other ids and limits survives JSON and storage`() = runTest {
        val response = CatalogResponse(serverTime = PAID_AT, catalog = OTHER_CATALOG)
        val received = Json.decodeFromString<CatalogResponse>(Json.encodeToString(response))
        assertEquals(response, received)

        val dao = database.catalogDao()
        dao.save(CatalogCache(OTHER_CATALOG.copy(version = 41, products = emptyList())))
        dao.save(CatalogCache(received.catalog))
        assertEquals(OTHER_CATALOG, dao.observe().first()?.catalog)
    }

    @Test
    fun `duplicate client ids, receipts and card refs are rejected`() = runTest {
        val orderId = orders.insert(paidOrder())
        orders.insert(card(orderId, "ref-1", PaymentStatus.PENDING))

        assertRejected { orders.insert(paidOrder().copy(receiptSequence = 2)) }
        assertRejected { orders.insert(paidOrder().copy(clientOrderId = "client-2")) }
        assertRejected { orders.insert(card(orderId, "ref-1", PaymentStatus.PENDING)) }

        // The same sequence on another day is fine, and unpaid orders have no receipt to clash.
        orders.insert(paidOrder().copy(clientOrderId = "client-3", businessDate = "2026-11-21"))
        val unpaid = paidOrder().copy(businessDate = null, receiptSequence = null)
        orders.insert(unpaid.copy(clientOrderId = "client-4"))
        orders.insert(unpaid.copy(clientOrderId = "client-5"))
    }

    private fun assertRejected(insert: suspend () -> Unit) {
        assertThrows(SQLiteConstraintException::class.java) {
            runBlocking { insert() }
        }
    }

    private fun paidOrder() = OrderEntity(
        clientOrderId = "client-1",
        status = OrderStatus.PENDING_SYNC,
        catalogVersion = 7,
        createdAt = CREATED_AT,
        cheapestFreeDiscount = 120_00,
        happyHourDiscount = 82_00,
        subtotal = 1_158_00,
        couponCode = "DEVS10",
        orderDiscountId = "C1",
        orderDiscount = 115_80,
        vat = 52_11,
        payable = 1_094_00,
        paidAt = PAID_AT,
        businessDate = "2026-11-20",
        receiptSequence = 1,
    )

    private fun line(orderId: Long) = OrderLineEntity(
        orderId = orderId,
        position = 0,
        productId = "latte",
        productName = "Latte",
        category = "BEVERAGE",
        basePrice = 220_00,
        size = OrderLineSize("large", "Large", 50_00),
        quantity = 2,
        unitPrice = 430_00,
        lineTotal = 860_00,
    )

    private fun card(orderId: Long, ref: String, status: PaymentStatus) = PaymentEntity(
        orderId = orderId,
        tender = Tender.CARD,
        status = status,
        amount = 600_00,
        createdAt = PAID_AT,
        cardRef = ref,
    )

    private companion object {
        const val CREATED_AT = 1_795_167_000_000 // 20 Nov 2026 15:30 in Dhaka
        const val PAID_AT = CREATED_AT + 60_000

        val OTHER_CATALOG = Catalog(
            version = 42,
            vatBasisPoints = 750,
            products = listOf(
                Product(
                    id = "p-901",
                    name = "Mocha",
                    category = "HOT",
                    basePrice = 199_50,
                    sizes = listOf(ProductSize("s-1", "Tall", 15_25)),
                    modifierGroupIds = listOf("g-5"),
                ),
                Product(id = "p-902", name = "Muffin", category = "SWEET", basePrice = 90_00),
            ),
            modifierGroups = listOf(
                ModifierGroup(
                    id = "g-5",
                    name = "Extras",
                    max = 5,
                    maxDistinct = 3,
                    maxPerOption = 4,
                    options = listOf(
                        ModifierOption("o-1", "Cocoa", 12_00),
                        ModifierOption("o-2", "Soy", 20_00),
                    ),
                ),
            ),
            rules = listOf(
                OptionRule.Requires("r-7", "o-1", listOf("o-2")),
                OptionRule.Excludes("r-8", "o-2", listOf("o-1")),
            ),
            promotions = listOf(
                Promotion.CheapestFree("m-1", "SWEET", groupSize = 4),
                Promotion.HappyHour("m-2", "HOT", basisPoints = 1_250, startMinute = 570, endMinute = 630),
                Promotion.Threshold("m-3", minSubtotal = 500_00, amount = 25_00),
                Promotion.Coupon("m-4", "NEW", basisPoints = 2_000, maxDiscount = 300_00, expiresAt = PAID_AT),
            ),
        )
    }
}
