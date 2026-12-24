package com.serenity.lock

import android.content.Context
import android.provider.Settings

/**
 * The phone settings that can be used to get round the blocker:
 *
 *  - automatic date & time and time zone (a manual clock moves the blocked hours),
 *  - USB debugging and wireless debugging (a computer, or an on-phone ADB app,
 *    can switch the accessibility service off or uninstall the app).
 *
 * Reading them needs no permission. The app cannot change them, it only warns.
 */
object Hardening {
    private const val ADB_WIFI = "adb_wifi_enabled"

    private fun g(c: Context, name: String, def: Int): Int = try {
        Settings.Global.getInt(c.contentResolver, name, def)
    } catch (_: Exception) {
        def
    }

    fun autoTime(c: Context): Boolean = g(c, Settings.Global.AUTO_TIME, 1) == 1
    fun autoZone(c: Context): Boolean = g(c, Settings.Global.AUTO_TIME_ZONE, 1) == 1
    fun usbDebugging(c: Context): Boolean = g(c, Settings.Global.ADB_ENABLED, 0) == 1
    fun wirelessDebugging(c: Context): Boolean = g(c, ADB_WIFI, 0) == 1

    /** String resources naming every weak spot that is open right now. */
    fun weakSpots(c: Context): List<Int> {
        val out = ArrayList<Int>()
        if (!autoTime(c)) out.add(R.string.hard_autotime)
        if (!autoZone(c)) out.add(R.string.hard_autozone)
        if (usbDebugging(c)) out.add(R.string.hard_usb)
        if (wirelessDebugging(c)) out.add(R.string.hard_wifi)
        return out
    }

    /** The Settings names that are watched for changes. */
    val watched: List<String> = listOf(
        Settings.Global.AUTO_TIME,
        Settings.Global.AUTO_TIME_ZONE,
        Settings.Global.ADB_ENABLED,
        ADB_WIFI
    )
}
