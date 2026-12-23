package com.devsstream.cafepos.data.terminal

import com.devsstream.cafepos.domain.CardResult
import com.devsstream.terminal.LegacyCardTerminal
import io.mockk.every
import io.mockk.mockk
import io.mockk.verify
import kotlin.concurrent.thread
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class CardTerminalTest {

    private val real = LegacyCardTerminal()

    private lateinit var callback: LegacyCardTerminal.Callback

    /** Never answers by itself. The test answers through [callback]. */
    private val silent = mockk<LegacyCardTerminal> {
        every { charge(any(), any(), any()) } answers { callback = thirdArg() }
        every { queryStatus(any()) } returns "NOT_FOUND"
    }

    @Test
    fun `TC-11 a decline keeps its reason`() = runBlocking {
        assertEquals(CardResult.Declined("INSUFFICIENT_FUNDS"), CardTerminal(real).charge(1_013_00, "ref"))
        assertEquals(1, real.attempts("ref"))
    }

    /** The real terminal never calls back for this amount, so the 15 seconds can be virtual. */
    @Test
    fun `TC-12 a lost callback is settled by the status after 15 seconds, with one charge`() = runTest {
        val result = async { CardTerminal(real).charge(1_077_00, "ref") }
        advanceTimeBy(15_000)
        assertFalse(result.isCompleted)
        assertEquals(CardResult.Approved(authCode = null), result.await())
        assertEquals(15_000, currentTime)
        assertEquals(1, real.attempts("ref"))
    }

    @Test
    fun `TC-13 the real terminal's double callback gives one approval and one charge`() = runBlocking {
        val result = CardTerminal(real).charge(1_055_00, "ref")
        assertTrue((result as CardResult.Approved).authCode!!.startsWith("AUTH-"))
        assertEquals(1, real.attempts("ref"))
    }

    @Test
    fun `only the first callback counts, and the status is not asked`() = runTest {
        val results = mutableListOf<CardResult>()
        launch { results += CardTerminal(silent).charge(1_055_00, "ref") }
        runCurrent()
        onOtherThread {
            callback.onApproved("AUTH-1")
            callback.onApproved("AUTH-2")
            callback.onDeclined("Late")
        }
        advanceTimeBy(20_000)
        assertEquals(listOf(CardResult.Approved("AUTH-1")), results)
        verify(exactly = 0) { silent.queryStatus(any()) }
    }

    @Test
    fun `NOT_FOUND is unknown, is not charged again, and a late callback is harmless`() = runTest {
        assertEquals(CardResult.Unknown, CardTerminal(silent).charge(500_00, "ref"))
        onOtherThread { callback.onApproved("AUTH-1") }
        verify(exactly = 1) { silent.charge(any(), any(), any()) }
        verify(exactly = 1) { silent.queryStatus("ref") }
    }

    @Test
    fun `a callback during the status check wins over the check`() = runTest {
        every { silent.queryStatus("ref") } answers {
            onOtherThread { callback.onApproved("AUTH-1") }
            "NOT_FOUND"
        }
        assertEquals(CardResult.Approved("AUTH-1"), CardTerminal(silent).charge(500_00, "ref"))
    }

    @Test
    fun `a decline found by the status check has no reason`() {
        every { silent.queryStatus("ref") } returns "DECLINED"
        assertEquals(CardResult.Declined(reason = null), CardTerminal(silent).status("ref"))
    }

    @Test
    fun `a callback after cancellation is ignored and the charge can still be looked up`() = runTest {
        var result: CardResult? = null
        val waiting = launch { result = CardTerminal(silent).charge(500_00, "ref") }
        runCurrent()
        waiting.cancelAndJoin()
        onOtherThread { callback.onApproved("AUTH-1") }
        runCurrent()
        assertEquals(null, result)

        every { silent.queryStatus("ref") } returns "APPROVED"
        assertEquals(CardResult.Approved(authCode = null), CardTerminal(silent).status("ref"))
        verify(exactly = 1) { silent.charge(any(), any(), any()) }
    }

    @Test
    fun `a checkout that is already cancelled does not charge`() = runTest {
        launch {
            cancel()
            CardTerminal(silent).charge(500_00, "ref")
        }.join()
        verify(exactly = 0) { silent.charge(any(), any(), any()) }
    }

    /** Runs [block] on another thread and rethrows what it throws, as a crash there would be missed. */
    private fun onOtherThread(block: () -> Unit) {
        var error: Throwable? = null
        thread { error = runCatching(block).exceptionOrNull() }.join()
        error?.let { throw it }
    }
}
