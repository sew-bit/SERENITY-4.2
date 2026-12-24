package com.serenity.lock

import java.util.Calendar

/**
 * Pure, side-effect free blocked-window logic.
 *
 * Kept free of Android APIs so it can be unit tested on the JVM and so the
 * behaviour of the schedule is auditable in one place.
 *
 * All times are "minutes since local midnight".
 */
object Schedule {

    const val MINUTES_PER_DAY = 24 * 60

    /** Normalise any integer into a valid minute-of-day. */
    fun normalise(minute: Int): Int = ((minute % MINUTES_PER_DAY) + MINUTES_PER_DAY) % MINUTES_PER_DAY

    /**
     * True when [nowMinute] falls inside the blocked window.
     *
     * The window is half-open: it starts at [startMinute] (inclusive) and ends
     * at [endMinute] (exclusive), so consecutive windows never overlap and the
     * end boundary belongs to the free period.
     *
     * A window whose start equals its end is treated as "no blocking" rather
     * than "blocked all day" - the UI refuses that combination anyway, this is
     * only a safety net for corrupted preferences.
     */
    fun inBlockedWindow(nowMinute: Int, startMinute: Int, endMinute: Int): Boolean {
        val now = normalise(nowMinute)
        val s = normalise(startMinute)
        val e = normalise(endMinute)
        if (s == e) return false
        return if (s < e) now in s until e else now >= s || now < e
    }

    /**
     * True when the window [newS]-[newE] blocks every minute that [oldS]-[oldE]
     * blocks, i.e. the change can only make the blocker stricter.
     */
    fun covers(oldS: Int, oldE: Int, newS: Int, newE: Int): Boolean {
        for (m in 0 until MINUTES_PER_DAY) {
            if (inBlockedWindow(m, oldS, oldE) && !inBlockedWindow(m, newS, newE)) return false
        }
        return true
    }

    /** Current local time expressed in minutes since midnight. */
    fun nowMinute(): Int {
        val cal = Calendar.getInstance()
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    /** Formats a duration as "1h 05m" / "12m 30s". */
    fun formatDuration(ms: Long): String {
        if (ms <= 0) return "0m"
        val totalSeconds = ms / 1000
        val h = totalSeconds / 3600
        val m = (totalSeconds % 3600) / 60
        val s = totalSeconds % 60
        return when {
            h > 0 -> "%dh %02dm".format(h, m)
            m > 0 -> "%dm %02ds".format(m, s)
            else -> "%ds".format(s)
        }
    }

    /** Human readable "HH:MM" for a minute-of-day value. */
    fun format(minute: Int): String {
        val m = normalise(minute)
        return "%02d:%02d".format(m / 60, m % 60)
    }
}

/**
 * Pure decision: is the blocker closing apps, and why.
 *
 * Nothing blocks unless the blocker is armed - the accessibility service
 * ignores every event while it is disarmed, so a free blocker or a zone that
 * outlived the arming would show "blocked" and block nothing.
 * The free blocker has no end, so it wins over the zone, and the zone wins over
 * the schedule: the reason shown has to be the thing really holding apps closed.
 * The conditions are lambdas so the cheap ones are tested first.
 */
object BlockLogic {
    enum class Block { NONE, FREE, ZONE, SCHEDULE }

    inline fun reason(
        armed: Boolean,
        free: () -> Boolean,
        zone: () -> Boolean,
        window: () -> Boolean,
        release: () -> Boolean = { false }
    ): Block {
        if (!armed) return Block.NONE
        val f = free()
        // The zone is a commitment: an emergency release never lifts it.
        if (zone()) return if (f) Block.FREE else Block.ZONE
        if (release()) return Block.NONE
        return when {
            f -> Block.FREE
            window() -> Block.SCHEDULE
            else -> Block.NONE
        }
    }
}

/**
 * What may change in the on/off list while a block is running: apps can only
 * be switched OFF (added to the blocked list), never ON. The result is the
 * requested set cut down to what was already on.
 */
object RuleLock {
    fun whileBlocking(currentOn: Set<String>, requestedOn: Set<String>): Set<String> =
        requestedOn.intersect(currentOn)
}
