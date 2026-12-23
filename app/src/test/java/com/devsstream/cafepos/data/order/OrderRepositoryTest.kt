package com.devsstream.cafepos.data.order

import android.app.Application
import android.database.sqlite.SQLiteConstraintException
import androidx.room.Room
import com.devsstream.cafepos.data.CafePosDatabase
import com.devsstream.cafepos.data.fake.fakeCatalog
import com.devsstream.cafepos.data.time.DeviceClock
import com.devsstream.cafepos.data.time.ServerClock
import com.devsstream.cafepos.domain.CardResult
import com.devsstream.cafepos.domain.OrderLine
import com.devsstream.cafepos.domain.OrderStatus
import com.devsstream.cafepos.domain.PaymentStatus
import com.devsstream.cafepos.domain.Selection
import com.devsstream.cafepos.domain.priceOrder
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** Uses a database file, so that a restart reads what was really saved. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class OrderRepositoryTest {

    private val context = RuntimeEnvironment.getApplication()
    private val phone = object : DeviceClock {
        var boots = 1
        override fun elapsed() = 1_000L
        override fun bootCount() = boots
        override fun wallTime() = 0L
    }
    private lateinit var clock: ServerClock
    private lateinit var database: CafePosDatabase
    private lateinit var repository: OrderRepository
    private val dao get() = database.orderDao()

    @Before
    fun startApp() {
        clock = ServerClock(phone, context)
        database = Room.databaseBuilder(context, CafePosDatabase::class.java, "orders-test.db").build()
        repository = OrderRepository(database, clock)
    }

    @After
    fun stopApp() = database.close()

    private fun restartApp() {
        stopApp()
        startApp()
    }

    @Test
    fun `a cash sale is saved whole with its receipt`() = runBlocking {
        clock.update(TODAY)
        val order = tc06Order()

        val paid = repository.payCash(order, tendered = 1_100_00)!!

        restartApp()
        assertEquals(paid, dao.find(order.order.clientOrderId))
        assertEquals(OrderStatus.PENDING_SYNC, paid.order.status)
        assertEquals(TODAY, paid.order.paidAt)
        val request = paid.toRequest()
        assertEquals("T1-20261120-0001", request.receiptNumber)
        assertEquals(listOf("Latte", "Croissant", "Brownie"), request.lines.map { it.productName })
        assertEquals(setOf("oat", "shot", "vanilla"), request.lines.first().options.map { it.id }.toSet())
        assertEquals(1_094_00L, request.breakdown.payable)
        assertEquals(1_094_00L, request.payments.single().amount)
        assertEquals(1_100_00L, request.payments.single().cashTendered)
    }

    @Test
    fun `receipts stay unique and without gaps in concurrent checkouts`() = runBlocking {
        clock.update(TODAY)

        val receipts = List(40) {
            async(Dispatchers.Default) { repository.payCash(tc06Order(), 1_094_00)!!.order.receiptNumber }
        }.awaitAll()

        assertEquals((1..40).map { "T1-20261120-%04d".format(it) }, receipts.map { it!! }.sorted())
    }

    @Test
    fun `receipts go on after a restart and start again at midnight in Dhaka`() = runBlocking {
        suspend fun sell() = repository.payCash(tc06Order(), 1_094_00)!!.order.receiptNumber

        clock.update(MIDNIGHT - 2)
        assertEquals("T1-20261120-0001", sell())
        restartApp()
        clock.update(MIDNIGHT - 1)
        assertEquals("T1-20261120-0002", sell())
        clock.update(MIDNIGHT)
        assertEquals("T1-20261121-0001", sell())
        restartApp()
        assertEquals("T1-20261121-0002", sell())
    }

    @Test
    fun `a card charged before midnight and approved after it belongs to the new day`() = runBlocking {
        clock.update(MIDNIGHT - 1)
        val card = repository.startCard(tc06Order(), 1_094_00)!!
        clock.update(MIDNIGHT)

        val paid = repository.settleCard(card.cardRef!!, CardResult.Approved("AUTH-1"))

        assertEquals(MIDNIGHT, paid.order.paidAt)
        assertEquals("T1-20261121-0001", paid.order.receiptNumber)
    }

    @Test
    fun `an interrupted split payment is found after a restart and finished`() = runBlocking {
        clock.update(TODAY)
        val card = repository.startCard(tc06Order(), 600_00)!!
        restartApp()

        val pending = dao.findUnfinished().single()
        assertEquals(listOf(card), pending.payments)
        assertEquals(3, pending.lines.size)
        assertEquals(emptyList<OrderWithDetails>(), sales())
        assertNull("no other tender while the card is unresolved", repository.startCard(pending, 1_00))
        assertEquals(pending, repository.payCash(pending, 1_094_00))

        val unknown = repository.settleCard(card.cardRef!!, CardResult.Unknown)
        assertEquals(PaymentStatus.UNKNOWN, unknown.payments.single().status)
        assertEquals(unknown, repository.payCash(unknown, 1_094_00))

        val covered = repository.settleCard(card.cardRef, CardResult.Approved("AUTH-1"))
        assertEquals(494_00L, covered.due)
        assertNull(covered.order.receiptNumber)
        restartApp()

        val paid = repository.payCash(dao.findUnfinished().single(), 500_00)!!
        assertEquals(listOf(600_00L, 494_00L), paid.toRequest().payments.map { it.amount })
        assertEquals(listOf(paid), sales())
        assertEquals(emptyList<OrderWithDetails>(), dao.findUnfinished())
    }

    @Test
    fun `after a decline another try gets a new card ref`() = runBlocking {
        clock.update(TODAY)
        val order = tc06Order()
        val first = repository.startCard(order, 1_094_00)!!
        val declined = repository.settleCard(first.cardRef!!, CardResult.Declined("Insufficient funds"))
        assertEquals("Insufficient funds", declined.payments.single().declineReason)
        assertEquals(1_094_00L, declined.due)

        // A second tap from before the decline must not charge again.
        assertNull(repository.startCard(order, 1_094_00))

        val second = repository.startCard(declined, 1_094_00)!!
        assertNotEquals(first.cardRef, second.cardRef)
        val paid = repository.settleCard(second.cardRef!!, CardResult.Approved("AUTH-2"))
        // A late callback cannot change a final result.
        assertEquals(paid, repository.settleCard(first.cardRef, CardResult.Approved("AUTH-1")))
        assertEquals(second.cardRef, paid.toRequest().payments.single().cardRef)
    }

    @Test
    fun `only an order without card money can be cancelled`() = runBlocking {
        clock.update(TODAY)
        val card = repository.startCard(tc06Order(), 600_00)!!
        val pending = dao.findUnfinished().single()
        assertFalse(repository.cancel(pending))
        assertFalse(repository.cancel(repository.settleCard(card.cardRef!!, CardResult.Unknown)))
        assertFalse(repository.cancel(repository.settleCard(card.cardRef, CardResult.Approved("AUTH-1"))))
        assertEquals(494_00L, dao.findUnfinished().single().due)

        val other = repository.startCard(tc06Order(), 600_00)!!
        val declined = repository.settleCard(other.cardRef!!, CardResult.Declined("Insufficient funds"))
        assertTrue(repository.cancel(declined))
        assertNull("a cancelled order takes no payment", repository.startCard(declined, 600_00))
        assertEquals(OrderStatus.CANCELLED, dao.find(declined.order.clientOrderId)!!.order.status)
    }

    @Test
    fun `cash that does not cover the rest is refused`() {
        clock.update(TODAY)
        assertThrows(IllegalArgumentException::class.java) {
            runBlocking { repository.payCash(tc06Order(), 1_093_99) }
        }
        assertEquals(listOf(0, 0, 0, 0), rowCounts())
    }

    @Test
    fun `repeated completion events leave one sale`() = runBlocking {
        clock.update(TODAY)
        val cashOrder = tc06Order()
        val cash = List(10) {
            async(Dispatchers.Default) { repository.payCash(cashOrder, 1_094_00) }
        }.awaitAll().distinct().single()

        val cardOrder = tc06Order()
        val ref = List(10) {
            async(Dispatchers.Default) { repository.startCard(cardOrder, 1_094_00) }
        }.awaitAll().filterNotNull().single().cardRef!!
        val card = List(10) {
            async(Dispatchers.Default) { repository.settleCard(ref, CardResult.Approved("AUTH-1")) }
        }.awaitAll().distinct().single()
        assertEquals(card, repository.finish(card.order.clientOrderId))
        assertEquals(card, repository.settleCard(ref, CardResult.Declined("Late")))

        assertEquals(listOf(cash, card), sales())
        assertEquals(listOf(1, 1), sales().map { it.payments.size })
    }

    @Test
    fun `a failed first payment leaves nothing behind`() = runBlocking {
        clock.update(TODAY)
        val order = tc06Order()
        failOn("INSERT ON payments")

        assertFails { repository.payCash(order, 1_094_00) }

        assertNull(dao.find(order.order.clientOrderId))
        assertEquals(listOf(0, 0, 0, 0), rowCounts())
        stopFailing()
        assertEquals("T1-20261120-0001", repository.payCash(order, 1_094_00)!!.order.receiptNumber)
        assertEquals(listOf(1, 3, 3, 1), rowCounts())
    }

    @Test
    fun `a failed completion keeps the card pending so that it can be checked again`() = runBlocking {
        clock.update(TODAY)
        val card = repository.startCard(tc06Order(), 1_094_00)!!
        failOn("UPDATE OF receiptSequence ON orders")

        assertFails { repository.settleCard(card.cardRef!!, CardResult.Approved("AUTH-1")) }

        restartApp()
        assertEquals(emptyList<OrderWithDetails>(), sales())
        assertEquals(listOf(card), dao.findUnfinished().single().payments)
        stopFailing()
        repository.settleCard(card.cardRef!!, CardResult.Approved("AUTH-1"))
        assertEquals(1, sales().size)
    }

    @Test
    fun `an approval without server time is kept and gets its receipt later`() = runBlocking {
        clock.update(TODAY)
        val card = repository.startCard(tc06Order(), 1_094_00)!!
        phone.boots++
        restartApp()

        val approved = repository.settleCard(card.cardRef!!, CardResult.Approved("AUTH-1"))
        assertEquals(0L, approved.due)
        assertEquals(approved, repository.finish(approved.order.clientOrderId))
        assertEquals(OrderStatus.AWAITING_PAYMENT, approved.order.status)
        assertNull(repository.payCash(tc06Order(), 1_094_00))
        assertNull(repository.startCard(tc06Order(), 1_094_00))

        clock.update(MIDNIGHT)
        val paid = repository.finish(approved.order.clientOrderId)!!
        assertEquals("T1-20261121-0001", paid.order.receiptNumber)
        assertNotNull(paid.toRequest())
    }

    private suspend fun sales() = dao.observeSales("2026-11-20").first()

    private fun tc06Order(): OrderWithDetails {
        val catalog = fakeCatalog(version = 1)
        val lines = listOf(
            OrderLine("latte", Selection("large", mapOf("oat" to 1, "shot" to 1, "vanilla" to 1)), 2),
            OrderLine("croissant", Selection(), 2),
            OrderLine("brownie", Selection(), 2),
        )
        return newOrder(priceOrder(lines, catalog, "DEVS10", TODAY), catalog.version, createdAt = TODAY)
    }

    private fun failOn(event: String) = database.openHelper.writableDatabase.execSQL(
        "CREATE TRIGGER fail BEFORE $event BEGIN SELECT RAISE(ABORT, 'forced'); END",
    )

    private fun stopFailing() = database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail")

    private fun assertFails(block: suspend () -> Unit) {
        assertThrows(SQLiteConstraintException::class.java) { runBlocking { block() } }
    }

    private fun rowCounts() = listOf("orders", "order_lines", "order_line_options", "payments").map { table ->
        database.openHelper.readableDatabase.query("SELECT COUNT(*) FROM $table").use {
            it.moveToFirst()
            it.getInt(0)
        }
    }

    private companion object {
        val TODAY = Instant.parse("2026-11-20T15:30:00+06:00").toEpochMilli()
        val MIDNIGHT = Instant.parse("2026-11-21T00:00:00+06:00").toEpochMilli()
    }
}
