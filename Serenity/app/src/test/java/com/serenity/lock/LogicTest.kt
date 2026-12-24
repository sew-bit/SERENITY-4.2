package com.serenity.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/**
 * Unit tests for the pure logic of Serenity: the blocked window, the letter
 * tiles and the duration formatting. No Android code, so they run on the JVM
 * in a fraction of a second.
 */
class LogicTest {

    // ------------------------------------------------------------- schedule

    @Test
    fun `window inside one day blocks only between start and end`() {
        assertFalse(Schedule.inBlockedWindow(8 * 60 + 59, 9 * 60, 17 * 60))
        assertTrue(Schedule.inBlockedWindow(9 * 60, 9 * 60, 17 * 60))
        assertTrue(Schedule.inBlockedWindow(13 * 60 + 30, 9 * 60, 17 * 60))
        assertFalse(Schedule.inBlockedWindow(17 * 60, 9 * 60, 17 * 60))
        assertFalse(Schedule.inBlockedWindow(23 * 60, 9 * 60, 17 * 60))
    }

    @Test
    fun `window across midnight blocks the evening and the early morning`() {
        assertTrue(Schedule.inBlockedWindow(22 * 60, 22 * 60, 6 * 60))
        assertTrue(Schedule.inBlockedWindow(23 * 60 + 59, 22 * 60, 6 * 60))
        assertTrue(Schedule.inBlockedWindow(5 * 60 + 59, 22 * 60, 6 * 60))
        assertFalse(Schedule.inBlockedWindow(6 * 60, 22 * 60, 6 * 60))
        assertFalse(Schedule.inBlockedWindow(12 * 60, 22 * 60, 6 * 60))
        assertFalse(Schedule.inBlockedWindow(21 * 60 + 59, 22 * 60, 6 * 60))
    }

    @Test
    fun `identical start and end never blocks`() {
        assertFalse(Schedule.inBlockedWindow(0, 6 * 60, 6 * 60))
        assertFalse(Schedule.inBlockedWindow(23 * 60 + 59, 6 * 60, 6 * 60))
    }

    @Test
    fun `the boundaries belong to exactly one window`() {
        val start = 22 * 60
        val end = 6 * 60
        assertTrue(Schedule.inBlockedWindow(start, start, end))
        assertFalse(Schedule.inBlockedWindow(end, start, end))
        assertTrue(Schedule.inBlockedWindow(end, end, start))
        assertFalse(Schedule.inBlockedWindow(start, end, start))
    }

    @Test
    fun `normalise wraps around midnight`() {
        assertEquals(0, Schedule.normalise(24 * 60))
        assertEquals(1439, Schedule.normalise(-1))
        assertEquals(22 * 60, Schedule.normalise(22 * 60))
        assertEquals("06:00", Schedule.format(6 * 60))
        assertEquals("22:30", Schedule.format(22 * 60 + 30))
    }

    @Test
    fun `durations are formatted for the interface`() {
        assertEquals("1h 00m", Schedule.formatDuration(60 * 60 * 1000L))
        assertEquals("24h 00m", Schedule.formatDuration(24 * 60 * 60 * 1000L))
        assertEquals("2m 05s", Schedule.formatDuration(125_000L))
        assertEquals("0m", Schedule.formatDuration(0))
    }

    // ---------------------------------------------------------- letter tiles

    @Test
    fun `the tile shows the first letter of the app name`() {
        assertEquals("W", AppIcons.initial("WhatsApp"))
        assertEquals("S", AppIcons.initial("spotify"))
        assertEquals("Y", AppIcons.initial("YouTube"))
        assertEquals("?", AppIcons.initial("   "))
    }

    @Test
    fun `the tile shows a full letter even when the name starts oddly`() {
        assertEquals("1", AppIcons.initial("123 Calculator"))
        assertEquals("M", AppIcons.initial("«My App»"))
        assertEquals("T", AppIcons.initial("  telegram"))
    }

