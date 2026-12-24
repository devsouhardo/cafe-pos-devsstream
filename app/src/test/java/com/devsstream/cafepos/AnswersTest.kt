package com.devsstream.cafepos

import android.app.Application
import androidx.room.Room
import com.devsstream.cafepos.data.CafePosDatabase
import com.devsstream.cafepos.data.fake.SeedSales
import com.devsstream.cafepos.data.fake.fakeCatalog
import com.devsstream.cafepos.data.order.OrderRepository
import com.devsstream.cafepos.data.terminal.CardTerminal
import com.devsstream.cafepos.data.time.DeviceClock
import com.devsstream.cafepos.data.time.ServerClock
import com.devsstream.cafepos.domain.OrderLine
import com.devsstream.cafepos.domain.PricedOrder
import com.devsstream.cafepos.domain.Selection
import com.devsstream.cafepos.domain.priceOrder
import com.devsstream.terminal.LegacyCardTerminal
import java.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

/**
 * Prints the evidence for ANSWERS.md and compares it with the amounts worked out there by hand.
 * `SeedSalesTest` prints each seed sale on its own.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [35])
class AnswersTest {

    private val catalog = fakeCatalog(version = 1)

    @Test
    fun `Q1 to Q3 the Room summary of a clean seed day`() = runBlocking {
        val context = RuntimeEnvironment.getApplication()
        val phone = object : DeviceClock {
            override fun elapsed() = 0L
            override fun bootCount() = 1
            override fun wallTime() = 0L
        }
        val database = Room.inMemoryDatabaseBuilder(context, CafePosDatabase::class.java).build()
        try {
            SeedSales(OrderRepository(database, ServerClock(phone, context))).load()
            val day = database.orderDao().observeSummary("2026-11-20").first()
            check(
                """
                Q1-Q3 Room summary of 2026-11-20
                  ${day.orders} orders, payable ${bdt(day.payable)}, cash ${bdt(day.cash)}, card ${bdt(day.card)}
                  top item ${day.topItem} x${day.topItemUnits}, not synced ${day.unsynced}
                """,
                """
                Q1-Q3 Room summary of 2026-11-20
                  6 orders, payable 4914.00, cash 2325.00, card 2589.00
                  top item Croissant x9, not synced 0
                """,
            )
        } finally {
            database.close()
        }
    }

    @Test
    fun `Q4 the breakdown of O3`() {
        val priced = price(
            "16:59",
            OrderLine("iced-tea", Selection("large"), 3),
            OrderLine("chicken-sandwich", Selection(), 2),
        )
        check(
            describe("Q4 O3 at 16:59", priced),
            """
            Q4 O3 at 16:59
              lines 450.00 + 640.00
              P1 0.00, P2 45.00, subtotal 1045.00
              discount 104.50, after it 940.50
              VAT 47.03, total 987.53, payable 988.00
            """,
        )
    }

    /** The real terminal never calls back for this amount, so the 15 seconds can be virtual. */
    @Test
    fun `Q5 the timeline of a 1,077 BDT charge`() = runTest {
        val terminal = LegacyCardTerminal()
        val result = async { CardTerminal(terminal).charge(1_077_00, "ref") }
        val timeline = (0..16).map { second ->
            if (second > 0) advanceTimeBy(1_000)
            runCurrent()
            val app = if (result.isCompleted) "${result.await()}" else "waiting"
            "%2d s: terminal %s, charges %d, app %s"
                .format(second, terminal.queryStatus("ref"), terminal.attempts("ref"), app)
        }
        println("Q5 1,077 BDT by card\n" + timeline.joinToString("\n"))

        assertEquals(
            (0..14).map { "%2d s: terminal APPROVED, charges 1, app waiting".format(it) } +
                (15..16).map { "$it s: terminal APPROVED, charges 1, app Approved(authCode=null)" },
            timeline,
        )
    }

    @Test
    fun `Q6 TC-06 with one more Brownie`() {
        fun cart(brownies: Int) = price(
            "15:30",
            OrderLine("latte", Selection("large", mapOf("oat" to 1, "shot" to 1, "vanilla" to 1)), 2),
            OrderLine("croissant", Selection(), 2),
            OrderLine("brownie", Selection(), brownies),
        )
        check(
            describe("Q6 TC-06, 2 Brownies", cart(brownies = 2)),
            """
            Q6 TC-06, 2 Brownies
              lines 820.00 + 300.00 + 240.00
              P1 120.00, P2 82.00, subtotal 1158.00
              discount 115.80, after it 1042.20
              VAT 52.11, total 1094.31, payable 1094.00
            """,
        )
        check(
            describe("Q6 TC-06, 3 Brownies", cart(brownies = 3)),
            """
            Q6 TC-06, 3 Brownies
              lines 820.00 + 300.00 + 360.00
              P1 120.00, P2 82.00, subtotal 1278.00
              discount 120.00, after it 1158.00
              VAT 57.90, total 1215.90, payable 1216.00
            """,
        )
        // The sixth bakery unit is the one that makes a second unit free.
        assertEquals(240_00, cart(brownies = 4).cheapestFreeDiscount)
    }

    private fun price(time: String, vararg lines: OrderLine) =
        priceOrder(lines.toList(), catalog, "DEVS10", Instant.parse("2026-11-20T$time:00+06:00").toEpochMilli())
            .also { assertEquals(catalog.promotions.last().id, it.orderDiscountId) }

    private fun describe(title: String, order: PricedOrder): String {
        val discounted = order.subtotal - order.orderDiscount
        return """
            $title
              lines ${order.lines.joinToString(" + ") { bdt(it.lineTotal) }}
              P1 ${bdt(order.cheapestFreeDiscount)}, P2 ${bdt(order.happyHourDiscount)}, subtotal ${bdt(order.subtotal)}
              discount ${bdt(order.orderDiscount)}, after it ${bdt(discounted)}
              VAT ${bdt(order.vat)}, total ${bdt(discounted + order.vat)}, payable ${bdt(order.payable)}
        """
    }

    private fun check(actual: String, expected: String) {
        println(actual.trimIndent())
        assertEquals(expected.trimIndent(), actual.trimIndent())
    }

    private fun bdt(poisha: Long) = "%d.%02d".format(poisha / 100, poisha % 100)
}
