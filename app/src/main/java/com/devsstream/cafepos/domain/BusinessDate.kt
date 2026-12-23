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

/** The day that is [days] after [businessDate], or before it when negative. */
fun shiftDate(businessDate: String, days: Int): String =
    utcToDate(dateToUtc(businessDate) + days * DAY_MILLIS)

/** Midnight UTC on [businessDate], which is how a date picker names a day in any time zone. */
fun dateToUtc(businessDate: String): Long =
    checkNotNull(formatter("yyyy-MM-dd", UTC).parse(businessDate)).time

/** The day that a date picker names with [utcMillis]. */
fun utcToDate(utcMillis: Long): String = formatter("yyyy-MM-dd", UTC).format(Date(utcMillis))

private val UTC = TimeZone.getTimeZone("UTC")
private const val DAY_MILLIS = 24 * 60 * 60_000L

private fun format(serverTime: Long, pattern: String): String =
    formatter(pattern, DHAKA).format(Date(serverTime))

/** A new one each time, because SimpleDateFormat is not thread-safe. */
private fun formatter(pattern: String, zone: TimeZone) =
    SimpleDateFormat(pattern, Locale.ROOT).apply { timeZone = zone }

/** Whole minutes since midnight in Asia/Dhaka: 15:00:59 is 900. */
internal fun minuteOfDay(serverTime: Long): Int =
    Calendar.getInstance(DHAKA, Locale.ROOT).run {
        timeInMillis = serverTime
        get(Calendar.HOUR_OF_DAY) * 60 + get(Calendar.MINUTE)
    }
