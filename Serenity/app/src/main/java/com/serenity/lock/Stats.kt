package com.serenity.lock

import java.time.LocalDate
import java.util.Calendar

/**
 * The numbers behind the history screen.
 *
 * Every function here is pure, so the whole thing can be tested on the JVM
 * without a device. The counters that come from [Prefs] are treated as plain
 * maps, and anything that is missing counts as zero - a broken or empty
 * counter file must never make the screen crash or lie.
 */
object Stats {

    /** One night of the blocked window. */
    data class Night(
        val key: String,
        val attempts: Int,
        val minutes: Int,
        val kept: Boolean
    )

    /**
     * One day with the apps that were used.
     *
     * [used] holds the packages in the order they were opened.
     */
    data class Day(
        val key: String,
        val minutes: Int,
        val kept: Boolean,
        val used: List<String>
    )

    /** The totals over a series of nights. */
    data class Totals(
        val nights: Int,
        val kept: Int,
        val attempts: Int,
        val minutes: Int,
        val bestMinutes: Int,
        val bestAttempts: Int
    ) {
        /** Share of the nights that were kept, in percent. */
        val success: Int get() = if (nights <= 0) 0 else (kept * 100) / nights

        /** The average number of attempts per night. */
        val averageAttempts: Int get() = if (nights <= 0) 0 else attempts / nights

        /** The average guarded time per night, in minutes. */
        val averageMinutes: Int get() = if (nights <= 0) 0 else minutes / nights
    }

    // -------------------------------------------------------------------- days

    /**
     * The key of the night the given moment belongs to.
     *
     * A night starts in the evening and ends in the morning, so everything
     * before noon still belongs to the night of the previous day. The month
     * and the year are handled by the calendar itself, so the first of a month
     * and the first of January are correct too.
     */
    fun nightKey(cal: Calendar): String {
        val c = cal.clone() as Calendar
        if (c.get(Calendar.HOUR_OF_DAY) < 12) c.add(Calendar.DAY_OF_MONTH, -1)
        return key(c)
    }

    /**
     * The keys of the last [count] nights, the newest first.
     *
     * The list is the backbone of the history screen: every counter is looked
     * up by these keys, so a night that was never recorded still shows up with
     * zeroes instead of vanishing.
     */
    fun nightKeys(count: Int, cal: Calendar): List<String> {
        val c = cal.clone() as Calendar
        if (c.get(Calendar.HOUR_OF_DAY) < 12) c.add(Calendar.DAY_OF_MONTH, -1)
        val out = ArrayList<String>(count.coerceAtLeast(0))
        for (i in 0 until count) {
            out.add(key(c))
            c.add(Calendar.DAY_OF_MONTH, -1)
        }
        return out
    }

    private fun key(c: Calendar): String = "%04d-%02d-%02d".format(
        c.get(Calendar.YEAR),
        c.get(Calendar.MONTH) + 1,
        c.get(Calendar.DAY_OF_MONTH)
    )

    /** The day and the month of a night key, e.g. "20.11". */
    fun dayLabel(key: String): String = try {
        val d = LocalDate.parse(key)
        "%02d.%02d".format(d.dayOfMonth, d.monthValue)
    } catch (_: Exception) {
        key
    }

    /** The weekday of a night key, e.g. "Mon". */
    fun weekdayLabel(key: String): String = try {
        LocalDate.parse(key).dayOfWeek.getDisplayName(
            java.time.format.TextStyle.SHORT,
            java.util.Locale.getDefault()
        )
    } catch (_: Exception) {
        ""
    }

    /** The night key as a date, or null when the key is broken. */
    fun epochDay(key: String): Long? = try {
        LocalDate.parse(key).toEpochDay()
    } catch (_: Exception) {
        null
    }

    // ----------------------------------------------------------------- series

    /** Pairs the stored counters with the list of nights. */
    fun series(
        keys: List<String>,
        attempts: Map<String, Int>,
        kept: Map<String, Int>,
        uptime: Map<String, Int>
    ): List<Night> = keys.map { key ->
        Night(
            key = key,
            attempts = attempts[key] ?: 0,
            minutes = uptime[key] ?: 0,
            kept = kept.containsKey(key)
        )
    }

    // ---------------------------------------------------------------- streaks

    /**
     * The streak of nights that were kept.
     *
     * A night that is still running does not break the streak: when the
     * blocked hours are open right now, the newest night is skipped if it was
     * not recorded yet, and the count starts at the night before it.
     */
    fun currentStreak(kept: Map<String, Int>, keysNewestFirst: List<String>, inProgress: Boolean): Int {
        if (keysNewestFirst.isEmpty()) return 0
        var i = 0
        if (inProgress && !kept.containsKey(keysNewestFirst[0])) i = 1
        var streak = 0
        while (i < keysNewestFirst.size && kept.containsKey(keysNewestFirst[i])) {
            streak++
            i++
        }
        return streak
    }

