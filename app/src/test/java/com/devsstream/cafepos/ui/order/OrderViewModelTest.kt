package com.devsstream.cafepos.ui.order

import android.app.Application
import androidx.activity.ComponentActivity
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import com.devsstream.cafepos.data.CafePosDatabase
import com.devsstream.cafepos.data.api.CafeApi
import com.devsstream.cafepos.data.api.CatalogResponse
import com.devsstream.cafepos.data.api.HttpException
import com.devsstream.cafepos.data.catalog.CatalogCache
import com.devsstream.cafepos.data.catalog.CatalogDao
import com.devsstream.cafepos.data.catalog.CatalogRepository
import com.devsstream.cafepos.data.catalog.RefreshResult
import com.devsstream.cafepos.data.fake.fakeCatalog
import com.devsstream.cafepos.data.order.OrderRepository
import com.devsstream.cafepos.data.order.OrderWithDetails
import com.devsstream.cafepos.data.order.change
import com.devsstream.cafepos.data.order.due
import com.devsstream.cafepos.data.order.receiptNumber
import com.devsstream.cafepos.data.terminal.CardTerminal
import com.devsstream.cafepos.data.time.DeviceClock
import com.devsstream.cafepos.data.time.ServerClock
import com.devsstream.cafepos.domain.OrderStatus
import com.devsstream.cafepos.domain.PaymentStatus
import com.devsstream.cafepos.domain.Selection
import com.devsstream.terminal.LegacyCardTerminal
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import java.io.IOException
import java.time.Instant
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertSame
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class OrderViewModelTest {

    private val main = UnconfinedTestDispatcher()
    private val stoppedPhone = object : DeviceClock {
        override fun elapsed() = 1_000L
        var boots = 1
        override fun bootCount() = boots
        override fun wallTime() = 0L
    }
    private val clock = ServerClock(stoppedPhone, RuntimeEnvironment.getApplication())
    private var saved = SavedStateHandle()
    private val dao = object : CatalogDao {
        val cache = MutableStateFlow<CatalogCache?>(CatalogCache(fakeCatalog(version = 1)))
        override suspend fun save(cache: CatalogCache) {
            this.cache.value = cache
        }
        override fun observe() = cache
    }
    // Room runs on the calling thread, so that only tick() moves time.
    private val database =
        Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), CafePosDatabase::class.java)
            .allowMainThreadQueries()
            .setQueryExecutor(Runnable::run)
            .setTransactionExecutor(Runnable::run)
            .build()
    private val orders = OrderRepository(database, clock)

    private lateinit var callback: LegacyCardTerminal.Callback

    /** Answers only through [callback], and does not know any ref. */
    private val terminal = mockk<LegacyCardTerminal> {
        every { charge(any(), any(), any()) } answers { callback = thirdArg() }
        every { queryStatus(any()) } returns "NOT_FOUND"
    }
    private val api = mockk<CafeApi> { coEvery { getCatalog() } throws IOException() }

    @Before
    fun setUp() = Dispatchers.setMain(main)

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        database.close()
    }

    @Test
    fun `TC-01 to TC-04 every violation blocks adding until it is resolved`() = test {
        fun messages() = state.value.editor!!.violations.map { it.message }

        add("latte")
        assertEquals(listOf("Choose a size: Regular or Large"), messages())
        saveDraft()
        assertEquals(0, state.value.cart.lines.size)

        chooseSize("large")
        setOption("shot", 3)
        assertEquals(listOf("Shots: choose at most 2 in total, not 3"), messages())
        setOption("shot", 0)

        setOption("hazelnut", 1)
        assertEquals(listOf("Hazelnut needs Oat or Almond"), messages())
        setOption("almond", 1)
        assertEquals(emptyList<String>(), messages())

        setOption("vanilla", 1)
        setOption("caramel", 1)
        assertEquals(
            listOf("Syrup: choose at most 2 different, not 3", "Almond cannot be combined with Caramel"),
            messages(),
        )
        assertFalse(state.value.editor!!.canSave)

        setOption("caramel", 0)
        assertTrue(state.value.editor!!.canSave)
        saveDraft()
        assertNull(state.value.editor)
        assertEquals(
            Selection("large", mapOf("hazelnut" to 1, "almond" to 1, "vanilla" to 1)),
            state.value.cart.lines.single().cartLine.line.selection,
        )
    }

    @Test
    fun `TC-06 to TC-08 the open cart follows server time and checkout keeps its own`() = test {
        clock.update(dhaka("2026-11-20T15:30:00"))
        tick()
        addTc06Lines()
        applyCoupon(" DEVS10 ")
        tick()
        assertEquals(1_094_00L, state.value.cart.priced?.payable)

        startCheckout()
        clock.update(dhaka("2026-11-20T17:00:00"))
        tick()
        assertEquals(1_094_00L, state.value.checkout?.sale?.order?.payable)
        assertEquals(1_176_00L, state.value.cart.priced?.payable)

        back()
        clock.update(dhaka("2026-12-01T15:30:00"))
        tick()
        assertEquals(1_132_00L, state.value.cart.priced?.payable)

        removeCoupon()
        assertNull(state.value.cart.priced?.couponProblem)
    }

    @Test
    fun `lines can be edited, counted and removed`() = test {
        clock.update(dhaka("2026-11-20T15:30:00"))
        tick()
        addTc06Lines()
        val (latte, croissant, brownie) = state.value.cart.lines.map { it.cartLine.id }

        editLine(latte)
        chooseSize("regular")
        back()
        assertEquals("large", state.value.cart.lines.first().cartLine.line.selection.sizeId)

        editLine(latte)
        chooseSize("regular")
        saveDraft()
        setLineQuantity(croissant, 1)
        removeLine(brownie)

        assertEquals(
            listOf("Latte 2 × 36000", "Croissant 1 × 15000"),
            state.value.cart.priced!!.lines.map { "${it.product.name} ${it.quantity} × ${it.unitPrice}" },
        )
    }

    @Test
    fun `the cart and an unfinished edit survive process death`() {
        test {
            clock.update(dhaka("2026-11-20T15:30:00"))
            addTc06Lines()
            applyCoupon("DEVS10")
            openCart()
            editLine(1)
            setOption("shot", 2)
        }
        test {
            assertEquals(2, state.value.editor!!.draft.line.selection.options["shot"])
            back()
            assertTrue(state.value.cartOpen)
            assertEquals(1_094_00L, state.value.cart.priced?.payable)
        }
    }

    @Test
    fun `a new menu blocks checkout until lines it no longer sells are fixed`() = test {
        clock.update(dhaka("2026-11-20T15:30:00"))
        tick()
        add("latte") {
            chooseSize("large")
            setOption("oat", 1)
        }
        add("croissant") {}
        val old = fakeCatalog(version = 1)
        dao.cache.value = CatalogCache(
            old.copy(
                products = old.products.filter { it.id != "croissant" }
                    .map { if (it.id == "latte") it.copy(sizes = emptyList(), modifierGroupIds = emptyList()) else it },
            ),
        )

        assertNull(state.value.cart.priced)
        assertEquals(listOf(true, false), state.value.cart.lines.map { it.onMenu })
        startCheckout()
        assertNull(state.value.checkout)

        removeLine(2)
        editLine(1)
        assertFalse(state.value.editor!!.canSave)
        removeUnavailable()
        saveDraft()
        startCheckout()
        assertEquals(1, state.value.checkout?.sale?.lines?.size)
    }

    @Test
    fun `without server time the menu works but nothing is priced`() = test {
        add("croissant") {}
        startCheckout()

        assertFalse(state.value.cart.timeKnown)
        assertNull(state.value.cart.priced)
        assertNull(state.value.checkout)
    }

    @Test
    fun `no connection and a server error are told apart`() = test {
        assertEquals(RefreshResult.OFFLINE, state.value.refresh)

        coEvery { api.getCatalog() } throws HttpException(500)
        refresh()
        assertEquals(RefreshResult.SERVER_ERROR, state.value.refresh)
        assertEquals(1, state.value.catalog?.version)

        coEvery { api.getCatalog() } returns CatalogResponse(0, fakeCatalog(version = 3))
        refresh()
        assertEquals(RefreshResult.UPDATED, state.value.refresh)
        assertEquals(3, state.value.catalog?.version)
    }

    @Test
    fun `TC-10 600 by card and 500 cash give 6 change and one order with two payments`() = test {
        checkOutTc06()
        payCard(600_00)
        callback.onApproved("AUTH-1")
        assertEquals(494_00L, open.sale.due)
        assertFalse(open.isPaid)
        back()
        assertFalse("card money was taken", open.canLeave)

        payCash(500_00)
        payCash(500_00)
        assertEquals("T1-20261120-0001", open.sale.order.receiptNumber)
        val (card, cash) = open.sale.payments
        assertEquals(listOf(600_00L, 494_00L), listOf(card.amount, cash.amount))
        assertEquals(500_00L, cash.cashTendered)
        assertEquals(6_00L, cash.change)
        assertEquals(listOf(open.sale), sales())

        assertEquals(0, state.value.cart.lines.size)
        back()
        assertNull(state.value.checkout)
    }

    @Test
    fun `a declined order stays unpaid and takes another tender`() = test {
        checkOutTc06()
        payCard(1_013_00)
        callback.onDeclined("INSUFFICIENT_FUNDS")
        assertEquals("INSUFFICIENT_FUNDS", open.sale.payments.single().declineReason)
        assertEquals(1_094_00L, open.sale.due)
        assertEquals(emptyList<OrderWithDetails>(), sales())

        payCash(1_094_00)
        assertTrue(open.isPaid)
        assertEquals(0L, open.sale.payments.last().change)
    }

    @Test
    fun `going back after a decline cancels the order and keeps the cart`() = test {
        checkOutTc06()
        payCard(1_094_00)
        callback.onDeclined("INSUFFICIENT_FUNDS")
        val declined = open.sale
        back()

        assertNull(state.value.checkout)
        assertEquals(3, state.value.cart.lines.size)
        val saved = database.orderDao().find(declined.order.clientOrderId)!!
        assertEquals(OrderStatus.CANCELLED, saved.order.status)
        assertEquals(declined.payments, saved.payments)
    }

    @Test
    fun `nothing can be paid or left while the card is pending or unknown`() = test {
        fun tryEverything() {
            payCard(1_094_00)
            payCash(1_094_00)
            back()
            startCheckout()
        }
        checkOutTc06()
        payCard(1_094_00)
        val card = open.sale.payments.single()
        tryEverything()
        assertEquals(listOf(card), open.sale.payments)

        scope.testScheduler.advanceTimeBy(15_001)
        assertEquals(PaymentStatus.UNKNOWN, open.unresolvedCard?.status)
        tryEverything()
        checkCard()
        assertEquals(listOf(card.copy(status = PaymentStatus.UNKNOWN)), open.sale.payments)

        every { terminal.queryStatus(card.cardRef) } returns "APPROVED"
        checkCard()
        assertTrue(open.isPaid)
        verify(exactly = 1) { terminal.charge(any(), any(), any()) }
        assertEquals(1, sales().size)
    }

    @Test
    fun `the cashier can record an unknown card from the terminal`() = test {
        checkOutTc06()
        payCard(1_094_00)
        scope.testScheduler.advanceTimeBy(15_001)
        recordCard(approved = false)
        assertEquals(1_094_00L, open.sale.due)

        payCard(1_094_00)
        scope.testScheduler.advanceTimeBy(15_001)
        recordCard(approved = true)
        assertTrue(open.isPaid)
    }

    @Test
    fun `the receipt waits for the save, and a card is never charged again for it`() = test {
        checkOutTc06()
        failOn("INSERT ON payments")
        payCash(1_100_00)
        assertTrue(open.saveFailed)
        assertFalse(open.isPaid)
        payCard(1_094_00)
        assertTrue(open.saveFailed)
        verify(exactly = 0) { terminal.charge(any(), any(), any()) }
        stopFailing()

        payCard(1_094_00)
        failOn("UPDATE ON orders")
        callback.onApproved("AUTH-1")
        assertTrue(open.saveFailed)
        assertFalse(open.isPaid)
        assertEquals(PaymentStatus.PENDING, open.unresolvedCard?.status)
        payCard(1_094_00)
        stopFailing()

        every { terminal.queryStatus(any()) } returns "APPROVED"
        checkCard()
        assertTrue(open.isPaid)
        verify(exactly = 1) { terminal.charge(any(), any(), any()) }
    }

    @Test
    fun `TC-12 and TC-13 end with one order, one payment and one charge`() {
        for (amount in listOf(1_077_00L, 1_055_00L)) {
            val real = LegacyCardTerminal()
            test(real) {
                checkOutOneItem(amount)
                payCard(amount)
                // The lost callback is waited for in virtual time, the double one in real time.
                if (amount == 1_077_00L) scope.testScheduler.advanceTimeBy(15_001) else Thread.sleep(3_500)
                assertTrue(open.isPaid)
                assertEquals(1, real.attempts(open.sale.payments.single().cardRef!!))
                assertEquals(open.sale, sales().last())
                back()
            }
        }
        test { assertEquals(listOf(1, 1), sales().map { it.payments.size }) }
    }

    @Test
    fun `TC-17 rotation while waiting keeps the charge and its answer`() = test {
        val factory = object : ViewModelProvider.Factory {
            @Suppress("UNCHECKED_CAST")
            override fun <T : ViewModel> create(modelClass: Class<T>) = newViewModel(terminal) as T
        }
        val activity = Robolectric.buildActivity(ComponentActivity::class.java).setup()
        val before = ViewModelProvider(activity.get(), factory)[OrderViewModel::class.java]
        backgroundJob { before.state.collect {} }
        before.checkOutTc06()
        before.payCard(1_094_00)
        val waiting = before.open

        activity.recreate()
        val after = ViewModelProvider(activity.get(), factory)[OrderViewModel::class.java]
        assertSame(before, after)
        assertEquals(waiting, after.open)
        assertTrue(after.open.working)

        callback.onApproved("AUTH-1")
        assertEquals("AUTH-1", after.open.sale.payments.single().cardAuthCode)
        assertTrue(after.open.isPaid)
        verify(exactly = 1) { terminal.charge(any(), any(), any()) }
        activity.close()
    }

    @Test
    fun `TC-17 a new screen settles the charge from a terminal that still knows it`() {
        val real = LegacyCardTerminal()
        lateinit var sale: OrderWithDetails
        test(real) {
            checkOutTc06()
            payCard(677_00)
            sale = open.sale
        }
        test(real) {
            val card = open.sale.payments.single()
            assertEquals(sale.payments.single().copy(status = PaymentStatus.APPROVED), card)
            assertEquals(sale.order.clientOrderId, open.sale.order.clientOrderId)
            assertEquals(417_00L, open.sale.due)
            payCash(417_00)
            assertEquals(listOf(open.sale), sales())
            assertEquals(1, real.attempts(card.cardRef!!))
        }
    }

    @Test
    fun `TC-17 a terminal that forgot the charge leaves it to the cashier and never charges again`() {
        lateinit var ref: String
        test(LegacyCardTerminal()) {
            checkOutTc06()
            payCard(1_094_00)
            ref = open.unresolvedCard!!.cardRef!!
        }
        // Not even the saved screen state is left, as after a forced stop.
        saved = SavedStateHandle()
        val restarted = LegacyCardTerminal()
        repeat(2) {
            test(restarted) {
                assertEquals(PaymentStatus.UNKNOWN, open.unresolvedCard?.status)
                assertEquals(ref, open.unresolvedCard?.cardRef)
                checkCard()
                payCard(1_094_00)
                payCash(1_094_00)
                back()
                scope.testScheduler.advanceTimeBy(60_000)
                assertEquals(ref, open.sale.payments.single().cardRef)
                assertEquals(PaymentStatus.UNKNOWN, open.unresolvedCard?.status)
            }
        }
        test(restarted) {
            recordCard(approved = true)
            assertTrue(open.isPaid)
            assertEquals(listOf(open.sale), sales())
            assertEquals(1, open.sale.payments.size)
            assertEquals(0, restarted.attempts(ref))
        }
    }

    @Test
    fun `TC-17 termination before the paid order is saved ends with one sale`() {
        test {
            checkOutTc06()
            payCard(1_094_00)
            failOn("UPDATE ON orders")
            callback.onApproved("AUTH-1")
            assertFalse(open.isPaid)
        }
        stopFailing()
        every { terminal.queryStatus(any()) } returns "APPROVED"
        test {
            assertTrue(open.isPaid)
            assertEquals(1, open.sale.payments.size)
            assertEquals(listOf(open.sale), sales())
            assertEquals(0, state.value.cart.lines.size)
        }
        verify(exactly = 1) { terminal.charge(any(), any(), any()) }
    }

    @Test
    fun `an order paid after the screen was last saved opens on its receipt, not its cart`() {
        lateinit var old: SavedStateHandle
        test {
            checkOutTc06()
            payCard(1_094_00)
            old = SavedStateHandle(saved.keys().associateWith { saved.get<Any?>(it) })
            callback.onApproved("AUTH-1")
        }
        saved = old
        test {
            assertEquals("T1-20261120-0001", open.sale.order.receiptNumber)
            assertEquals(0, state.value.cart.lines.size)
            back()
            assertNull(state.value.checkout)
        }
        test { assertNull(state.value.checkout) }
    }

    @Test
    fun `a decline is reopened and can still be cancelled`() {
        test {
            checkOutTc06()
            payCard(1_094_00)
            callback.onDeclined("INSUFFICIENT_FUNDS")
        }
        test {
            assertEquals("INSUFFICIENT_FUNDS", open.sale.payments.single().declineReason)
            back()
            assertNull(state.value.checkout)
            assertEquals(3, state.value.cart.lines.size)
        }
        test { assertNull(state.value.checkout) }
        verify(exactly = 1) { terminal.charge(any(), any(), any()) }
    }

    @Test
    fun `checkout without a payment goes back to the cart after process death`() {
        test { checkOutTc06() }
        test {
            assertNull(state.value.checkout)
            assertEquals(3, state.value.cart.lines.size)
            startCheckout()
            assertEquals(1_094_00L, open.sale.due)
        }
    }

    @Test
    fun `an approval after a reboot waits for server time and takes no more money`() {
        test {
            checkOutTc06()
            payCard(1_094_00)
        }
        stoppedPhone.boots++
        test {
            recordCard(approved = true)
            assertTrue(open.needsTime)
            payCash(0)
            back()
            assertEquals(1, open.sale.payments.size)

            coEvery { api.getCatalog() } answers {
                clock.update(dhaka("2026-11-21T09:00:00"))
                CatalogResponse(0, fakeCatalog(version = 1))
            }
            refresh()
            assertEquals("T1-20261121-0001", open.sale.order.receiptNumber)
            assertEquals(1, open.sale.payments.size)
        }
    }

    private val OrderViewModel.open get() = state.value.checkout!!

    private fun OrderViewModel.checkOutTc06() {
        clock.update(dhaka("2026-11-20T15:30:00"))
        tick()
        addTc06Lines()
        applyCoupon("DEVS10")
        startCheckout()
    }

    /** One item without VAT or promotions, so that the payable is exactly [price]. */
    private fun OrderViewModel.checkOutOneItem(price: Long) {
        clock.update(dhaka("2026-11-20T15:30:00"))
        val menu = fakeCatalog(version = 1)
        dao.cache.value = CatalogCache(
            menu.copy(
                vatBasisPoints = 0,
                promotions = emptyList(),
                products = menu.products.map { if (it.id == "croissant") it.copy(basePrice = price) else it },
            ),
        )
        tick()
        add("croissant") {}
        startCheckout()
        assertEquals(price, open.sale.due)
    }

    private suspend fun sales() = database.orderDao().observeSales("2026-11-20").first()

    private fun failOn(event: String) = database.openHelper.writableDatabase.execSQL(
        "CREATE TRIGGER fail BEFORE $event BEGIN SELECT RAISE(ABORT, 'forced'); END",
    )

    private fun stopFailing() = database.openHelper.writableDatabase.execSQL("DROP TRIGGER fail")

    private lateinit var scope: TestScope

    private fun newViewModel(terminal: LegacyCardTerminal) =
        OrderViewModel(CatalogRepository(api, dao), clock, orders, CardTerminal(terminal), saved)

    private fun backgroundJob(block: suspend () -> Unit) = scope.backgroundScope.launch { block() }

    /**
     * Each call is a new view model that gets the same saved state and database, and the old one stops
     * waiting. With the same [terminal] only the screen is new; with another one the process is too.
     */
    private fun test(terminal: LegacyCardTerminal = this.terminal, body: suspend OrderViewModel.() -> Unit) =
        runTest(main) {
            scope = this
            val viewModel = newViewModel(terminal)
            backgroundJob { viewModel.state.collect {} }
            viewModel.body()
            viewModel.viewModelScope.cancel()
        }

    private fun tick() = scope.testScheduler.advanceTimeBy(1_001)

    private fun OrderViewModel.addTc06Lines() {
        add("latte") {
            chooseSize("large")
            listOf("oat", "shot", "vanilla").forEach { setOption(it, 1) }
            setDraftQuantity(2)
        }
        add("croissant") { setDraftQuantity(2) }
        add("brownie") { setDraftQuantity(2) }
    }

    /** With [choose], also puts the product in the cart. */
    private fun OrderViewModel.add(productId: String, choose: OrderViewModel.() -> Unit) {
        addProduct(state.value.catalog!!.products.single { it.id == productId })
        choose()
        saveDraft()
    }

    private fun OrderViewModel.add(productId: String) =
        addProduct(state.value.catalog!!.products.single { it.id == productId })

    private fun dhaka(time: String) = Instant.parse("$time+06:00").toEpochMilli()
}
