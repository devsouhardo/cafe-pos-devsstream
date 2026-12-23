package com.devsstream.cafepos.data.time

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import kotlinx.serialization.Serializable

interface DeviceClock {
    /** Milliseconds since boot, including sleep. Changing the phone's date does not affect it. */
    fun elapsed(): Long

    /** Changes on every reboot, which is when [elapsed] starts again from zero. */
    fun bootCount(): Int

    /** The phone's date and time, which the cashier can change. Only the fake server may use it. */
    fun wallTime(): Long
}

class AndroidDeviceClock(private val context: Context) : DeviceClock {
    override fun elapsed(): Long = SystemClock.elapsedRealtime()

    override fun bootCount(): Int =
        Settings.Global.getInt(context.contentResolver, Settings.Global.BOOT_COUNT)

    override fun wallTime(): Long = System.currentTimeMillis()
}

/** A known time, and the moment since boot when it was known. */
@Serializable
data class ClockReading(val time: Long, val elapsed: Long, val bootCount: Int) {

    constructor(time: Long, device: DeviceClock) : this(time, device.elapsed(), device.bootCount())

    /** The time now, or null when the phone has rebooted since the reading. */
    fun now(device: DeviceClock): Long? =
        if (device.bootCount() == bootCount) time + device.elapsed() - elapsed else null
}
