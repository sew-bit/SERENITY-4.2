package com.serenity.lock

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests of the strict night mode countdown and of the extra blocks. */
class BlocksLogicTest {

    private val H = 3_600_000L

    // --------------------------------------------------------- night unlock

    @Test
    fun `the notice is six hours of running time`() {
        val t = NightLock.Timer(0, 1000, 5)
        assertEquals(NightLock.Phase.WAITING, NightLock.phase(t.advance(1000 + 6 * H - 1, 5).servedMs))
        assertEquals(NightLock.Phase.READY, NightLock.phase(t.advance(1000 + 6 * H, 5).servedMs))
        assertEquals(NightLock.Phase.READY, NightLock.phase(7 * H))
        assertEquals(NightLock.Phase.LAPSED, NightLock.phase(7 * H + 1))
    }

    @Test
    fun `a reboot keeps what was served and adds only the time since the boot`() {
        val t = NightLock.Timer(0, 100 * H, 5).advance(102 * H, 5)
        val after = t.advance(60_000, 6)
        assertEquals(2 * H + 60_000, after.servedMs)
        assertEquals(6, after.boot)
        // a long uptime after the reboot: still only the time since that boot
        assertEquals(2 * H + 200 * H, t.advance(200 * H, 6).servedMs)
    }

    @Test
    fun `a boot number that cannot be read does not count as a reboot`() {
        val t = NightLock.Timer(0, 100 * H, 5)
        val r = t.advance(100 * H + 1000, -1)
        assertEquals(1000, r.servedMs)
        assertEquals(5, r.boot)
        // a smaller monotonic time is a reboot even without a boot number
        assertEquals(500, t.advance(500, -1).servedMs)
    }

    @Test
    fun `repeated advances do not count time twice`() {
        var t = NightLock.Timer(0, 0, 1)
        for (i in 1..360) t = t.advance(i * 60_000L, 1)
        assertEquals(6 * H, t.servedMs)
    }

    // --------------------------------------------------------- extra blocks

    private fun block(
        id: Long = 1, enabled: Boolean = true, days: Int = ExtraBlock.ALL_DAYS,
        start: Int = 9 * 60, end: Int = 17 * 60, on: Set<String> = setOf("a", "b")
    ) = ExtraBlock(id, "x", enabled, days, start, end, on)

    @Test
    fun `a block runs on its days only`() {
        val monday = block(days = 1)
        assertEquals(1, ExtraBlocks.active(listOf(monday), 0, 10 * 60).size)
        assertTrue(ExtraBlocks.active(listOf(monday), 1, 10 * 60).isEmpty())
        assertTrue(ExtraBlocks.active(listOf(monday), 0, 17 * 60).isEmpty())
        assertTrue(ExtraBlocks.active(listOf(block(enabled = false)), 0, 10 * 60).isEmpty())
    }

    @Test
    fun `an overnight block belongs to the day it starts`() {
        val sunday = block(days = 1 shl 6, start = 23 * 60, end = 2 * 60)
        assertEquals(1, ExtraBlocks.active(listOf(sunday), 0, 60).size)
        assertTrue(ExtraBlocks.active(listOf(sunday), 6, 60).isEmpty())
    }

    @Test
    fun `overlapping blocks only keep what is on in all of them`() {
        assertEquals(setOf("b"), ExtraBlocks.allowed(listOf(setOf("a", "b"), setOf("b", "c"))))
        assertEquals(setOf("a"), ExtraBlocks.allowed(listOf(setOf("a"))))
    }

    @Test
    fun `an armed block can only get stricter`() {
        val old = block()
        assertTrue(ExtraBlocks.notLooser(old, block(start = 8 * 60, end = 18 * 60, on = setOf("a"))))
        assertFalse(ExtraBlocks.notLooser(old, block(start = 10 * 60)))
        assertFalse(ExtraBlocks.notLooser(old, block(on = setOf("a", "b", "c"))))
        assertFalse(ExtraBlocks.notLooser(old, block(days = 0x3F)))
        assertFalse(ExtraBlocks.notLooser(old, block(enabled = false)))
        assertTrue(ExtraBlocks.notLooser(block(enabled = false), block(on = setOf("z"))))
    }

    @Test
    fun `a block needs a day and two different times`() {
        assertTrue(block().isValid())
        assertFalse(block(days = 0).isValid())
        assertFalse(block(end = 9 * 60).isValid())
    }

    @Test
    fun `every day keeps a free hour once blocks exist`() {
        val night = Weekly.uniform(22 * 60, 6 * 60)
        assertTrue(ExtraBlocks.leavesRoom(night, listOf(block(start = 7 * 60, end = 22 * 60))))
        assertFalse(ExtraBlocks.leavesRoom(night, listOf(block(start = 6 * 60, end = 22 * 60))))
        assertFalse(ExtraBlocks.leavesRoom(night, listOf(block(start = 6 * 60 + 30, end = 21 * 60 + 30))))
        // one crowded day is enough to refuse
        assertFalse(ExtraBlocks.leavesRoom(night, listOf(block(days = 1, start = 6 * 60, end = 22 * 60))))
        // without a switched-on block the schedule is left as it always was
        val allDay = Weekly.uniform(0, 23 * 60 + 59)
        assertTrue(ExtraBlocks.leavesRoom(allDay, emptyList()))
        assertTrue(ExtraBlocks.leavesRoom(allDay, listOf(block(enabled = false))))
    }

    @Test
    fun `blocked until is the first minute nothing blocks`() {
        val night = Weekly.uniform(22 * 60, 6 * 60)
        val morning = block(start = 5 * 60, end = 8 * 60).plan()
        // Monday 23:00: the night runs into the morning block, free at 08:00
        assertEquals(8 * 60, ExtraBlocks.firstFreeMinute(listOf(night, morning), 23 * 60))
        // Sunday night wraps round the end of the week
        assertEquals(6 * 60, ExtraBlocks.firstFreeMinute(listOf(night), 6 * 1440 + 23 * 60))
        val always = listOf(Weekly.uniform(0, 12 * 60), Weekly.uniform(12 * 60, 0))
        assertEquals(null, ExtraBlocks.firstFreeMinute(always, 0))
    }
}
