package com.serenity.lock

import android.content.Context
import android.provider.Settings
import android.accessibilityservice.AccessibilityService
import android.app.admin.DevicePolicyManager
import android.content.ComponentName

/**
 * The phone settings that can be used to get round the blocker:
 *
 *  - automatic date & time and time zone (a manual clock moves the blocked hours),
 *  - USB debugging and wireless debugging (a computer, or an on-phone ADB app,
 *    can switch the accessibility service off or uninstall the app).
 *
 * Reading them needs no permission. The app cannot change them, it only warns.
 * Also checks that the accessibility service and device admin are enabled -
 * these are the "disappearing" checks: if they are removed, the block fails closed.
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

    /** True when the accessibility service is currently enabled. */
    fun isAccessibilityEnabled(c: Context): Boolean {
        return try {
            val pm = c.packageManager
            val enabled = pm.getEnabledAccessibilityServiceList(0)
            enabled.any { it.packageName == c.packageName }
        } catch (_: Exception) {
            false
        }
    }

    /** True when the device admin is currently active. */
    fun isDeviceAdminActive(c: Context): Boolean {
        return try {
            val dpm = c.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
            val comp = ComponentName(c, c.packageName + ".AdminReceiver")
            dpm.isAdminActive(comp)
        } catch (_: Exception) {
            false
        }
    }

    /** String resources naming every weak spot that is open right now. */
    fun weakSpots(c: Context): List<Int> {
        val out = ArrayList<Int>()
        if (!autoTime(c)) out.add(R.string.hard_autotime)
        if (!autoZone(c)) out.add(R.string.hard_autozone)
        if (usbDebugging(c)) out.add(R.string.hard_usb)
        if (wirelessDebugging(c)) out.add(R.string.hard_wifi)
        // Hardening checklist: accessibility service and device admin
        if (!isAccessibilityEnabled(c)) out.add(R.string.hard_accessibility)
        if (!isDeviceAdminActive(c)) out.add(R.string.hard_device_admin)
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
