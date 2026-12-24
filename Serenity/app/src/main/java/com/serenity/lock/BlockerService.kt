package com.serenity.lock

import android.accessibilityservice.AccessibilityService
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.os.VibrationEffect
import android.os.Vibrator
import android.provider.Settings
import android.view.accessibility.AccessibilityEvent
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityWindowInfo
import android.widget.Toast
import java.util.Collections

/**
 * The enforcement engine.
 *
 * It watches which application is in the foreground and
 *  1. sends the user home when a protected screen (a Settings screen that
 *     mentions Serenity) becomes visible, and
 *  2. sends the user home when the blocked hours are active and the app in
 *     front is not on the allow list.
 *
 * Two independent mechanisms catch an attempt to open a blocked app:
 * the window change event and a watchdog that looks at the top window every
 * 700 ms. The watchdog exists because a task can be resumed from the recents
 * screen without producing a usable event - that was a real bypass.
 */
class BlockerService : AccessibilityService() {

    companion object {
        /** True while the system has actually bound this service. */
        @Volatile
        @JvmStatic
        var connected: Boolean = false
            private set

        /** The package that is currently in the foreground. */
        @Volatile
        @JvmStatic
        var foreground: String? = null
            private set

        private const val WATCHDOG_MS = 700L
        private const val TOAST_MS = 3000L
        private const val ACTION_MS = 350L

        private var protectedPackages: Set<String> = emptySet()
        private var protectedAt = 0L
        private var nameProbeAt = 0L
        private var nameProbePkg: String? = null
        private var nameProbeResult = false

        /** Activity classes and on-screen labels that identify the Date & time settings. */
        @Volatile
        private var dateScreenClasses: Set<String> = emptySet()

        @Volatile
        private var dateNeedles: List<String> = emptyList()

        /**
         * Substring hints for OEM "settings-like" packages. The exact set is
         * resolved by intent as well, these are only a fallback.
         */
        private val protectedHints = listOf(
            "settings", "installer", "permissioncontroller", "safecenter",
            "appmanager", "phonemanager", "securitypermission"
        )

        /**
         * Refreshes the resolved list of protected packages. Called when the
         * service connects and by the keep-alive service.
         */
        fun refreshProtectedPackages(context: android.content.Context) {
            val now = SystemClock.elapsedRealtime()
            if (protectedAt != 0L && now - protectedAt < 5 * 60_000) return
            val out = HashSet<String>()
            val pm = context.packageManager
            val intents = listOf(
                Intent(Settings.ACTION_SETTINGS),
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:${context.packageName}")
                ),
                Intent(Settings.ACTION_SECURITY_SETTINGS),
                Intent(Settings.ACTION_DEVICE_INFO_SETTINGS),
                Intent(Settings.ACTION_MANAGE_APPLICATIONS_SETTINGS),
                Intent(
                    Settings.ACTION_MANAGE_OVERLAY_PERMISSION,
                    Uri.parse("package:${context.packageName}")
                ),
                Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES)
            )
            for (i in intents) {
                try {
                    pm.resolveActivity(i, PackageManager.MATCH_DEFAULT_ONLY)
                        ?.activityInfo?.packageName?.let { out.add(it) }
                } catch (_: Exception) {
                }
            }
            out.addAll(
                listOf(
                    "com.android.settings",
                    "com.android.packageinstaller",
                    "com.google.android.packageinstaller",
                    "com.android.permissioncontroller",
                    "com.coloros.safecenter",
                    "com.oplus.securitycenter"
                )
            )
            protectedPackages = out
            protectedAt = now

