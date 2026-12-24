package com.serenity.lock

import android.content.Context
import android.os.SystemClock
import android.provider.Settings
import org.json.JSONArray
import org.json.JSONObject
import java.util.Calendar

/**
 * All persisted state.
 *
 * The preference file name ("detox") and the original key names are preserved
 * so that an update keeps the schedule and the armed state. New keys were
 * added for the two rule types, the emergency list, the strict mode and the
 * local statistics.
 */
object Prefs {

    private const val FILE = "detox"

    // Legacy key from 1.0, migrated into the rule sets.
    private const val KEY_ALLOWED_LEGACY = "allowed"

    // The one rule that is left: on or off.
    private const val KEY_RULE_ON = "ruleOn"

    // The apps that were used, per day.
    private const val KEY_USAGE = "usage"

    // The groups the user made.
    private const val KEY_GROUPS = "groups"

    // The strict night mode and the advance notice of its unlock.
    private const val KEY_NIGHT = "nightLock"
    private const val KEY_NIGHT_SERVED = "nightServed"
    private const val KEY_NIGHT_MONO = "nightMono"
    private const val KEY_NIGHT_BOOT = "nightBoot"

    // The extra blocks, as JSON.
    private const val KEY_EXTRA = "extraBlocks"

    fun sp(c: Context) = c.getSharedPreferences(FILE, Context.MODE_PRIVATE)

    // ---------------------------------------------------------------- schedule

    fun start(c: Context): Int = Schedule.normalise(sp(c).getInt("start", 22 * 60))

    fun end(c: Context): Int = Schedule.normalise(sp(c).getInt("end", 6 * 60))

    fun setStart(c: Context, v: Int) = sp(c).edit().putInt("start", Schedule.normalise(v)).apply()

    fun setEnd(c: Context, v: Int) = sp(c).edit().putInt("end", Schedule.normalise(v)).apply()

    /** Uses the tamper-resistant clock, not the editable wall clock. */
    fun inBlockedWindow(c: Context): Boolean {
        if (!weeklyOn(c)) {
            return Schedule.inBlockedWindow(TrustedClock.localMinute(c), start(c), end(c))
        }
        val wm = TrustedClock.localWeekMinute(c)
        return Weekly.blocked(weeklyPlan(c), wm / 1440, wm % 1440)
    }

    /** End of the window that is blocking now (minute of day). */
    fun activeEndMinute(c: Context): Int {
        val extras = extraBlocks(c)
        if (extras.isNotEmpty()) {
            val plans = listOf(effectivePlan(c)) + extras.map { it.plan() }
            ExtraBlocks.firstFreeMinute(plans, TrustedClock.localWeekMinute(c))?.let { return it }
        }
        if (!weeklyOn(c)) return end(c)
        val wm = TrustedClock.localWeekMinute(c)
        return Weekly.activeEnd(weeklyPlan(c), wm / 1440, wm % 1440) ?: end(c)
    }

    /** False when [plan] plus the extra blocks would leave a day without a free hour. */
    fun leavesRoom(c: Context, plan: Weekly.Plan): Boolean =
        ExtraBlocks.leavesRoom(plan, extraBlocks(c))

    /**
     * Changes the single daily window. Refused while the configuration is
     * locked (a block or a release is running) and, while the blocker is armed,
     * when the new window would block less than the old one.
     */
    fun trySetWindow(c: Context, s: Int, e: Int): Boolean {
        if (configLocked(c)) return false
        if (armed(c) && !weeklyOn(c) && !Schedule.covers(start(c), end(c), s, e)) return false
        if (!weeklyOn(c) && !leavesRoom(c, Weekly.uniform(s, e))) return false
        sp(c).edit()
            .putInt("start", Schedule.normalise(s))
            .putInt("end", Schedule.normalise(e))
            .apply()
        return true
    }

    // ------------------------------------------------------------ weekly plan

    fun weeklyOn(c: Context): Boolean = sp(c).getBoolean("weeklyOn", false)

    /** The stored weekly plan; an untouched day starts as a copy of the daily window. */
    fun weeklyPlan(c: Context): Weekly.Plan {
        val p = sp(c)
        return Weekly.Plan(List(Weekly.DAYS) { i ->
            Weekly.Day(
                p.getBoolean("wdOn_$i", true),
                Schedule.normalise(p.getInt("wdS_$i", start(c))),
                Schedule.normalise(p.getInt("wdE_$i", end(c)))
            )
        })
    }

    /** What actually blocks: the weekly plan when it is on, else the daily window. */
    fun effectivePlan(c: Context): Weekly.Plan =
        if (weeklyOn(c)) weeklyPlan(c) else Weekly.uniform(start(c), end(c))

