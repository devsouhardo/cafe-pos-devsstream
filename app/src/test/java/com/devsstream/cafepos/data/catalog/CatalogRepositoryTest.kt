package com.devsstream.cafepos.data.catalog

import android.app.Application
import androidx.room.Room
import com.devsstream.cafepos.data.CafePosDatabase
import com.devsstream.cafepos.data.api.OrderRequest
import com.devsstream.cafepos.data.fake.FakeCafeApi
import com.devsstream.cafepos.data.fake.FakeOutcome
import com.devsstream.cafepos.data.fake.FakeServerClock
import com.devsstream.cafepos.data.fake.fakeCatalog
import com.devsstream.cafepos.data.order.OrderEntity
import com.devsstream.cafepos.data.order.OrderLineEntity
import com.devsstream.cafepos.data.order.OrderLineOptionEntity
import com.devsstream.cafepos.data.order.OrderLineSize
import com.devsstream.cafepos.data.order.PaymentEntity
import com.devsstream.cafepos.data.order.toRequest
import com.devsstream.cafepos.data.time.DeviceClock
import com.devsstream.cafepos.domain.Catalog
import com.devsstream.cafepos.domain.OrderStatus
import com.devsstream.cafepos.domain.PaymentStatus
import com.devsstream.cafepos.domain.Tender
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class CatalogRepositoryTest {

    private val context = RuntimeEnvironment.getApplication()
    private val database = Room.inMemoryDatabaseBuilder(context, CafePosDatabase::class.java).build()
    private val orders = database.orderDao()
    private val stoppedPhone = object : DeviceClock {
        override fun elapsed() = 1_000L
        override fun bootCount() = 1
        override fun wallTime() = SOLD_AT
    }
    private val server = FakeCafeApi(FakeServerClock(stoppedPhone, context))
    private val catalogs = CatalogRepository(server, database.catalogDao())

    @After
    fun tearDown() = database.close()

    @Test
    fun `a failed refresh keeps the last good catalog`() = runTest {
        server.force(FakeOutcome.IO_EXCEPTION)
        assertEquals(RefreshResult.OFFLINE, catalogs.refresh())
        assertNull(catalogs.catalog.first())

        server.force(FakeOutcome.SUCCESS)
        assertEquals(RefreshResult.UPDATED, catalogs.refresh())

        server.useCatalogVersion(2)
        server.force(FakeOutcome.IO_EXCEPTION)
        assertEquals(RefreshResult.OFFLINE, catalogs.refresh())
        assertEquals(fakeCatalog(version = 1), catalogs.catalog.first())
    }

    @Test
    fun `unsynced sales keep their version 1 prices after version 2 loads`() = runTest {
        server.force(FakeOutcome.SUCCESS)
        catalogs.refresh()
        val saleIds = listOf("sale-1", "sale-2", "sale-3")
        saleIds.forEachIndexed { index, id -> sellLargeOatLatte(activeCatalog(), id, sequence = index + 1) }
        val before = saleIds.map { orders.find(it)!! }

        server.useCatalogVersion(2)
        catalogs.refresh()
        sellLargeOatLatte(activeCatalog(), "sale-4", sequence = 4)

        // A receipt is printed from the saved order, so an equal order is an equal receipt.
        assertEquals(before, saleIds.map { orders.find(it)!! })
        (saleIds + "sale-4").forEach { server.postOrder(orders.find(it)!!.toRequest()) }
        assertEquals(
            listOf(
                "T1-20261120-0001 v1 Latte 22000+5000+6000=33000 VAT 1650 paid 34700",
                "T1-20261120-0002 v1 Latte 22000+5000+6000=33000 VAT 1650 paid 34700",
                "T1-20261120-0003 v1 Latte 22000+5000+6000=33000 VAT 1650 paid 34700",
                "T1-20261120-0004 v2 Latte 24000+5000+6000=35000 VAT 1750 paid 36800",
            ),
            server.orders.map(::summary),
        )
    }

    @Test
    fun `a catalog with other ids, limits and promotions replaces the old one`() = runTest {
        server.force(FakeOutcome.SUCCESS)
        catalogs.refresh()
        server.useCatalogVersion(3)
        catalogs.refresh()

        val old = fakeCatalog(version = 1)
        val new = activeCatalog()
        assertEquals(fakeCatalog(version = 3), new)
        assertEquals(emptySet<String>(), ids(old) intersect ids(new))
    }

    private suspend fun activeCatalog(): Catalog = catalogs.catalog.first()!!

    private fun ids(catalog: Catalog): Set<String> = buildSet {
        catalog.products.forEach { product ->
            add(product.id)
            product.sizes.forEach { add(it.id) }
        }
        catalog.modifierGroups.forEach { group ->
            add(group.id)
            group.options.forEach { add(it.id) }
        }
        catalog.rules.forEach { add(it.id) }
        catalog.promotions.forEach { add(it.id) }
    }

    private fun summary(order: OrderRequest): String {
        val line = order.lines.single()
        val prices = listOf(line.basePrice, line.size!!.extraPrice, line.options.single().price)
        return "${order.receiptNumber} v${order.catalogVersion} ${line.productName} " +
            "${prices.joinToString("+")}=${line.lineTotal} " +
            "VAT ${order.breakdown.vat} paid ${order.payments.single().amount}"
    }

    /** Saves a paid order the way checkout will: every value is copied from [catalog]. */
    private suspend fun sellLargeOatLatte(catalog: Catalog, clientOrderId: String, sequence: Int) {
        val latte = catalog.products.single { it.id == "latte" }
        val large = latte.sizes.single { it.id == "large" }
        val oat = catalog.modifierGroups.flatMap { it.options }.single { it.id == "oat" }
        val price = latte.basePrice + large.extraPrice + oat.price
        val vat = price * catalog.vatBasisPoints / 10_000
        val payable = (price + vat + 50) / 100 * 100 // Whole taka.

        val orderId = orders.insert(
            OrderEntity(
                clientOrderId = clientOrderId,
                status = OrderStatus.PENDING_SYNC,
                catalogVersion = catalog.version,
                createdAt = SOLD_AT,
                cheapestFreeDiscount = 0,
                happyHourDiscount = 0,
                subtotal = price,
                couponCode = null,
                orderDiscountId = null,
                orderDiscount = 0,
                vat = vat,
                payable = payable,
                paidAt = SOLD_AT,
                businessDate = "2026-11-20",
                receiptSequence = sequence,
            ),
        )
        val lineId = orders.insert(
            OrderLineEntity(
                orderId = orderId,
                position = 0,
                productId = latte.id,
                productName = latte.name,
                category = latte.category,
                basePrice = latte.basePrice,
                size = OrderLineSize(large.id, large.name, large.extraPrice),
                quantity = 1,
                unitPrice = price,
                lineTotal = price,
            ),
        )
        orders.insertOptions(listOf(OrderLineOptionEntity(lineId, oat.id, oat.name, oat.price, 1)))
        orders.insert(
            PaymentEntity(
                orderId = orderId,
                tender = Tender.CASH,
                status = PaymentStatus.APPROVED,
                amount = payable,
                createdAt = SOLD_AT,
                cashTendered = payable,
            ),
        )
    }

    private companion object {
        const val SOLD_AT = 1_795_161_600_000 // 20 Nov 2026 14:00 in Dhaka
    }
}
