package com.serenity.lock

import com.serenity.lock.BlockLogic.Block
import com.serenity.lock.ClockMath.State
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Tests of the tamper-resistant clock and of the "why is it blocking" decision. */
class ClockLogicTest {

    private val H = 3_600_000L
    private val T0 = 1_800_000_000_000L // an arbitrary trusted instant

    private fun resolve(
        prev: State?, wall: Long, mono: Long, boot: Int = 7,
        auto: Boolean = true, autoZone: Boolean = true, offset: Int = 0
    ) = ClockMath.resolve(prev, wall, mono, boot, offset, auto, autoZone)

    // --------------------------------------------------------------- clock

    @Test
    fun `first call anchors to the wall clock`() {
        val r = resolve(null, T0, 1000)
        assertEquals(T0, r.trusted)
    }

    @Test
    fun `automatic time follows the wall clock`() {
        val s = resolve(null, T0, 0).state
        val r = resolve(s, T0 + 5 * H, 2 * H, auto = true) // network corrected by 3h
        assertEquals(T0 + 5 * H, r.trusted)
    }

    @Test
    fun `manual time cannot move the trusted clock forward`() {
        val s = resolve(null, T0, 0).state
        val r = resolve(s, T0 + 10 * H, 1 * H, auto = false) // user set +10h, 1h really passed
        assertEquals(T0 + 1 * H, r.trusted)
        assertEquals(9 * H, r.skewMs)
    }

    @Test
    fun `manual time cannot move the trusted clock back`() {
        val s = resolve(null, T0, 0).state
        val r = resolve(s, T0 - 8 * H, 3 * H, auto = false)
        assertEquals(T0 + 3 * H, r.trusted)
    }

    @Test
    fun `switching automatic time off keeps the last network time as the base`() {
        var s = resolve(null, T0, 0).state
        s = resolve(s, T0 + 1 * H, 1 * H, auto = true).state // still honest
        val r = resolve(s, T0 + 20 * H, 2 * H, auto = false) // then edited
        assertEquals(T0 + 2 * H, r.trusted)
    }

    @Test
    fun `after a reboot automatic time uses the wall clock`() {
        val s = resolve(null, T0, 5 * H, boot = 7).state
        val r = resolve(s, T0 + 9 * H, 1000, boot = 8, auto = true)
        assertEquals(T0 + 9 * H, r.trusted)
    }

    @Test
    fun `after a reboot manual time is never earlier than the last trusted time`() {
        val s = resolve(null, T0, 0, boot = 7, auto = false).state
        val seen = resolve(s, T0 + 4 * H, 4 * H, boot = 7, auto = false) // trusted T0+4h
        val r = resolve(seen.state, T0 - 6 * H, 500, boot = 8, auto = false)
        assertEquals(T0 + 4 * H, r.trusted)
    }

    @Test
    fun `the time zone offset is frozen while automatic zone is off`() {
        val s = resolve(null, T0, 0, offset = 3 * 3_600_000).state
        val r = resolve(s, T0 + H, H, offset = 12 * 3_600_000, autoZone = false)
        assertEquals(3 * 3_600_000, r.offsetMs)
        val r2 = resolve(s, T0 + H, H, offset = 12 * 3_600_000, autoZone = true)
        assertEquals(12 * 3_600_000, r2.offsetMs)
    }

    @Test
    fun `local minute is computed from trusted time and offset`() {
        val midnightUtc = 1_799_971_200_000L // multiple of 86 400 000
        assertEquals(0, ClockMath.localMinute(midnightUtc, 0))
        assertEquals(13 * 60, ClockMath.localMinute(midnightUtc + 10 * H, 3 * 3_600_000))
        assertEquals(23 * 60 + 59, ClockMath.localMinute(midnightUtc - 60_000L, 0))
    }

