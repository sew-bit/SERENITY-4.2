package com.serenity.lock

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/**
 * Reacts to a device restart.
 *
 * The device administrator survives a reboot, so the automatic date and time
 * are switched on again - otherwise the user could move the blocked hours
 * around by changing the clock.
 */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val action = intent.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED &&
            action != Intent.ACTION_MY_PACKAGE_REPLACED &&
            action != "android.intent.action.QUICKBOOT_POWERON"
        ) return

        Prefs.onBoot(context)

        // The device administrator survives a reboot, so the system clock
        // settings are re-applied.
        if (action == Intent.ACTION_BOOT_COMPLETED) {
            AdminReceiver.syncSystemSettings(
                context,
                AdminReceiver.adminComponent(context)
            )
        }

        // The guard has to come back as well, otherwise the blocker would
        // run unprotected after a restart. If the system left the accessibility
        // service switched off and a block runs, the screen is locked.
        if (Prefs.armed(context)) {
            KeepAliveService.start(context)
            if (!BlockerService.connected && Prefs.blockingNow(context)) {
                AdminReceiver.lockNow(context)
            }
        }
    }
}