    /**
     * Saves the weekly plan and its switch. Same rule as the daily window:
     * refused while locked, and while armed it can only get stricter.
     */
    fun trySetWeekly(c: Context, on: Boolean, plan: Weekly.Plan): Boolean {
        if (configLocked(c)) return false
        for (d in plan.days) if (d.on && Schedule.normalise(d.start) == Schedule.normalise(d.end)) return false
        val next = if (on) plan else Weekly.uniform(start(c), end(c))
        if (armed(c) && !Weekly.covers(next, effectivePlan(c))) return false
        if (!leavesRoom(c, next)) return false
        val e = sp(c).edit().putBoolean("weeklyOn", on)
        plan.days.forEachIndexed { i, d ->
            e.putBoolean("wdOn_$i", d.on).putInt("wdS_$i", d.start).putInt("wdE_$i", d.end)
        }
        e.apply()
        return true
    }

    // ------------------------------------------------------------------- armed

    fun armed(c: Context): Boolean = sp(c).getBoolean("armed", false)

    /** Switching the blocker off is refused while the strict mode is running. */
    fun setArmed(c: Context, v: Boolean) {
        if (!v && (strictActive(c) || nightLockOn(c))) return
        val e = sp(c).edit().putBoolean("armed", v)
        // The free blocker belongs to one armed period. Any change of the armed
        // state ends it, so it cannot come back by itself on the next arming.
        if (v != armed(c)) e.putBoolean("freeBlocker", false)
        e.apply()
    }

    /**
     * True once the app armed itself for the first time.
     *
     * The blocker arms itself as soon as the setup is complete, and from then
     * on it follows the schedule. This flag makes sure that an app the user
     * left on purpose is never armed behind their back again.
     */
    fun setupDone(c: Context): Boolean = sp(c).getBoolean("setupDone", false)

