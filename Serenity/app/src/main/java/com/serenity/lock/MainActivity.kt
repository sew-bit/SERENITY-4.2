package com.serenity.lock

import android.accessibilityservice.AccessibilityServiceInfo
import android.app.Activity
import android.app.AlertDialog
import android.app.TimePickerDialog
import android.app.admin.DevicePolicyManager
import android.content.ComponentName
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.provider.Settings
import android.text.Editable
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.accessibility.AccessibilityManager
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import java.util.Calendar

/**
 * The whole app in one activity.
 *
 * Three screens:
 *  - **Home**: a plain list of the apps that may be used, with a search field
 *    and the rule of every app visible.
 *  - **Settings**: the checklist, the schedule, the rules, the protection and
 *    the folded away section with the backup, the test, the exit and the
 *    uninstall.
 *  - **History**: what the last nights looked like, with the numbers behind
 *    them.
 */
class MainActivity : Activity() {

    private val ui = Handler(Looper.getMainLooper())
    private val tick = object : Runnable {
        override fun run() {
            refresh()
            ui.postDelayed(this, 10_000)
        }
    }

    private val admin by lazy { ComponentName(this, AdminReceiver::class.java) }
    private val dpm by lazy { getSystemService(DEVICE_POLICY_SERVICE) as DevicePolicyManager }

    private lateinit var statusDot: TextView
    private lateinit var homePane: LinearLayout
    private lateinit var homeList: LinearLayout
    private lateinit var homeSearch: View
    private var homeQuery: String = ""
    private lateinit var settingsScroll: ScrollView
    private lateinit var settingsList: LinearLayout
    private lateinit var historyScroll: ScrollView
    private lateinit var historyList: LinearLayout
    private lateinit var switchBtn: TextView

    private var screen = SCREEN_HOME
    private var warnedAboutAdminLoss = false
    private var lastHomeKey = ""

    /** Every app of the home screen. */
    private var homeAll: List<AllowList.App> = emptyList()
    private var homeEvery: List<AllowList.App> = emptyList()
    private var homeLoading = false
    private var homeBlocking = false

    /** The folded sections keep their state between the screens. */
    private var extraExpanded = false
    private var checklistExpanded = false

    private val white = Color.parseColor("#FFFFFFFF")
    private val grey = Color.parseColor("#FF8A8A8A")
    private val dim = Color.parseColor("#FF1C1C1C")
    private val accent = Color.parseColor("#FF00E676")
    private val danger = Color.parseColor("#FFFF5252")
    private val amber = Color.parseColor("#FFFFB300")

