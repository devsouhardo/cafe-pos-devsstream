package com.devsstream.cafepos.data.fake

import android.content.Context
import androidx.core.content.edit
import com.devsstream.cafepos.data.time.ClockReading
import com.devsstream.cafepos.data.time.DeviceClock
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import javax.inject.Singleton
import kotlinx.serialization.json.Json

/**
 * The fake server's own clock, 150 seconds ahead of real time unless [set]. Only the fake API and
 * the test controls may use it; the app itself learns the time from replies.
 *
 * Real time is read from the phone once per boot and then counted from there, so later changes to
 * the phone's date do not reach the server, even if the app restarts. After a reboot the phone's
 * date is the only source left, so it is read again.
 */
@Singleton
class FakeServerClock @Inject constructor(
    private val device: DeviceClock,
    @ApplicationContext context: Context,
) {
    private val preferences = context.getSharedPreferences("fake-server-clock", Context.MODE_PRIVATE)

    fun now(): Long = realTime() + preferences.getLong(AHEAD, DEFAULT_AHEAD)

    /** Moves the server to [time]. It keeps running from there. */
    fun set(time: Long) = preferences.edit { putLong(AHEAD, time - realTime()) }

    /** Back to 150 seconds ahead of real time. */
    fun reset() = preferences.edit { remove(AHEAD) }

    @Synchronized
    private fun realTime(): Long {
        val saved = preferences.getString(REAL_TIME, null)
            ?.let { Json.decodeFromString<ClockReading>(it) }
            ?.now(device)
        if (saved != null) return saved

        val reading = ClockReading(device.wallTime(), device)
        preferences.edit { putString(REAL_TIME, Json.encodeToString(reading)) }
        return reading.time
    }

    private companion object {
        const val REAL_TIME = "realTime"
        const val AHEAD = "ahead"
        const val DEFAULT_AHEAD = 150_000L
    }
}
