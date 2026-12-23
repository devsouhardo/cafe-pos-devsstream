package com.devsstream.cafepos.data.terminal

import com.devsstream.cafepos.domain.CardResult
import com.devsstream.terminal.LegacyCardTerminal
import javax.inject.Inject
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withTimeoutOrNull

private val CALLBACK_TIMEOUT = 15.seconds

/** Turns the terminal's callbacks into one result per charge. See checkpoint C2. */
class CardTerminal @Inject constructor(private val terminal: LegacyCardTerminal) {

    /**
     * Charges the card once. Every call is a real charge, so [ref] must be new and already saved.
     * Cancelling only stops the waiting: the money may still be taken, so ask [status] afterwards.
     */
    suspend fun charge(amount: Long, ref: String): CardResult {
        // Only the first complete() counts, from any thread, so later answers change nothing.
        val result = CompletableDeferred<CardResult>()
        currentCoroutineContext().ensureActive()
        terminal.charge(
            amount,
            ref,
            object : LegacyCardTerminal.Callback {
                override fun onApproved(authCode: String?) {
                    result.complete(CardResult.Approved(authCode))
                }

                override fun onDeclined(reason: String?) {
                    result.complete(CardResult.Declined(reason))
                }
            },
        )
        withTimeoutOrNull(CALLBACK_TIMEOUT) { result.await() } ?: result.complete(status(ref))
        return result.await()
    }

    /**
     * What the terminal remembers about [ref]. Never charges. NOT_FOUND is Unknown, because the
     * terminal forgets its charges when the app restarts.
     */
    fun status(ref: String): CardResult = when (terminal.queryStatus(ref)) {
        "APPROVED" -> CardResult.Approved(authCode = null)
        "DECLINED" -> CardResult.Declined(reason = null)
        else -> CardResult.Unknown
    }
}