            // The Date & time screen: by activity class (the same in every
            // language) and by the labels the Settings app itself uses.
            val classes = HashSet<String>()
            classes.add("com.android.settings.Settings\$DateTimeSettingsActivity")
            try {
                pm.resolveActivity(Intent(Settings.ACTION_DATE_SETTINGS), PackageManager.MATCH_DEFAULT_ONLY)
                    ?.activityInfo?.name
                    ?.takeIf { it.contains("date", ignoreCase = true) }
                    ?.let { classes.add(it) }
            } catch (_: Exception) {
            }
            dateScreenClasses = classes
            val needles = ArrayList<String>()
            try {
                val res = pm.getResourcesForApplication("com.android.settings")
                for (name in listOf("date_time_auto", "zone_auto_title")) {
                    val id = res.getIdentifier(name, "string", "com.android.settings")
                    if (id != 0) res.getString(id).takeIf { it.length >= 6 }?.let { needles.add(it) }
                }
            } catch (_: Exception) {
            }
            dateNeedles = needles
        }
    }

    private val ui = Handler(Looper.getMainLooper())
    private var lastToast = 0L
    private var lastAction = 0L
    private var pipStrikes = 0
    private var lastGuardCheck = 0L

    /** The last app that was written into the usage list. */
    private var lastUsedPkg: String? = null
    private var lastUsedAt = 0L

    /** Packages that are not apps the user opened, so they are not listed. */
    private val usageSkip = setOf(
        "android",
        "com.android.systemui",
        "com.android.permissioncontroller",
        "com.android.settings",
        "com.android.phone",
        "com.android.incallui",
        "com.android.emergency",
        "com.android.server.telecom"
    )

    /** Packages that posted a notification while the window was blocked. */
    private val notifiedWhileBlocked: MutableSet<String> = Collections.synchronizedSet(HashSet())

    private val watchdog = object : Runnable {
        override fun run() {
            try {
                // Notifications seen during a block must not outlive it.
                if (!Prefs.blockingNow(this@BlockerService)) notifiedWhileBlocked.clear()
                ensureGuard()
                checkTopWindow()
            } catch (_: Exception) {
            }
            ui.postDelayed(this, WATCHDOG_MS)
        }
    }

    /** Installing or removing an app changes the launchers, keyboards and dialers. */
    private val packageReceiver = object : android.content.BroadcastReceiver() {
        override fun onReceive(context: android.content.Context?, intent: Intent?) {
            AllowList.invalidate()
        }
    }
    private var packageReceiverOn = false

    private fun listenForPackages() {
        if (packageReceiverOn) return
        try {
            val f = android.content.IntentFilter().apply {
                addAction(Intent.ACTION_PACKAGE_ADDED)
                addAction(Intent.ACTION_PACKAGE_REMOVED)
                addAction(Intent.ACTION_PACKAGE_CHANGED)
                addAction(Intent.ACTION_PACKAGE_REPLACED)
                addDataScheme("package")
            }
            registerReceiver(packageReceiver, f)
            packageReceiverOn = true
        } catch (_: Exception) {
        }
    }

    private fun stopListeningForPackages() {
        if (!packageReceiverOn) return
        try {
            unregisterReceiver(packageReceiver)
        } catch (_: Exception) {
        }
        packageReceiverOn = false
    }

    override fun onServiceConnected() {
        super.onServiceConnected()
        connected = true
        refreshProtectedPackages(this)
        listenForPackages()
        // The system starts this service by itself after a restart. The guard
        // and the watchdog job are brought back with it, so nothing depends on
        // the boot broadcast having reached the app.
        if (Prefs.armed(this)) KeepAliveService.start(this)
        ui.post(watchdog)
    }

    override fun onDestroy() {
        connected = false
        ui.removeCallbacks(watchdog)
        stopListeningForPackages()
        super.onDestroy()
    }

    override fun onUnbind(intent: Intent?): Boolean {
        connected = false
        ui.removeCallbacks(watchdog)
        stopListeningForPackages()
        return super.onUnbind(intent)
    }

    override fun onAccessibilityEvent(e: AccessibilityEvent?) {
        val pkg = e?.packageName?.toString() ?: return
        if (pkg == packageName) return

        when (e.eventType) {
            AccessibilityEvent.TYPE_NOTIFICATION_STATE_CHANGED -> {
                // Remember who wrote into the shade.
                if (Prefs.blockingNow(this)) notifiedWhileBlocked.add(pkg)
                return
            }
        }

        foreground = pkg
        recordUsage(pkg)
        if (!Prefs.armed(this)) return

        // The notification shade is a way into the blocked apps - close it
        // again when it was opened with a blocked notification in it.
        if (pkg == "com.android.systemui" && Prefs.blockingNow(this) && shadeHasBlockedNotification()) {
            dismissShade()
            return
        }

        // 0. While automatic time and time zone are on, the Date & time screen
        //    is closed: it is where they would be switched off. When one of
        //    them is already off the screen stays open, so it can be fixed.
        if (isProtected(pkg) && Hardening.autoTime(this) && Hardening.autoZone(this) &&
            showsDateScreen(pkg, e.className?.toString())
        ) {
            goHome(getString(R.string.protected_msg))
            return
        }

        // 1. Protection: never show a screen that names this app.
        if (isProtected(pkg) && showsOurName(pkg)) {
            goHome(getString(R.string.protected_msg))
            return
        }

        // 2. Blocked hours: only allow-listed apps may run.
        if (Prefs.blockingNow(this) && !AllowList.isAllowedDuringWindow(this, pkg)) {
            blockApp()
        }
    }

    override fun onInterrupt() {}

    // ------------------------------------------------------------------ usage

    /**
     * Remembers which apps were used and when, so the history can show what
     * the day was about. The same app is only written once in a while, so a
     * long session does not fill the list with the same name.
     */
    private fun recordUsage(pkg: String) {
        val now = SystemClock.elapsedRealtime()
        if (pkg == lastUsedPkg && now - lastUsedAt < 30_000L) return
        lastUsedPkg = pkg
        lastUsedAt = now
        if (pkg in usageSkip) return
        try {
            Prefs.recordUsage(this, Prefs.today(), pkg)
        } catch (_: Exception) {
        }
    }

    // ------------------------------------------------------------- watchdog

    /**
     * Looks at the top window even when no event arrived. This is what closes
     * an app that was resumed from the recents screen.
     */
    private fun checkTopWindow() {
        if (!Prefs.armed(this)) return
        if (!Prefs.blockingNow(this)) {
            pipStrikes = 0
            return
        }

        // Every app window on the screen is checked, not only the focused one:
        // a blocked app in the second half of a split screen, in a floating
        // window or in picture-in-picture is not the "active" window.
        var offender: String? = null
        var inPip = false
        try {
            val all = windows
            if (all != null) {
                for (w in all) {
                    if (w.type != AccessibilityWindowInfo.TYPE_APPLICATION) continue
                    val r = w.root ?: continue
                    val p = try {
                        r.packageName?.toString()
                    } finally {
                        recycleNode(r)
                    }
                    if (p == null || p == packageName || AllowList.isAllowedDuringWindow(this, p)) continue
                    offender = p
                    inPip = android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.O &&
                        w.isInPictureInPictureMode
                    break
                }
            }
        } catch (_: Exception) {
        }

        if (offender == null) {
            val pkg = try {
                rootInActiveWindow?.packageName?.toString()
            } catch (_: Exception) {
                null
            }
            if (pkg == null || pkg == packageName || AllowList.isAllowedDuringWindow(this, pkg)) {
                pipStrikes = 0
                return
            }
            offender = pkg
        }

        // A picture-in-picture window stays on the screen when the user is sent
        // home. If it is still there after a few checks, the screen is locked.
        if (inPip) {
            pipStrikes++
            if (pipStrikes >= 3) {
                pipStrikes = 0
                AdminReceiver.lockNow(this)
            }
        } else {
            pipStrikes = 0
        }
        blockApp()
    }

    @Suppress("DEPRECATION")
    private fun recycleNode(n: AccessibilityNodeInfo) {
        if (android.os.Build.VERSION.SDK_INT < 33) {
            try {
                n.recycle()
            } catch (_: Exception) {
            }
        }
    }

    /** Brings the guard service back if it was stopped (for example from the Active apps list). */
    private fun ensureGuard() {
        val now = SystemClock.elapsedRealtime()
        if (now - lastGuardCheck < 10_000L) return
        lastGuardCheck = now
        if (Prefs.armed(this) && !KeepAliveService.running) KeepAliveService.start(this)
    }

    // --------------------------------------------------------------- blocking

    private fun blockApp() {
        Prefs.bumpCounter(this, "attempts", Prefs.nightKey(), 1)
        goHome(getString(R.string.blocked_msg, Prefs.blockUntilLabel(this)))
        vibrate()
    }

    /**
     * Sends the user home.
     *
     * The action itself is only lightly throttled - the enforcement must not
     * be skipped because another action happened a moment ago. Only the toast
     * is throttled, so the screen does not fill with messages.
     */
    private fun goHome(msg: String) {
        val now = SystemClock.elapsedRealtime()
        if (now - lastAction < ACTION_MS) return
        lastAction = now

        var sent: Boolean
        try {
            sent = performGlobalAction(GLOBAL_ACTION_HOME)
        } catch (_: Exception) {
            sent = false
        }
        if (!sent) {
            try {
                startActivity(
                    Intent(Intent.ACTION_MAIN)
                        .addCategory(Intent.CATEGORY_HOME)
                        .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                )
            } catch (_: Exception) {
            }
        }

        if (now - lastToast > TOAST_MS) {
            lastToast = now
            try {
                Toast.makeText(this, getString(R.string.toast_blocked, msg), Toast.LENGTH_SHORT).show()
            } catch (_: Exception) {
            }
        }
    }

    /** A short vibration, so the closing of an app is unmistakable. */
    private fun vibrate() {
        try {
            val v = getSystemService(Vibrator::class.java)
            if (v.hasVibrator()) {
                v.vibrate(VibrationEffect.createOneShot(35, VibrationEffect.DEFAULT_AMPLITUDE))
            }
        } catch (_: Exception) {
        }
    }

    private fun dismissShade() {
        try {
            performGlobalAction(GLOBAL_ACTION_DISMISS_NOTIFICATION_SHADE)
        } catch (_: Exception) {
        }
    }

    private fun shadeHasBlockedNotification(): Boolean {
        val tracked = synchronized(notifiedWhileBlocked) { HashSet(notifiedWhileBlocked) }
        if (tracked.isEmpty()) return false
        return tracked.any { !AllowList.isAllowedDuringWindow(this, it) }
    }

    // ------------------------------------------------------------- protection

    /** True for packages that may display a screen naming this app. */
    private fun isProtected(pkg: String): Boolean {
        if (protectedPackages.contains(pkg)) return true
        return protectedHints.any { pkg.contains(it, ignoreCase = true) }
    }

    /** True when the visible screen mentions Serenity (by label or package). */
    private fun showsOurName(pkg: String): Boolean {
        val now = SystemClock.elapsedRealtime()
        if (nameProbePkg == pkg && now - nameProbeAt < 1500) return nameProbeResult

        var result = false
        try {
            val label = getString(R.string.app_name)
            // The active window, and every window of the same package: the
            // focused one can be missing or be a different window.
            val roots = ArrayList<AccessibilityNodeInfo>()
            rootInActiveWindow?.let { roots.add(it) }
            try {
                windows?.forEach { w ->
                    if (w.type == AccessibilityWindowInfo.TYPE_APPLICATION) {
                        val r = w.root
                        if (r != null) {
                            if (r.packageName?.toString() == pkg) roots.add(r) else recycleNode(r)
                        }
                    }
                }
            } catch (_: Exception) {
            }
            result = roots.any { treeMentions(it, label) || treeMentions(it, packageName) }
        } catch (_: Exception) {
            result = false
        }
        nameProbePkg = pkg
        nameProbeAt = now
        nameProbeResult = result
        return result
    }

    private var dateProbeAt = 0L
    private var dateProbePkg: String? = null
    private var dateProbeResult = false

    /** True when the visible screen is the Date & time settings. */
    private fun showsDateScreen(pkg: String, className: String?): Boolean {
        if (className != null && className in dateScreenClasses) return true
        val needles = dateNeedles
        if (needles.isEmpty()) return false
        val now = SystemClock.elapsedRealtime()
        if (dateProbePkg == pkg && now - dateProbeAt < 1500) return dateProbeResult
        var result = false
        try {
            val roots = ArrayList<AccessibilityNodeInfo>()
            rootInActiveWindow?.let { roots.add(it) }
            result = roots.any { r -> needles.any { treeMentions(r, it) } }
        } catch (_: Exception) {
            result = false
        }
        dateProbePkg = pkg
        dateProbeAt = now
        dateProbeResult = result
        return result
    }

    private fun treeMentions(root: AccessibilityNodeInfo, needle: String): Boolean {
        val stack = ArrayDeque<AccessibilityNodeInfo>()
        val recycled = ArrayList<AccessibilityNodeInfo>()
        stack.add(root)
        var visited = 0
        try {
            while (stack.isNotEmpty() && visited < 800) {
                val node = stack.removeLast()
                visited++
                try {
                    val text = node.text
                    val desc = node.contentDescription
                    if ((text != null && text.contains(needle, ignoreCase = true)) ||
                        (desc != null && desc.contains(needle, ignoreCase = true))
                    ) return true
                    for (i in 0 until node.childCount) {
                        val child = node.getChild(i) ?: continue
                        stack.add(child)
                        recycled.add(child)
                    }
                } catch (_: Exception) {
                }
            }
        } finally {
            if (android.os.Build.VERSION.SDK_INT < 33) {
                for (n in recycled) {
                    try {
                        @Suppress("DEPRECATION")
                        n.recycle()
                    } catch (_: Exception) {
                    }
                }
            }
        }
        return false
    }

}
