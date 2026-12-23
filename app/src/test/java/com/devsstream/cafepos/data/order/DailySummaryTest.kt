package com.devsstream.cafepos.data.order

import android.app.Application
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.devsstream.cafepos.data.CafePosDatabase
import com.devsstream.cafepos.data.fake.FakeCafeApi
import com.devsstream.cafepos.data.fake.FakeOutcome
import com.devsstream.cafepos.data.fake.FakeServerClock
import com.devsstream.cafepos.data.fake.SeedSales
import com.devsstream.cafepos.data.fake.fakeCatalog
import com.devsstream.cafepos.data.sync.OrderUploader
import com.devsstream.cafepos.data.sync.UploadResult
import com.devsstream.cafepos.data.time.DeviceClock
import com.devsstream.cafepos.data.time.ServerClock
import com.devsstream.cafepos.domain.CardResult
import com.devsstream.cafepos.domain.OrderLine
import com.devsstream.cafepos.domain.OrderStatus
import com.devsstream.cafepos.domain.Selection
import com.devsstream.cafepos.domain.dateToUtc
import com.devsstream.cafepos.domain.priceOrder
import com.devsstream.cafepos.domain.shiftDate
import com.devsstream.cafepos.domain.utcToDate
import com.devsstream.cafepos.ui.order.SummaryState
import com.devsstream.cafepos.ui.order.SummaryViewModel
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The expected amounts were worked out by hand. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class DailySummaryTest {

    private val context = RuntimeEnvironment.getApplication()
    private val phone = object : DeviceClock {
        override fun elapsed() = 1_000L
        override fun bootCount() = 1
        override fun wallTime() = EVENING
    }
    private val clock = ServerClock(phone, context)
    private lateinit var database: CafePosDatabase
    private lateinit var orders: OrderRepository
    private val dao get() = database.orderDao()

    @Before
    fun openDatabase() {
        // The view model needs a main thread that the tests do not block.
        Dispatchers.setMain(Dispatchers.Default)
        database = Room.inMemoryDatabaseBuilder(context, CafePosDatabase::class.java).build()
        orders = OrderRepository(database, clock)
    }

    @After
    fun closeDatabase() {
        database.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `TC-18 the summary of 20 November 2026 matches Q1 to Q3`() = runBlocking {
        SeedSales(orders).load()

        // Croissant 9 includes the two free units of O6. O3 is split: 500 by card, 488 in cash.
        assertEquals(SEED_DAY, summary("2026-11-20"))
        assertEquals(EMPTY_DAY, summary("2026-11-19"))
        assertEquals(EMPTY_DAY, summary("2026-11-21"))
    }

    @Test
    fun `each side of midnight in Dhaka is its own day`() = runBlocking {
        clock.update(MIDNIGHT - 1)
        sell("brownie", 1)
        clock.update(MIDNIGHT)
        sell("croissant", 1)

        assertEquals("Brownie", summary("2026-11-20").topItem)
        assertEquals("Croissant", summary("2026-11-21").topItem)
        assertEquals(listOf(1, 1), listOf("2026-11-20", "2026-11-21").map { summary(it).orders })
        assertEquals(EMPTY_DAY, summary("2026-11-22"))
    }

    @Test
    fun `only approved payments of paid orders count, without change`() = runBlocking {
        clock.update(EVENING)

        // 3 Croissants: 450.00 less one free, plus 5% VAT, is 315.
        val split = order("croissant", 3)
        val declined = orders.startCard(split, 315_00)!!
        val afterDecline = orders.settleCard(declined.cardRef!!, CardResult.Declined("NO_FUNDS"))
        val card = orders.startCard(afterDecline, 50_00)!!
        val partlyPaid = orders.settleCard(card.cardRef!!, CardResult.Approved("AUTH-1"))
        assertEquals(EMPTY_DAY, summary("2026-11-20"))

        val card2 = orders.startCard(partlyPaid, 8_00)!!
        val nearlyPaid = orders.settleCard(card2.cardRef!!, CardResult.Approved("AUTH-2"))
        orders.payCash(nearlyPaid, tendered = 500_00)
        val paid = DailySummary(1, 315_00, cash = 257_00, card = 58_00, unsynced = 1, "Croissant", 3)
        assertEquals(paid, summary("2026-11-20"))

        // A waiting card, an unknown card and a cancelled order.
        orders.startCard(order("brownie", 5), 100_00)
        val unknown = orders.startCard(order("brownie", 5), 100_00)!!
        orders.settleCard(unknown.cardRef!!, CardResult.Unknown)
        val refused = orders.startCard(order("brownie", 5), 100_00)!!
        orders.cancel(orders.settleCard(refused.cardRef!!, CardResult.Declined(null)))

        assertEquals(paid, summary("2026-11-20"))
    }

    @Test
    fun `sizes of one product are added together, and a tie shows the first name`() = runBlocking {
        clock.update(EVENING)
        val catalog = fakeCatalog(version = 1)
        val lines = listOf(
            OrderLine("latte", Selection("regular"), 1),
            OrderLine("latte", Selection("large"), 2),
            OrderLine("brownie", Selection(), 2),
        )
        val order = newOrder(priceOrder(lines, catalog, null, EVENING), catalog.version, EVENING)
        orders.payCash(order, order.due)
        assertEquals("Latte" to 3, summary("2026-11-20").run { topItem to topItemUnits })

        sell("brownie", 1)
        assertEquals("Brownie" to 3, summary("2026-11-20").run { topItem to topItemUnits })
    }

    @Test
    fun `a sale shows at once, and syncing it changes only the outstanding count`() = runBlocking {
        clock.update(EVENING)
        SeedSales(orders).load()
        val viewModel = SummaryViewModel(dao, clock, SavedStateHandle())
        val screen = launch(Dispatchers.Default) { viewModel.state.collect {} }
        assertEquals(state(SEED_DAY), viewModel.await { it.summary?.orders == 6 })

        // One Brownie at 20:00: 120.00 plus 5% VAT is 126.
        val sale = sell("brownie", 1)
        val sold = SEED_DAY.copy(orders = 7, payable = 5_040_00, cash = 2_451_00, unsynced = 1)
        assertEquals(state(sold), viewModel.await { it.summary?.orders == 7 })

        val server = FakeCafeApi(FakeServerClock(phone, context)).apply { force(FakeOutcome.IO_EXCEPTION, calls = 5) }
        val uploader = OrderUploader(server, dao)
        repeat(5) { uploader.uploadPending() }
        assertEquals(OrderStatus.FAILED, dao.find(sale.order.clientOrderId)!!.order.status)
        assertEquals("a failed upload is still outstanding", sold, summary("2026-11-20"))

        dao.retryUpload(sale.order.clientOrderId)
        server.force(FakeOutcome.SUCCESS)
        assertEquals(UploadResult.QUEUE_EMPTY, uploader.uploadPending())
        assertEquals(state(sold.copy(unsynced = 0)), viewModel.await { it.summary?.unsynced == 0 })
        screen.cancel()
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun `the screen follows the server day until another day is picked`() = runBlocking {
        SeedSales(orders).load()
        val viewModel = SummaryViewModel(dao, clock, SavedStateHandle())
        val screen = launch(Dispatchers.Default) { viewModel.state.collect {} }
        assertEquals(SummaryState(null, null, null), viewModel.await { true })

        clock.update(MIDNIGHT - 1)
        assertEquals(state(SEED_DAY), viewModel.await { it.date != null })
        clock.update(MIDNIGHT)
        assertEquals(EMPTY_DAY, viewModel.await { it.date == "2026-11-21" }.summary)

        viewModel.pick("2026-11-20")
        assertEquals(SEED_DAY, viewModel.await { it.date == "2026-11-20" }.summary)
        clock.update(MIDNIGHT + 24 * 60 * 60_000)
        assertEquals("2026-11-20", viewModel.await { it.today == "2026-11-22" }.date)

        viewModel.followToday()
        assertEquals("2026-11-22", viewModel.await { it.date == it.today }.date)
        screen.cancel()
        viewModel.viewModelScope.cancel()
    }

    @Test
    fun `days are counted over month ends and survive the date picker`() {
        assertEquals("2026-12-01", shiftDate("2026-11-30", 1))
        assertEquals("2027-12-31", shiftDate("2028-01-01", -1))
        assertEquals("2028-02-29", shiftDate("2028-02-28", 1))
        assertEquals("2026-11-20", utcToDate(dateToUtc("2026-11-20")))
    }

    private suspend fun summary(date: String) = dao.observeSummary(date).first()

    private fun state(summary: DailySummary) = SummaryState("2026-11-20", "2026-11-20", summary)

    private suspend fun SummaryViewModel.await(condition: (SummaryState) -> Boolean): SummaryState =
        withTimeout(20_000) { state.first { it != null && condition(it) }!! }

    private suspend fun sell(productId: String, quantity: Int): OrderWithDetails =
        order(productId, quantity).let { orders.payCash(it, it.due)!! }

    private fun order(productId: String, quantity: Int): OrderWithDetails {
        val catalog = fakeCatalog(version = 1)
        val lines = listOf(OrderLine(productId, Selection(), quantity))
        return newOrder(priceOrder(lines, catalog, null, EVENING), catalog.version, EVENING)
    }

    private companion object {
        val EVENING = Instant.parse("2026-11-20T20:00:00+06:00").toEpochMilli()
        val MIDNIGHT = Instant.parse("2026-11-21T00:00:00+06:00").toEpochMilli()
        val SEED_DAY = DailySummary(6, 4_914_00, cash = 2_325_00, card = 2_589_00, unsynced = 0, "Croissant", 9)
        val EMPTY_DAY = DailySummary(0, 0, cash = 0, card = 0, unsynced = 0, null, null)
    }
}