    /** The longest run of nights that were kept, over the whole history. */
    fun bestStreak(kept: Map<String, Int>): Int {
        val days = kept.keys.mapNotNull { epochDay(it) }.sorted()
        var best = 0
        var run = 0
        var prev: Long? = null
        for (d in days) {
            run = if (prev != null && d == prev + 1) run + 1 else 1
            if (run > best) best = run
            prev = d
        }
        return best
    }

    // ----------------------------------------------------------------- totals

    /** The totals over the given nights. */
    fun totals(nights: List<Night>): Totals {
        var kept = 0
        var attempts = 0
        var minutes = 0
        var bestMinutes = 0
        var bestAttempts = 0
        for (n in nights) {
            if (n.kept) kept++
            attempts += n.attempts
            minutes += n.minutes
            if (n.minutes > bestMinutes) bestMinutes = n.minutes
            if (n.attempts > bestAttempts) bestAttempts = n.attempts
        }
        return Totals(
            nights = nights.size,
            kept = kept,
            attempts = attempts,
            minutes = minutes,
            bestMinutes = bestMinutes,
            bestAttempts = bestAttempts
        )
    }

    /** The night with the most guarded minutes. */
    fun bestNight(nights: List<Night>): Night? =
        nights.filter { it.kept }.maxByOrNull { it.minutes }

    /** The night with the most attempts to open a blocked app. */
    fun hardestNight(nights: List<Night>): Night? =
        nights.maxByOrNull { it.attempts }

    /** The average number of attempts on the nights that were kept. */
    fun attemptsPerKeptNight(nights: List<Night>): Int {
        val kept = nights.filter { it.kept }
        if (kept.isEmpty()) return 0
        return kept.sumOf { it.attempts } / kept.size
    }

    // ------------------------------------------------------------------- days

    /**
     * The days of the history with the apps that were used.
     *
     * A day that was never recorded still shows up, with zeroes - the history
     * must never hide a day.
     */
    fun days(
        keys: List<String>,
        kept: Map<String, Int>,
        uptime: Map<String, Int>,
        usage: Map<String, List<String>>
    ): List<Day> = keys.map { key ->
        Day(
            key = key,
            minutes = uptime[key] ?: 0,
            kept = kept.containsKey(key),
            used = usage[key] ?: emptyList()
        )
    }

    /** The totals over the given days. */
    fun totalsOf(days: List<Day>): Totals {
        var kept = 0
        var minutes = 0
        var bestMinutes = 0
        for (d in days) {
            if (d.kept) kept++
            minutes += d.minutes
            if (d.minutes > bestMinutes) bestMinutes = d.minutes
        }
        return Totals(
            nights = days.size,
            kept = kept,
            attempts = 0,
            minutes = minutes,
            bestMinutes = bestMinutes,
            bestAttempts = 0
        )
    }

    /**
     * The strength of a day for the heat map: 0 is nothing, 4 is a full day.
     *
     * Pure, so the colours of the map can be checked without a device.
     */
    fun level(minutes: Int, max: Int): Int {
        if (minutes <= 0 || max <= 0) return 0
        val part = (minutes * 4) / max
        return when {
            part <= 0 -> 1
            part >= 4 -> 4
            else -> part
        }
    }

    // ------------------------------------------------------------------ usage

    /** Reads the usage list: "date:package,package;date:package". */
    fun decodeUsage(raw: String): Map<String, List<String>> {
        val out = LinkedHashMap<String, List<String>>()
        for (part in raw.split(";")) {
            if (part.isEmpty()) continue
            val idx = part.indexOf(':')
            if (idx <= 0) continue
            val day = part.substring(0, idx)
            val pkgs = part.substring(idx + 1).split(",").filter { it.isNotBlank() }
            if (pkgs.isNotEmpty()) out[day] = pkgs
        }
        return out
    }

    /** Writes the usage list. */
    fun encodeUsage(map: Map<String, List<String>>): String =
        map.entries.joinToString(";") { "${it.key}:${it.value.joinToString(",")}" }

    // ----------------------------------------------------------------- groups

    /** Reads the groups: "name:package,package;name:package". */
    fun decodeGroups(raw: String): Map<String, Set<String>> {
        val out = LinkedHashMap<String, Set<String>>()
        for (part in raw.split(";")) {
            if (part.isEmpty()) continue
            val idx = part.indexOf('|')
            if (idx <= 0) continue
            val name = part.substring(0, idx)
            val pkgs = part.substring(idx + 1).split(",").filter { it.isNotBlank() }.toSet()
            if (name.isNotBlank()) out[name] = pkgs
        }
        return out
    }

    /** Writes the groups. The order of the groups is kept. */
    fun encodeGroups(map: Map<String, Set<String>>): String =
        map.entries
            .filter { it.key.isNotBlank() && it.value.isNotEmpty() }
            .joinToString(";") { (name, pkgs) ->
                "${clean(name)}|${pkgs.joinToString(",")}" 
            }

    /** A group name may not contain the characters that separate the parts. */
    fun clean(name: String): String =
        name.replace("|", " ").replace(";", " ").replace(",", " ").trim()
}
