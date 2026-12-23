package com.devsstream.cafepos.data.fake

import android.app.Application
import androidx.room.Room
import com.devsstream.cafepos.data.CafePosDatabase
import com.devsstream.cafepos.data.order.OrderRepository
import com.devsstream.cafepos.data.order.OrderWithDetails
import com.devsstream.cafepos.data.order.newOrder
import com.devsstream.cafepos.data.order.receiptNumber
import com.devsstream.cafepos.data.time.DeviceClock
import com.devsstream.cafepos.data.time.ServerClock
import com.devsstream.cafepos.domain.OrderLine
import com.devsstream.cafepos.domain.OrderStatus
import com.devsstream.cafepos.domain.Selection
import com.devsstream.cafepos.domain.Tender
import com.devsstream.cafepos.domain.businessDateTime
import com.devsstream.cafepos.domain.priceOrder
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class SeedSalesTest {

    private val context = RuntimeEnvironment.getApplication()
    private val phone = object : DeviceClock {
        override fun elapsed() = 1_000L
        override fun bootCount() = 1
        override fun wallTime() = 0L
    }

    /** Has no server time until a test sets it, because loading must not need it. */
    private val clock = ServerClock(phone, context)
    private lateinit var database: CafePosDatabase
    private lateinit var orders: OrderRepository

    @Before
    fun startApp() {
        database = Room.databaseBuilder(context, CafePosDatabase::class.java, "seed-test.db").build()
        orders = OrderRepository(database, clock)
    }

    @After
    fun stopApp() = database.close()

    /** The expected amounts were worked out by hand from Appendix A and B. */
    @Test
    fun `the seed sales match Appendix B`() = runBlocking {
        SeedSales(orders).load()

        val report = report(sales())
        println(report)

        assertEquals(
            """
            O1 T1-20261120-0001 2026-11-20 08:40 SYNCED
              Americano Regular x1 = 180.00; Croissant x1 = 150.00
              P1 0.00, P2 0.00, subtotal 330.00, discount none 0.00, VAT 16.50, payable 347.00
              CASH 347.00
            O5 T1-20261120-0002 2026-11-20 11:20 SYNCED
              Latte Regular + Almond x1 = 290.00; Veg Wrap x1 = 260.00
              P1 0.00, P2 0.00, subtotal 550.00, discount C1 55.00, VAT 24.75, payable 520.00
              CASH 520.00
            O2 T1-20261120-0003 2026-11-20 15:10 SYNCED
              Latte Large + Oat x2 = 660.00; Brownie x3 = 360.00
              P1 120.00, P2 66.00, subtotal 834.00, discount none 0.00, VAT 41.70, payable 876.00
              CARD 876.00
            O6 T1-20261120-0004 2026-11-20 15:45 SYNCED
              Croissant x6 = 900.00; Americano Regular x2 = 360.00
              P1 300.00, P2 36.00, subtotal 924.00, discount none 0.00, VAT 46.20, payable 970.00
              CASH 970.00
            O3 T1-20261120-0005 2026-11-20 16:59 SYNCED
              Iced Tea Large x3 = 450.00; Chicken Sandwich x2 = 640.00
              P1 0.00, P2 45.00, subtotal 1045.00, discount C1 104.50, VAT 47.03, payable 988.00
              CARD 500.00, CASH 488.00
            O4 T1-20261120-0006 2026-11-20 17:00 SYNCED
              Americano Large + 2 Extra shot + Hazelnut + Oat x1 = 415.00; Veg Wrap x2 = 520.00; Brownie x1 = 120.00; Croissant x2 = 300.00
              P1 120.00, P2 0.00, subtotal 1235.00, discount T1 80.00, VAT 57.75, payable 1213.00
              CARD 1213.00
            Day: 6 orders, payable 4914.00, cash 2325.00, card 2589.00
            Units: Croissant 9, Americano 4, Brownie 4, Iced Tea 3, Latte 3, Veg Wrap 3, Chicken Sandwich 2
            """.trimIndent(),
            report,
        )
    }

    @Test
    fun `loading again, even at the same time, adds nothing and uses no receipt`() = runBlocking {
        List(4) { async(Dispatchers.Default) { SeedSales(orders).load() } }.awaitAll()
        val loaded = sales()
        assertEquals(6, loaded.size)

        repeat(3) {
            stopApp()
            startApp()
            SeedSales(orders).load()
        }

        assertEquals(loaded, sales())
        assertEquals(6, database.orderDao().observeHistory().first().size)
        assertEquals("T1-20261120-0007", sell().order.receiptNumber)
        SeedSales(orders).load()
        assertEquals("T1-20261120-0008", sell().order.receiptNumber)
    }

    @Test
    fun `sales that are already saved keep their receipts and state`() = runBlocking {
        val sale = sell()

        SeedSales(orders).load()

        assertEquals(sale, sales().first())
        assertEquals(OrderStatus.PENDING_SYNC, sale.order.status)
        assertEquals((1..7).toList(), sales().map { it.order.receiptSequence })
        assertEquals(1, database.orderDao().observeUnsyncedCount().first())
    }

    private suspend fun sales() = database.orderDao().observeSales("2026-11-20").first()

    private suspend fun sell(): OrderWithDetails {
        clock.update(EVENING)
        val catalog = fakeCatalog(version = 1)
        val priced = priceOrder(listOf(OrderLine("brownie", Selection(), 1)), catalog, null, EVENING)
        val order = newOrder(priced, catalog.version, EVENING)
        return orders.payCash(order, order.order.payable)!!
    }

    private fun report(sales: List<OrderWithDetails>): String {
        val payments = sales.flatMap { it.payments }
        fun total(tender: Tender) = bdt(payments.filter { it.tender == tender }.sumOf { it.amount })
        val units = sales.flatMap { it.lines }.groupBy({ it.line.productName }, { it.line.quantity })
            .mapValues { it.value.sum() }
            .toSortedMap().entries.sortedByDescending { it.value }
        val day = "Day: ${sales.size} orders, payable ${bdt(sales.sumOf { it.order.payable })}, " +
            "cash ${total(Tender.CASH)}, card ${total(Tender.CARD)}"
        return (sales.map(::describe) + day + "Units: ${units.joinToString { "${it.key} ${it.value}" }}")
            .joinToString("\n")
    }

    private fun describe(sale: OrderWithDetails): String {
        val order = sale.order
        val lines = sale.lines.sortedBy { it.line.position }.joinToString("; ") { (line, options) ->
            val extras = options.sortedBy { it.name }.joinToString("") {
                " + " + (if (it.quantity > 1) "${it.quantity} " else "") + it.name
            }
            "${line.productName}${line.size?.let { " ${it.name}" }.orEmpty()}$extras x${line.quantity} = ${bdt(line.lineTotal)}"
        }
        return """
            ${order.clientOrderId.substringAfterLast('-')} ${order.receiptNumber} ${businessDateTime(order.paidAt!!)} ${order.status}
              $lines
              P1 ${bdt(order.cheapestFreeDiscount)}, P2 ${bdt(order.happyHourDiscount)}, subtotal ${bdt(order.subtotal)}, discount ${order.orderDiscountId ?: "none"} ${bdt(order.orderDiscount)}, VAT ${bdt(order.vat)}, payable ${bdt(order.payable)}
              ${sale.payments.sortedBy { it.id }.joinToString { "${it.tender} ${bdt(it.amount)}" }}
        """.trimIndent()
    }

    private fun bdt(poisha: Long) = "%d.%02d".format(poisha / 100, poisha % 100)

    private companion object {
        val EVENING = Instant.parse("2026-11-20T20:00:00+06:00").toEpochMilli()
    }
}