    @Test
    fun `every app keeps its colour between restarts`() {
        val a = AppIcons.indexFor("com.whatsapp")
        assertEquals(a, AppIcons.indexFor("com.whatsapp"))
        assertTrue(a in 0 until 16)
    }

    @Test
    fun `different apps get different colours`() {
        assertNotEquals(
            AppIcons.indexFor("com.whatsapp"),
            AppIcons.indexFor("com.spotify.music")
        )
        assertNotEquals(
            AppIcons.indexFor("com.android.chrome"),
            AppIcons.indexFor("com.instagram.android")
        )
    }

    // ------------------------------------------------------------ rule model

    @Test
    fun `always becomes on when the old rules are folded together`() {
        val merged = AllowList.mergeOnSets(
            current = emptySet(),
            allowed = setOf("com.old.allowed"),
            always = setOf("com.old.always")
        )
        assertEquals(setOf("com.old.allowed", "com.old.always"), merged)
    }

    @Test
    fun `window is not switched on - it would weaken the blocker`() {
        val merged = AllowList.mergeOnSets(
            current = emptySet(),
            allowed = emptySet(),
            always = setOf("com.old.always")
        )
        assertFalse(merged.contains("com.old.window"))
        assertTrue(merged.contains("com.old.always"))
    }

    @Test
    fun `the apps that are already on survive the merge`() {
        val merged = AllowList.mergeOnSets(
            current = setOf("com.stays"),
            allowed = setOf("com.old.allowed"),
            always = emptySet()
        )
        assertEquals(setOf("com.stays", "com.old.allowed"), merged)
    }

    // ------------------------------------------------------- usage and groups

    @Test
    fun `the usage list keeps the order of the day`() {
        val raw = "2026-03-02:com.a,com.b;2026-03-01:com.c"
        val usage = Stats.decodeUsage(raw)
        assertEquals(listOf("com.a", "com.b"), usage["2026-03-02"])
        assertEquals(listOf("com.c"), usage["2026-03-01"])
    }

    @Test
    fun `a broken usage file does not make the history crash`() {
        val usage = Stats.decodeUsage("garbage;;:nope;2026-03-02:com.a,")
        assertEquals(listOf("com.a"), usage["2026-03-02"])
        assertEquals(1, usage.size)
    }

    @Test
    fun `the usage list survives a round trip`() {
        val map = mapOf(
            "2026-03-02" to listOf("com.a", "com.b"),
            "2026-03-01" to listOf("com.c")
        )
        assertEquals(map, Stats.decodeUsage(Stats.encodeUsage(map)))
    }

    @Test
    fun `the groups keep their order and their apps`() {
        val map = linkedMapOf(
            "Work" to setOf("com.a", "com.b"),
            "Play" to setOf("com.c")
        )
        val decoded = Stats.decodeGroups(Stats.encodeGroups(map))
        assertEquals(listOf("Work", "Play"), decoded.keys.toList())
        assertEquals(setOf("com.a", "com.b"), decoded["Work"])
    }

    @Test
    fun `a group name may not break the file`() {
        assertEquals("Work Play", Stats.clean("Work|Play"))
        assertEquals("a b", Stats.clean("a;b"))
    }

    @Test
    fun `the heat map has five shades`() {
        assertEquals(0, Stats.level(0, 100))
        assertEquals(0, Stats.level(50, 0))
        assertEquals(1, Stats.level(10, 100))
        assertEquals(2, Stats.level(50, 100))
        assertEquals(4, Stats.level(100, 100))
        assertEquals(4, Stats.level(300, 100))
    }

    @Test
    fun `the days carry the apps that were used`() {
        val days = Stats.days(
            listOf("2026-03-02", "2026-03-01"),
            mapOf("2026-03-02" to 1),
            mapOf("2026-03-02" to 400),
            mapOf("2026-03-02" to listOf("com.a"))
        )
        assertEquals(2, days.size)
        assertEquals(listOf("com.a"), days[0].used)
        assertEquals(400, days[0].minutes)
        assertTrue(days[0].kept)
        assertEquals(emptyList<String>(), days[1].used)
        assertFalse(days[1].kept)
    }

