package com.serenity.lock

import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.drawable.GradientDrawable
import android.provider.Settings
import android.telecom.TelecomManager
import android.view.Gravity
import android.view.inputmethod.InputMethodManager
import android.widget.TextView

/**
 * The allow list and the one rule that is left.
 *
 *  - [RULE_ON] the app works at all times and is always on the home screen
 *  - [RULE_OFF] the app is closed during the blocked hours and hidden from
 *    the home screen while the blocker is armed
 *
 * The phone, the keyboard, the launcher, the alarm app and the emergency apps
 * are always on - that is not a rule the user can switch off.
 */
object AllowList {

    const val RULE_ON = 1
    const val RULE_OFF = 0

    /** System packages that must never be closed. */
    val essentials = setOf(
        "android",
        "com.android.systemui",
        "com.android.phone",
        "com.android.incallui",
        "com.android.server.telecom",
        "com.android.emergency",
        "com.android.permissioncontroller"
    )

    /** Known alarm and clock packages, so the alarm still rings at 06:00. */
    private val alarmPackages = setOf(
        "com.android.deskclock",
        "com.google.android.deskclock",
        "com.android.alarm",
        "com.android.clock",
        "com.oplus.clock",
        "com.coloros.clock",
        "com.miui.clock",
        "com.samsung.android.deskclock"
    )

    /** Apps the user marked as usable in an emergency (calls, medical). */
    fun emergency(context: Context): Set<String> = Prefs.emergency(context)

    /**
     * The packages that are allowed no matter what the user switched off:
     * the phone, the keyboard, the launcher, the alarm app and the emergency
     * apps. They cannot be switched off in the rule picker.
     */
    fun mandatory(context: Context): Set<String> {
        val now = android.os.SystemClock.elapsedRealtime()
        val cached = mandatoryCache
        if (cached != null && now >= mandatoryAt && now - mandatoryAt < MANDATORY_TTL_MS) return cached
        val built = buildMandatory(context)
        mandatoryCache = built
        mandatoryAt = now
        return built
    }

    /** Drops the cached mandatory set (an app was installed or removed, a list changed). */
    fun invalidate() {
        mandatoryCache = null
    }

    @Volatile
    private var mandatoryCache: Set<String>? = null

    @Volatile
    private var mandatoryAt = 0L

    // The mandatory set needs about five package-manager queries. It is asked
    // for on every accessibility event, so it is cached and refreshed on a
    // package change or after this time.
    private const val MANDATORY_TTL_MS = 30_000L

    private fun buildMandatory(context: Context): Set<String> {
        val s = HashSet<String>()
        s.add(context.packageName)
        s.addAll(essentials)
        s.addAll(alarmApps(context))
        s.addAll(emergency(context))
        s.addAll(dialers(context))
        s.addAll(keyboards(context))
        s.addAll(homeApps(context))
        return s
    }

    /** The packages that stay open during the blocked hours. */
    fun alwaysAllowed(context: Context): Set<String> {
        val s = HashSet<String>(Prefs.activeOn(context))
        s.addAll(mandatory(context))
        return s
    }

    /** True when the package may stay open during the blocked hours. */
    fun isAllowedDuringWindow(context: Context, pkg: String): Boolean =
        pkg in mandatory(context) || pkg in Prefs.activeOn(context)

    /** The rule of one package: on or off. */
    fun ruleOf(context: Context, pkg: String): Int =
        if (isAllowedDuringWindow(context, pkg)) RULE_ON else RULE_OFF

    /**
     * Folds the rule sets of the older versions into the new one.
     *
     * Pure, so it can be tested without a device. *Always* becomes on,
     * *Window* is left out on purpose: it was closed during the blocked hours
     * anyway, and switching it on would make the blocker weaker than the user
     * asked for.
     */
    fun mergeOnSets(
        current: Set<String>,
        allowed: Set<String>,
        always: Set<String>
    ): Set<String> {
        val out = HashSet(current)
        out.addAll(allowed)
        out.addAll(always)
        return out
    }

    // ------------------------------------------------------------- resolution

