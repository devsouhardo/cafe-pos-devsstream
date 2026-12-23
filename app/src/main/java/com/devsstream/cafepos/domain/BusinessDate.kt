package com.devsstream.cafepos.domain

import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone

/** The Asia/Dhaka day that [serverTime] falls on, as yyyy-MM-dd. */
fun businessDate(serverTime: Long): String =
    // java.time needs API 26. A new formatter each time, because SimpleDateFormat is not thread-safe.
    SimpleDateFormat("yyyy-MM-dd", Locale.ROOT)
        .apply { timeZone = TimeZone.getTimeZone("Asia/Dhaka") }
        .format(Date(serverTime))