    @Test
    fun `editing the clock cannot leave the blocked window`() {
        // Window 22:00-06:00; really 23:00 local. The user sets the phone to 12:00.
        val base = 1_799_971_200_000L + 23 * H
        val s = resolve(null, base, 0, auto = true).state
        val r = resolve(s, base - 11 * H, 60_000, auto = false) // wall now says 12:00
        val minute = ClockMath.localMinute(r.trusted, r.offsetMs)
        assertTrue(Schedule.inBlockedWindow(minute, 22 * 60, 6 * 60))
    }

    @Test
    fun `a zone deadline on the trusted clock ignores date edits`() {
        val s0 = resolve(null, T0, 0).state
        val until = ClockMath.resolve(s0, T0, 0, 7, 0, true, true).trusted + 2 * H
        // 30 min really pass, the user moves the date a week ahead
        val r = resolve(s0, T0 + 168 * H, 30 * 60_000L, auto = false)
        assertTrue(r.trusted < until)
        // 2h really pass
        val r2 = resolve(s0, T0 + 168 * H, 2 * H, auto = false)
        assertTrue(r2.trusted >= until)
    }

    // --------------------------------------------------------- block logic

    private fun reason(armed: Boolean, free: Boolean, zone: Boolean, window: Boolean) =
        BlockLogic.reason(armed, { free }, { zone }, { window })

    @Test
    fun `nothing blocks while disarmed`() {
        for (f in listOf(true, false)) for (z in listOf(true, false)) for (w in listOf(true, false))
            assertEquals(Block.NONE, reason(false, f, z, w))
    }

    @Test
    fun `free blocker at 13 00 is reported as free not as the schedule`() {
        assertEquals(Block.FREE, reason(true, true, false, false))
        assertEquals(Block.FREE, reason(true, true, true, true))
    }

    @Test
    fun `zone wins over schedule and schedule alone is reported as schedule`() {
        assertEquals(Block.ZONE, reason(true, false, true, true))
        assertEquals(Block.SCHEDULE, reason(true, false, false, true))
        assertEquals(Block.NONE, reason(true, false, false, false))
    }

    @Test
    fun `during a block apps can be added to blocked but not removed`() {
        val on = setOf("a", "b", "c")
        // switch b off: allowed
        assertEquals(setOf("a", "c"), RuleLock.whileBlocking(on, setOf("a", "c")))
        // try to switch d on: refused
        assertEquals(on, RuleLock.whileBlocking(on, setOf("a", "b", "c", "d")))
        // mixed: b off, d on -> only b off survives
        assertEquals(setOf("a", "c"), RuleLock.whileBlocking(on, setOf("a", "c", "d")))
        // nothing changes
        assertEquals(on, RuleLock.whileBlocking(on, on))
    }

    @Test
    fun `block ends when the last reason ends`() {
        // schedule over, zone over, free switched off -> not blocking
        assertEquals(Block.NONE, reason(true, false, false, false))
    }

    // ------------------------------------------------------ schedule changes

    @Test
    fun `a window that only grows covers the old one`() {
        assertTrue(Schedule.covers(22 * 60, 6 * 60, 21 * 60, 7 * 60))
        assertTrue(Schedule.covers(22 * 60, 6 * 60, 22 * 60, 6 * 60))
    }

    @Test
    fun `a window that shrinks or shifts is refused`() {
        assertTrue(!Schedule.covers(22 * 60, 6 * 60, 23 * 60, 6 * 60))   // start later
        assertTrue(!Schedule.covers(22 * 60, 6 * 60, 22 * 60, 5 * 60))   // end earlier
        assertTrue(!Schedule.covers(22 * 60, 6 * 60, 23 * 60, 7 * 60))   // shifted
    }

    // ---------------------------------------------------------- weekly plan

    private fun plan(vararg d: Weekly.Day) = Weekly.Plan(d.toList())
    private val off = Weekly.Day(false, 22 * 60, 6 * 60)
    private val night = Weekly.Day(true, 22 * 60, 6 * 60)
    private val day9to17 = Weekly.Day(true, 9 * 60, 17 * 60)