    fun homeApps(context: Context): Set<String> {
        val out = HashSet<String>()
        val pm = context.packageManager
        try {
            pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
                PackageManager.MATCH_ALL
            ).forEach { out.add(it.activityInfo.packageName) }
        } catch (_: Exception) {}
        return out
    }

    /** True for apps that came with the phone (or are updates of such apps). */
    private fun isSystemApp(info: android.content.pm.ApplicationInfo?): Boolean =
        info != null &&
            (info.flags and (android.content.pm.ApplicationInfo.FLAG_SYSTEM or
                android.content.pm.ApplicationInfo.FLAG_UPDATED_SYSTEM_APP)) != 0

    fun dialers(context: Context): Set<String> {
        val out = HashSet<String>()
        val pm = context.packageManager
        try {
            (context.getSystemService(Context.TELECOM_SERVICE) as TelecomManager)
                .defaultDialerPackage?.let { out.add(it) }
        } catch (_: Exception) {}
        try {
            // Only system apps: any app can declare that it handles dialling,
            // and it must not become an open door during a block that way.
            pm.queryIntentActivities(
                Intent(Intent.ACTION_DIAL).addCategory(Intent.CATEGORY_DEFAULT),
                PackageManager.MATCH_ALL
            ).filter { isSystemApp(it.activityInfo.applicationInfo) }
                .forEach { out.add(it.activityInfo.packageName) }
        } catch (_: Exception) {}
        return out
    }

    fun keyboards(context: Context): Set<String> {
        val out = HashSet<String>()
        try {
            (context.getSystemService(Context.INPUT_METHOD_SERVICE) as InputMethodManager)
                .enabledInputMethodList.forEach { out.add(it.packageName) }
        } catch (_: Exception) {}
        try {
            Settings.Secure.getString(context.contentResolver, Settings.Secure.DEFAULT_INPUT_METHOD)
                ?.substringBefore('/')?.takeIf { it.isNotBlank() }?.let { out.add(it) }
        } catch (_: Exception) {}
        return out
    }

    /** Apps that can set an alarm - they must work during the blocked hours. */
    fun alarmApps(context: Context): Set<String> {
        val out = HashSet<String>(alarmPackages)
        try {
            context.packageManager.queryIntentActivities(
                Intent("android.intent.action.SET_ALARM"),
                PackageManager.MATCH_ALL
            ).filter { isSystemApp(it.activityInfo.applicationInfo) }
                .forEach { out.add(it.activityInfo.packageName) }
        } catch (_: Exception) {}
        return out
    }

    // ------------------------------------------------------------ app records

    /**
     * One installed app.
     *
     * [label] is the application label - the real name of the app, not the
     * activity label and never the developer name.
     */
    data class App(
        val pkg: String,
        val label: String,
        val rule: Int
    ) {
        val initial: String get() = AppIcons.initial(label)
        val color: Int get() = AppIcons.colorFor(pkg)
    }

    /** Every app that has a launcher entry. */
    fun allApps(context: Context): List<App> {
        val pm = context.packageManager
        val seen = HashSet<String>()
        val out = ArrayList<App>()
        try {
            val resolved = pm.queryIntentActivities(
                Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_LAUNCHER),
                PackageManager.MATCH_ALL
            )
            for (ri in resolved) {
                val pkg = ri.activityInfo.packageName
                if (pkg == context.packageName) continue
                if (!seen.add(pkg)) continue
                out.add(App(pkg, labelOf(context, pkg, ri.loadLabel(pm).toString()), ruleOf(context, pkg)))
            }
        } catch (_: Exception) {
        }
        out.sortBy { it.label.lowercase() }
        return out
    }

    /**
     * The apps shown on the home screen.
     *
     * While the blocker is working, only the apps that are on are listed -
     * the blocked ones are not there at all. When it is not working, the home
     * screen is an ordinary launcher and lists everything, sorted into the
     * groups the user made.
     */
    fun homeList(context: Context, blocking: Boolean): List<App> {
        val all = allApps(context)
        if (!blocking) return all

        val on = alwaysAllowed(context)
        // Other launchers are allowed to run but must not be offered here:
        // their drawer shows every app, including the blocked ones.
        val otherLaunchers = homeApps(context) - context.packageName
        return all.filter { app ->
            app.pkg in on && app.pkg !in otherLaunchers
        }
    }

    /**
     * The real name of an app: the application label. The activity label is
     * only a fallback, and the package name is never used as the visible name.
     *
     * An app that has no label of its own would show its package name, so
     * that is filtered out and the next source is used instead.
     */
    fun labelOf(context: Context, pkg: String, fallback: String): String {
        val pm = context.packageManager

        // 1. The label of the application itself.
        try {
            val info = pm.getApplicationInfo(pkg, 0)
            val label = info.loadLabel(pm).toString().trim()
            if (label.isNotBlank() && label != pkg) return label
        } catch (_: Exception) {
        }

        // 2. The label of the launcher activity - many apps only set this one.
        try {
            val launch = pm.getLaunchIntentForPackage(pkg)
            val comp = launch?.component
            if (comp != null) {
                val info = pm.getActivityInfo(comp, 0)
                val label = info.loadLabel(pm).toString().trim()
                if (label.isNotBlank() && label != pkg) return label
            }
        } catch (_: Exception) {
        }

        // 3. The fallback of the caller, and at last the name of the package
        //    in a readable form.
        val f = fallback.trim()
        if (f.isNotBlank() && f != pkg) return f
        return prettify(pkg)
    }

    /** "com.android.phone" becomes "Android Phone". */
    private fun prettify(pkg: String): String {
        val tail = pkg.substringAfterLast('.').replace('_', ' ').replace('-', ' ')
        return tail.split(' ')
            .filter { it.isNotBlank() }
            .joinToString(" ") { part ->
                part.replaceFirstChar { it.uppercaseChar() }
            }
            .ifBlank { pkg }
    }
}

