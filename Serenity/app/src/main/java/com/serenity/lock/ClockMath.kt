package com.serenity.lock

/**
 * The pure core of the tamper-resistant clock. No Android code, so it can be
 * tested on the JVM.
 *
 * The phone's wall clock can be edited by the user. Everything that decides
 * *when* the blocker works (the schedule window and the Locked-In Zone) used to
 * trust it. This object derives a trusted time from two sources instead:
 *
 *  - the wall clock, but only while the system's "automatic date & time" is ON
 *    (then it comes from the network and cannot be set by hand), and
 *  - otherwise the monotonic clock ([android.os.SystemClock.elapsedRealtime]),
 *    projected forward from the last moment the wall clock was trusted. The
 *    monotonic clock keeps running in deep sleep and cannot be edited.
 *
 * After a reboot the monotonic clock restarts and cannot be projected, so the
 * wall clock is used again, but it is never allowed to be earlier than the last
 * trusted time (moving the clock back cannot shorten or skip a block).
 */
object ClockMath {

    data class State(
        val anchorWall: Long,   // trusted epoch millis at the anchor
        val anchorMono: Long,   // elapsedRealtime at the anchor
        val boot: Int,          // boot counter at the anchor
        val offsetMs: Int,      // time zone offset in force at the anchor
        val lastTrusted: Long   // newest trusted epoch millis ever returned
    )

    data class Result(
        val trusted: Long,      // trusted epoch millis
        val offsetMs: Int,      // time zone offset to use for the local time
        val state: State,       // state to keep for the next call
        val skewMs: Long        // wall clock minus trusted time (0 when trusted)
    )

    fun resolve(
        prev: State?,
        wall: Long,
        mono: Long,
        boot: Int,
        zoneOffsetNow: Int,
        autoTime: Boolean,
        autoZone: Boolean
    ): Result {
        val offset = if (autoZone || prev == null) zoneOffsetNow else prev.offsetMs

        if (prev == null) {
            return Result(wall, offset, State(wall, mono, boot, offset, wall), 0L)
        }

        val rebooted = boot != prev.boot || mono < prev.anchorMono
        if (rebooted) {
            val t = if (autoTime) wall else maxOf(wall, prev.lastTrusted)
            return Result(t, offset, State(t, mono, boot, offset, t), wall - t)
        }

        return if (autoTime) {
            Result(wall, offset, State(wall, mono, boot, offset, wall), 0L)
        } else {
            val t = prev.anchorWall + (mono - prev.anchorMono)
            Result(t, offset, prev.copy(offsetMs = offset, lastTrusted = t), wall - t)
        }
    }

    /** Day of week (0 = Monday) * 1440 + minute of day, in local time. */
    fun localWeekMinute(trustedMs: Long, offsetMs: Int): Int {
        val local = trustedMs + offsetMs
        val days = Math.floorDiv(local, 86_400_000L)
        val dow = Math.floorMod(days + 3L, 7L).toInt() // 1970-01-01 was a Thursday
        return dow * 1440 + localMinute(trustedMs, offsetMs)
    }

    /** Minutes since local midnight for a trusted epoch time and zone offset. */
    fun localMinute(trustedMs: Long, offsetMs: Int): Int {
        val local = trustedMs + offsetMs
        return Math.floorMod(Math.floorDiv(local, 60_000L), 1440L).toInt()
    }
}
