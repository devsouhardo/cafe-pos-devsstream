package com.devsstream.cafepos.data.sync

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.work.Configuration
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.WorkInfo
import androidx.work.WorkManager
import androidx.work.WorkerFactory
import androidx.work.WorkerParameters
import androidx.work.testing.SynchronousExecutor
import androidx.work.testing.WorkManagerTestInitHelper
import com.devsstream.cafepos.data.CafePosDatabase
import com.devsstream.cafepos.data.api.CafeApi
import com.devsstream.cafepos.data.api.OrderRequest
import com.devsstream.cafepos.data.api.OrderResponse
import com.devsstream.cafepos.data.fake.FakeCafeApi
import com.devsstream.cafepos.data.fake.FakeOutcome
import com.devsstream.cafepos.data.fake.FakeServerClock
import com.devsstream.cafepos.data.fake.fakeCatalog
import com.devsstream.cafepos.data.order.OrderRepository
import com.devsstream.cafepos.data.order.OrderWithDetails
import com.devsstream.cafepos.data.order.newOrder
import com.devsstream.cafepos.data.order.toRequest
import com.devsstream.cafepos.data.time.DeviceClock
import com.devsstream.cafepos.data.time.ServerClock
import com.devsstream.cafepos.domain.OrderLine
import com.devsstream.cafepos.domain.OrderStatus
import com.devsstream.cafepos.domain.Selection
import com.devsstream.cafepos.domain.priceOrder
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/** The server lives as long as the test. Restarting the app replaces only the client and reopens its file. */
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class OrderUploadTest {

    private val context = RuntimeEnvironment.getApplication()
    private val stoppedPhone = object : DeviceClock {
        override fun elapsed() = 1_000L
        override fun bootCount() = 1
        override fun wallTime() = TODAY
    }
    private val clock = ServerClock(stoppedPhone, context).apply { update(TODAY) }

    /** Always answers in 300 ms, and fails only when forced. */
    private val server = FakeCafeApi(
        FakeServerClock(stoppedPhone, context),
        object : Random() {
            override fun nextBits(bitCount: Int) = 0
        },
    ).apply { force(FakeOutcome.SUCCESS) }

    /** Client ids of every post, and the replies that arrived. */
    private val posts = mutableListOf<String>()
    private val replies = mutableListOf<OrderResponse>()

    /** Gets the number of the post, counted from 1. */
    private var beforePost: (Int) -> Unit = {}
    private val api = object : CafeApi by server {
        override suspend fun postOrder(order: OrderRequest): OrderResponse {
            posts += order.clientOrderId
            beforePost(posts.size)
            return server.postOrder(order).also { replies += it }
        }
    }

    private lateinit var database: CafePosDatabase
    private lateinit var orders: OrderRepository
    private lateinit var uploader: OrderUploader

    @Before
    fun startApp() {
        database = Room.databaseBuilder(context, CafePosDatabase::class.java, "upload-test.db").build()
        orders = OrderRepository(database, clock)
        uploader = OrderUploader(api, database.orderDao())
    }

    @After
    fun stopApp() = database.close()

    private fun restartApp() {
        stopApp()
        startApp()
    }

    @Test
    fun `TC-14 three offline sales upload in order once the network returns`() = runBlocking {
        val scheduler = startWorkManager()
        val watching = launch(Dispatchers.Default) { scheduler.watchQueue() }
        val sales = List(3) {
            sell().also { _ -> awaitWork { works -> works.size == it + 1 } }
        }
        watching.cancel()

        assertEquals(NetworkType.CONNECTED, works().first().constraints.requiredNetworkType)
        assertEquals(emptyList<String>(), posts)

        connect()
        awaitWork { works -> works.all { it.state == WorkInfo.State.SUCCEEDED } }

        assertEquals(sales.map { it.toRequest() }, server.orders)
        assertEquals(sales.map { it.id }, posts)
        assertEquals(List(3) { OrderStatus.SYNCED }, sales.map { reload(it).order.status })
        assertEquals(sales.map { "S-${it.id}" }, sales.map { reload(it).order.serverOrderNo })
    }

    @Test
    fun `an order left from before a restart is scheduled when the app starts`() = runBlocking {
        val sale = sell()
        restartApp()
        val scheduler = startWorkManager()
        val watching = launch(Dispatchers.Default) { scheduler.watchQueue() }
        awaitWork { it.size == 1 }
        watching.cancel()

        connect()
        awaitWork { works -> works.all { it.state == WorkInfo.State.SUCCEEDED } }

        assertEquals(listOf(sale.toRequest()), server.orders)
    }

    @Test
    fun `a failed run is left to WorkManager to retry`() = runBlocking {
        val sale = sell()
        server.force(FakeOutcome.IO_EXCEPTION)
        startWorkManager().schedule()
        connect()
        awaitWork { it.single().runAttemptCount == 1 && it.single().state == WorkInfo.State.ENQUEUED }

        assertEquals(1, reload(sale).order.uploadFailures)
        assertEquals(1, posts.size)
    }

    @Test
    fun `a failure after progress goes on in a new run with a short delay`() = runBlocking {
        sell()
        val second = sell()
        val scheduler = startWorkManager()
        beforePost = { if (it == 2) server.force(FakeOutcome.IO_EXCEPTION) }
        scheduler.schedule()
        connect()
        awaitWork { it.size == 2 && it.any { work -> work.state == WorkInfo.State.SUCCEEDED } }

        val next = works().single { it.state != WorkInfo.State.SUCCEEDED }
        assertEquals(0, next.runAttemptCount)
        assertEquals(10_000L, next.initialDelayMillis)
        assertEquals(OrderStatus.PENDING_SYNC, reload(second).order.status)
    }

    @Test
    fun `TC-15 an app killed after the server saved the order gets the first number back`() = runTest {
        val sale = sell()
        val killed = launch { uploader.uploadPending() }
        while (server.orders.isEmpty()) testScheduler.advanceTimeBy(1).also { Thread.sleep(1) }
        killed.cancel()
        killed.join()
        assertEquals(emptyList<OrderResponse>(), replies)
        restartApp()
        assertEquals(sale, reload(sale))

        assertEquals(UploadResult.QUEUE_EMPTY, uploader.uploadPending())

        assertEquals(listOf(true), replies.map { it.duplicate })
        assertEquals(listOf(sale.id, sale.id), posts)
        assertEquals(listOf(sale.toRequest()), server.orders)
        val synced = sale.order.copy(status = OrderStatus.SYNCED, serverOrderNo = "S-${sale.id}")
        assertEquals(sale.copy(order = synced), reload(sale))
    }

    @Test
    fun `TC-15 HTTP 500 after the save is retried and accepted as a duplicate`() = runTest {
        val sale = sell()
        server.force(FakeOutcome.HTTP_500_AFTER_SAVE, calls = 1)

        assertEquals(UploadResult.FAILED, uploader.uploadPending())
        assertEquals(1, server.orders.size)
        assertEquals(OrderStatus.PENDING_SYNC, reload(sale).order.status)
        assertEquals(1, reload(sale).order.uploadFailures)
        server.force(FakeOutcome.SUCCESS)
        assertEquals(UploadResult.QUEUE_EMPTY, uploader.uploadPending())

        assertEquals(listOf(true), replies.map { it.duplicate })
        assertEquals(1, server.orders.size)
        assertEquals("S-${sale.id}", reload(sale).order.serverOrderNo)
    }

    @Test
    fun `later orders wait until five failures, which survive restarts, stop the first`() = runTest {
        val first = sell()
        val second = sell()
        server.force(FakeOutcome.IO_EXCEPTION, calls = 5)

        repeat(4) {
            assertEquals(UploadResult.FAILED, uploader.uploadPending())
            assertEquals(it + 1, reload(first).order.uploadFailures)
            assertEquals(OrderStatus.PENDING_SYNC, reload(first).order.status)
            restartApp()
        }
        assertEquals(List(4) { first.id }, posts)
        // The fifth failure lets the next order go in the same run.
        beforePost = { if (it == 6) server.force(FakeOutcome.SUCCESS) }
        assertEquals(UploadResult.QUEUE_EMPTY, uploader.uploadPending())

        assertEquals(List(5) { first.id } + second.id, posts)
        val failed = first.order.copy(status = OrderStatus.FAILED, uploadFailures = 5)
        restartApp()
        assertEquals(first.copy(order = failed), reload(first))

        assertEquals("a FAILED order is not sent again", UploadResult.QUEUE_EMPTY, uploader.uploadPending())
        assertEquals(6, posts.size)
        assertEquals(OrderStatus.SYNCED, reload(second).order.status)
        assertEquals(listOf(second.id), server.orders.map { it.clientOrderId })
    }

    @Test
    fun `overlapping runs send each order once and in order`() = runBlocking {
        val sales = List(3) { sell() }

        List(4) { async(Dispatchers.Default) { uploader.uploadPending() } }.awaitAll()

        assertEquals(sales.map { it.id }, posts)
    }

    @Test
    fun `an order that is not paid is not uploaded and does not hold up the queue`() = runTest {
        val unpaid = tc06Order()
        orders.startCard(unpaid, 600_00)
        val sale = sell()

        assertEquals(UploadResult.QUEUE_EMPTY, uploader.uploadPending())

        assertEquals(listOf(sale.id), posts)
        assertNull(reload(unpaid).order.serverOrderNo)
    }

    private val OrderWithDetails.id get() = order.clientOrderId

    private suspend fun sell() = orders.payCash(tc06Order(), tendered = 1_100_00)!!

    private suspend fun reload(sale: OrderWithDetails) = database.orderDao().find(sale.id)!!

    private fun tc06Order(): OrderWithDetails {
        val catalog = fakeCatalog(version = 1)
        val lines = listOf(
            OrderLine("latte", Selection("large", mapOf("oat" to 1, "shot" to 1, "vanilla" to 1)), 2),
            OrderLine("croissant", Selection(), 2),
            OrderLine("brownie", Selection(), 2),
        )
        return newOrder(priceOrder(lines, catalog, "DEVS10", TODAY), catalog.version, createdAt = TODAY)
    }

    /** Its network constraint is not met until [connect]. */
    private fun startWorkManager(): UploadScheduler {
        lateinit var scheduler: UploadScheduler
        val factory = object : WorkerFactory() {
            override fun createWorker(
                appContext: Context,
                workerClassName: String,
                workerParameters: WorkerParameters,
            ): ListenableWorker = UploadWorker(appContext, workerParameters, uploader, scheduler)
        }
        WorkManagerTestInitHelper.initializeTestWorkManager(
            context,
            Configuration.Builder().setExecutor(SynchronousExecutor()).setWorkerFactory(factory).build(),
        )
        scheduler = UploadScheduler(WorkManager.getInstance(context), database.orderDao())
        return scheduler
    }

    private suspend fun works(): List<WorkInfo> =
        WorkManager.getInstance(context).getWorkInfosForUniqueWorkFlow(UploadScheduler.WORK_NAME).first()

    private suspend fun awaitWork(condition: (List<WorkInfo>) -> Boolean) = withTimeout(20_000) {
        while (!condition(works())) delay(20)
    }

    private suspend fun connect() {
        val driver = WorkManagerTestInitHelper.getTestDriver(context)!!
        works().forEach { driver.setAllConstraintsMet(it.id) }
    }

    private companion object {
        val TODAY = Instant.parse("2026-11-20T15:30:00+06:00").toEpochMilli()
    }
}