/**
 * The letter tiles that replace the real app icons: the first letter of the
 * app name in a coloured box, a different colour per app.
 */
object AppIcons {

    private val palette = listOf(
        "#E53935", "#8E24AA", "#3949AB", "#1E88E5", "#00897B", "#43A047",
        "#FDD835", "#FB8C00", "#6D4C41", "#546E7A", "#00ACC1", "#C0CA33",
        "#D81B60", "#5E35B1", "#00838F", "#7CB342"
    )

    /**
     * The index of the colour for a package. Pure, so it can be tested
     * without a device.
     */
    fun indexFor(pkg: String): Int {
        var h = 0
        for (c in pkg) h = h * 31 + c.code
        return Math.abs(h) % palette.size
    }

    /** A stable colour for every package. */
    fun colorFor(pkg: String): Int = Color.parseColor(palette[indexFor(pkg)])

    /**
     * The first letter of the app name.
     *
     * The letter has to be complete: a name that starts with a digit or a
     * symbol is looked at further along, so the tile never shows a dot where
     * a letter should be.
     */
    fun initial(label: String): String {
        val trimmed = label.trim()
        for (c in trimmed) {
            if (c.isLetterOrDigit()) return c.uppercaseChar().toString()
        }
        return "?"
    }

    /**
     * A coloured rounded box with the initial letter in it.
     *
     * The letter used to be cut off, because the size of the tile was put
     * into the text size as if it were a scale - the letter was drawn far too
     * big for the box. The size is now converted from pixels to the scale of
     * the screen, and the padding of the font is switched off, so the whole
     * letter sits in the middle of the tile.
     */
    fun tile(context: Context, label: String, color: Int, sizePx: Int): TextView {
        val density = context.resources.displayMetrics.density
        return TextView(context).apply {
            text = initial(label)
            textSize = (sizePx / density) * 0.42f
            gravity = Gravity.CENTER
            setTextColor(Color.WHITE)
            typeface = android.graphics.Typeface.DEFAULT_BOLD
            includeFontPadding = false
            maxLines = 1
            setSingleLine(true)
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = sizePx * 0.24f
                setColor(color)
            }
            layoutParams = android.widget.LinearLayout.LayoutParams(sizePx, sizePx)
        }
    }
}
