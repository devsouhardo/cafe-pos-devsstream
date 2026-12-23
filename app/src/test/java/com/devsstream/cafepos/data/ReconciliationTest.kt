package com.devsstream.cafepos.data

import android.app.Application
import androidx.room.Room
import com.devsstream.cafepos.data.fake.FakeCafeApi
import com.devsstream.cafepos.data.fake.FakeOutcome
import com.devsstream.cafepos.data.fake.FakeServerClock
import com.devsstream.cafepos.data.fake.fakeCatalog
import com.devsstream.cafepos.data.order.DailySummary
import com.devsstream.cafepos.data.order.OrderRepository
import com.devsstream.cafepos.data.order.OrderWithDetails
import com.devsstream.cafepos.data.order.due
import com.devsstream.cafepos.data.order.newOrder
import com.devsstream.cafepos.data.order.receiptNumber
import com.devsstream.cafepos.data.order.toRequest
import com.devsstream.cafepos.data.sync.OrderUploader
import com.devsstream.cafepos.data.sync.UploadResult
import com.devsstream.cafepos.data.terminal.CardTerminal
import com.devsstream.cafepos.data.time.DeviceClock
import com.devsstream.cafepos.data.time.ServerClock
import com.devsstream.cafepos.domain.CardResult
import com.devsstream.cafepos.domain.OrderLine
import com.devsstream.cafepos.domain.OrderStatus
import com.devsstream.cafepos.domain.Selection
import com.devsstream.cafepos.domain.Tender
import com.devsstream.cafepos.domain.priceOrder
import com.devsstream.terminal.LegacyCardTerminal
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * One day with a split payment, a decline, a lost and a double callback, a cancelled order and failed
 * uploads. Room, its receipts, the terminal, the server and the summary must then tell the same story.
 */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ReconciliationTest {

    private val context = RuntimeEnvironment.getApplication()
    private val stoppedPhone = object : DeviceClock {
        override fun elapsed() = 1_000L
        override fun bootCount() = 1
        override fun wallTime() = 0L
    }
    private val database = Room.inMemoryDatabaseBuilder(context, CafePosDatabase::class.java).build()
    private val dao = database.orderDao()
    private val orders = OrderRepository(database, ServerClock(stoppedPhone, context).apply { update(NOW) })
    private val terminal = LegacyCardTerminal()

    /** Always answers in 300 ms. Its failures are IOExceptions unless another outcome is forced. */
    private val server = FakeCafeApi(
        FakeServerClock(stoppedPhone, context),
        object : Random() {
            override fun nextBits(bitCount: Int) = 0
        },
    )
    private val uploader = OrderUploader(server, dao)

    @After
    fun closeDatabase() = database.close()

    @Test
    fun `TC-10 to TC-16 and TC-18 all records of a day agree`() = reconcile(
        catalogVersion = 1,
        coupon = "DEVS10",
        lines = listOf(
            OrderLine("latte", Selection("large", mapOf("oat" to 1, "shot" to 1, "vanilla" to 1)), 2),
            OrderLine("croissant", Selection(), 2),
            OrderLine("brownie", Selection(), 2),
        ),
        payable = 1_094_00,
        // Cash: 494 + 1,094 + 417 + 439. Card: 600 + 677 + 655. All three items sold 8 units.
        day = DailySummary(4, 4_376_00, cash = 2_444_00, card = 1_932_00, unsynced = 0, "Brownie", 8),
    )

    @Test
    fun `TC-10 to TC-16 and TC-18 all records of a day agree with another catalog`() = reconcile(
        catalogVersion = 3,
        coupon = "NEW",
        lines = listOf(
            OrderLine("p-901", Selection("s-1", mapOf("o-1" to 1, "o-2" to 2)), 2),
            OrderLine("p-902", Selection(), 4),
        ),
        // 533.50 + 360 - 90 free = 803.50, less 20% = 642.80, plus 7.5% VAT = 691.01.
        payable = 691_00,
        // Cash: 91 + 691 + 14 + 36. Card: 600 + 677 + 655.
        day = DailySummary(4, 2_764_00, cash = 832_00, card = 1_932_00, unsynced = 0, "Muffin", 16),
    )

    private fun reconcile(
        catalogVersion: Int,
        coupon: String,
        lines: List<OrderLine>,
        payable: Long,
        day: DailySummary,
    ) = runBlocking {
        val catalog = fakeCatalog(catalogVersion)
        fun checkout() = newOrder(priceOrder(lines, catalog, coupon, NOW), catalog.version, NOW)
            .also { assertEquals(payable, it.due) }

        // The last two digits of the BDT amount choose how the terminal answers.
        val split = payRest(charge(checkout(), 600_00), extra = 6_00)
        val declined = payRest(charge(checkout(), 613_00))
        val lost = payRest(charge(checkout(), 677_00, inVirtualTime = true))
        val double = payRest(charge(checkout(), 655_00))
        val cancelled = charge(checkout(), 613_00)
        assertTrue(orders.cancel(cancelled))
        val paid = listOf(split, declined, lost, double)
        val ids = paid.map { it.order.clientOrderId }
        assertEquals(day.copy(unsynced = 4), summary())

        // The server has the first order, but five replies are lost. The others do not wait for it.
        server.force(FakeOutcome.HTTP_500_AFTER_SAVE, calls = 5)
        repeat(5) { uploader.uploadPending() }
        server.force(FakeOutcome.SUCCESS)
        assertEquals(UploadResult.QUEUE_EMPTY, uploader.uploadPending())
        assertEquals(OrderStatus.FAILED, dao.find(ids.first())!!.order.status)
        assertEquals(day.copy(unsynced = 1), summary())
        dao.retryUpload(ids.first())
        assertEquals(UploadResult.QUEUE_EMPTY, uploader.uploadPending())

        // Room: every sale is saved once, and uploading changed nothing the customer was told.
        val sales = dao.observeSales(DAY).first()
        assertEquals(ids, sales.map { it.order.clientOrderId })
        assertEquals(ids + cancelled.order.clientOrderId, dao.observeHistory().first().map { it.clientOrderId }.reversed())
        assertEquals(paid.map { it.toRequest() }, sales.map { it.toRequest() })
        assertEquals(List(4) { OrderStatus.SYNCED }, sales.map { it.order.status })

        // Receipts: no gaps, and the printed amounts add up.
        assertEquals((1..4).map { "T1-20261120-000$it" }, sales.map { it.order.receiptNumber })
        for ((order, saleLines, _) in sales) {
            assertEquals(
                order.subtotal,
                saleLines.sumOf { it.line.lineTotal } - order.cheapestFreeDiscount - order.happyHourDiscount,
            )
            assertEquals(order.payable, (order.subtotal - order.orderDiscount + order.vat + 50) / 100 * 100)
        }

        // Terminal: one charge for each ref, and the same answer as in Room.
        val cards = (sales + dao.find(cancelled.order.clientOrderId)!!)
            .flatMap { it.payments }.filter { it.tender == Tender.CARD }
        assertEquals(listOf(600_00L, 613_00L, 677_00L, 655_00L, 613_00L), cards.map { it.amount })
        assertEquals(List(5) { 1 }, cards.map { terminal.attempts(it.cardRef!!) })
        assertEquals(cards.map { it.status.name }, cards.map { terminal.queryStatus(it.cardRef!!) })
        assertNull("the lost callback had the auth code", cards[2].cardAuthCode)

        // Server: the paid orders only, once each, with tenders that cover them.
        val received = server.orders
        assertEquals(sales.map { it.toRequest() }, received)
        assertEquals(sales.map { "S-${it.order.clientOrderId}" }, sales.map { it.order.serverOrderNo })
        assertEquals(received.map { it.breakdown.payable }, received.map { order -> order.payments.sumOf { it.amount } })

        // Summary: the amounts worked out by hand, and the same as the server's own records.
        assertEquals(day, summary())
        val payments = received.flatMap { it.payments }.groupBy({ it.tender }, { it.amount })
        assertEquals(day.cash, payments.getValue(Tender.CASH).sum())
        assertEquals(day.card, payments.getValue(Tender.CARD).sum())
        assertEquals(day.payable, received.sumOf { it.breakdown.payable })
    }

    /** The 15 seconds after a lost callback pass at once [inVirtualTime]. Real callbacks need real time. */
    private suspend fun charge(
        order: OrderWithDetails,
        amount: Long,
        inVirtualTime: Boolean = false,
    ): OrderWithDetails {
        val ref = orders.startCard(order, amount)!!.cardRef!!
        lateinit var result: CardResult
        if (inVirtualTime) {
            runTest { result = CardTerminal(terminal).charge(amount, ref) }
        } else {
            result = CardTerminal(terminal).charge(amount, ref)
        }
        return orders.settleCard(ref, result)
    }

    private suspend fun payRest(order: OrderWithDetails, extra: Long = 0) =
        orders.payCash(order, order.due + extra)!!

    private suspend fun summary() = dao.observeSummary(DAY).first()

    private companion object {
        const val DAY = "2026-11-20"
        val NOW = Instant.parse("2026-11-20T15:30:00+06:00").toEpochMilli()
    }
}
