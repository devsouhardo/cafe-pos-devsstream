package com.devsstream.cafepos.data.time

import android.app.Application
import com.devsstream.cafepos.data.api.CafeApi
import com.devsstream.cafepos.data.api.CatalogResponse
import com.devsstream.cafepos.data.api.ClockUpdatingApi
import com.devsstream.cafepos.data.api.OrderRequest
import com.devsstream.cafepos.data.api.OrderResponse
import com.devsstream.cafepos.data.fake.FakeServerClock
import com.devsstream.cafepos.data.fake.fakeCatalog
import com.devsstream.cafepos.domain.OrderLine
import com.devsstream.cafepos.domain.Selection
import com.devsstream.cafepos.domain.businessDate
import com.devsstream.cafepos.domain.priceOrder
import io.mockk.mockk
import java.io.IOException
import java.time.Instant
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class ServerClockTest {

    private val phone = FakePhone(wallTime = dhaka("2026-11-19T09:00:00"))

    // New objects over the same saved data, as after an app restart.
    private val clock get() = ServerClock(phone, RuntimeEnvironment.getApplication())
    private val server get() = FakeServerClock(phone, RuntimeEnvironment.getApplication())

    private var online = true
    private val api = ClockUpdatingApi(
        object : CafeApi {
            override suspend fun getCatalog() = reply { CatalogResponse(server.now(), mockk()) }
            override suspend fun postOrder(order: OrderRequest) =
                reply { OrderResponse("S-1", server.now(), duplicate = false) }

            private fun <T> reply(response: () -> T): T =
                if (online) response() else throw IOException("offline")
        },
        clock,
    )

    @Test
    fun `TC-09 the server date wins over the phone date, offline and after a restart`() = runTest {
        server.set(dhaka("2026-11-20T15:30:00"))
        api.getCatalog()
        assertEquals("2026-11-19", businessDate(phone.wallTime))
        assertEquals("2026-11-20", businessDate(clock.now()!!))
        assertEquals(1_094_00, tc06Payable(at = clock.now()!!))

        phone.advance(20.minutes.inWholeMilliseconds)
        assertEquals(dhaka("2026-11-20T15:50:00"), clock.now())
        assertEquals(1_094_00, tc06Payable(at = clock.now()!!))
    }

    @Test
    fun `changing the phone clock moves neither the server nor the app`() = runTest {
        api.getCatalog()
        val start = phone.wallTime + 150_000
        assertEquals(start, server.now())

        for (change in listOf(3.days, (-10).days)) {
            phone.wallTime += change.inWholeMilliseconds
            assertEquals(start, server.now())
            assertEquals(start, clock.now())
        }

        server.set(dhaka("2026-11-25T09:00:00"))
        server.reset()
        assertEquals(start, server.now())
    }

    @Test
    fun `the business date changes at midnight in Dhaka while offline`() = runTest {
        server.set(dhaka("2026-11-20T23:59:59.999"))
        api.getCatalog()
        assertEquals("2026-11-20", businessDate(clock.now()!!))

        phone.advance(1)
        assertEquals("2026-11-21", businessDate(clock.now()!!))
    }

    @Test
    fun `time is unknown before the first reply, and after a reboot until the next one`() = runTest {
        assertNull(clock.now())
        api.getCatalog()

        phone.reboot()
        online = false
        assertTrue(runCatching { api.getCatalog() }.exceptionOrNull() is IOException)
        assertNull(clock.now())

        // Longer since boot than the old reading, which must still not be trusted.
        phone.advance(30.hours.inWholeMilliseconds)
        assertNull(clock.now())

        online = true
        api.postOrder(mockk())
        assertEquals(server.now(), clock.now())
    }

    private fun tc06Payable(at: Long): Long {
        val latte = Selection("large", mapOf("oat" to 1, "shot" to 1, "vanilla" to 1))
        val lines = listOf(
            OrderLine("latte", latte, 2),
            OrderLine("croissant", Selection(), 2),
            OrderLine("brownie", Selection(), 2),
        )
        return priceOrder(lines, fakeCatalog(version = 1), "DEVS10", at).payable
    }

    private fun dhaka(time: String) = Instant.parse("$time+06:00").toEpochMilli()

    private class FakePhone(var wallTime: Long) : DeviceClock {
        private var elapsed = 5.hours.inWholeMilliseconds
        private var bootCount = 8

        fun advance(millis: Long) {
            elapsed += millis
            wallTime += millis
        }

        fun reboot() {
            elapsed = 0
            bootCount++
        }

        override fun elapsed() = elapsed
        override fun bootCount() = bootCount
        override fun wallTime() = wallTime
    }
}
