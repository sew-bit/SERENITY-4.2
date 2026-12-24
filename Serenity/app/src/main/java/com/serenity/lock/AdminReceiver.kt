package com.serenity.lock

import android.app.admin.DeviceAdminReceiver
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent

/**
 * Device administrator.
 *
 * Two jobs:
 *  1. Warn the user before the admin rights are revoked.
 *  2. Keep the system clock honest. Automatic date/time and automatic time
 *     zone are switched on, so the blocked window follows the real local time
 *     and cannot be dodged by travelling to another time zone or by setting
 *     the date by hand.
 */
class AdminReceiver : DeviceAdminReceiver() {

    override fun onEnabled(context: Context, intent: Intent) {
        super.onEnabled(context, intent)
        syncSystemSettings(context, adminComponent(context))
    }

    override fun onDisableRequested(context: Context, intent: Intent): CharSequence =
        context.getString(R.string.admin_disable_warning)

    /**
     * Called when the admin rights are actually revoked. The app must not stay
     * armed without the administrator, otherwise the user could not reach the
     * disarm button any more.
     */    override fun onDisabled(context: Context, intent: Intent) {
        super.onDisabled(context, intent)
        Prefs.setArmed(context, false)
        KeepAliveService.stop(context)
    }

    companion object {
        /** Locks the screen when the administrator is active. */
        fun lockNow(context: Context) {
            try {
                val dpm = context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                if (dpm.isAdminActive(adminComponent(context))) dpm.lockNow()
            } catch (_: Exception) {
            }
        }

        fun adminComponent(context: Context): ComponentName =
            ComponentName(context, AdminReceiver::class.java)

        /**
         * Best effort switch on of "automatic date & time" and "automatic time
         * zone". Silently ignored on devices that do not allow it.
         */
        fun syncSystemSettings(context: Context, admin: ComponentName) {
            try {
                val dpm =
                    context.getSystemService(Context.DEVICE_POLICY_SERVICE) as DevicePolicyManager
                if (!dpm.isAdminActive(admin)) return
                if (!dpm.getAutoTimeEnabled(admin)) dpm.setAutoTimeEnabled(admin, true)
                if (!dpm.getAutoTimeZoneEnabled(admin)) dpm.setAutoTimeZoneEnabled(admin, true)
            } catch (_: Exception) {
                // Not fatal: the app works without it, the cool-down is
                // protected by the monotonic clock anyway.
            }
        }
    }
}
