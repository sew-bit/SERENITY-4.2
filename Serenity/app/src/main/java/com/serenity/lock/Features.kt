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

    /** Reason/phrase recorded when a release is used. */
    data class ReleaseRecord(
        val strictness: Strictness,
        val minutes: Int,
        val requestedAt: Long,
        val reason: String?
    )

    data class Config(
        val enabled: Boolean,
        val perDay: Int,
        val perWeek: Int,
        val minutes: Int,
        val strictness: Strictness
    )

    const val CONFIRM_WINDOW_MS = 5 * 60_000L
    const val WEEK_MS = 7 * 24 * 3_600_000L
    const val DAY_MS = 24 * 3_600_000L

    /** Max 2 releases per day, max 14 per week. */
    val PER_DAY = 2
    val PER_WEEK = 14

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

    /** Releases used on the given day (yyyy-MM-dd). */
    fun usedOnDay(uses: List<Long>, now: Long, dayKey: String): Int =
        uses.count { dayKey(it) < dayKey(now) && now - it < WEEK_MS }

    /** Key of the day for the given timestamp. */
    fun dayKey(ms: Long): String = {
        val cal = java.util.Calendar.getInstance()
        cal.timeInMillis = ms
        "%04d-%02d-%02d".format(cal.get(java.util.Calendar.YEAR),
            cal.get(java.util.Calendar.MONTH) + 1,
            cal.get(java.util.Calendar.DAY_OF_MONTH))
    }

    /** Counts releases used today and checks limits. */
    fun canRelease(records: List<ReleaseRecord>, now: Long, cfg: Config): Boolean {
        // Count releases today
        val todayKey = dayKey(now)
        val todayCount = records.count { r -> dayKey(r.requestedAt) == todayKey }
        // Count releases this week
        val weekCount = usedInWeek(records.map { r.requestedAt }, now)
        // Apply limits
        return todayCount < cfg.perDay && weekCount < cfg.perWeek
    }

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
        return new.perDay <= old.perDay &&
            new.perWeek <= old.perWeek &&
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
  /** Wait options in minutes: 3h, 6h, 1day, 3days. Minimum is 3 hours (180 min). */
    val WAITS_MIN = listOf(180, 360, 1440, 4320)
    const val DEFAULT_IDX = 2 // 1440 = 24h still the default
    const val CONFIRM_WINDOW_MS = 60 * 60_000L

    /** 30-minute adjustment window after requesting to unblock. */
    const val ADJUST_WINDOW_MS = 30 * 60_000L

    fun clamp(i: Int): Int = i.coerceIn(0, WAITS_MIN.lastIndex)

    fun waitMs(i: Int): Long = WAITS_MIN[clamp(i)] * 60_000L

    /**
     * Step of a disarm request: too early, ready to confirm, or expired.
     * After the wait period ends, the user has ADJUST_WINDOW_MS to adjust/cancel,
     * after which the request expires and the block remains.
     */
    fun step(requestedAt: Long, now: Long, idx: Int): Release.Step {
        val elapsed = now - requestedAt
        val wait = waitMs(idx)
        return when {
            elapsed < wait -> Release.Step.TOO_EARLY
            elapsed <= wait + CONFIRM_WINDOW_MS -> {
              // After the wait, give ADJUST_WINDOW_MS to adjust/cancel, then expires.
              elapsed <= wait + CONFIRM_WINDOW_MS + ADJUST_WINDOW_MS -> Release.Step.READY
              else -> Release.Step.LAPSED
            }
            else -> Release.Step.LAPSED
        }
    }

    /** True when [newIdx] does not make leaving easier than [oldIdx]. */
    fun notLooser(oldIdx: Int, newIdx: Int): Boolean = clamp(newIdx) >= clamp(oldIdx)
}