    @Test
    fun `an overnight window runs into the next morning`() {
        // only Monday (0) has a night window
        val p = plan(night, off, off, off, off, off, off)
        assertTrue(Weekly.blocked(p, 0, 23 * 60))      // Monday 23:00
        assertTrue(Weekly.blocked(p, 1, 5 * 60))       // Tuesday 05:00 (still Monday's window)
        assertTrue(!Weekly.blocked(p, 1, 6 * 60))      // Tuesday 06:00 is over
        assertTrue(!Weekly.blocked(p, 1, 23 * 60))     // Tuesday night is off
        assertTrue(!Weekly.blocked(p, 0, 5 * 60))      // Monday morning: Sunday is off
    }

    @Test
    fun `sunday night spills into monday morning`() {
        val p = plan(off, off, off, off, off, off, night)
        assertTrue(Weekly.blocked(p, 0, 3 * 60))
        assertTrue(!Weekly.blocked(p, 0, 7 * 60))
    }

    @Test
    fun `same-day window and active end`() {
        val p = plan(day9to17, off, off, off, off, off, off)
        assertTrue(Weekly.blocked(p, 0, 9 * 60))
        assertTrue(!Weekly.blocked(p, 0, 17 * 60))
        assertEquals(17 * 60, Weekly.activeEnd(p, 0, 12 * 60))
        assertEquals(null, Weekly.activeEnd(p, 0, 18 * 60))
        val n = plan(night, off, off, off, off, off, off)
        assertEquals(6 * 60, Weekly.activeEnd(n, 0, 23 * 60))
        assertEquals(6 * 60, Weekly.activeEnd(n, 1, 2 * 60))
    }

    @Test
    fun `uniform plan equals the daily window`() {
        val u = Weekly.uniform(22 * 60, 6 * 60)
        for (d in 0..6) for (m in 0 until 1440)
            assertEquals(Schedule.inBlockedWindow(m, 22 * 60, 6 * 60), Weekly.blocked(u, d, m))
    }

    @Test
    fun `weekly changes can only get stricter`() {
        val u = Weekly.uniform(22 * 60, 6 * 60)
        val fewerDays = plan(night, night, night, night, night, night, off)
        assertTrue(!Weekly.covers(fewerDays, u))          // dropping Sunday weakens
        assertTrue(Weekly.covers(u, fewerDays))           // adding it back is fine
        val longer = Weekly.uniform(21 * 60, 7 * 60)
        assertTrue(Weekly.covers(longer, u))
    }

    @Test
    fun `local week minute starts on monday`() {
        // 1970-01-05 was a Monday: day 4 since the epoch
        val mondayMidnight = 4L * 86_400_000L
        assertEquals(0, ClockMath.localWeekMinute(mondayMidnight, 0))
        assertEquals(1 * 1440 + 60, ClockMath.localWeekMinute(mondayMidnight + 25 * H, 0))
        // 1970-01-01 (Thursday) 00:00 = 3 * 1440
        assertEquals(3 * 1440, ClockMath.localWeekMinute(0L, 0))
        // Sunday 23:59 -> 6 * 1440 + 1439
        assertEquals(6 * 1440 + 1439, ClockMath.localWeekMinute(mondayMidnight - 60_000L, 0))
    }

    // ------------------------------------------------------------- release

    private fun cfg(on: Boolean, n: Int, m: Int, s: Release.Strictness) = Release.Config(on, n, m, s)

    @Test
    fun `release waits grow with strictness`() {
        assertTrue(Release.waitMs(Release.Strictness.GENTLE) < Release.waitMs(Release.Strictness.STANDARD))
        assertTrue(Release.waitMs(Release.Strictness.STANDARD) < Release.waitMs(Release.Strictness.STRICT))
        assertTrue(!Release.needsPhrase(Release.Strictness.GENTLE))
        assertTrue(Release.needsPhrase(Release.Strictness.STANDARD))
    }

