package com.devsstream.cafepos.domain

/** Decision D2 describes the transitions and what the cashier sees in each state. */
enum class OrderStatus {
    /** A payment has been started, but the order is not paid yet. */
    AWAITING_PAYMENT,

    /** Abandoned before any card money was taken. Kept, never deleted. */
    CANCELLED,

    /** Paid and waiting to upload. */
    PENDING_SYNC,
    SYNCED,

    /** Paid, but automatic uploads have stopped until the cashier retries. */
    FAILED,
}

enum class PaymentStatus {
    /** Saved before the card is charged, so the charge may or may not have happened. */
    PENDING,
    APPROVED,
    DECLINED,

    /** The terminal could not say what happened. This is not a decline: never charge again by itself. */
    UNKNOWN,
}

enum class Tender { CASH, CARD }

/** What the terminal said about one card charge. */
sealed interface CardResult {
    /** [authCode] is null when only a status check confirmed the approval. */
    data class Approved(val authCode: String?) : CardResult

    /** [reason] is null when only a status check confirmed the decline. */
    data class Declined(val reason: String?) : CardResult

    /** Nobody can say yet whether money was taken. */
    data object Unknown : CardResult
}