    // ------------------------------------------------------------ statistics

    private fun cal(year: Int, month: Int, day: Int, hour: Int): java.util.Calendar =
        java.util.Calendar.getInstance().apply {
            set(year, month - 1, day, hour, 0, 0)
            set(java.util.Calendar.MILLISECOND, 0)
        }

    @Test
    fun `the night before midnight belongs to the same night`() {
        val evening = cal(2026, 11, 20, 22)
        val early = cal(2026, 11, 21, 2)
        assertEquals(Stats.nightKey(evening), Stats.nightKey(early))
    }

    @Test
    fun `the night key crosses the month and the year`() {
        assertEquals("2026-10-31", Stats.nightKey(cal(2026, 11, 1, 3)))
        assertEquals("2025-12-31", Stats.nightKey(cal(2026, 1, 1, 1)))
    }

    @Test
    fun `the night keys run backwards one day at a time`() {
        val keys = Stats.nightKeys(4, cal(2026, 3, 2, 22))
        assertEquals(listOf("2026-03-02", "2026-03-01", "2026-02-28", "2026-02-27"), keys)
    }

    @Test
    fun `before noon the night still belongs to the previous day`() {
        val keys = Stats.nightKeys(2, cal(2026, 3, 2, 10))
        assertEquals(listOf("2026-03-01", "2026-02-28"), keys)
    }

    @Test
    fun `a night without counters still shows up`() {
        val keys = Stats.nightKeys(3, cal(2026, 3, 2, 22))
        val nights = Stats.series(keys, mapOf("2026-03-02" to 4), mapOf("2026-03-02" to 1), mapOf())
        assertEquals(3, nights.size)
        assertEquals(4, nights[0].attempts)
        assertTrue(nights[0].kept)
        assertEquals(0, nights[1].attempts)
        assertFalse(nights[1].kept)
    }

    @Test
    fun `the streak counts the nights that were kept`() {
        val keys = listOf("2026-03-02", "2026-03-01", "2026-02-28")
        val kept = mapOf("2026-03-02" to 1, "2026-03-01" to 1)
        assertEquals(2, Stats.currentStreak(kept, keys, false))
    }

    @Test
    fun `a night that is still running does not break the streak`() {
        val keys = listOf("2026-03-02", "2026-03-01", "2026-02-28")
        val kept = mapOf("2026-03-01" to 1, "2026-02-28" to 1)
        assertEquals(0, Stats.currentStreak(kept, keys, false))
        assertEquals(2, Stats.currentStreak(kept, keys, true))
    }

    @Test
    fun `the best streak looks at the whole history`() {
        val kept = mapOf(
            "2026-01-01" to 1,
            "2026-01-02" to 1,
            "2026-01-03" to 1,
            "2026-02-10" to 1,
            "2026-02-11" to 1
        )
        assertEquals(3, Stats.bestStreak(kept))
    }

    @Test
    fun `the totals add the nights up`() {
        val keys = listOf("2026-03-02", "2026-03-01", "2026-02-28")
        val nights = Stats.series(
            keys,
            mapOf("2026-03-02" to 3, "2026-03-01" to 5),
            mapOf("2026-03-02" to 1, "2026-03-01" to 1),
            mapOf("2026-03-02" to 400, "2026-03-01" to 60)
        )
        val totals = Stats.totals(nights)
        assertEquals(3, totals.nights)
        assertEquals(2, totals.kept)
        assertEquals(8, totals.attempts)
        assertEquals(460, totals.minutes)
        assertEquals(66, totals.success)
        assertEquals(400, totals.bestMinutes)
        assertEquals(5, totals.bestAttempts)
        assertEquals("2026-03-02", Stats.bestNight(nights)?.key)
        assertEquals("2026-03-01", Stats.hardestNight(nights)?.key)
    }
}
