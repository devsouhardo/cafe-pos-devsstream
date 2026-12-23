package com.devsstream.cafepos.data.time

import android.content.Context
import androidx.core.content.edit
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json

/**
 * The only source of time for prices, business dates and receipts. It keeps working offline and
 * after an app restart, and ignores the phone's date. See decision D1.
 */
@Singleton
class ServerClock @Inject constructor(
    private val device: DeviceClock,
    @ApplicationContext context: Context,
) {
    private val preferences = context.getSharedPreferences("server-clock", Context.MODE_PRIVATE)

    /**
     * Server time in epoch milliseconds, or null when it is not known: before the first server
     * reply, and after a reboot until the next one. Do not price or pay an order without it.
     * Read it once per action, so that everything saved together agrees on the date.
     */
    fun now(): Long? = preferences.getString(READING, null)
        ?.let { Json.decodeFromString<ClockReading>(it) }
        ?.now(device)

    /** Call as soon as a server reply arrives. */
    fun update(serverTime: Long) {
        val reading = ClockReading(serverTime, device)
        preferences.edit { putString(READING, Json.encodeToString(reading)) }
    }

    private companion object {
        const val READING = "reading"
    }
}
