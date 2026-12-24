object Disarm {
    val WAITS_MIN = listOf(30, 360, 1440, 4320)
    const val DEFAULT_IDX = 2
    const val CONFIRM_WINDOW_MS = 60 * 60_000L

    fun clamp(i: Int): Int = i.coerceIn(0, WAITS_MIN.lastIndex)

    fun waitMs(i: Int): Long = WAITS_MIN[clamp(i)] * 60_000L

    fun step(requestedAt: Long, now: Long, idx: Int): Release.Step {
        val elapsed = now - requestedAt
        return when {
            elapsed < waitMs(idx) -> Release.Step.TOO_EARLY
            elapsed <= waitMs(idx) + CONFIRM_WINDOW_MS -> Release.Step.READY
            else -> Release.Step.LAPSED
        }
    }

    /** True when [newIdx] does not make leaving easier than [oldIdx]. */
    fun notLooser(oldIdx: Int, newIdx: Int): Boolean = clamp(newIdx) >= clamp(oldIdx)
}