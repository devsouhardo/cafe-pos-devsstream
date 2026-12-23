package com.devsstream.cafepos.data.order

/** The paid orders of one business day. Money is in poisha. */
data class DailySummary(
    val orders: Int,
    val payable: Long,
    /** What cash paid for, without change. */
    val cash: Long,
    val card: Long,
    val unsynced: Int,
    /** The product with the most units, free ones included. Null on a day without sales. */
    val topItem: String?,
    val topItemUnits: Int?,
)