    fun setSetupDone(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("setupDone", v).apply()

    /** The free blocker: no time limit, it blocks until it is switched off. */
    fun freeBlocker(c: Context): Boolean = sp(c).getBoolean("freeBlocker", false)

    fun setFreeBlocker(c: Context, v: Boolean) {
        sp(c).edit().putBoolean("freeBlocker", v).apply()
    }

    /**
     * True when the blocker is closing apps right now.
     *
     * That is the case during the blocked hours of the schedule, during a
     * locked in zone, and while the free blocker is on.
     */
    fun blockingNow(c: Context): Boolean = blockReason(c) != BlockLogic.Block.NONE

    /** Why the blocker is closing apps right now (see [BlockLogic]). */
    fun blockReason(c: Context): BlockLogic.Block = BlockLogic.reason(
        armed = armed(c),
        free = { freeBlocker(c) },
        zone = { strictActive(c) },
        window = { scheduledNow(c) },
        release = { releaseLifts(c) }
    )

    /** "until 06:00", "until you switch the free blocker off", "for another 2h 05m". */
    fun blockUntilLabel(c: Context): String = when (blockReason(c)) {
        BlockLogic.Block.FREE -> c.getString(R.string.until_free_off)
        BlockLogic.Block.ZONE -> c.getString(R.string.until_zone_left, Schedule.formatDuration(strictRemaining(c)))
        else -> c.getString(R.string.until_time, Schedule.format(activeEndMinute(c)))
    }

    /**
     * True while the configuration must not be edited: a block is running, or
     * an emergency release is open (otherwise the release could be used to
     * switch apps on or loosen the schedule for good).
     */
    fun configLocked(c: Context): Boolean = blockingNow(c) || (armed(c) && releaseActive(c))

    // -------------------------------------------------------------- rule types

    /**
     * The apps that are switched **on**: they work at all times and they are
     * always on the home screen.
     *
     * There is only one rule any more. The three tiers of the older versions
     * (Always / Window / Off) were folded into one switch on the first read,
     * so an update keeps the apps that were working.
     */
    fun ruleOn(c: Context): Set<String> {
        migrateLegacy(c)
        return sp(c).getStringSet(KEY_RULE_ON, emptySet())?.toSet() ?: emptySet()
    }

    /**
     * Saves the on list. While a block is running the list can only shrink:
     * an app can be added to the blocked apps but not taken out of them, so
     * this is enforced here and not only in the picker.
     */
    fun setRuleOn(c: Context, s: Set<String>) {
        val next = if (configLocked(c) || nightLockOn(c)) RuleLock.whileBlocking(ruleOn(c), s) else s
        sp(c).edit().putStringSet(KEY_RULE_ON, HashSet(next)).apply()
    }

    /**
     * The apps that are on for the blocking that applies right now. Without a
     * running extra block that is simply [ruleOn].
     */
    fun activeOn(c: Context): Set<String> {
        val main = ruleOn(c)
        // A release lifts the scheduled blocks; a zone keeps the main list.
        if (releaseLifts(c)) return main
        val extras = activeExtraBlocks(c)
        if (extras.isEmpty()) return main
        val lists = extras.map { it.on }.toMutableList()
        if (freeBlocker(c) || strictActive(c) || inBlockedWindow(c)) lists.add(main)
        return ExtraBlocks.allowed(lists)
    }

    /** Apps that must stay usable in an emergency. */
    fun emergency(c: Context): Set<String> =
        sp(c).getStringSet("emergency", emptySet())?.toSet() ?: emptySet()

    fun setEmergency(c: Context, s: Set<String>) {
        // Emergency apps are never blocked, so the night lock allows no new ones.
        val next = if (nightLockOn(c)) RuleLock.whileBlocking(emergency(c), s) else s
        sp(c).edit().putStringSet("emergency", HashSet(next)).apply()
        AllowList.invalidate()
    }

    /**
     * Folds the old rule sets into the new one.
     *
     * *Always* becomes **On**. *Window* becomes **Off** - it was closed during
     * the blocked hours anyway, and turning it on would quietly make the
     * blocker weaker than the user asked for.
     */
    private fun migrateLegacy(c: Context) {
        // Cheap after the first run: this is called on every blocking check.
        if (sp(c).getBoolean("legacyMigrated", false)) return
        sp(c).edit().putBoolean("legacyMigrated", true).apply()
        val editor = sp(c).edit()
        val legacy = sp(c).getStringSet(KEY_ALLOWED_LEGACY, emptySet()) ?: emptySet()
        val always = sp(c).getStringSet("ruleAlways", emptySet()) ?: emptySet()
        val window = sp(c).getStringSet("ruleWindow", emptySet()) ?: emptySet()
        if (legacy.isEmpty() && always.isEmpty() && window.isEmpty()) return
        val merged = AllowList.mergeOnSets(
            sp(c).getStringSet(KEY_RULE_ON, emptySet()) ?: emptySet(),
            legacy,
            always
        )
        editor
            .putStringSet(KEY_RULE_ON, merged)
            .remove(KEY_ALLOWED_LEGACY)
            .remove("ruleAlways")
            .remove("ruleWindow")
            .apply()
    }

    // ------------------------------------------------------------ strict mode

    /**
     * Trusted deadline of the commitment period, in [TrustedClock] epoch
     * milliseconds (0 = not strict). Falls back to the wall-clock deadline that
     * versions before 2.3.1 stored, so an update in the middle of a zone keeps it.
     */
    private fun strictUntil(c: Context): Long {
        val v = sp(c).getLong("strictUntilT", 0L)
        return if (v != 0L) v else sp(c).getLong("strictUntil", 0L)
    }

    /**
     * Starts a commitment period: the blocker cannot be switched off before
     * the deadline, and it closes the apps that are off.
     *
     * The deadline lives on the trusted clock, so editing the phone's date or
     * time can neither end the zone early nor stretch it.
     */
    fun startStrict(c: Context, minutes: Int) {
        val until = TrustedClock.now(c) + minutes * 60_000L
        sp(c).edit().putLong("strictUntilT", until).remove("strictUntil").remove("strictUntilMono").apply()
    }

    fun cancelStrict(c: Context) {
        sp(c).edit().remove("strictUntilT").remove("strictUntil").remove("strictUntilMono").apply()
    }

    /** True while the commitment period is running. */
    fun strictActive(c: Context): Boolean {
        val until = strictUntil(c)
        if (until == 0L) return false
        if (TrustedClock.now(c) >= until) {
            cancelStrict(c)
            return false
        }
        return true
    }

    /** Milliseconds left in the commitment period. */
    fun strictRemaining(c: Context): Long {
        val until = strictUntil(c)
        if (until == 0L) return 0L
        return (until - TrustedClock.now(c)).coerceAtLeast(0L)
    }

    // ------------------------------------------------------- strict night mode

    /** True while the strict night mode locks the nightly schedule. */
    fun nightLockOn(c: Context): Boolean = sp(c).getBoolean(KEY_NIGHT, false)

    /** True while the strict night mode is on and the nightly window runs. */
    fun nightGuards(c: Context): Boolean = nightLockOn(c) && inBlockedWindow(c)

    /** Switching it on only makes things stricter. Needs an armed blocker. */
    fun enableNightLock(c: Context): Boolean {
        if (!armed(c)) return false
        sp(c).edit()
            .putBoolean(KEY_NIGHT, true)
            .remove(KEY_NIGHT_SERVED).remove(KEY_NIGHT_MONO).remove(KEY_NIGHT_BOOT)
            // Pending requests to get out do not survive the lock.
            .remove("disarmReqAt")
            .remove("relReqAt")
            .apply()
        return true
    }

    private fun bootCount(c: Context): Int = try {
        Settings.Global.getInt(c.contentResolver, Settings.Global.BOOT_COUNT, -1)
    } catch (_: Exception) {
        -1
    }

    private fun saveNightTimer(c: Context, t: NightLock.Timer) {
        sp(c).edit()
            .putLong(KEY_NIGHT_SERVED, t.servedMs)
            .putLong(KEY_NIGHT_MONO, t.anchorMono)
            .putInt(KEY_NIGHT_BOOT, t.boot)
            .apply()
    }

    /** Starts the advance notice. A running request is not restarted. */
    fun requestNightUnlock(c: Context) {
        if (!nightLockOn(c) || nightStatus(c).phase != NightLock.Phase.NONE) return
        saveNightTimer(c, NightLock.Timer(0L, SystemClock.elapsedRealtime(), bootCount(c)))
    }

    fun cancelNightUnlock(c: Context) {
        sp(c).edit().remove(KEY_NIGHT_SERVED).remove(KEY_NIGHT_MONO).remove(KEY_NIGHT_BOOT).apply()
    }

    /** [leftMs]: until ready while waiting, until it lapses once ready. */
    data class NightStatus(val phase: NightLock.Phase, val leftMs: Long)

    /**
     * Where the unlock request stands. Also carries the count forward and saves
     * it, so the guard calls this regularly.
     */
    @Synchronized
    fun nightStatus(c: Context): NightStatus {
        val p = sp(c)
        val none = NightStatus(NightLock.Phase.NONE, 0L)
        if (!p.contains(KEY_NIGHT_SERVED)) return none
        val old = NightLock.Timer(
            p.getLong(KEY_NIGHT_SERVED, 0L),
            p.getLong(KEY_NIGHT_MONO, 0L),
            p.getInt(KEY_NIGHT_BOOT, -1)
        )
        val mono = SystemClock.elapsedRealtime()
        val now = old.advance(mono, bootCount(c))
        if (now.boot != old.boot || mono < old.anchorMono || mono - old.anchorMono >= 30_000L) {
            saveNightTimer(c, now)
        }
        return when (NightLock.phase(now.servedMs)) {
            NightLock.Phase.WAITING ->
                NightStatus(NightLock.Phase.WAITING, NightLock.NOTICE_MS - now.servedMs)
            NightLock.Phase.READY -> NightStatus(
                NightLock.Phase.READY,
                NightLock.NOTICE_MS + NightLock.CONFIRM_WINDOW_MS - now.servedMs
            )
            else -> {
                cancelNightUnlock(c)
                none
            }
        }
    }

    /** Switches the strict night mode off, only after the notice was served. */
    fun confirmNightUnlock(c: Context): Boolean {
        if (nightStatus(c).phase != NightLock.Phase.READY) return false
        cancelNightUnlock(c)
        sp(c).edit().putBoolean(KEY_NIGHT, false).apply()
        return true
    }

    // ------------------------------------------------------------ extra blocks

    private var extraRaw = ""
    private var extraCache: List<ExtraBlock> = emptyList()

    /** The extra blocks. Parsed once per change: this is asked on every event. */
    @Synchronized
    fun extraBlocks(c: Context): List<ExtraBlock> {
        val raw = sp(c).getString(KEY_EXTRA, "") ?: ""
        if (raw != extraRaw) {
            extraCache = decodeBlocks(raw)
            extraRaw = raw
        }
        return extraCache
    }

    fun activeExtraBlocks(c: Context): List<ExtraBlock> {
        val all = extraBlocks(c)
        if (all.isEmpty()) return all
        val wm = TrustedClock.localWeekMinute(c)
        return ExtraBlocks.active(all, wm / 1440, wm % 1440)
    }

    /** True while the nightly window or an extra block is running. */
    fun scheduledNow(c: Context): Boolean = inBlockedWindow(c) || activeExtraBlocks(c).isNotEmpty()

    enum class BlockChange { OK, LOCKED, INVALID, LOOSER, NO_ROOM }

    /**
     * Adds or replaces a block. Like the schedule it is refused while a block
     * runs, and while armed an existing block can only get stricter.
     */
    fun trySaveExtraBlock(c: Context, b: ExtraBlock): BlockChange {
        if (configLocked(c)) return BlockChange.LOCKED
        if (!b.isValid()) return BlockChange.INVALID
        val all = extraBlocks(c)
        val old = all.firstOrNull { it.id == b.id }
        if (armed(c) && old != null && !ExtraBlocks.notLooser(old, b)) return BlockChange.LOOSER
        val next = if (old == null) all + b else all.map { if (it.id == b.id) b else it }
        if (!ExtraBlocks.leavesRoom(effectivePlan(c), next)) return BlockChange.NO_ROOM
        writeBlocks(c, next)
        return BlockChange.OK
    }

    fun tryDeleteExtraBlock(c: Context, id: Long): BlockChange {
        if (configLocked(c)) return BlockChange.LOCKED
        val all = extraBlocks(c)
        val old = all.firstOrNull { it.id == id } ?: return BlockChange.OK
        if (armed(c) && old.enabled) return BlockChange.LOOSER
        writeBlocks(c, all - old)
        return BlockChange.OK
    }

    private fun writeBlocks(c: Context, blocks: List<ExtraBlock>) {
        val arr = JSONArray()
        for (b in blocks) {
            arr.put(
                JSONObject()
                    .put("id", b.id)
                    .put("name", b.name)
                    .put("enabled", b.enabled)
                    .put("days", b.days)
                    .put("start", b.start)
                    .put("end", b.end)
                    .put("on", JSONArray(b.on.toList()))
            )
        }
        sp(c).edit().putString(KEY_EXTRA, arr.toString()).apply()
    }

    private fun decodeBlocks(raw: String): List<ExtraBlock> {
        if (raw.isEmpty()) return emptyList()
        return try {
            val arr = JSONArray(raw)
            List(arr.length()) { i ->
                val o = arr.getJSONObject(i)
                ExtraBlock(
                    o.getLong("id"),
                    o.optString("name"),
                    o.optBoolean("enabled", true),
                    o.optInt("days", ExtraBlock.ALL_DAYS),
                    Schedule.normalise(o.getInt("start")),
                    Schedule.normalise(o.getInt("end")),
                    o.optJSONArray("on")?.toStringSet() ?: emptySet()
                )
            }
        } catch (_: Exception) {
            emptyList()
        }
    }

    // --------------------------------------------------------------- statistics

    /** Attempts to open a blocked app, per day: "date:count;date:count". */
    fun attempts(c: Context): Map<String, Int> = readCounters(c, "attempts")

    /** Days on which the window was kept, per day. */
    fun kept(c: Context): Map<String, Int> = readCounters(c, "kept")

    /** Minutes the blocker was alive during a blocked window, per day. */
    fun uptime(c: Context): Map<String, Int> = readCounters(c, "uptime")

    private fun readCounters(c: Context, key: String): Map<String, Int> {
        val raw = sp(c).getString(key, "") ?: ""
        val out = HashMap<String, Int>()
        if (raw.isEmpty()) return out
        for (part in raw.split(";")) {
            if (part.isEmpty()) continue
            val kv = part.split(":")
            if (kv.size != 2) continue
            out[kv[0]] = kv[1].toIntOrNull() ?: 0
        }
        return out
    }

    fun bumpCounter(c: Context, key: String, day: String, by: Int) {
        val counters = readCounters(c, key).toMutableMap()
        counters[day] = (counters[day] ?: 0) + by
        sp(c).edit().putString(key, encodeCounters(counters)).apply()
    }

    fun setCounter(c: Context, key: String, day: String, value: Int) {
        val counters = readCounters(c, key).toMutableMap()
        counters[day] = value
        sp(c).edit().putString(key, encodeCounters(counters)).apply()
    }

    private fun encodeCounters(m: Map<String, Int>): String =
        m.entries.joinToString(";") { "${it.key}:${it.value}" }

    // ------------------------------------------------------------------- usage

    /**
     * The apps that were used, per day.
     *
     * "date:package,package;date:package" - the order of the packages is the
     * order in which they were opened.
     */
    fun usage(c: Context): Map<String, List<String>> =
        Stats.decodeUsage(sp(c).getString(KEY_USAGE, "") ?: "")

    /**
     * Remembers that an app was used.
     *
     * Only the first use of an app in a day is kept, so the list stays short
     * and the history keeps the order in which the apps were opened. Days
     * that are older than two months are dropped.
     */
    fun recordUsage(c: Context, day: String, pkg: String) {
        val map = LinkedHashMap(usage(c))
        val list = ArrayList(map[day] ?: emptyList())
        if (!list.contains(pkg)) list.add(pkg)
        map[day] = list
        while (map.size > 60) {
            val oldest = map.keys.firstOrNull() ?: break
            map.remove(oldest)
        }
        sp(c).edit().putString(KEY_USAGE, Stats.encodeUsage(map)).apply()
    }

    // ------------------------------------------------------------------ groups

    /**
     * The groups the user made: the name of the group and the apps in it.
     *
     * The order of the groups is the order they were made in.
     */
    fun groups(c: Context): Map<String, Set<String>> =
        Stats.decodeGroups(sp(c).getString(KEY_GROUPS, "") ?: "")

    fun setGroups(c: Context, m: Map<String, Set<String>>) =
        sp(c).edit().putString(KEY_GROUPS, Stats.encodeGroups(m)).apply()

    /** The group an app is in, or null when it is in none. */
    fun groupOf(c: Context, pkg: String): String? =
        groups(c).entries.firstOrNull { pkg in it.value }?.key

    // -------------------------------------------------------------------- day

    /** Today as "yyyy-MM-dd" in local time. */
    fun today(): String {
        val cal = Calendar.getInstance()
        return "%04d-%02d-%02d".format(
            cal.get(Calendar.YEAR), cal.get(Calendar.MONTH) + 1, cal.get(Calendar.DAY_OF_MONTH)
        )
    }

    /** The day of the blocked window the current time belongs to (the night). */
    fun nightKey(): String = Stats.nightKey(Calendar.getInstance())

    // ------------------------------------------------------------------- ui

    /**
     * True when the folded away "Extra" section is open.
     *
     * The key is new, so the section starts folded away again after the
     * update - that is what the note asked for.
     */
    fun extraExpanded(c: Context): Boolean = sp(c).getBoolean("extraExpanded", false)

    fun setExtraExpanded(c: Context, v: Boolean) =
        sp(c).edit().putBoolean("extraExpanded", v).apply()

    // ------------------------------------------------------------------- boot

    fun onBoot(c: Context) {
        val boots = sp(c).getInt("bootCount", 0) + 1
        sp(c).edit().putInt("bootCount", boots).apply()
    }

    // -------------------------------------------------------------- import/export

    /** The whole configuration as JSON, for backup or for a second phone. */
    fun exportJson(c: Context): String {
        val root = JSONObject()
        root.put("version", 3)
        root.put("start", start(c))
        root.put("end", end(c))
        root.put("on", JSONArray(ruleOn(c).toList()))
        root.put("emergency", JSONArray(emergency(c).toList()))
        return root.toString(2)
    }

    /** Reads a configuration written by [exportJson]. Returns false on bad input. */
    fun importJson(c: Context, text: String): Boolean {
        // An import would be a way around every lock: not while one is running.
        if (configLocked(c) || nightLockOn(c)) return false
        return try {
            val root = JSONObject(text)
            // A backup of an older version carries "always" and "window" instead
            // of "on". "always" becomes on, "window" becomes off.
            val on = root.optJSONArray("on")?.toStringSet()
                ?: root.optJSONArray("always")?.toStringSet()
                ?: emptySet()
            val emergency = root.optJSONArray("emergency")?.toStringSet() ?: emptySet()
            val ns = Schedule.normalise(root.optInt("start", 22 * 60))
            val ne = Schedule.normalise(root.optInt("end", 6 * 60))
            // While armed the schedule can only get stricter, also by import.
            val timesOk = weeklyOn(c) || (
                (!armed(c) || Schedule.covers(start(c), end(c), ns, ne)) &&
                    leavesRoom(c, Weekly.uniform(ns, ne))
                )
            val e = sp(c).edit()
                .putStringSet(KEY_RULE_ON, HashSet(on))
                .putStringSet("emergency", HashSet(emergency))
            if (timesOk) e.putInt("start", ns).putInt("end", ne)
            e.apply()
            AllowList.invalidate()
            true
        } catch (_: Exception) {
            false
        }
    }

    // -------------------------------------------------------- emergency release

    fun releaseConfig(c: Context): Release.Config {
        val p = sp(c)
        val st = Release.Strictness.values()
            .getOrElse(p.getInt("relStrict", 1)) { Release.Strictness.STANDARD }
        return Release.Config(
            p.getBoolean("relOn", false),
            p.getInt("relPerWeek", 1),
            p.getInt("relMinutes", 15),
            st
        )
    }

    /** Saves the release settings. Locked while a block runs; while armed they can only get stricter. */
    fun trySetReleaseConfig(c: Context, n: Release.Config): Boolean {
        if (configLocked(c)) return false
        if (armed(c) && !Release.notLooser(releaseConfig(c), n)) return false
        sp(c).edit()
            .putBoolean("relOn", n.enabled)
            .putInt("relPerWeek", n.perWeek)
            .putInt("relMinutes", n.minutes)
            .putInt("relStrict", n.strictness.ordinal)
            .apply()
        return true
    }

    private fun releaseUntil(c: Context): Long = sp(c).getLong("relUntil", 0L)

    /** True while an emergency release is open. */
    fun releaseActive(c: Context): Boolean {
        val u = releaseUntil(c)
        if (u == 0L) return false
        if (TrustedClock.now(c) >= u) {
            sp(c).edit().remove("relUntil").apply()
            return false
        }
        return true
    }

    /** True when the open release really lifts the scheduled blocks. */
    fun releaseLifts(c: Context): Boolean = releaseActive(c) && !nightGuards(c)

    fun releaseRemaining(c: Context): Long {
        val u = releaseUntil(c)
        return if (u == 0L) 0L else (u - TrustedClock.now(c)).coerceAtLeast(0L)
    }

    fun releaseUses(c: Context): List<Long> =
        (sp(c).getString("relUses", "") ?: "").split(",").mapNotNull { it.toLongOrNull() }

    fun releaseUsesLeft(c: Context): Int =
        Release.usesLeft(releaseUses(c), TrustedClock.now(c), releaseConfig(c).perWeek)

    /** How many releases a day are allowed (max 2). */
    fun releasePerDay(c: Context): Int =
        sp(c).getInt("relPerDay", Release.PER_DAY.last()).coerceIn(1, Release.PER_DAY.last())

    /** Saves how many releases a day are allowed (max 2). */
    fun setReleasePerDay(c: Context, perDay: Int) {
        sp(c).edit().putInt("relPerDay", perDay.coerceIn(1, Release.PER_DAY.last())).apply()
    }

    /** Releases still allowed today. */
    fun releaseUsesLeftToday(c: Context): Int =
        Release.usesLeftToday(releaseUses(c), TrustedClock.now(c), releasePerDay(c))

    /**
     * The reason given for each release that was used, oldest first.
     * Stored as one "time|minutes|reason" line per release.
     */
    fun releaseRecords(c: Context): List<Release.ReleaseRecord> =
        (sp(c).getString("relReasonLog", "") ?: "").split("\n").mapNotNull { line ->
            val parts = line.split('|', limit = 3)
            if (parts.size < 3) return@mapNotNull null
            val t = parts[0].toLongOrNull() ?: return@mapNotNull null
            val m = parts[1].toIntOrNull() ?: 0
            Release.ReleaseRecord(t, m, parts[2].takeIf { it.isNotBlank() })
        }

    /** The reason for the release that is being asked for right now. */
    fun releaseRequestReason(c: Context): String =
        sp(c).getString("relReqReason", "") ?: ""

    fun setReleaseRequestReason(c: Context, reason: String) {
        sp(c).edit().putString("relReqReason", reason).apply()
    }

    fun releaseRequestAt(c: Context): Long = sp(c).getLong("relReqAt", 0L)

    fun cancelReleaseRequest(c: Context) {
        sp(c).edit().remove("relReqAt").remove("relReqReason").apply()
    }

    /** Milliseconds still to wait before the request can be confirmed. */
    fun releaseWaitLeft(c: Context): Long {
        val at = releaseRequestAt(c)
        if (at == 0L) return 0L
        return (Release.waitMs(releaseConfig(c).strictness) - (TrustedClock.now(c) - at)).coerceAtLeast(0L)
    }

    enum class ReleaseStart { OK, DISABLED, ACTIVE, ZONE, NIGHT, NOTHING, NO_USES, NO_USES_TODAY }

    /** Asks for a release. Only a scheduled block can be released. */
    fun requestRelease(c: Context): ReleaseStart {
        if (!releaseConfig(c).enabled) return ReleaseStart.DISABLED
        if (releaseActive(c)) return ReleaseStart.ACTIVE
        when (blockReason(c)) {
            BlockLogic.Block.SCHEDULE -> {}
            BlockLogic.Block.ZONE -> return ReleaseStart.ZONE
            else -> return ReleaseStart.NOTHING
        }
        if (nightGuards(c)) return ReleaseStart.NIGHT
        if (releaseUsesLeft(c) <= 0) return ReleaseStart.NO_USES
        if (releaseUsesLeftToday(c) <= 0) return ReleaseStart.NO_USES_TODAY
        sp(c).edit().putLong("relReqAt", TrustedClock.now(c)).apply()
        return ReleaseStart.OK
    }

    enum class ReleaseConfirm { OK, NO_REQUEST, TOO_EARLY, LAPSED, NIGHT, NOTHING, NO_USES, NO_USES_TODAY }

    /** Confirms a request that waited long enough and opens the release. */
    fun confirmRelease(c: Context): ReleaseConfirm {
        val at = releaseRequestAt(c)
        if (at == 0L) return ReleaseConfirm.NO_REQUEST
        val cfg = releaseConfig(c)
        val now = TrustedClock.now(c)
        when (Release.step(at, now, cfg.strictness)) {
            Release.Step.TOO_EARLY -> return ReleaseConfirm.TOO_EARLY
            Release.Step.LAPSED -> { cancelReleaseRequest(c); return ReleaseConfirm.LAPSED }
            Release.Step.READY -> {}
        }
        if (nightGuards(c)) {
            cancelReleaseRequest(c); return ReleaseConfirm.NIGHT
        }
        if (blockReason(c) != BlockLogic.Block.SCHEDULE) {
            cancelReleaseRequest(c); return ReleaseConfirm.NOTHING
        }
        val uses = releaseUses(c).filter { now - it < Release.WEEK_MS }
        if (cfg.perWeek - uses.size <= 0) { cancelReleaseRequest(c); return ReleaseConfirm.NO_USES }
        // The daily limit is checked again here: the request may have waited
        // over midnight, so yesterday's releases may have run out.
        if (releaseUsesLeftToday(c) <= 0) { cancelReleaseRequest(c); return ReleaseConfirm.NO_USES_TODAY }
        // Keep the reason with the release, so it can be looked up later.
        val reason = releaseRequestReason(c).trim()
        val log = (releaseRecords(c) + Release.ReleaseRecord(now, cfg.minutes, reason.takeIf { it.isNotEmpty() }))
            .joinToString("\n") { r ->
                listOf(r.usedAt.toString(), r.minutes.toString(), r.reason ?: "").joinToString("|")
            }
        sp(c).edit()
            .putLong("relUntil", now + cfg.minutes * 60_000L)
            .putString("relUses", (uses + now).joinToString(","))
            .putString("relReasonLog", log)
            .remove("relReqAt")
            .remove("relReqReason")
            .apply()
        bumpTotal(c, "releases")
        return ReleaseConfirm.OK
    }

    // ------------------------------------------------------------ disarm delay

    /** Index into [Disarm.WAITS_MIN]: how long switching the blocker off takes. */
    fun disarmDelayIdx(c: Context): Int =
        Disarm.clamp(sp(c).getInt("disarmIdx", Disarm.DEFAULT_IDX))

    /** Saves the delay. Locked during a block; while armed it can only get longer. */
    fun trySetDisarmDelay(c: Context, idx: Int): Boolean {
        if (configLocked(c)) return false
        if (armed(c) && !Disarm.notLooser(disarmDelayIdx(c), idx)) return false
        sp(c).edit().putInt("disarmIdx", Disarm.clamp(idx)).apply()
        return true
    }

    fun disarmRequestAt(c: Context): Long = sp(c).getLong("disarmReqAt", 0L)

    fun cancelDisarmRequest(c: Context) {
        sp(c).edit().remove("disarmReqAt").apply()
    }

    fun disarmWaitLeft(c: Context): Long {
        val at = disarmRequestAt(c)
        if (at == 0L) return 0L
        return (Disarm.waitMs(disarmDelayIdx(c)) - (TrustedClock.now(c) - at)).coerceAtLeast(0L)
    }

    enum class DisarmStart { OK, NOT_ARMED, LOCKED }

    /** Starts the wait before the blocker can be switched off. */
    fun requestDisarm(c: Context): DisarmStart {
        if (!armed(c)) return DisarmStart.NOT_ARMED
        if (configLocked(c) || strictActive(c) || freeBlocker(c) || nightLockOn(c)) return DisarmStart.LOCKED
        sp(c).edit().putLong("disarmReqAt", TrustedClock.now(c)).apply()
        return DisarmStart.OK
    }

    enum class DisarmConfirm { OK, NO_REQUEST, TOO_EARLY, LAPSED, LOCKED }

    /** Switches the blocker off when the wait is over and nothing is locked. */
    fun confirmDisarm(c: Context): DisarmConfirm {
        val at = disarmRequestAt(c)
        if (at == 0L) return DisarmConfirm.NO_REQUEST
        if (configLocked(c) || strictActive(c) || freeBlocker(c) || nightLockOn(c)) return DisarmConfirm.LOCKED
        when (Disarm.step(at, TrustedClock.now(c), disarmDelayIdx(c))) {
            Release.Step.TOO_EARLY -> return DisarmConfirm.TOO_EARLY
            Release.Step.LAPSED -> { cancelDisarmRequest(c); return DisarmConfirm.LAPSED }
            Release.Step.READY -> {}
        }
        setFreeBlocker(c, false)
        setArmed(c, false)
        cancelDisarmRequest(c)
        return DisarmConfirm.OK
    }

    // ------------------------------------------------------------------ totals

    fun total(c: Context, key: String): Int = sp(c).getInt("total_$key", 0)

    fun bumpTotal(c: Context, key: String) {
        sp(c).edit().putInt("total_$key", total(c, key) + 1).apply()
    }

    private fun JSONArray.toStringSet(): Set<String> {
        val out = HashSet<String>()
        for (i in 0 until length()) {
            val v = optString(i, "")
            if (v.isNotBlank()) out.add(v)
        }
        return out
    }
}