    @Test
    fun `release request goes from waiting to ready to lapsed`() {
        val s = Release.Strictness.STANDARD
        val w = Release.waitMs(s)
        assertEquals(Release.Step.TOO_EARLY, Release.step(1000, 1000 + w - 1, s))
        assertEquals(Release.Step.READY, Release.step(1000, 1000 + w, s))
        assertEquals(Release.Step.READY, Release.step(1000, 1000 + w + Release.CONFIRM_WINDOW_MS, s))
        assertEquals(Release.Step.LAPSED, Release.step(1000, 1001 + w + Release.CONFIRM_WINDOW_MS, s))
    }

    @Test
    fun `releases are counted over a rolling week`() {
        val now = 100 * H * 24
        val uses = listOf(now - 8 * 24 * H, now - 2 * 24 * H)
        assertEquals(1, Release.usedInWeek(uses, now))
        assertEquals(0, Release.usesLeft(uses, now, 1))
        assertEquals(2, Release.usesLeft(uses, now, 3))
        assertEquals(0, Release.usesLeft(listOf(now + H), now, 1)) // a future time counts as used
    }

    @Test
    fun `release settings can only get stricter`() {
        val old = cfg(true, 2, 15, Release.Strictness.STANDARD)
        assertTrue(Release.notLooser(old, cfg(true, 1, 10, Release.Strictness.STRICT)))
        assertTrue(Release.notLooser(old, cfg(false, 7, 60, Release.Strictness.GENTLE))) // switching off
        assertTrue(!Release.notLooser(old, cfg(true, 3, 15, Release.Strictness.STANDARD)))
        assertTrue(!Release.notLooser(old, cfg(true, 2, 30, Release.Strictness.STANDARD)))
        assertTrue(!Release.notLooser(old, cfg(true, 2, 15, Release.Strictness.GENTLE)))
        assertTrue(!Release.notLooser(cfg(false, 1, 5, Release.Strictness.STRICT), cfg(true, 1, 5, Release.Strictness.STRICT)))
    }

    @Test
    fun `a release lifts a schedule block but never a zone`() {
        assertEquals(Block.NONE, BlockLogic.reason(true, { false }, { false }, { true }, { true }))
        assertEquals(Block.ZONE, BlockLogic.reason(true, { false }, { true }, { true }, { true }))
        assertEquals(Block.NONE, BlockLogic.reason(false, { false }, { false }, { true }, { true }))
        assertEquals(Block.SCHEDULE, BlockLogic.reason(true, { false }, { false }, { true }, { false }))
    }

    // --------------------------------------------------------- disarm delay

    @Test
    fun `disarm waits and the request lapses`() {
        val w = Disarm.waitMs(2)
        assertEquals(24 * H, w)
        assertEquals(Release.Step.TOO_EARLY, Disarm.step(0, w - 1, 2))
        assertEquals(Release.Step.READY, Disarm.step(0, w, 2))
        assertEquals(Release.Step.READY, Disarm.step(0, w + Disarm.CONFIRM_WINDOW_MS, 2))
        assertEquals(Release.Step.LAPSED, Disarm.step(0, w + Disarm.CONFIRM_WINDOW_MS + 1, 2))
    }

    @Test
    fun `a daily delay always spans a whole block`() {
        // request at the worst moment of a 22:00-06:00 schedule: 06:00 -> ready 06:00 next day,
        // so the 22:00 block in between cannot be dodged
        val w = Disarm.waitMs(2)
        assertTrue(w >= 24 * H)
    }

    @Test
    fun `the disarm delay can only get longer while armed`() {
        assertTrue(Disarm.notLooser(1, 2))
        assertTrue(Disarm.notLooser(2, 2))
        assertTrue(!Disarm.notLooser(2, 1))
        assertEquals(0, Disarm.clamp(-5))
        assertEquals(3, Disarm.clamp(99))
    }
}
