package com.serenity.lock

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import java.util.TimeZone

/**
 * The clock that decides when the blocker works. See [ClockMath] for the rules.
 *
 * Cheap enough to call on every accessibility event: the state lives in memory
 * and is written to the preferences at most every 30 seconds.
 */
object TrustedClock {

    private const val PERSIST_MS = 30_000L

    private var state: ClockMath.State? = null
    private var loaded = false
    private var persistedAtMono = 0L

    /** Wall clock minus trusted time at the last call; large = the clock was edited. */
    @Volatile
    var skewMs: Long = 0L
        private set

    @Synchronized
    private fun resolve(c: Context): ClockMath.Result {
        val app = c.applicationContext
        val sp = Prefs.sp(app)
        if (!loaded) {
            loaded = true
            if (sp.contains("tc_aw")) {
                state = ClockMath.State(
                    anchorWall = sp.getLong("tc_aw", 0L),
                    anchorMono = sp.getLong("tc_am", 0L),
                    boot = sp.getInt("tc_boot", -1),
                    offsetMs = sp.getInt("tc_off", 0),
                    lastTrusted = sp.getLong("tc_last", 0L)
                )
            }
        }

        val cr = app.contentResolver
        fun global(name: String, def: Int): Int = try {
            Settings.Global.getInt(cr, name, def)
        } catch (_: Exception) {
            def
        }

        val wall = System.currentTimeMillis()
        val mono = SystemClock.elapsedRealtime()
        val r = ClockMath.resolve(
            prev = state,
            wall = wall,
            mono = mono,
            boot = global(Settings.Global.BOOT_COUNT, -1),
            zoneOffsetNow = TimeZone.getDefault().getOffset(wall),
            autoTime = global(Settings.Global.AUTO_TIME, 1) == 1,
            autoZone = global(Settings.Global.AUTO_TIME_ZONE, 1) == 1
        )

        val old = state
        state = r.state
        skewMs = r.skewMs

        val firstOrNewBoot = old == null || old.boot != r.state.boot
        if (firstOrNewBoot || mono < persistedAtMono || mono - persistedAtMono >= PERSIST_MS) {
            persistedAtMono = mono
            val s = r.state
            sp.edit()
                .putLong("tc_aw", s.anchorWall)
                .putLong("tc_am", s.anchorMono)
                .putInt("tc_boot", s.boot)
                .putInt("tc_off", s.offsetMs)
                .putLong("tc_last", s.lastTrusted)
                .apply()
        }
        return r
    }

    /** Trusted time in epoch milliseconds. */
    fun now(c: Context): Long = resolve(c).trusted

    /** Trusted local time as weekday (0 = Monday) * 1440 + minutes since midnight. */
    fun localWeekMinute(c: Context): Int {
        val r = resolve(c)
        return ClockMath.localWeekMinute(r.trusted, r.offsetMs)
    }

    /** Trusted local time as minutes since midnight. */
    fun localMinute(c: Context): Int {
        val r = resolve(c)
        return ClockMath.localMinute(r.trusted, r.offsetMs)
    }
}
