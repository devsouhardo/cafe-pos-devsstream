package com.devsstream.cafepos.data.fake

import android.app.Application
import com.devsstream.cafepos.data.api.HttpException
import com.devsstream.cafepos.data.api.OrderRequest
import com.devsstream.cafepos.data.time.DeviceClock
import com.devsstream.cafepos.domain.Promotion
import java.io.IOException
import java.time.Instant
import kotlin.random.Random
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class FakeCafeApiTest {

    /** Never moves, so a server time that is set stays fixed. */
    private val stoppedPhone = object : DeviceClock {
        override fun elapsed() = 1_000L
        override fun bootCount() = 1
        override fun wallTime() = NOON
    }
    private val clock = FakeServerClock(stoppedPhone, RuntimeEnvironment.getApplication())
    private val server = FakeCafeApi(clock, Random(seed = 4))

    @Test
    fun `the catalog has all of Appendix A and the server time`() = runTest {
        server.force(FakeOutcome.SUCCESS)
        clock.set(NOON + 5)

        val reply = server.getCatalog()

        assertEquals(NOON + 5, reply.serverTime)
        val catalog = reply.catalog
        assertEquals(1, catalog.version)
        assertEquals(500, catalog.vatBasisPoints)
        assertEquals(
            listOf(
                "Americano BEVERAGE 18000 [0, 4000] [milk, shots, syrup]",
                "Latte BEVERAGE 22000 [0, 5000] [milk, shots, syrup]",
                "Iced Tea BEVERAGE 12000 [0, 3000] [syrup]",
                "Chicken Sandwich FOOD 32000 [] []",
                "Veg Wrap FOOD 26000 [] []",
                "Croissant BAKERY 15000 [] []",
                "Brownie BAKERY 12000 [] []",
            ),
            catalog.products.map { product ->
                val sizes = product.sizes.map { it.extraPrice }
                "${product.name} ${product.category} ${product.basePrice} $sizes ${product.modifierGroupIds}"
            },
        )
        assertEquals(
            listOf(
                "milk 1 null null [Oat 6000, Almond 7000]",
                "shots 2 null null [Extra shot 5000]",
                "syrup null 2 1 [Vanilla 3000, Caramel 3000, Hazelnut 3500]",
            ),
            catalog.modifierGroups.map { group ->
                val options = group.options.map { "${it.name} ${it.price}" }
                "${group.id} ${group.max} ${group.maxDistinct} ${group.maxPerOption} $options"
            },
        )
        assertEquals(listOf("R1", "R2"), catalog.rules.map { it.id })
        assertEquals(listOf("P1", "P2", "T1", "C1"), catalog.promotions.map { it.id })
        assertEquals(
            Instant.parse("2026-12-01T00:00:00+06:00").toEpochMilli(),
            catalog.promotions.filterIsInstance<Promotion.Coupon>().single().expiresAt,
        )

        // A product, option or group id that nothing defines would silently disable a rule.
        val optionIds = catalog.modifierGroups.flatMap { it.options }.map { it.id }
        assertEquals(optionIds.distinct(), optionIds)
        assertTrue(optionIds.containsAll(listOf("oat", "almond", "caramel", "hazelnut")))
    }

    @Test
    fun `version 2 changes only the Latte base price`() = runTest {
        server.force(FakeOutcome.SUCCESS)
        val first = server.getCatalog().catalog

        server.useCatalogVersion(2)
        val second = server.getCatalog().catalog

        val expected = first.copy(
            version = 2,
            products = first.products.map { if (it.name == "Latte") it.copy(basePrice = 240_00) else it },
        )
        assertEquals(expected, second)
    }

    @Test
    fun `random failures match the brief and every call takes 300 to 2000 ms`() = runTest {
        val latencies = mutableListOf<Long>()
        val catalog = List(2_000) { timed(latencies) { server.getCatalog() } }
        val posts = List(2_000) { timed(latencies) { server.postOrder(order("client-$it")) } }

        assertEquals(0.20, catalog.share { it is IOException }, 0.03)
        assertEquals(0.80, catalog.share { it == null }, 0.03)
        assertEquals(0.20, posts.share { it is IOException }, 0.03)
        assertEquals(0.10, posts.share { it is HttpException && it.code == 500 }, 0.03)
        assertEquals(0.70, posts.share { it == null }, 0.03)

        assertTrue(latencies.all { it in 300..2_000 })
        assertTrue(latencies.min() < 350 && latencies.max() > 1_950)

        // An IOException saves nothing; HTTP 500 comes after the save.
        assertEquals(posts.count { it !is IOException }, server.orders.size)
    }

    @Test
    fun `a forced failure lasts for the given calls, then failures are random again`() = runTest {
        server.force(FakeOutcome.IO_EXCEPTION, calls = 5)
        repeat(5) {
            assertEquals(ForcedOutcome(FakeOutcome.IO_EXCEPTION, 5 - it), server.forced.value)
            assertTrue(failure { server.postOrder(order("client-1")) } is IOException)
        }
        assertNull(server.forced.value)
        assertEquals(emptyList<OrderRequest>(), server.orders)
    }

    @Test
    fun `forced HTTP 500 saves the order, and catalog calls neither fail nor use it up`() = runTest {
        server.force(FakeOutcome.HTTP_500_AFTER_SAVE, calls = 1)
        server.getCatalog()
        assertEquals(1, server.forced.value?.callsLeft)

        val error = failure { server.postOrder(order("client-1")) }
        assertEquals(500, (error as HttpException).code)
        assertEquals(1, server.orders.size)

        server.force(FakeOutcome.SUCCESS)
        val retry = server.postOrder(order("client-1"))
        assertTrue(retry.duplicate)
        assertEquals(1, server.orders.size)
    }

    /**
     * Simulated restart: only the client goes away, because this server lives as long as the test.
     * A real process kill also empties the in-memory server; see the README.
     */
    @Test
    fun `TC-15 a client killed after the save gets the same order back as a duplicate`() = runTest {
        server.force(FakeOutcome.SUCCESS)
        var replied = false
        val killedClient = launch {
            server.postOrder(order("client-1"))
            replied = true
        }
        while (server.orders.isEmpty()) testScheduler.advanceTimeBy(1)
        killedClient.cancel()
        killedClient.join()
        assertFalse(replied)

        val afterRelaunch = server.postOrder(order("client-1"))
        assertTrue(afterRelaunch.duplicate)
        assertEquals(listOf("client-1"), server.orders.map { it.clientOrderId })
        assertEquals(afterRelaunch, server.postOrder(order("client-1")))

        val other = server.postOrder(order("client-2"))
        assertFalse(other.duplicate)
        assertTrue(other.serverOrderNo != afterRelaunch.serverOrderNo)
    }

    @Test
    fun `concurrent posts with one client id make one order`() = runBlocking {
        server.force(FakeOutcome.SUCCESS)
        val replies = List(200) {
            async(Dispatchers.Default) { server.postOrder(order("client-1")) }
        }.awaitAll()

        assertEquals(1, replies.count { !it.duplicate })
        assertEquals(1, replies.distinctBy { it.serverOrderNo }.size)
        assertEquals(1, server.orders.size)
    }

    private suspend fun failure(call: suspend () -> Unit): Throwable? =
        runCatching { call() }.exceptionOrNull()

    private suspend fun TestScope.timed(latencies: MutableList<Long>, call: suspend () -> Unit): Throwable? {
        val start = currentTime
        return failure(call).also { latencies += currentTime - start }
    }

    private fun List<Throwable?>.share(matches: (Throwable?) -> Boolean) = count(matches) / size.toDouble()

    private fun order(clientOrderId: String) = OrderRequest(
        clientOrderId = clientOrderId,
        receiptNumber = "T1-20261120-0001",
        catalogVersion = 1,
        createdAt = NOON,
        paidAt = NOON,
        lines = emptyList(),
        breakdown = OrderRequest.Breakdown(0, 0, 0, null, null, 0, 0, 0),
        payments = emptyList(),
    )

    private companion object {
        val NOON = Instant.parse("2026-11-20T12:00:00+06:00").toEpochMilli()
    }
}
