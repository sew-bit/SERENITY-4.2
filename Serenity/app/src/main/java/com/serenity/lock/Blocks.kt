package com.serenity.lock

/**
 * Pure logic of the strict night mode and the extra blocks. No Android code,
 * so it is covered by JVM unit tests.
 */

/**
 * The advance notice of the strict night mode.
 *
 * The notice is counted on the monotonic clock only, so editing the date or
 * time cannot shorten it. A reboot keeps what was already served; the time the
 * phone was switched off is not counted.
 */
object NightLock {

    const val NOTICE_MS = 6 * 3_600_000L

    /** How long the unlock stays available once the notice is served. */
    const val CONFIRM_WINDOW_MS = 3_600_000L

    /** [servedMs] counted so far, up to [anchorMono] of the boot number [boot]. */
    data class Timer(val servedMs: Long, val anchorMono: Long, val boot: Int) {

        /** [nowBoot] is negative when the boot number cannot be read. */
        fun advance(mono: Long, nowBoot: Int): Timer {
            val rebooted = mono < anchorMono || (nowBoot >= 0 && boot >= 0 && nowBoot != boot)
            // After a reboot only the time since that boot is certain.
            val passed = if (rebooted) mono else mono - anchorMono
            return Timer(servedMs + passed, mono, if (nowBoot >= 0) nowBoot else boot)
        }
    }

    enum class Phase { NONE, WAITING, READY, LAPSED }

    fun phase(servedMs: Long): Phase = when {
        servedMs < NOTICE_MS -> Phase.WAITING
        servedMs <= NOTICE_MS + CONFIRM_WINDOW_MS -> Phase.READY
        else -> Phase.LAPSED
    }
}

/** A scheduled block of its own: days, window and the apps that stay on. */
data class ExtraBlock(
    val id: Long,
    val name: String,
    val enabled: Boolean,
    /** Bit 0 = Monday ... bit 6 = Sunday: the days on which the window starts. */
    val days: Int,
    val start: Int,
    val end: Int,
    val on: Set<String>
) {
    fun hasDay(i: Int): Boolean = days and (1 shl i) != 0

    fun plan(): Weekly.Plan =
        Weekly.Plan(List(Weekly.DAYS) { Weekly.Day(enabled && hasDay(it), start, end) })

    fun isValid(): Boolean =
        days and ALL_DAYS != 0 && Schedule.normalise(start) != Schedule.normalise(end)

    companion object {
        const val ALL_DAYS = 0x7F
    }
}

object ExtraBlocks {

    /** The blocks that run at this moment. [dow]: 0 = Monday. */
    fun active(blocks: List<ExtraBlock>, dow: Int, minute: Int): List<ExtraBlock> =
        blocks.filter { Weekly.blocked(it.plan(), dow, minute) }

    /** True when replacing [old] with [new] can never unblock anything. */
    fun notLooser(old: ExtraBlock, new: ExtraBlock): Boolean {
        if (!old.enabled) return true
        return Weekly.covers(new.plan(), old.plan()) && old.on.containsAll(new.on)
    }

    /** Overlapping blocks add up: an app has to be on in every list. */
    fun allowed(lists: List<Set<String>>): Set<String> =
        if (lists.isEmpty()) emptySet() else lists.reduce { a, b -> a.intersect(b) }

    /** Free time every day must keep once extra blocks exist, in minutes. */
    const val MIN_FREE_MINUTES = 60

    /**
     * True when the schedule with its extra blocks still leaves a free hour on
     * every day. Without that the settings could never be opened for a change
     * or a disarm again. Without a switched-on extra block there is nothing to
     * check: the schedule alone behaves as it always did.
     */
    fun leavesRoom(main: Weekly.Plan, blocks: List<ExtraBlock>): Boolean {
        if (blocks.none { it.enabled }) return true
        val plans = listOf(main) + blocks.map { it.plan() }
        return (0 until Weekly.DAYS).all { day ->
            var run = 0
            (0 until Schedule.MINUTES_PER_DAY).any { minute ->
                run = if (plans.none { Weekly.blocked(it, day, minute) }) run + 1 else 0
                run >= MIN_FREE_MINUTES
            }
        }
    }

    /**
     * The minute of day of the first minute after [weekMinute] that no plan
     * blocks, or null when the whole week is blocked.
     */
    fun firstFreeMinute(plans: List<Weekly.Plan>, weekMinute: Int): Int? {
        val week = Weekly.DAYS * Schedule.MINUTES_PER_DAY
        for (i in 1..week) {
            val m = (weekMinute + i) % week
            val day = m / Schedule.MINUTES_PER_DAY
            val minute = m % Schedule.MINUTES_PER_DAY
            if (plans.none { Weekly.blocked(it, day, minute) }) return minute
        }
        return null
    }
}
