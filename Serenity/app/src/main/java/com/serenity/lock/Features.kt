package com.serenity.lock

/**
 * Pure logic of the two optional features: the weekly schedule and the
 * emergency release. No Android code, so it is covered by JVM unit tests.
 */

/** One window per weekday instead of the same window every day. */
object Weekly {
    const val DAYS = 7

    /** [start] and [end] are minutes since midnight; start > end crosses midnight. */
    data class Day(val on: Boolean, val start: Int, val end: Int)

    data class Plan(val days: List<Day>) {
        init { require(days.size == DAYS) { "a plan has 7 days" } }
    }

    /** The same window on every day - what the single schedule means. */
    fun uniform(start: Int, end: Int) = Plan(List(DAYS) { Day(true, start, end) })

    /** [dow]: 0 = Monday ... 6 = Sunday. */
    fun blocked(plan: Plan, dow: Int, minute: Int): Boolean {
        val today = plan.days[dow]
        if (today.on) {
            val s = Schedule.normalise(today.start)
            val e = Schedule.normalise(today.end)
            if (s != e) {
                if (s < e) { if (minute in s until e) return true }
                else if (minute >= s) return true
            }
        }
        // The evening window of yesterday runs on into the morning of today.
        val prev = plan.days[(dow + 6) % DAYS]
        if (prev.on) {
            val s = Schedule.normalise(prev.start)
            val e = Schedule.normalise(prev.end)
            if (s > e && minute < e) return true
        }
        return false
    }

    /** End (minute of day) of the window that blocks at this moment, or null. */
    fun activeEnd(plan: Plan, dow: Int, minute: Int): Int? {
        val today = plan.days[dow]
        if (today.on) {
            val s = Schedule.normalise(today.start)
            val e = Schedule.normalise(today.end)
            if (s != e && ((s < e && minute in s until e) || (s > e && minute >= s))) return e
        }
        val prev = plan.days[(dow + 6) % DAYS]
        if (prev.on) {
            val s = Schedule.normalise(prev.start)
            val e = Schedule.normalise(prev.end)
            if (s > e && minute < e) return e
        }
        return null
    }

    /** True when [now] blocks every minute of the week that [old] blocks. */
    fun covers(now: Plan, old: Plan): Boolean {
        for (d in 0 until DAYS) for (m in 0 until Schedule.MINUTES_PER_DAY) {
            if (blocked(old, d, m) && !blocked(now, d, m)) return false
        }
        return true
    }
}

/** The optional emergency release of a scheduled block. */
object Release {

    enum class Strictness { GENTLE, STANDARD, STRICT }

    data class Config(
        val enabled: Boolean,
        val perWeek: Int,
        val minutes: Int,
        val strictness: Strictness
    )

    const val CONFIRM_WINDOW_MS = 5 * 60_000L
    const val WEEK_MS = 7 * 24 * 3_600_000L
    const val DAY_MS = 24 * 3_600_000L

    /** At most 2 releases a day. */
    val PER_DAY = listOf(1, 2)

    val PER_WEEK = listOf(1, 2, 3, 5, 7, 10, 14)
    val MINUTES = listOf(5, 10, 15, 30, 60)

    /** How long the user has to wait after asking. */
    fun waitMs(s: Strictness): Long = when (s) {
        Strictness.GENTLE -> 2 * 60_000L
        Strictness.STANDARD -> 10 * 60_000L
        Strictness.STRICT -> 30 * 60_000L
    }

    /** Whether a phrase has to be typed to confirm. */
    fun needsPhrase(s: Strictness): Boolean = s != Strictness.GENTLE

    /** Releases used in the last seven days. A time in the future counts as used. */
    fun usedInWeek(uses: List<Long>, now: Long): Int = uses.count { now - it < WEEK_MS }

    fun usesLeft(uses: List<Long>, now: Long, perWeek: Int): Int =
        (perWeek - usedInWeek(uses, now)).coerceAtLeast(0)

    /** Releases used on the calendar day of [now]. */
    fun usedOnDay(uses: List<Long>, now: Long): Int =
        uses.count { it <= now && now - it < DAY_MS }

    /** Releases still allowed today (max 2). */
    fun usesLeftToday(uses: List<Long>, now: Long, perDay: Int): Int =
        (perDay - usedOnDay(uses, now)).coerceAtLeast(0)

    /**
     * A release that was used, with the reason the user gave for it.
     * The reason is stored so the user can look back at what was released
     * and why.
     */
    data class ReleaseRecord(
        val usedAt: Long,
        val minutes: Int,
        val reason: String?
    )

    enum class Step { TOO_EARLY, READY, LAPSED }

    /** Where a request stands: still waiting, ready to confirm, or too old. */
    fun step(requestedAt: Long, now: Long, s: Strictness): Step {
        val elapsed = now - requestedAt
        return when {
            elapsed < waitMs(s) -> Step.TOO_EARLY
            elapsed <= waitMs(s) + CONFIRM_WINDOW_MS -> Step.READY
            else -> Step.LAPSED
        }
    }

    /** True when [new] is no looser than [old] (it never makes leaving easier). */
    fun notLooser(old: Config, new: Config): Boolean {
        if (!new.enabled) return true
        if (!old.enabled) return false
        return new.perWeek <= old.perWeek &&
            new.minutes <= old.minutes &&
            new.strictness.ordinal >= old.strictness.ordinal
    }
}

/**
 * The delay before the blocker can be switched off. Without it the blocker
 * could be disarmed a minute before the blocked hours start, which makes the
 * whole schedule optional. With a delay of a day, every disarm costs at least
 * one block that cannot be dodged.
 */
object Disarm {
    /** Wait options in minutes. The shortest wait is 3 hours (180 min). */
    val WAITS_MIN = listOf(180, 360, 1440, 4320)
    const val DEFAULT_IDX = 2
    /**
     * Once the wait has passed the request stays open for this long, so the
     * blocker can still be adjusted or the request cancelled. After that the
     * request expires and the block stays.
     */
    const val CONFIRM_WINDOW_MS = 30 * 60_000L

    fun clamp(i: Int): Int = i.coerceIn(0, WAITS_MIN.lastIndex)

    fun waitMs(i: Int): Long = WAITS_MIN[clamp(i)] * 60_000L

    fun step(requestedAt: Long, now: Long, idx: Int): Release.Step {
        val elapsed = now - requestedAt
        val wait = waitMs(idx)
        return when {
            elapsed < wait -> Release.Step.TOO_EARLY
            elapsed <= wait + CONFIRM_WINDOW_MS -> Release.Step.READY
            else -> Release.Step.LAPSED
        }
    }

    /** True when [newIdx] does not make leaving easier than [oldIdx]. */
    fun notLooser(oldIdx: Int, newIdx: Int): Boolean = clamp(newIdx) >= clamp(oldIdx)
}