    override fun onCreate(b: Bundle?) {
        super.onCreate(b)
        window.setBackgroundDrawableResource(android.R.color.black)

        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        setContentView(root)

        // ---- header
        val header = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.BLACK)
            setPadding(40, 40, 24, 18)
            gravity = Gravity.CENTER_VERTICAL
        }
        root.addView(header)

        val titles = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        header.addView(titles)

        // Only the dot - no text. Red means not armed, green a timed block
        // that is running, grey everything else.
        statusDot = TextView(this).apply {
            text = "●"
            textSize = 22f
            includeFontPadding = false
            setTextColor(grey)
        }
        titles.addView(statusDot)

        switchBtn = TextView(this).apply {
            text = "⚙"
            textSize = 22f
            setTextColor(grey)
            setPadding(28, 16, 16, 16)
            setOnClickListener { toggleScreen() }
        }
        header.addView(switchBtn)

        // ---- home screen: just the list of the apps
        homePane = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        root.addView(homePane, LinearLayout.LayoutParams(-1, 0, 1f))

        // The search field on the home screen: it also finds the apps that
        // are not on the home screen right now.
        homeSearch = searchField(getString(R.string.search_apps)) { q -> renderHome(q) }
        homePane.addView(homeSearch, LinearLayout.LayoutParams(-1, ViewGroup.LayoutParams.WRAP_CONTENT))

        val homeScroll = ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFillViewport = true
        }
        homeList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(0, 0, 0, 32)
        }
        homeScroll.addView(homeList)
        homePane.addView(homeScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // ---- settings screen
        settingsScroll = ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFillViewport = true
        }
        settingsList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(0, 0, 0, 48)
        }
        settingsScroll.addView(settingsList)
        root.addView(settingsScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        // ---- history screen
        historyScroll = ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            isFillViewport = true
        }
        historyList = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            setPadding(0, 0, 0, 48)
        }
        historyScroll.addView(historyList)
        root.addView(historyScroll, LinearLayout.LayoutParams(-1, 0, 1f))

        extraExpanded = Prefs.extraExpanded(this)
        screen = if (intent.hasCategory(Intent.CATEGORY_HOME)) SCREEN_HOME else SCREEN_SETTINGS
        applyScreen()
    }

    override fun onNewIntent(intent: Intent?) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent?.hasCategory(Intent.CATEGORY_HOME) == true) {
            screen = SCREEN_HOME
            applyScreen()
        }
    }

    override fun onResume() {
        super.onResume()
        ui.post(tick)
    }

    override fun onPause() {
        super.onPause()
        ui.removeCallbacks(tick)
    }

    /** Started by the launcher shortcut. */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (resultCode != RESULT_OK || data?.data == null) return
        when (requestCode) {
            REQ_EXPORT -> {
                try {
                    contentResolver.openOutputStream(data.data!!)?.use { out ->
                        out.write(Prefs.exportJson(this).toByteArray())
                    }
                    toast(getString(R.string.export_done))
                } catch (_: Exception) {
                    toast(getString(R.string.err_write))
                }
            }
            REQ_IMPORT -> {
                try {
                    val text = contentResolver.openInputStream(data.data!!)?.use {
                        it.readBytes().toString(Charsets.UTF_8)
                    } ?: ""
                    if (Prefs.importJson(this, text)) {
                        toast(getString(R.string.import_done))
                        lastHomeKey = ""
                        refresh()
                    } else {
                        toast(getString(R.string.import_failed))
                    }
                } catch (_: Exception) {
                    toast(getString(R.string.import_failed))
                }
            }
        }
    }

    // ----------------------------------------------------------------- screens

    private fun toggleScreen() {
        screen = if (screen == SCREEN_HOME) SCREEN_SETTINGS else SCREEN_HOME
        applyScreen()
    }

    private fun applyScreen() {
        homePane.visibility = if (screen == SCREEN_HOME) View.VISIBLE else View.GONE
        settingsScroll.visibility = if (screen == SCREEN_SETTINGS) View.VISIBLE else View.GONE
        historyScroll.visibility = if (screen == SCREEN_HISTORY) View.VISIBLE else View.GONE
        switchBtn.text = if (screen == SCREEN_HOME) "⚙" else "⌂"
        refresh()
    }

    private fun goSettings() {
        screen = SCREEN_SETTINGS
        applyScreen()
    }

    private fun goHistory() {
        screen = SCREEN_HISTORY
        applyScreen()
    }

    // ------------------------------------------------------------------ state

    private fun serviceEnabled(): Boolean {
        val am = getSystemService(ACCESSIBILITY_SERVICE) as AccessibilityManager
        val enabled = try {
            am.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
                .any { it.resolveInfo?.serviceInfo?.packageName == packageName }
        } catch (_: Exception) {
            false
        }
        if (enabled) return true
        val s = Settings.Secure.getString(contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
            ?: return false
        val ours = ComponentName(this, BlockerService::class.java)
        val sp = TextUtils.SimpleStringSplitter(':')
        sp.setString(s)
        while (sp.hasNext()) {
            if (ComponentName.unflattenFromString(sp.next()) == ours) return true
        }
        return false
    }

    private fun adminActive(): Boolean = try {
        dpm.isAdminActive(admin)
    } catch (_: Exception) {
        false
    }

    private fun batteryOptimised(): Boolean = try {
        (getSystemService(POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName)
    } catch (_: Exception) {
        false
    }

    private fun notificationsAllowed(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return true
        return try {
            checkSelfPermission(android.Manifest.permission.POST_NOTIFICATIONS) ==
                android.content.pm.PackageManager.PERMISSION_GRANTED
        } catch (_: Exception) {
            true
        }
    }

    private fun isHomeApp(): Boolean = try {
        val home = packageManager.queryIntentActivities(
            Intent(Intent.ACTION_MAIN).addCategory(Intent.CATEGORY_HOME),
            PackageManager.MATCH_ALL
        )
        val ours = ComponentName(this, MainActivity::class.java)
        home.any { ComponentName(it.activityInfo.packageName, it.activityInfo.name) == ours }
    } catch (_: Exception) {
        false
    }

    /** The state of the checklist - the six things that have to be in place. */
    private data class Checklist(
        val accessibility: Boolean,
        val running: Boolean,
        val admin: Boolean,
        val home: Boolean,
        val notifications: Boolean,
        val battery: Boolean
    ) {
        val allOk: Boolean
            get() = accessibility && running && admin && home && notifications && battery
    }

    private fun checklist(): Checklist = Checklist(
        accessibility = serviceEnabled(),
        running = BlockerService.connected,
        admin = adminActive(),
        home = isHomeApp(),
        notifications = notificationsAllowed(),
        battery = batteryOptimised()
    )

    // ---------------------------------------------------------------- refresh

    private fun refresh() {
        val list = checklist()
        val adminOn = list.admin

        // The blocker arms itself as soon as the setup is complete, and from
        // then on it follows the schedule. It never arms itself twice, so an
        // app the user left on purpose stays off.
        if (list.allOk && !Prefs.setupDone(this)) {
            Prefs.setSetupDone(this, true)
            if (!Prefs.armed(this)) {
                Prefs.setArmed(this, true)
                AdminReceiver.syncSystemSettings(this, admin)
                KeepAliveService.start(this)
                toast(getString(R.string.toast_auto_armed))
            }
        }

        val armed = Prefs.armed(this)
        val strict = Prefs.strictActive(this)
        val blocking = Prefs.blockingNow(this)

        if (armed && !adminOn && !Prefs.nightLockOn(this)) {
            Prefs.setFreeBlocker(this, false)
            Prefs.setArmed(this, false)
            if (!warnedAboutAdminLoss) {
                warnedAboutAdminLoss = true
                toast(getString(R.string.warn_admin_lost))
            }
        }

        // Red: nothing is protected. Green: a block with a time limit is
        // running. Grey: armed, but nothing is blocked at the moment.
        val timedBlock = (armed && Prefs.scheduledNow(this)) || strict
        val stateColor = when {
            !armed -> danger
            timedBlock -> accent
            else -> grey
        }
        statusDot.setTextColor(stateColor)

        buildHome(armed, blocking)
        buildSettings(armed, blocking, strict)
        if (screen == SCREEN_HISTORY) buildHistory()
    }

    // --------------------------------------------------------------- home list

    private fun buildHome(armed: Boolean, blocking: Boolean) {
        // The list of apps changes when another block starts or ends.
        val key = "$armed:$blocking:" + if (blocking) Prefs.activeOn(this).hashCode() else 0
        if (key == lastHomeKey) return
        lastHomeKey = key

        homeLoading = true
        homeBlocking = blocking
        homeList.removeAllViews()
        homeList.addView(hint(getString(R.string.home_loading)))

        Thread {
            val apps = AllowList.homeList(this, blocking)
            val every = AllowList.allApps(this)
            ui.post {
                homeAll = apps
                homeEvery = every
                homeLoading = false
                renderHome()
            }
        }.start()
    }

    /**
     * Puts the apps on the screen.
     *
     * While the blocker is working, only the apps that are on are listed.
     * When it is not, the whole list shows up - sorted into the groups the
     * user made.
     *
     * A search also finds the apps that are not on the home screen right now
     * (while the blocker works, the apps that are off are hidden).
     */
    private fun renderHome(query: String = homeQuery) {
        homeQuery = query
        if (homeLoading) return
        homeList.removeAllViews()

        // If the blocker is active, show all home apps — search is only when
        // the blocker is off, so the user can pick which apps to unblock.
        if (homeBlocking) {
            for (a in homeAll) homeList.addView(appRow(a))
            return
        }

        // A search also finds the apps that are not on the home screen right now
        // (while the blocker works, the apps that are off are hidden).
        if (query.isNotBlank()) {
            val q = query.trim().lowercase()
            val shown = homeAll.filter { it.label.lowercase().contains(q) }
            val hidden = extraMatches(q)
            if (shown.isEmpty() && hidden.isEmpty()) {
                homeList.addView(
                    emptyState(
                        getString(R.string.home_empty_title),
                        getString(R.string.home_search_none, query)
                    ) { goSettings() }
                )
                return
            }
            for (a in shown) homeList.addView(appRow(a))
            if (hidden.isNotEmpty()) {
                homeList.addView(groupHeader(getString(R.string.home_search_other), hidden.size))
                for (a in hidden) homeList.addView(appRow(a))
            }
            return
        }

        if (homeAll.isEmpty()) {
            homeList.addView(
                emptyState(
                    getString(R.string.home_empty_title),
                    getString(R.string.home_empty_text)
                ) { goSettings() }
            )
            return
        }

        val groups = Prefs.groups(this)
        val used = HashSet<String>()
        for ((name, pkgs) in groups) {
            val apps = homeAll.filter { it.pkg in pkgs }
            if (apps.isEmpty()) continue
            used.addAll(apps.map { it.pkg })
            homeList.addView(groupHeader(name, apps.size))
            for (a in apps) homeList.addView(appRow(a))
        }
        val rest = homeAll.filter { it.pkg !in used }
        if (rest.isNotEmpty()) {
            homeList.addView(groupHeader(getString(R.string.group_other), rest.size))
            for (a in rest) homeList.addView(appRow(a))
        }
    }

    /**
     * The apps that match the search but are not on the home screen right now.
     * While the blocker works these are the apps that are off.
     */
    private fun extraMatches(q: String): List<AllowList.App> {
        if (!homeBlocking) return emptyList()
        val on = AllowList.alwaysAllowed(this)
        val shown = homeAll.map { it.pkg }.toHashSet()
        return homeEvery.filter { it.pkg !in on && it.pkg !in shown }
            .filter { it.label.lowercase().contains(q) }
    }

    /** The name of a group above its apps. */
    private fun groupHeader(name: String, count: Int): View = TextView(this).apply {
        text = "$name  ·  $count"
        textSize = 13f
        setTextColor(grey)
        typeface = Typeface.DEFAULT_BOLD
        setPadding(40, 26, 40, 8)
    }

    /** One app on the home screen: the letter tile and the name. */
    private fun appRow(entry: AllowList.App): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.BLACK)
            setPadding(40, 12, 32, 12)
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setOnClickListener { launch(entry.pkg) }
        }
        row.addView(AppIcons.tile(this, entry.label, entry.color, dp(42)))
        val label = TextView(this).apply {
            text = entry.label
            textSize = 17f
            setTextColor(white)
            setPadding(26, 0, 12, 0)
            maxLines = 1
        }
        row.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    private fun launch(pkg: String) {
        try {
            val i = packageManager.getLaunchIntentForPackage(pkg) ?: return
            i.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            startActivity(i)
        } catch (_: Exception) {
        }
    }

    // ---------------------------------------------------------------- settings

    private fun buildSettings(armed: Boolean, blocking: Boolean, strict: Boolean) {
        settingsList.removeAllViews()
        val list = checklist()
        // Nothing is edited while a block or an emergency release is running.
        val cfgLocked = Prefs.configLocked(this)

        // The checklist sits at the top while something is missing.
        if (!list.allOk) {
            settingsList.addView(section(getString(R.string.section_checklist)))
            settingsList.addView(checklistRows(list))
        }

        settingsList.addView(section(getString(R.string.section_schedule)))
        settingsList.addView(
            row(getString(R.string.row_start), Schedule.format(Prefs.start(this)), !cfgLocked && !Prefs.weeklyOn(this)) {
                pickTime(true)
            }
        )
        settingsList.addView(
            row(getString(R.string.row_end), Schedule.format(Prefs.end(this)), !cfgLocked && !Prefs.weeklyOn(this)) {
                pickTime(false)
            }
        )
        addNightRow(armed)

        settingsList.addView(section(getString(R.string.section_blocks)))
        for (b in Prefs.extraBlocks(this)) {
            settingsList.addView(
                row(
                    b.name,
                    if (b.enabled) "${Schedule.format(b.start)}\u2013${Schedule.format(b.end)}"
                    else getString(R.string.state_off),
                    !cfgLocked,
                    if (b.enabled) accent else grey
                ) { editBlock(b) }
            )
        }
        settingsList.addView(
            row(getString(R.string.row_add_block), getString(R.string.action_now), !cfgLocked) { editBlock(null) }
        )
        settingsList.addView(hintText(getString(R.string.blocks_hint)))

        settingsList.addView(section(getString(R.string.section_rules)))
        settingsList.addView(
            row(
                getString(R.string.row_always),
                getString(R.string.count_apps, Prefs.ruleOn(this).size),
                true // open during a block too: apps can be added to the blocked list
            ) { pickRules() }
        )
        settingsList.addView(
            row(
                getString(R.string.row_emergency),
                getString(R.string.count_apps, Prefs.emergency(this).size),
                !cfgLocked
            ) { pickEmergency() }
        )
        settingsList.addView(hintText(getString(R.string.rules_legend)))

        settingsList.addView(section(getString(R.string.section_groups)))
        settingsList.addView(
            row(
                getString(R.string.row_groups),
                getString(R.string.count_groups, Prefs.groups(this).size),
                !cfgLocked
            ) { pickGroups() }
        )

        // ---- optional features
        settingsList.addView(section(getString(R.string.section_options)))
        settingsList.addView(
            row(
                getString(R.string.row_weekly),
                getString(if (Prefs.weeklyOn(this)) R.string.state_on else R.string.state_off),
                !cfgLocked,
                if (Prefs.weeklyOn(this)) accent else grey
            ) { weeklyDialog() }
        )
        val relCfg = Prefs.releaseConfig(this)
        settingsList.addView(
            row(
                getString(R.string.row_release),
                when {
                    Prefs.releaseActive(this) ->
                        getString(R.string.release_left_short, Schedule.formatDuration(Prefs.releaseRemaining(this)))
                    relCfg.enabled -> getString(R.string.release_uses_left, Prefs.releaseUsesLeft(this))
                    else -> getString(R.string.state_off)
                },
                relCfg.enabled,
                if (relCfg.enabled) amber else grey
            ) { releaseDialog() }
        )
        settingsList.addView(
            row(
                getString(R.string.row_release_cfg),
                getString(if (relCfg.enabled) R.string.state_on else R.string.state_off),
                !cfgLocked,
                if (relCfg.enabled) amber else grey
            ) { releaseSettingsDialog() }
        )
        settingsList.addView(
            row(
                getString(R.string.row_disarm_delay),
                disarmLabel(Prefs.disarmDelayIdx(this)),
                !cfgLocked,
                amber
            ) { disarmDelayDialog() }
        )
        settingsList.addView(hintText(getString(R.string.options_hint)))

        // ---- hardening: the phone settings that can be used to get round the blocker
        settingsList.addView(section(getString(R.string.section_hardening)))
        settingsList.addView(
            row(
                getString(R.string.row_auto_time),
                getString(if (Hardening.autoTime(this) && Hardening.autoZone(this)) R.string.state_on else R.string.state_off),
                true,
                if (Hardening.autoTime(this) && Hardening.autoZone(this)) accent else danger
            ) { openSettingsScreen(Settings.ACTION_DATE_SETTINGS) }
        )
        settingsList.addView(
            row(
                getString(R.string.row_usb_debugging),
                getString(if (Hardening.usbDebugging(this)) R.string.state_on else R.string.state_off),
                true,
                if (Hardening.usbDebugging(this)) danger else accent
            ) { openSettingsScreen(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }
        )
        settingsList.addView(
            row(
                getString(R.string.row_wireless_debugging),
                getString(if (Hardening.wirelessDebugging(this)) R.string.state_on else R.string.state_off),
                true,
                if (Hardening.wirelessDebugging(this)) danger else accent
            ) { openSettingsScreen(Settings.ACTION_APPLICATION_DEVELOPMENT_SETTINGS) }
        )
        settingsList.addView(
            row(
                getString(R.string.row_clone_apps),
                getString(R.string.action_now),
                true
            ) { cloneDialog() }
        )
        settingsList.addView(hintText(getString(R.string.hardening_hint)))

        settingsList.addView(section(getString(R.string.section_protection)))
        settingsList.addView(
            row(
                getString(R.string.row_armed),
                when {
                    strict || (armed && Prefs.nightLockOn(this)) -> getString(R.string.state_locked)
                    armed -> getString(R.string.state_on)
                    else -> getString(R.string.sub_off)
                },
                !blocking || !armed || strict,
                when {
                    strict || (armed && Prefs.nightLockOn(this)) -> amber
                    armed -> accent
                    else -> danger
                }
            ) { toggleArm() }
        )
        settingsList.addView(hintText(getString(R.string.armed_hint)))
        settingsList.addView(
            row(
                getString(R.string.row_zone),
                if (strict) getString(R.string.zone_left, Schedule.formatDuration(Prefs.strictRemaining(this)))
                else getString(R.string.action_now),
                armed && !strict,
                if (strict) accent else grey
            ) { zoneDialog() }
        )
        settingsList.addView(
            row(
                getString(R.string.row_free),
                if (Prefs.freeBlocker(this)) getString(R.string.state_on) else getString(R.string.state_off),
                // Enabled while it is on, too - that is how it is switched off.
                armed || Prefs.freeBlocker(this),
                if (Prefs.freeBlocker(this)) accent else grey
            ) { freeBlockerDialog() }
        )
        settingsList.addView(hintText(getString(R.string.free_hint)))

        settingsList.addView(section(getString(R.string.section_statistics)))
        settingsList.addView(
            row(getString(R.string.row_history), getString(R.string.action_now), true) {
                goHistory()
            }
        )

        // Everything that is rarely used is folded away.
        settingsList.addView(
            collapseHeader(
                getString(R.string.section_extra),
                getString(R.string.extra_subtitle),
                extraExpanded
            ) {
                extraExpanded = !extraExpanded
                Prefs.setExtraExpanded(this, extraExpanded)
                refresh()
            }
        )
        if (extraExpanded) {
            settingsList.addView(
                row(getString(R.string.row_test), getString(R.string.action_now), true) { selfTest() }
            )
            settingsList.addView(
                row(getString(R.string.row_export), getString(R.string.action_now), true) { exportConfig() }
            )
            settingsList.addView(
                row(
                    getString(R.string.row_import),
                    getString(R.string.action_now),
                    !cfgLocked && !Prefs.nightLockOn(this)
                ) { importConfig() }
            )
            settingsList.addView(
                row(
                    getString(R.string.row_exit),
                    when {
                        strict -> getString(R.string.exit_strict)
                        blocking -> getString(R.string.exit_locked)
                        Prefs.nightLockOn(this) -> getString(R.string.state_locked)
                        else -> getString(R.string.action_now)
                    },
                    !cfgLocked && !strict && !Prefs.nightLockOn(this)
                ) { exitFlow() }
            )
        }

        // When everything is in place the checklist folds itself into the
        // bottom of the screen.
        if (list.allOk) {
            settingsList.addView(
                collapseHeader(
                    getString(R.string.section_checklist),
                    getString(R.string.checklist_all_ok),
                    checklistExpanded
                ) {
                    checklistExpanded = !checklistExpanded
                    refresh()
                }
            )
            if (checklistExpanded) settingsList.addView(checklistRows(list))
        }
    }

    /** The six rows of the checklist. */
    private fun checklistRows(list: Checklist): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        box.addView(
            row(
                getString(R.string.row_accessibility),
                when {
                    !list.accessibility -> getString(R.string.state_missing)
                    !list.running -> getString(R.string.state_not_running)
                    else -> getString(R.string.state_ok)
                },
                !list.accessibility || !list.running
            ) { openAccessibilitySettings() }
        )
        box.addView(
            row(
                getString(R.string.row_admin),
                if (list.admin) getString(R.string.state_ok) else getString(R.string.state_missing),
                !list.admin
            ) { activateAdmin() }
        )
        box.addView(
            row(
                getString(R.string.row_home),
                if (list.home) getString(R.string.state_ok) else getString(R.string.state_missing),
                !list.home
            ) { openHomeSettings() }
        )
        box.addView(
            row(
                getString(R.string.row_notifications),
                if (list.notifications) getString(R.string.state_ok) else getString(R.string.state_missing),
                !list.notifications
            ) { requestNotifications() }
        )
        box.addView(
            row(
                getString(R.string.row_battery),
                if (list.battery) getString(R.string.state_ok) else getString(R.string.state_missing),
                !list.battery
            ) { requestIgnoreBatteryOptimizations() }
        )
        return box
    }

    // ----------------------------------------------------------------- actions

    private fun toggleArm() {
        if (Prefs.armed(this) && Prefs.strictActive(this)) {
            toast(getString(R.string.exit_strict))
            return
        }
        if (Prefs.armed(this) && Prefs.releaseActive(this)) {
            toast(getString(R.string.release_running_toast))
            return
        }
        if (Prefs.armed(this) && Prefs.nightLockOn(this)) {
            toast(getString(R.string.night_locked_toast))
            return
        }
        if (Prefs.armed(this)) {
            if (Prefs.blockingNow(this)) {
                toast(getString(R.string.exit_locked))
                return
            }
            disarmDialog(false)
            return
        }
        val missing = mutableListOf<String>()
        if (!serviceEnabled()) missing += getString(R.string.row_accessibility)
        if (!adminActive()) missing += getString(R.string.row_admin)
        if (missing.isNotEmpty()) {
            toast(getString(R.string.missing_setup, missing.joinToString(", ")))
            return
        }
        Prefs.setSetupDone(this, true)
        Prefs.setArmed(this, true)
        AdminReceiver.syncSystemSettings(this, admin)
        requestNotifications()
        KeepAliveService.start(this)
        toast(getString(R.string.toast_armed))
        refresh()
    }

    private fun exitFlow() {
        if (Prefs.strictActive(this)) {
            toast(getString(R.string.exit_strict))
            return
        }
        if (Prefs.armed(this) && Prefs.releaseActive(this)) {
            toast(getString(R.string.release_running_toast))
            return
        }
        if (Prefs.freeBlocker(this)) {
            toast(getString(R.string.exit_free))
            return
        }
        if (Prefs.blockingNow(this)) {
            toast(getString(R.string.exit_locked))
            return
        }
        if (Prefs.nightLockOn(this)) {
            toast(getString(R.string.night_locked_toast))
            return
        }
        disarmDialog(true)
    }

    /**
     * The commitment period: the blocker cannot be switched off before it ends
     * and it closes the apps that are off. The duration is chosen on a wheel,
     * from five minutes to seven days.
     */
    private fun zoneDialog() {
        if (Prefs.strictActive(this)) {
            toast(getString(R.string.zone_running_toast))
            return
        }
        if (!Prefs.armed(this)) {
            toast(getString(R.string.free_need_armed))
            return
        }
        val wheel = DurationWheel(this, ZONE_MINUTES, { zoneLabel(it) }, 60)

        val content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(4), 0, 0)
        }
        val value = TextView(this).apply {
            textSize = 28f
            gravity = Gravity.CENTER
            setTextColor(white)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            setPadding(0, dp(10), 0, dp(14))
        }
        content.addView(value)
        wheel.onChange = { m -> value.text = zoneLabel(m) }
        content.addView(wheel.view(this))
        value.text = zoneLabel(wheel.selectedValue())

        // The quick set: the durations that are used most often.
        val presets = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER
            setPadding(0, dp(16), 0, 0)
        }
        for (m in intArrayOf(15, 60, 480, 1440)) {
            presets.addView(
                TextView(this).apply {
                    text = zoneLabel(m)
                    textSize = 13f
                    setTextColor(white)
                    gravity = Gravity.CENTER
                    setPadding(dp(14), dp(10), dp(14), dp(10))
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(20).toFloat()
                        setColor(Color.parseColor("#FF1C1C1C"))
                        setStroke(dp(1), Color.parseColor("#33FFFFFF"))
                    }
                    setOnClickListener {
                        wheel.selectValue(m)
                        value.text = zoneLabel(m)
                    }
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(3), 0, dp(3), 0)
                }
            )
        }
        content.addView(presets)
        content.addView(hintText(getString(R.string.zone_scroll_hint)))

        AlertDialog.Builder(this)
            .setTitle(R.string.zone_title)
            .setView(content)
            .setPositiveButton(R.string.zone_next) { _, _ -> confirmZone(wheel.selectedValue()) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * The one popup before the zone starts. It is there so that nobody locks
     * themselves out by accident.
     */
    private fun confirmZone(minutes: Int) {
        AlertDialog.Builder(this)
            .setTitle(R.string.zone_confirm_title)
            .setMessage(getString(R.string.zone_confirm_text, zoneLabel(minutes)))
            .setPositiveButton(R.string.zone_lock_in) { _, _ ->
                Prefs.startStrict(this, minutes)
                toast(getString(R.string.zone_started, zoneLabel(minutes)))
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * The free blocker: it closes the apps that are off and it has no time
     * limit. It can only be switched on while the blocker is armed.
     */
    private fun freeBlockerDialog() {
        if (Prefs.freeBlocker(this)) {
            AlertDialog.Builder(this)
                .setTitle(R.string.free_off_title)
                .setMessage(R.string.free_off_message)
                .setPositiveButton(R.string.free_off) { _, _ ->
                    Prefs.setFreeBlocker(this, false)
                    toast(getString(R.string.free_stopped))
                    refresh()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }
        if (!Prefs.armed(this)) {
            toast(getString(R.string.free_need_armed))
            return
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.free_title)
            .setMessage(R.string.free_message)
            .setPositiveButton(R.string.free_on) { _, _ ->
                Prefs.setFreeBlocker(this, true)
                toast(getString(R.string.free_started))
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** "15 min", "1h 30m", "2 hours", "1 day". */
    private fun zoneLabel(minutes: Int): String = when {
        minutes < 60 -> getString(R.string.zone_min, minutes)
        minutes == 60 -> getString(R.string.zone_hour)
        minutes < 1440 -> "${minutes / 60}h" + if (minutes % 60 > 0) " ${minutes % 60}m" else ""
        minutes == 1440 -> getString(R.string.zone_day)
        minutes % 1440 == 0 -> getString(R.string.zone_days, minutes / 1440)
        else -> "${minutes / 60}h ${minutes % 60}m"
    }

    /** Checks that the whole chain works, and says what is missing. */
    private fun selfTest() {
        val acc = serviceEnabled()
        val running = BlockerService.connected
        val adm = adminActive()
        val notif = notificationsAllowed()
        val battery = batteryOptimised()
        val home = isHomeApp()

        val lines = StringBuilder()
        fun line(ok: Boolean, text: String) {
            lines.append(if (ok) "✓  " else "✗  ").append(text).append("\n")
        }
        line(acc, getString(R.string.test_accessibility))
        line(running, getString(R.string.test_running))
        line(adm, getString(R.string.test_admin))
        line(notif, getString(R.string.test_notifications))
        line(battery, getString(R.string.test_battery))
        line(home, getString(R.string.test_home))
        val allOk = acc && running && adm && notif && battery && home
        lines.append("\n").append(
            if (allOk) getString(R.string.test_pass) else getString(R.string.test_fail)
        )
        if (!running && acc) lines.append("\n").append(getString(R.string.test_restart_hint))

        AlertDialog.Builder(this)
            .setTitle(R.string.test_title)
            .setMessage(lines.toString())
            .setPositiveButton(R.string.close, null)
            .show()
    }

    private fun pickTime(isStart: Boolean) {
        val cur = if (isStart) Prefs.start(this) else Prefs.end(this)
        TimePickerDialog(this, { _, h, m ->
            val v = h * 60 + m
            val other = if (isStart) Prefs.end(this) else Prefs.start(this)
            if (v == other) {
                toast(getString(R.string.err_same_time))
            } else {
                val ok = if (isStart) Prefs.trySetWindow(this, v, other) else Prefs.trySetWindow(this, other, v)
                if (!ok) {
                    val plan = if (isStart) Weekly.uniform(v, other) else Weekly.uniform(other, v)
                    toast(
                        getString(
                            if (Prefs.leavesRoom(this, plan)) R.string.schedule_stricter_toast
                            else R.string.block_no_room
                        )
                    )
                }
                refresh()
            }
        }, cur / 60, cur % 60, true).show()
    }

    // ----------------------------------------------------------- hardening

    private fun openSettingsScreen(action: String) {
        try {
            startActivity(Intent(action).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_SETTINGS).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK))
            } catch (_: Exception) {
                toast(getString(R.string.err_open_settings))
            }
        }
    }

    /** Clone apps, second space, guest and extra users: explained, because they cannot be detected or switched off by an app. */
    private fun cloneDialog() {
        AlertDialog.Builder(this)
            .setTitle(R.string.clone_title)
            .setMessage(R.string.clone_text)
            .setPositiveButton(R.string.close, null)
            .show()
    }

    // ------------------------------------------------------------------ disarm

    private fun disarmLabel(idx: Int): String = getString(
        intArrayOf(R.string.delay_3h, R.string.delay_6h, R.string.delay_24h, R.string.delay_3d)[Disarm.clamp(idx)]
    )

    /** How long switching the blocker off takes. While armed it can only get longer. */
    private fun disarmDelayDialog() {
        if (Prefs.configLocked(this)) {
            toast(getString(R.string.cfg_locked_toast))
            return
        }
        val labels = Array(Disarm.WAITS_MIN.size) { disarmLabel(it) }
        AlertDialog.Builder(this)
            .setTitle(R.string.disarm_delay_title)
            .setSingleChoiceItems(labels, Prefs.disarmDelayIdx(this)) { d, which ->
                if (Prefs.trySetDisarmDelay(this, which)) {
                    toast(getString(R.string.disarm_delay_saved))
                } else {
                    toast(getString(R.string.disarm_delay_stricter_toast))
                }
                d.dismiss()
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * Switching the blocker off takes time: ask, wait, confirm. Otherwise it
     * could be switched off a minute before the blocked hours begin.
     */
    private fun disarmDialog(openAppInfo: Boolean) {
        val idx = Prefs.disarmDelayIdx(this)
        val label = disarmLabel(idx)

        if (Prefs.disarmRequestAt(this) == 0L) {
            AlertDialog.Builder(this)
                .setTitle(R.string.exit_title)
                .setMessage(getString(R.string.disarm_ask_text, label))
                .setPositiveButton(R.string.release_request) { _, _ ->
                    when (Prefs.requestDisarm(this)) {
                        Prefs.DisarmStart.OK -> toast(getString(R.string.disarm_requested, label))
                        Prefs.DisarmStart.LOCKED -> toast(getString(R.string.exit_locked))
                        Prefs.DisarmStart.NOT_ARMED -> {}
                    }
                    refresh()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }

        val left = Prefs.disarmWaitLeft(this)
        if (left > 0L) {
            AlertDialog.Builder(this)
                .setTitle(R.string.exit_title)
                .setMessage(getString(R.string.disarm_wait_text, Schedule.formatDuration(left)))
                .setPositiveButton(R.string.release_check) { _, _ -> disarmDialog(openAppInfo) }
                .setNegativeButton(R.string.release_cancel) { _, _ ->
                    Prefs.cancelDisarmRequest(this)
                    refresh()
                }
                .show()
            return
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.exit_title)
            .setMessage(R.string.disarm_ready_text)
            .setPositiveButton(R.string.disarm_now) { _, _ ->
                when (Prefs.confirmDisarm(this)) {
                    Prefs.DisarmConfirm.OK -> {
                        KeepAliveService.stop(this)
                        toast(getString(R.string.toast_disarmed))
                        if (openAppInfo) {
                            try {
                                startActivity(
                                    Intent(
                                        Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:$packageName")
                                    )
                                )
                            } catch (_: Exception) {
                            }
                        }
                    }
                    Prefs.DisarmConfirm.LOCKED -> toast(getString(R.string.exit_locked))
                    else -> toast(getString(R.string.disarm_lapsed_toast))
                }
                refresh()
            }
            .setNegativeButton(R.string.release_cancel) { _, _ ->
                Prefs.cancelDisarmRequest(this)
                refresh()
            }
            .show()
    }

    // ------------------------------------------------------- optional features

    private fun dayName(i: Int): String = getString(
        intArrayOf(
            R.string.day_mon, R.string.day_tue, R.string.day_wed, R.string.day_thu,
            R.string.day_fri, R.string.day_sat, R.string.day_sun
        )[i]
    )

    private fun gap(v: View): View {
        (v.layoutParams as? LinearLayout.LayoutParams)?.setMargins(dp(6), 0, 0, 0)
        return v
    }

    private fun pickDayTime(cur: Int, onPick: (Int) -> Unit) {
        TimePickerDialog(this, { _, h, m -> onPick(h * 60 + m) }, cur / 60, cur % 60, true).show()
    }

    /**
     * The weekly schedule: an optional switch, a window for every weekday.
     * While the blocker is armed it can only get stricter, like the daily window.
     */
    private fun weeklyDialog() {
        if (Prefs.configLocked(this)) {
            toast(getString(R.string.cfg_locked_toast))
            return
        }
        var useWeekly = Prefs.weeklyOn(this)
        val plan = Prefs.weeklyPlan(this)
        val on = BooleanArray(Weekly.DAYS) { plan.days[it].on }
        val st = IntArray(Weekly.DAYS) { plan.days[it].start }
        val en = IntArray(Weekly.DAYS) { plan.days[it].end }

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 12, 28, 12)
        }
        box.addView(hintText(getString(R.string.weekly_hint)))

        val toggle = badge("", grey)
        fun paintToggle() {
            toggle.text = getString(if (useWeekly) R.string.state_on else R.string.state_off)
            toggle.setTextColor(if (useWeekly) accent else grey)
        }
        toggle.setOnClickListener { useWeekly = !useWeekly; paintToggle() }
        paintToggle()
        val head = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, dp(6), 0, dp(10))
        }
        head.addView(
            TextView(this).apply {
                text = getString(R.string.weekly_use)
                textSize = 15f
                setTextColor(white)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        head.addView(toggle)
        box.addView(head)

        for (i in 0 until Weekly.DAYS) {
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(6))
            }
            line.addView(
                TextView(this).apply {
                    text = dayName(i)
                    textSize = 15f
                    setTextColor(white)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            val dayBadge = badge("", grey)
            val sBadge = badge("", white)
            val eBadge = badge("", white)
            fun paint() {
                dayBadge.text = getString(if (on[i]) R.string.state_on else R.string.state_off)
                dayBadge.setTextColor(if (on[i]) accent else grey)
                sBadge.text = Schedule.format(st[i])
                eBadge.text = Schedule.format(en[i])
                sBadge.alpha = if (on[i]) 1f else 0.4f
                eBadge.alpha = if (on[i]) 1f else 0.4f
            }
            dayBadge.setOnClickListener { on[i] = !on[i]; paint() }
            sBadge.setOnClickListener {
                pickDayTime(st[i]) { v ->
                    if (v == en[i]) toast(getString(R.string.err_same_time)) else { st[i] = v; paint() }
                }
            }
            eBadge.setOnClickListener {
                pickDayTime(en[i]) { v ->
                    if (v == st[i]) toast(getString(R.string.err_same_time)) else { en[i] = v; paint() }
                }
            }
            paint()
            line.addView(dayBadge)
            line.addView(gap(sBadge))
            line.addView(gap(eBadge))
            box.addView(line)
        }

        AlertDialog.Builder(this)
            .setTitle(R.string.weekly_title)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ ->
                val newPlan = Weekly.Plan(List(Weekly.DAYS) { Weekly.Day(on[it], st[it], en[it]) })
                if (Prefs.trySetWeekly(this, useWeekly, newPlan)) {
                    toast(getString(R.string.weekly_saved))
                } else {
                    val next = if (useWeekly) newPlan
                    else Weekly.uniform(Prefs.start(this), Prefs.end(this))
                    toast(
                        getString(
                            if (Prefs.leavesRoom(this, next)) R.string.schedule_stricter_toast
                            else R.string.block_no_room
                        )
                    )
                }
                lastHomeKey = ""
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /**
     * The settings of the emergency release: on/off, how often, for how long,
     * how strict. While the blocker is armed they can only get stricter.
     */
    private fun releaseSettingsDialog() {
        if (Prefs.configLocked(this)) {
            toast(getString(R.string.cfg_locked_toast))
            return
        }
        val cur = Prefs.releaseConfig(this)
        var enabled = cur.enabled
        var perIdx = Release.PER_WEEK.indexOf(cur.perWeek).coerceAtLeast(0)
        var perDayIdx = Release.PER_DAY.indexOf(Prefs.releasePerDay(this)).coerceAtLeast(0)
        var minIdx = Release.MINUTES.indexOf(cur.minutes).coerceAtLeast(0)
        var strict = cur.strictness.ordinal
        val strictLabels = intArrayOf(R.string.strict_gentle, R.string.strict_standard, R.string.strict_strict)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 12, 28, 12)
        }
        box.addView(hintText(getString(R.string.release_hint)))

        fun setting(title: String, value: () -> String, color: () -> Int, tap: () -> Unit) {
            val line = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            line.addView(
                TextView(this).apply {
                    text = title
                    textSize = 15f
                    setTextColor(white)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            val b = badge(value(), color())
            b.setOnClickListener {
                tap()
                b.text = value()
                b.setTextColor(color())
            }
            line.addView(b)
            box.addView(line)
        }

        setting(
            getString(R.string.release_set_on),
            { getString(if (enabled) R.string.state_on else R.string.state_off) },
            { if (enabled) accent else grey }
        ) { enabled = !enabled }
        setting(
            getString(R.string.release_set_freq),
            { getString(R.string.release_per_week, Release.PER_WEEK[perIdx]) },
            { white }
        ) { perIdx = (perIdx + 1) % Release.PER_WEEK.size }
        setting(
            getString(R.string.release_set_per_day),
            { getString(R.string.release_per_day, Release.PER_DAY[perDayIdx]) },
            { white }
        ) { perDayIdx = (perDayIdx + 1) % Release.PER_DAY.size }
        setting(
            getString(R.string.release_set_len),
            { getString(R.string.zone_min, Release.MINUTES[minIdx]) },
            { white }
        ) { minIdx = (minIdx + 1) % Release.MINUTES.size }
        setting(
            getString(R.string.release_set_strict),
            { getString(strictLabels[strict]) },
            { white }
        ) { strict = (strict + 1) % strictLabels.size }

        AlertDialog.Builder(this)
            .setTitle(R.string.release_cfg_title)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save) { _, _ ->
                val n = Release.Config(
                    enabled,
                    Release.PER_WEEK[perIdx],
                    Release.MINUTES[minIdx],
                    Release.Strictness.values()[strict]
                )
                if (Prefs.trySetReleaseConfig(this, n)) {
                    Prefs.setReleasePerDay(this, Release.PER_DAY[perDayIdx])
                    toast(getString(R.string.release_cfg_saved))
                } else {
                    toast(getString(R.string.release_cfg_stricter_toast))
                }
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** The emergency release: ask, wait, confirm. Only a scheduled block can be released. */
    private fun releaseDialog() {
        val cfg = Prefs.releaseConfig(this)
        if (!cfg.enabled) {
            toast(getString(R.string.release_off_toast))
            return
        }
        val wait = (Release.waitMs(cfg.strictness) / 60_000L).toInt()

        if (Prefs.releaseActive(this)) {
            AlertDialog.Builder(this)
                .setTitle(R.string.release_title)
                .setMessage(
                    getString(R.string.release_active_text, Schedule.formatDuration(Prefs.releaseRemaining(this)))
                )
                .setPositiveButton(R.string.close, null)
                .show()
            return
        }

        if (Prefs.releaseRequestAt(this) == 0L) {
            val reason = EditText(this).apply {
                hint = getString(R.string.release_reason_hint)
                setTextColor(white)
                setHintTextColor(grey)
                setSingleLine(true)
            }
            val askBox = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(48, 16, 48, 0)
            }
            askBox.addView(
                hintText(
                    getString(
                        R.string.release_ask_text,
                        Prefs.releaseUsesLeft(this), cfg.perWeek, wait, cfg.minutes
                    )
                )
            )
            askBox.addView(
                hintText(
                    getString(
                        R.string.release_ask_today,
                        Prefs.releaseUsesLeftToday(this), Prefs.releasePerDay(this)
                    )
                )
            )
            askBox.addView(reason)
            AlertDialog.Builder(this)
                .setTitle(R.string.release_title)
                .setView(askBox)
                .setPositiveButton(R.string.release_request) { _, _ ->
                    Prefs.setReleaseRequestReason(this, reason.text.toString())
                    when (Prefs.requestRelease(this)) {
                        Prefs.ReleaseStart.OK -> {
                            toast(getString(R.string.release_requested, wait))
                            refresh()
                        }
                        Prefs.ReleaseStart.ZONE -> toast(getString(R.string.release_zone_toast))
                        Prefs.ReleaseStart.NIGHT -> toast(getString(R.string.night_release_toast))
                        Prefs.ReleaseStart.NO_USES -> toast(getString(R.string.release_no_uses_toast))
                        Prefs.ReleaseStart.NO_USES_TODAY -> toast(getString(R.string.release_no_uses_today_toast))
                        Prefs.ReleaseStart.ACTIVE -> toast(getString(R.string.release_running_toast))
                        Prefs.ReleaseStart.DISABLED -> toast(getString(R.string.release_off_toast))
                        Prefs.ReleaseStart.NOTHING -> toast(getString(R.string.release_nothing_toast))
                    }
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }

        val left = Prefs.releaseWaitLeft(this)
        if (left > 0L) {
            AlertDialog.Builder(this)
                .setTitle(R.string.release_title)
                .setMessage(getString(R.string.release_wait_text, Schedule.formatDuration(left)))
                .setPositiveButton(R.string.release_check) { _, _ -> releaseDialog() }
                .setNegativeButton(R.string.release_cancel) { _, _ ->
                    Prefs.cancelReleaseRequest(this)
                    refresh()
                }
                .show()
            return
        }

        // The wait is over: confirm, with the phrase when the strictness asks for it.
        val needsPhrase = Release.needsPhrase(cfg.strictness)
        val phraseWord = getString(R.string.release_phrase)
        val input = EditText(this).apply {
            hint = phraseWord
            setTextColor(white)
            setHintTextColor(grey)
            setSingleLine(true)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(48, 16, 48, 0)
        }
        box.addView(
            hintText(
                if (needsPhrase) getString(R.string.release_ready_phrase, cfg.minutes, phraseWord)
                else getString(R.string.release_ready_text, cfg.minutes)
            )
        )
        if (needsPhrase) box.addView(input)
        AlertDialog.Builder(this)
            .setTitle(R.string.release_title)
            .setView(box)
            .setPositiveButton(R.string.release_now) { _, _ ->
                if (needsPhrase && !input.text.toString().trim().equals(phraseWord, ignoreCase = true)) {
                    toast(getString(R.string.release_bad_phrase))
                    return@setPositiveButton
                }
                when (Prefs.confirmRelease(this)) {
                    Prefs.ReleaseConfirm.OK -> {
                        toast(getString(R.string.release_started, cfg.minutes))
                        lastHomeKey = ""
                        refresh()
                    }
                    Prefs.ReleaseConfirm.LAPSED -> toast(getString(R.string.release_lapsed_toast))
                    Prefs.ReleaseConfirm.NO_USES -> toast(getString(R.string.release_no_uses_toast))
                    Prefs.ReleaseConfirm.NO_USES_TODAY -> toast(getString(R.string.release_no_uses_today_toast))
                    Prefs.ReleaseConfirm.NOTHING -> toast(getString(R.string.release_nothing_toast))
                    Prefs.ReleaseConfirm.NIGHT -> toast(getString(R.string.night_release_toast))
                    else -> toast(getString(R.string.release_lapsed_toast))
                }
                refresh()
            }
            .setNegativeButton(R.string.release_cancel) { _, _ ->
                Prefs.cancelReleaseRequest(this)
                refresh()
            }
            .show()
    }

    /**
     * The rule picker: every app with one switch - On or Off.
     *
     * On means the app works at all times and stays on the home screen. Off
     * means it is closed while the blocked hours run and hidden from the home
     * screen. The phone, the keyboard, the launcher, the alarm app and the
     * emergency apps are always on and cannot be switched off.
     */
    private fun pickRules() {
        val apps = AllowList.allApps(this)
        val on = HashSet(Prefs.ruleOn(this))
        val originalOn = HashSet(on)
        val running = Prefs.configLocked(this)
        val nightLocked = Prefs.nightLockOn(this)
        val locked = running || nightLocked
        val mandatory = AllowList.mandatory(this)

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rows = ArrayList<Pair<View, String>>()

        for (app in apps) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(36, 10, 28, 10)
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(AppIcons.tile(this, app.label, app.color, dp(38)))
            val name = TextView(this).apply {
                text = app.label
                textSize = 15f
                setTextColor(white)
                setPadding(20, 0, 12, 0)
                maxLines = 1
            }
            row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val state = badge("", grey)
            state.setOnClickListener {
                if (app.pkg in mandatory) {
                    toast(getString(R.string.rule_mandatory_toast))
                    return@setOnClickListener
                }
                if (on.contains(app.pkg)) {
                    on.remove(app.pkg)
                } else {
                    // During a block an app that is off stays off. Only an app
                    // that was on when this list was opened can be put back
                    // (undo before saving).
                    if (locked && app.pkg !in originalOn) {
                        toast(getString(if (running) R.string.rule_locked_toast else R.string.night_locked_toast))
                        return@setOnClickListener
                    }
                    on.add(app.pkg)
                }
                paintRule(state, app.pkg, on, mandatory)
            }
            row.addView(state)
            list.addView(row)
            rows.add(row to "${app.label}\n${app.pkg}")
            paintRule(state, app.pkg, on, mandatory)
        }

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(
            hintText(
                getString(
                    when {
                        running -> R.string.rules_hint_locked
                        nightLocked -> R.string.rules_hint_night
                        else -> R.string.rules_hint
                    }
                )
            )
        )
        content.addView(searchField(getString(R.string.search_apps)) { q -> filterRows(rows, q) })
        content.addView(
            ScrollView(this).apply {
                isFillViewport = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(420)
                )
                addView(list)
            }
        )

        AlertDialog.Builder(this)
            .setTitle(R.string.rules_title)
            .setView(content)
            .setPositiveButton(R.string.save) { _, _ ->
                Prefs.setRuleOn(this, on)
                lastHomeKey = ""
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun paintRule(
        state: TextView,
        pkg: String,
        on: Set<String>,
        mandatory: Set<String>
    ) {
        val isOn = on.contains(pkg) || mandatory.contains(pkg)
        state.text = getString(if (isOn) R.string.rule_on else R.string.rule_off)
        state.setTextColor(if (isOn) accent else grey)
    }

    /** Apps that must stay usable in an emergency. */
    private fun pickEmergency() {
        val apps = AllowList.allApps(this)
        val sel = HashSet(Prefs.emergency(this))
        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rows = ArrayList<Pair<View, String>>()

        for (app in apps) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(36, 10, 28, 10)
                gravity = Gravity.CENTER_VERTICAL
                isClickable = true
            }
            row.addView(AppIcons.tile(this, app.label, app.color, dp(38)))
            val name = TextView(this).apply {
                text = app.label
                textSize = 15f
                setTextColor(white)
                setPadding(20, 0, 12, 0)
                maxLines = 1
            }
            row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val mark = TextView(this).apply {
                textSize = 18f
                setTextColor(grey)
                gravity = Gravity.CENTER
                setPadding(dp(16), 0, dp(6), 0)
            }
            row.addView(mark)
            list.addView(row)
            rows.add(row to "${app.label}\n${app.pkg}")
            paintEmergency(mark, app.pkg, sel)
            row.setOnClickListener {
                if (sel.contains(app.pkg)) sel.remove(app.pkg)
                else if (Prefs.nightLockOn(this) && app.pkg !in Prefs.emergency(this)) {
                    toast(getString(R.string.night_locked_toast))
                } else sel.add(app.pkg)
                paintEmergency(mark, app.pkg, sel)
            }
        }

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(hintText(getString(R.string.emergency_hint)))
        content.addView(searchField(getString(R.string.search_apps)) { q -> filterRows(rows, q) })
        content.addView(
            ScrollView(this).apply {
                isFillViewport = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(420)
                )
                addView(list)
            }
        )

        AlertDialog.Builder(this)
            .setTitle(R.string.emergency_title)
            .setView(content)
            .setPositiveButton(R.string.save) { _, _ ->
                Prefs.setEmergency(this, sel)
                refresh()
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    private fun paintEmergency(mark: TextView, pkg: String, sel: Set<String>) {
        if (sel.contains(pkg)) {
            mark.text = "✓"
            mark.setTextColor(accent)
        } else {
            mark.text = ""
            mark.setTextColor(grey)
        }
    }

    /**
     * The group editor.
     *
     * The groups only matter while the blocker is not working - then the home
     * screen sorts the apps into them.
     */
    private fun pickGroups() {
        val apps = AllowList.allApps(this)
        val groups = LinkedHashMap(Prefs.groups(this))

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val scroll = ScrollView(this).apply {
            isFillViewport = true
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(420)
            )
            addView(list)
        }
        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(hintText(getString(R.string.groups_hint)))
        content.addView(
            searchField(getString(R.string.search_apps)) { q ->
                list.tag = q
                filterGroupList(list)
            }
        )
        content.addView(scroll)
        content.addView(
            TextView(this).apply {
                text = getString(R.string.group_new_button)
                textSize = 15f
                setTextColor(accent)
                setPadding(40, 18, 40, 18)
                isClickable = true
                setOnClickListener { newGroupDialog(groups, apps, list) }
            }
        )

        renderGroupList(list, groups, apps)

        val dialog = AlertDialog.Builder(this)
            .setTitle(R.string.groups_title)
            .setView(content)
            .setPositiveButton(R.string.close, null)
            .create()
        dialog.setOnDismissListener {
            lastHomeKey = ""
            refresh()
        }
        dialog.show()
    }

    /** Draws the groups and the apps that are in none. */
    private fun renderGroupList(
        list: LinearLayout,
        groups: MutableMap<String, Set<String>>,
        apps: List<AllowList.App>
    ) {
        list.removeAllViews()
        val used = HashSet<String>()
        for ((name, pkgs) in groups) {
            if (pkgs.isEmpty()) continue
            used.addAll(pkgs)
            list.addView(groupHeader(name, pkgs.size))
            for (pkg in pkgs) {
                val app = apps.firstOrNull { it.pkg == pkg }
                list.addView(
                    groupAppRow(app?.label ?: pkg, app?.color ?: AppIcons.colorFor(pkg)) {
                        moveApp(pkg, groups, apps, list)
                    }.apply { tag = "${app?.label ?: pkg}\n$pkg" }
                )
            }
        }
        val free = apps.filter { it.pkg !in used }
        if (free.isNotEmpty()) {
            list.addView(groupHeader(getString(R.string.group_ungrouped), free.size))
            for (a in free) {
                list.addView(
                    groupAppRow(a.label, a.color) { moveApp(a.pkg, groups, apps, list) }
                        .apply { tag = "${a.label}\n${a.pkg}" }
                )
            }
        }
        filterGroupList(list)
    }

    /**
     * Applies the search to the group editor. App rows carry "name, package" as
     * their tag; a group header stays while one of its apps matches.
     */
    private fun filterGroupList(list: LinearLayout) {
        val q = (list.tag as? String).orEmpty().trim().lowercase()
        var matchBelow = false
        for (i in list.childCount - 1 downTo 0) {
            val v = list.getChildAt(i)
            val key = v.tag as? String
            val show = if (key != null) {
                val match = q.isEmpty() || key.lowercase().contains(q)
                matchBelow = matchBelow || match
                match
            } else {
                val any = q.isEmpty() || matchBelow
                matchBelow = false
                any
            }
            v.visibility = if (show) View.VISIBLE else View.GONE
        }
    }

    /** One app inside the group editor. */
    private fun groupAppRow(label: String, color: Int, onClick: () -> Unit): View {
        val row = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(36, 8, 28, 8)
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setOnClickListener { onClick() }
        }
        row.addView(AppIcons.tile(this, label, color, dp(34)))
        val name = TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(white)
            setPadding(18, 0, 0, 0)
            maxLines = 1
        }
        row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        return row
    }

    /** Moves an app into another group, or out of its group. */
    private fun moveApp(
        pkg: String,
        groups: MutableMap<String, Set<String>>,
        apps: List<AllowList.App>,
        list: LinearLayout
    ) {
        val label = apps.firstOrNull { it.pkg == pkg }?.label ?: pkg
        val names = groups.keys.toList()
        val inGroup = names.any { pkg in (groups[it] ?: emptySet()) }
        val options = ArrayList<String>()
        options.addAll(names)
        options.add(getString(R.string.group_new))
        if (inGroup) options.add(getString(R.string.group_remove))

        AlertDialog.Builder(this)
            .setTitle(label)
            .setItems(options.toTypedArray()) { _, which ->
                when {
                    which < names.size -> {
                        val target = names[which]
                        val updated = LinkedHashMap<String, Set<String>>()
                        for ((n, pkgs) in groups) updated[n] = pkgs - pkg
                        updated[target] = (updated[target] ?: emptySet()) + pkg
                        groups.clear()
                        groups.putAll(updated)
                        Prefs.setGroups(this, groups)
                    }

                    which == names.size -> newGroupDialog(groups, apps, list)

                    else -> {
                        val updated = LinkedHashMap<String, Set<String>>()
                        for ((n, pkgs) in groups) updated[n] = pkgs - pkg
                        groups.clear()
                        groups.putAll(updated)
                        Prefs.setGroups(this, groups)
                    }
                }
                renderGroupList(list, groups, apps)
            }
            .show()
    }

    /** Asks for the name of a new group. */
    private fun newGroupDialog(
        groups: MutableMap<String, Set<String>>,
        apps: List<AllowList.App>,
        list: LinearLayout
    ) {
        val input = EditText(this).apply {
            setHint(getString(R.string.group_new_hint))
            setTextColor(white)
            setHintTextColor(grey)
            setSingleLine(true)
        }
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 0, 40, 0)
            addView(input)
        }
        AlertDialog.Builder(this)
            .setTitle(R.string.group_new)
            .setView(box)
            .setPositiveButton(R.string.save) { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) {
                    groups[name] = emptySet()
                    Prefs.setGroups(this, groups)
                }
            }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    /** Hides the rows that do not match the search. */
    private fun filterRows(rows: List<Pair<View, String>>, query: String) {
        val q = query.trim().lowercase()
        for ((view, label) in rows) {
            view.visibility = if (q.isEmpty() || label.lowercase().contains(q)) {
                View.VISIBLE
            } else {
                View.GONE
            }
        }
    }

    // ------------------------------------------------------- strict night mode

    private fun addNightRow(armed: Boolean) {
        val on = Prefs.nightLockOn(this)
        val st = Prefs.nightStatus(this)
        val left = Schedule.formatDuration(st.leftMs)
        settingsList.addView(
            row(
                getString(R.string.row_night),
                when {
                    !on -> getString(R.string.state_off)
                    st.phase == NightLock.Phase.WAITING -> getString(R.string.night_unlock_in, left)
                    st.phase == NightLock.Phase.READY -> getString(R.string.night_ready)
                    else -> getString(R.string.state_on)
                },
                on || armed,
                when {
                    !on -> grey
                    st.phase == NightLock.Phase.NONE -> accent
                    else -> amber
                }
            ) { nightDialog() }
        )
        val status = when (st.phase) {
            NightLock.Phase.WAITING -> getString(R.string.night_wait_line, left)
            NightLock.Phase.READY -> getString(R.string.night_ready_line, left)
            else -> null
        }
        if (status != null && on) {
            settingsList.addView((hintText(status) as TextView).apply { setTextColor(amber) })
        }
        settingsList.addView(hintText(getString(R.string.night_hint)))
    }

    private fun nightDialog() {
        val builder = AlertDialog.Builder(this).setTitle(R.string.row_night)

        if (!Prefs.nightLockOn(this)) {
            if (!Prefs.armed(this)) {
                toast(getString(R.string.free_need_armed))
                return
            }
            builder.setMessage(R.string.night_on_text)
                .setPositiveButton(R.string.night_turn_on) { _, _ ->
                    if (Prefs.enableNightLock(this)) toast(getString(R.string.night_started))
                    refresh()
                }
                .setNegativeButton(R.string.cancel, null)
                .show()
            return
        }

        val st = Prefs.nightStatus(this)
        val left = Schedule.formatDuration(st.leftMs)
        val cancelRequest = android.content.DialogInterface.OnClickListener { _, _ ->
            Prefs.cancelNightUnlock(this)
            refresh()
        }
        when (st.phase) {
            NightLock.Phase.WAITING -> builder.setMessage(getString(R.string.night_wait_text, left))
                .setPositiveButton(R.string.close, null)
                .setNegativeButton(R.string.release_cancel, cancelRequest)
            NightLock.Phase.READY -> builder.setMessage(getString(R.string.night_ready_text, left))
                .setPositiveButton(R.string.night_turn_off) { _, _ ->
                    toast(
                        getString(
                            if (Prefs.confirmNightUnlock(this)) R.string.night_stopped
                            else R.string.release_lapsed_toast
                        )
                    )
                    refresh()
                }
                .setNegativeButton(R.string.release_cancel, cancelRequest)
            else -> builder.setMessage(R.string.night_ask_text)
                .setPositiveButton(R.string.night_request) { _, _ ->
                    Prefs.requestNightUnlock(this)
                    refresh()
                }
                .setNegativeButton(R.string.cancel, null)
        }
        builder.show()
    }

    // ------------------------------------------------------------ extra blocks

    private fun blockToast(r: Prefs.BlockChange) = toast(
        getString(
            when (r) {
                Prefs.BlockChange.OK -> R.string.block_saved
                Prefs.BlockChange.LOCKED -> R.string.cfg_locked_toast
                Prefs.BlockChange.INVALID -> R.string.block_invalid
                Prefs.BlockChange.LOOSER -> R.string.block_stricter_toast
                Prefs.BlockChange.NO_ROOM -> R.string.block_no_room
            }
        )
    )

    /** Creates a block ([old] is null) or edits one. */
    private fun editBlock(old: ExtraBlock?) {
        if (Prefs.configLocked(this)) {
            toast(getString(R.string.cfg_locked_toast))
            return
        }
        val armed = Prefs.armed(this)
        var enabled = old?.enabled ?: true
        var days = old?.days ?: ExtraBlock.ALL_DAYS
        var start = old?.start ?: (9 * 60)
        var end = old?.end ?: (17 * 60)
        var apps: Set<String> = old?.on ?: Prefs.ruleOn(this)

        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(36, 12, 28, 12)
        }
        val name = EditText(this).apply {
            setHint(getString(R.string.block_name_hint))
            setText(old?.name ?: "")
            setTextColor(white)
            setHintTextColor(grey)
            setSingleLine(true)
        }
        box.addView(name)

        fun line(title: String, control: View) {
            val l = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
            }
            l.addView(
                TextView(this).apply {
                    text = title
                    textSize = 15f
                    setTextColor(white)
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
            )
            l.addView(control)
            box.addView(l)
        }

        val active = badge("", grey)
        fun paintActive() {
            active.text = getString(if (enabled) R.string.state_on else R.string.state_off)
            active.setTextColor(if (enabled) accent else grey)
        }
        active.setOnClickListener { enabled = !enabled; paintActive() }
        paintActive()
        line(getString(R.string.block_active), active)

        val from = badge(Schedule.format(start), white)
        from.setOnClickListener {
            pickDayTime(start) { v -> start = v; from.text = Schedule.format(v) }
        }
        line(getString(R.string.row_start), from)

        val until = badge(Schedule.format(end), white)
        until.setOnClickListener {
            pickDayTime(end) { v -> end = v; until.text = Schedule.format(v) }
        }
        line(getString(R.string.row_end), until)

        val week = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, dp(8))
        }
        for (i in 0 until Weekly.DAYS) {
            val day = badge(dayName(i).take(2), grey).apply { setPadding(0, dp(9), 0, dp(9)) }
            fun paint() {
                day.setTextColor(if (days and (1 shl i) != 0) accent else grey)
                day.alpha = if (days and (1 shl i) != 0) 1f else 0.45f
            }
            day.setOnClickListener { days = days xor (1 shl i); paint() }
            paint()
            week.addView(
                day,
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                }
            )
        }
        box.addView(week)

        val count = badge(getString(R.string.count_apps, apps.size), accent)
        count.setOnClickListener {
            // Armed: nothing may come on that the saved block keeps closed.
            pickBlockApps(apps, if (armed && old != null && old.enabled) old.on else null) {
                apps = it
                count.text = getString(R.string.count_apps, it.size)
            }
        }
        line(getString(R.string.row_always), count)
        box.addView(hintText(getString(R.string.block_hint)))

        val builder = AlertDialog.Builder(this)
            .setTitle(if (old == null) R.string.block_new_title else R.string.block_edit_title)
            .setView(ScrollView(this).apply { addView(box) })
            .setPositiveButton(R.string.save, null)
            .setNegativeButton(R.string.cancel, null)
        if (old != null) builder.setNeutralButton(R.string.block_delete, null)
        val dialog = builder.create()
        dialog.show()

        fun done(r: Prefs.BlockChange) {
            blockToast(r)
            // A refused or incomplete block stays open, so nothing typed is lost.
            if (r == Prefs.BlockChange.OK) {
                dialog.dismiss()
                lastHomeKey = ""
                refresh()
            }
        }

        dialog.getButton(AlertDialog.BUTTON_POSITIVE).setOnClickListener {
            val block = ExtraBlock(
                old?.id ?: System.currentTimeMillis(),
                name.text.toString().trim().ifEmpty { getString(R.string.block_default_name) },
                enabled, days, start, end, apps
            )
            // While armed there is no easy way back, so ask first.
            val irreversible = armed && block.enabled && block.isValid() &&
                (old == null || block.copy(name = old.name) != old)
            if (irreversible) {
                AlertDialog.Builder(this)
                    .setTitle(R.string.block_confirm_title)
                    .setMessage(R.string.block_confirm_text)
                    .setPositiveButton(R.string.save) { _, _ -> done(Prefs.trySaveExtraBlock(this, block)) }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            } else {
                done(Prefs.trySaveExtraBlock(this, block))
            }
        }

        if (old != null) {
            dialog.getButton(AlertDialog.BUTTON_NEUTRAL).setOnClickListener {
                AlertDialog.Builder(this)
                    .setTitle(R.string.block_delete)
                    .setMessage(getString(R.string.block_delete_text, old.name))
                    .setPositiveButton(R.string.block_delete) { _, _ ->
                        val r = Prefs.tryDeleteExtraBlock(this, old.id)
                        if (r == Prefs.BlockChange.OK) {
                            dialog.dismiss()
                            lastHomeKey = ""
                            refresh()
                        } else {
                            blockToast(r)
                        }
                    }
                    .setNegativeButton(R.string.cancel, null)
                    .show()
            }
        }
    }

    /**
     * The apps that stay on during one block. With a [limit] only the apps in it
     * can be switched on.
     */
    private fun pickBlockApps(current: Set<String>, limit: Set<String>?, onSave: (Set<String>) -> Unit) {
        val apps = AllowList.allApps(this)
        val on = HashSet(current)
        val mandatory = AllowList.mandatory(this)

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val rows = ArrayList<Pair<View, String>>()

        for (app in apps) {
            val row = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                setPadding(36, 10, 28, 10)
                gravity = Gravity.CENTER_VERTICAL
            }
            row.addView(AppIcons.tile(this, app.label, app.color, dp(38)))
            val name = TextView(this).apply {
                text = app.label
                textSize = 15f
                setTextColor(white)
                setPadding(20, 0, 12, 0)
                maxLines = 1
            }
            row.addView(name, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            val state = badge("", grey)
            state.setOnClickListener {
                if (app.pkg in mandatory) {
                    toast(getString(R.string.rule_mandatory_toast))
                    return@setOnClickListener
                }
                if (app.pkg in on) {
                    on.remove(app.pkg)
                } else {
                    if (limit != null && app.pkg !in limit) {
                        toast(getString(R.string.block_stricter_toast))
                        return@setOnClickListener
                    }
                    on.add(app.pkg)
                }
                paintRule(state, app.pkg, on, mandatory)
            }
            row.addView(state)
            list.addView(row)
            rows.add(row to "${app.label}\n${app.pkg}")
            paintRule(state, app.pkg, on, mandatory)
        }

        val content = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        content.addView(hintText(getString(R.string.rules_hint)))
        content.addView(searchField(getString(R.string.search_apps)) { q -> filterRows(rows, q) })
        content.addView(
            ScrollView(this).apply {
                isFillViewport = true
                layoutParams = LinearLayout.LayoutParams(
                    LinearLayout.LayoutParams.MATCH_PARENT,
                    dp(420)
                )
                addView(list)
            }
        )

        AlertDialog.Builder(this)
            .setTitle(R.string.row_always)
            .setView(content)
            .setPositiveButton(R.string.save) { _, _ -> onSave(on) }
            .setNegativeButton(R.string.cancel, null)
            .show()
    }

    // ---------------------------------------------------------------- history

    private fun buildHistory() {
        historyList.removeAllViews()

        val cal = Calendar.getInstance()
        val keys = Stats.nightKeys(35, cal)
        val kept = Prefs.kept(this)
        val uptime = Prefs.uptime(this)
        val usage = Prefs.usage(this)
        val days = Stats.days(keys, kept, uptime, usage)
        val totals = Stats.totalsOf(days)
        val inProgress = Prefs.blockingNow(this)
        val streak = Stats.currentStreak(kept, keys, inProgress)
        val best = Stats.bestStreak(kept)

        historyList.addView(section(getString(R.string.history_title)))
        historyList.addView(linkRow(getString(R.string.action_back)) { goSettings() })

        if (totals.kept == 0 && totals.minutes == 0 && days.none { it.used.isNotEmpty() }) {
            historyList.addView(
                emptyState(
                    getString(R.string.history_empty_title),
                    getString(R.string.history_empty_text)
                ) { goSettings() }
            )
            return
        }

        // ---- the two numbers that matter
        historyList.addView(
            statPair(
                getString(R.string.history_streak),
                if (streak > 0) getString(R.string.days_format, streak) else getString(R.string.no_streak),
                getString(R.string.history_success),
                getString(R.string.percent_format, totals.success)
            )
        )

        // ---- the numbers of the period
        historyList.addView(section(getString(R.string.history_period)))
        historyList.addView(
            statRow(getString(R.string.history_nights_kept), getString(R.string.kept_of, totals.kept, totals.nights))
        )
        historyList.addView(
            statRow(getString(R.string.history_best_streak), getString(R.string.days_format, best))
        )
        historyList.addView(
            statRow(
                getString(R.string.history_guarded),
                Schedule.formatDuration(totals.minutes * 60_000L)
            )
        )
        historyList.addView(
            statRow(getString(R.string.history_clock_edits), Prefs.total(this, "clockEdits").toString())
        )
        historyList.addView(
            statRow(getString(R.string.history_releases), Prefs.total(this, "releases").toString())
        )
        historyList.addView(
            statRow(
                getString(R.string.history_per_night),
                Schedule.formatDuration(totals.averageMinutes * 60_000L)
            )
        )

        // ---- the map of the last five weeks
        historyList.addView(section(getString(R.string.history_map)))
        historyList.addView(heatMap(days))
        historyList.addView(hintText(getString(R.string.history_map_hint)))

        // ---- the chart of the last 14 nights
        historyList.addView(section(getString(R.string.history_chart)))
        historyList.addView(barChart(days.take(14).reversed()))
        historyList.addView(hintText(getString(R.string.history_chart_hint)))

        // ---- what was used, day by day
        val used = days.filter { it.used.isNotEmpty() }.take(14)
        if (used.isNotEmpty()) {
            historyList.addView(section(getString(R.string.history_used)))
            for (d in used) historyList.addView(usageRow(d))
        }
    }

    /**
     * The map of the last five weeks: one square per day, the brighter the
     * longer the blocker guarded that night.
     */
    private fun heatMap(days: List<Stats.Day>): View {
        val max = days.maxOfOrNull { it.minutes } ?: 0
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(40, 10, 40, 10)
        }
        // The oldest day is on the left, the newest on the right.
        val ordered = days.reversed().toMutableList()
        val pad = (7 - ordered.size % 7) % 7
        for (i in 0 until pad) ordered.add(0, Stats.Day("", 0, false, emptyList()))

        for (week in ordered.chunked(7)) {
            val col = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
            for (d in week) {
                val level = if (d.kept) Stats.level(d.minutes, max) else 0
                col.addView(
                    View(this).apply {
                        background = GradientDrawable().apply {
                            shape = GradientDrawable.RECTANGLE
                            cornerRadius = dp(3).toFloat()
                            setColor(
                                when (level) {
                                    0 -> Color.parseColor("#FF161616")
                                    1 -> Color.parseColor("#FF00361C")
                                    2 -> Color.parseColor("#FF006B36")
                                    3 -> Color.parseColor("#FF00A651")
                                    else -> Color.parseColor("#FF00E676")
                                }
                            )
                        }
                        layoutParams = LinearLayout.LayoutParams(dp(15), dp(15)).apply {
                            bottomMargin = dp(3)
                        }
                    }
                )
            }
            box.addView(col, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        return box
    }

    /** One day with the apps that were used. */
    private fun usageRow(d: Stats.Day): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(40, 14, 40, 6)
            gravity = Gravity.CENTER_VERTICAL
        }
        line.addView(TextView(this).apply {
            text = "${Stats.dayLabel(d.key)}  ${Stats.weekdayLabel(d.key)}"
            textSize = 15f
            setTextColor(if (d.kept) white else grey)
        })
        line.addView(TextView(this).apply {
            text = ""
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        })
        val tiles = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        for (pkg in d.used.take(6)) {
            val label = AllowList.labelOf(this, pkg, pkg)
            tiles.addView(AppIcons.tile(this, label, AppIcons.colorFor(pkg), dp(26)))
        }
        if (d.used.size > 6) {
            tiles.addView(TextView(this).apply {
                text = "+${d.used.size - 6}"
                textSize = 12f
                setTextColor(grey)
                setPadding(dp(8), 0, 0, 0)
            })
        }
        line.addView(tiles)
        box.addView(line)

        val names = d.used.joinToString(", ") { pkg ->
            AllowList.labelOf(this, pkg, pkg)
        }
        box.addView(TextView(this).apply {
            text = names
            textSize = 12f
            setTextColor(grey)
            setPadding(40, 0, 40, 14)
            maxLines = 2
        })
        box.addView(divider())
        return box
    }

    /** Two big numbers side by side. */
    private fun statPair(labelA: String, valueA: String, labelB: String, valueB: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(40, 20, 40, 20)
        }
        line.addView(
            statBox(labelA, valueA),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        line.addView(
            statBox(labelB, valueB),
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        )
        box.addView(line)
        // The divider fills the width, so it must not share the row with the
        // two weighted boxes: it would leave them no width at all.
        box.addView(divider())
        return box
    }

    private fun statBox(label: String, value: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        box.addView(TextView(this).apply {
            text = label
            textSize = 13f
            setTextColor(grey)
        })
        box.addView(TextView(this).apply {
            text = value
            textSize = 26f
            setTextColor(white)
            typeface = Typeface.DEFAULT_BOLD
            includeFontPadding = false
            setPadding(0, 6, 0, 0)
        })
        return box
    }

    /** One line of the statistics. */
    private fun statRow(label: String, value: String): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(40, 16, 40, 16)
            gravity = Gravity.CENTER_VERTICAL
        }
        line.addView(TextView(this).apply {
            text = label
            textSize = 15f
            setTextColor(white)
            maxLines = 1
        }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        line.addView(TextView(this).apply {
            text = value
            textSize = 15f
            setTextColor(accent)
            maxLines = 1
        })
        box.addView(line)
        box.addView(divider())
        return box
    }

    /** The bars of the guarded minutes of the last nights. */
    private fun barChart(nights: List<Stats.Day>): View {
        val max = nights.maxOfOrNull { it.minutes } ?: 0
        val chart = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.BOTTOM
            setPadding(40, 28, 40, 8)
            layoutParams = LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.MATCH_PARENT,
                dp(130)
            )
        }
        for (n in nights) {
            val col = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f)
            }
            val barHeight = if (max <= 0) dp(3) else {
                dp(6) + (n.minutes.toFloat() / max.toFloat() * dp(88)).toInt()
            }
            col.addView(
                View(this).apply {
                    background = GradientDrawable().apply {
                        shape = GradientDrawable.RECTANGLE
                        cornerRadius = dp(3).toFloat()
                        setColor(if (n.kept) accent else dim)
                    }
                    layoutParams = LinearLayout.LayoutParams(dp(14), barHeight)
                }
            )
            col.addView(TextView(this).apply {
                text = Stats.dayLabel(n.key)
                textSize = 8f
                setTextColor(grey)
                includeFontPadding = false
                setPadding(0, dp(6), 0, 0)
            })
            chart.addView(col)
        }
        return chart
    }

    // --------------------------------------------------------------- system

    private fun openAccessibilitySettings() {
        try {
            startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
        } catch (_: Exception) {
            toast(getString(R.string.err_open_settings))
        }
    }

    private fun activateAdmin() {
        try {
            startActivity(
                Intent(DevicePolicyManager.ACTION_ADD_DEVICE_ADMIN)
                    .putExtra(DevicePolicyManager.EXTRA_DEVICE_ADMIN, admin)
            )
        } catch (_: Exception) {
            toast(getString(R.string.err_open_settings))
        }
    }

    private fun requestNotifications() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) {
            openAppSettings()
            return
        }
        try {
            requestPermissions(arrayOf(android.Manifest.permission.POST_NOTIFICATIONS), REQ_NOTIF)
        } catch (_: Exception) {
            openAppSettings()
        }
    }

    private fun openAppSettings() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Exception) {
        }
    }

    private fun requestIgnoreBatteryOptimizations() {
        try {
            startActivity(
                Intent(
                    Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS,
                    Uri.parse("package:$packageName")
                )
            )
        } catch (_: Exception) {
            try {
                startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS))
            } catch (_: Exception) {
                toast(getString(R.string.err_open_settings))
            }
        }
    }

    private fun openHomeSettings() {
        try {
            startActivity(Intent(Settings.ACTION_HOME_SETTINGS))
        } catch (_: Exception) {
            toast(getString(R.string.err_open_settings))
        }
    }

    private fun exportConfig() {
        try {
            val i = Intent(Intent.ACTION_CREATE_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("application/json")
                .putExtra(Intent.EXTRA_TITLE, "serenity-config.json")
            startActivityForResult(i, REQ_EXPORT)
        } catch (_: Exception) {
            toast(getString(R.string.err_open_settings))
        }
    }

    private fun importConfig() {
        try {
            val i = Intent(Intent.ACTION_OPEN_DOCUMENT)
                .addCategory(Intent.CATEGORY_OPENABLE)
                .setType("*/*")
            startActivityForResult(i, REQ_IMPORT)
        } catch (_: Exception) {
            toast(getString(R.string.err_open_settings))
        }
    }

    // ----------------------------------------------------------- ui helpers

    private fun dp(v: Int): Int = (v * resources.displayMetrics.density).toInt()

    private fun row(
        title: String,
        value: String,
        enabled: Boolean = true,
        valueColor: Int = 0,
        onClick: () -> Unit
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(40, 26, 32, 26)
            gravity = Gravity.CENTER_VERTICAL
            isClickable = enabled
            alpha = if (enabled) 1f else 0.42f
            setOnClickListener { if (enabled) onClick() }
        }
        val label = TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(if (enabled) white else grey)
            maxLines = 1
        }
        line.addView(label, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        val valText = TextView(this).apply {
            text = value
            textSize = 15f
            val c = if (valueColor == 0) accent else valueColor
            setTextColor(if (enabled) c else grey)
            maxLines = 1
        }
        line.addView(valText)
        box.addView(line)
        box.addView(divider())
        return box
    }

    /** A row that is only a link. */
    private fun linkRow(text: String, onClick: () -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val line = TextView(this).apply {
            this.text = text
            textSize = 15f
            setTextColor(accent)
            setPadding(40, 18, 40, 18)
            isClickable = true
            setOnClickListener { onClick() }
        }
        box.addView(line)
        box.addView(divider())
        return box
    }

    /** The header of a folded section. */
    private fun collapseHeader(
        title: String,
        subtitle: String,
        expanded: Boolean,
        onToggle: () -> Unit
    ): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }
        val line = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(40, 24, 32, 24)
            gravity = Gravity.CENTER_VERTICAL
            isClickable = true
            setOnClickListener { onToggle() }
        }
        val labels = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        labels.addView(TextView(this).apply {
            text = title
            textSize = 16f
            setTextColor(white)
            typeface = Typeface.DEFAULT_BOLD
        })
        labels.addView(TextView(this).apply {
            text = subtitle
            textSize = 12f
            setTextColor(grey)
            setPadding(0, 4, 0, 0)
        })
        line.addView(labels)
        line.addView(TextView(this).apply {
            text = if (expanded) "▾" else "▸"
            textSize = 18f
            setTextColor(grey)
        })
        box.addView(line)
        box.addView(divider())
        return box
    }

    /** A small coloured label. */
    private fun badge(text: String, color: Int): TextView = TextView(this).apply {
        this.text = text
        textSize = 10f
        setTextColor(color)
        typeface = Typeface.DEFAULT_BOLD
        gravity = Gravity.CENTER
        includeFontPadding = false
        setPadding(dp(10), dp(6), dp(10), dp(6))
        background = GradientDrawable().apply {
            shape = GradientDrawable.RECTANGLE
            cornerRadius = dp(10).toFloat()
            setColor(Color.TRANSPARENT)
            setStroke(dp(1), color)
        }
        layoutParams = LinearLayout.LayoutParams(
            LinearLayout.LayoutParams.WRAP_CONTENT,
            ViewGroup.LayoutParams.WRAP_CONTENT
        )
    }

    /** The search field: a dark field with a clear button. */
    private fun searchField(hintText: String, onChange: (String) -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setBackgroundColor(Color.BLACK)
            setPadding(32, 8, 24, 8)
            gravity = Gravity.CENTER_VERTICAL
        }
        val input = EditText(this).apply {
            tag = "input"
            setHint(hintText)
            setHintTextColor(grey)
            setTextColor(white)
            textSize = 16f
            setSingleLine(true)
            includeFontPadding = false
            imeOptions = EditorInfo.IME_ACTION_SEARCH
            background = GradientDrawable().apply {
                shape = GradientDrawable.RECTANGLE
                cornerRadius = dp(12).toFloat()
                setColor(Color.parseColor("#FF141414"))
                setStroke(dp(1), Color.parseColor("#22FFFFFF"))
            }
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
        }
        box.addView(input)
        val clear = TextView(this).apply {
            text = "✕"
            textSize = 16f
            setTextColor(grey)
            setPadding(dp(14), dp(12), dp(6), dp(12))
            visibility = View.GONE
            setOnClickListener { input.setText("") }
        }
        box.addView(clear)
        input.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {}
            override fun afterTextChanged(s: Editable?) {
                val text = s?.toString() ?: ""
                clear.visibility = if (text.isEmpty()) View.GONE else View.VISIBLE
                onChange(text)
            }
        })
        return box
    }

    private fun divider(): View = View(this).apply {
        setBackgroundColor(dim)
        layoutParams = LinearLayout.LayoutParams(-1, Math.max(1, dp(1)))
    }

    private fun section(title: String): View = TextView(this).apply {
        text = title
        textSize = 13f
        setTextColor(grey)
        setPadding(40, 44, 32, 12)
        typeface = Typeface.DEFAULT_BOLD
    }

    private fun hint(text: String): View = TextView(this).apply {
        this.text = text
        textSize = 15f
        setTextColor(grey)
        setPadding(40, 40, 40, 40)
    }

    /** A small grey explanation under a section. */
    private fun hintText(text: String): View = TextView(this).apply {
        this.text = text
        textSize = 12f
        setTextColor(grey)
        setPadding(40, 0, 32, 14)
    }

    /** A friendly empty state with an action. */
    private fun emptyState(title: String, body: String, action: () -> Unit): View {
        val box = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(40, 60, 40, 60)
            setBackgroundColor(Color.BLACK)
        }
        box.addView(TextView(this).apply {
            text = title
            textSize = 19f
            setTextColor(white)
            typeface = Typeface.DEFAULT_BOLD
        })
        box.addView(TextView(this).apply {
            text = body
            textSize = 14f
            setTextColor(grey)
            setPadding(0, 10, 0, 18)
        })
        box.addView(TextView(this).apply {
            text = getString(R.string.empty_action)
            textSize = 15f
            setTextColor(accent)
            setPadding(0, 4, 0, 0)
            isClickable = true
            setOnClickListener { action() }
        })
        return box
    }

    private fun toast(msg: String) = Toast.makeText(this, msg, Toast.LENGTH_LONG).show()

    companion object {
        /** The durations of the locked in zone, in minutes. */
        private val ZONE_MINUTES = listOf(
            5, 10, 15, 30, 45, 60, 90, 120, 180, 240, 360, 480, 720, 1440, 2880, 4320, 10080
        )

        private const val REQ_EXPORT = 9001
        private const val REQ_IMPORT = 9002
        private const val REQ_NOTIF = 9003

        private const val SCREEN_HOME = 0
        private const val SCREEN_SETTINGS = 1
        private const val SCREEN_HISTORY = 2
    }
}
