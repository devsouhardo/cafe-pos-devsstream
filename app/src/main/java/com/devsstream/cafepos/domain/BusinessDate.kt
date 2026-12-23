package com.devsstream.cafepos.domain

import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import java.util.TimeZone

// java.time needs API 26.
private val DHAKA = TimeZone.getTimeZone("Asia/Dhaka")

/** The Asia/Dhaka day that [serverTime] falls on, as yyyy-MM-dd. */
fun businessDate(serverTime: Long): String = format(serverTime, "yyyy-MM-dd")

/** Date and time in Asia/Dhaka, as yyyy-MM-dd HH:mm. */
fun businessDateTime(serverTime: Long): String = format(serverTime, "yyyy-MM-dd HH:mm")

private fun format(serverTime: Long, pattern: String): String =
    // A new formatter each time, because SimpleDateFormat is not thread-safe.
    SimpleDateFormat(pattern, Locale.ROOT)
        .apply { timeZone = DHAKA }
        .format(Date(serverTime))

/** Whole minutes since midnight in Asia/Dhaka: 15:00:59 is 900. */
internal fun minuteOfDay(serverTime: Long): Int =
    Calendar.getInstance(DHAKA, Locale.ROOT).run {
        timeInMillis = serverTime
        get(Calendar.HOUR_OF_DAY) * 60 + get(Calendar.MINUTE)
    }
