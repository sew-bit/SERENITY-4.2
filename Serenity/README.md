# Serenity

Scheduled-hours phone blocker for Android 8 – 14.

While the blocker is running, **the home screen shows only the apps that are
allowed**. The blocked apps are not greyed out and not hidden behind a
message — they are simply not there. Pressing Home lands on the Serenity
screen, and anything you try to open from somewhere else is closed
immediately.

* Package: `com.serenity.lock`
* Version: 2.3.0 (versionCode 9)
* Needs: Android 8.0 (API 26) or newer
* No network access, no analytics

---

## What 2.3.0 changed

| # | Change | Where |
|---|---|---|
| 1 | **The dot is all that is left in the header.** No "Blocking until", no other text - a single red, green or grey dot, twice the size it was. Red means not armed, green a timed block that is running, grey armed but nothing blocked at the moment. | Header |
| 2 | **The blocker arms itself.** As soon as the setup is complete, the blocker is on and follows the schedule. It never arms itself twice, so an app you switched off stays off. | Settings → Protection |
| 3 | **The Locked In ZONE closes the apps.** It did not block anything before - now it does, and it cannot be undone before the time is up. | Settings → Protection |
| 4 | **The zone has minutes.** The wheel runs from five minutes to seven days: 5, 10, 15, 30, 45 minutes, then hours and days. | Settings → Protection |
| 5 | **One confirmation before the zone starts**, so nobody locks themselves out by accident. | Settings → Protection |
| 6 | **The free blocker**: it closes the apps that are off and it has **no time limit** - it blocks until you switch it off. It can only be switched on while the blocker is armed. | Settings → Protection |
| 7 | **The groups.** While the blocker is not working, the home screen sorts the apps into the groups you made. *App groups* in the settings opens the editor. | Settings → Groups |
| 8 | **"Remove" is now "Extra"**, and it starts folded away. | Settings |
| 9 | **The data analysis got a better picture**: a map of the last five weeks, the bars of the last fourteen nights, and **what you used** - the apps of every day, in the order they were opened. The attempt count is gone. | Settings → Statistics |
| 10 | While the blocker is working, the home screen shows only the apps that are on. When it is not, it shows everything, sorted into the groups. | Home screen |

---

## What 2.2.0 changed

| # | Change | Where |
|---|---|---|
| 1 | **"Lock the screen now" is gone.** The row is removed completely - the app cannot be used to lock the phone any more. The lock that the guard uses when the blocker stops is untouched, it is the safety net and not an option. | Settings → Remove |
| 2 | **The three rules became one switch: On or Off.** *Always* became **On**; *Window* became **Off** - it was closed during the blocked hours anyway, and switching it on would have made the blocker weaker than you asked for. One tap in the rules puts it back on. | Settings → Rules |
| 3 | **The app rows carry no rule text any more** - just the letter tile and the name. The tile keeps the size it has. | Home screen |
| 4 | **The colours of the state:** *not armed* is **red**, *locked with a time* is **green**, *locked without a time* is **grey**. | Everywhere |
| 5 | **The search field on the home screen is gone.** The search in the rule and emergency pickers is still there - those lists hold every app on the phone. | Home screen |

---

## What 2.1.0 changed

Everything below came out of the handwritten notes for this round.

| # | Change | Where |
|---|---|---|
| 1 | **A search field for the apps** — type a name, the list filters while you type, the count of the hits is shown above it. | Home screen |
| 2 | **"Lock me in for" is now "Locked In ZONE"** | Settings → Protection |
| 3 | **The letter tiles show the whole letter.** The size of the tile was put into the text size as if it were a scale, so the letter was drawn far too big and cut off. A name that starts with a digit or a symbol now shows the first real letter instead of a dot. | Everywhere an app is listed |
| 4 | **History and statistics left the backup section** and became a screen of their own with real numbers: the current streak, the best streak, the success rate, the attempts per night, the guarded time, the best and the hardest night, and a bar chart of the last fourteen nights. The night of a day before midnight is now counted correctly, also over a month or a year boundary. | Settings → Statistics |
| 5 | **The checklist folds itself away.** As soon as everything is in place, the six rows collapse into one line at the bottom of the settings and the screen starts with the schedule. | Settings |
| 6 | **The emergency apps carry their real name.** The name of the application is used, the name of the activity is the fallback, and the package name is never shown. The list can be searched and scrolls. | Settings → Rules |
| 7 | **"Locked In ZONE" has a wheel.** The four fixed buttons became a scrollable wheel from one hour to seven days that snaps to the nearest hour, with four quick presets. | Settings → Protection |
| 8 | **The app list scrolls and shows the rule.** Every app carried its rule on the right in 2.1.0 — the rule text was removed again in 2.2.0, the list still scrolls and can be searched. | Home screen, rule picker |
| 9 | **Everything rarely used is folded away.** Test the blocker, export, import and exit and uninstall live in one folded section at the bottom. | Settings → Remove |

---

## The three screens

The app is one black screen with three modes, switched with the ⚙ / ⌂ button
in the top right corner.

**Home (the launcher).** One dot in the top left corner - red, green or
grey - and below it the apps as coloured letter tiles: the first letter of the
app name in a box, a different colour for every app. Tap to open. While the
blocker is working, only the apps that are on are listed. When it is not, the
whole list shows up, sorted into the groups you made.

**Settings.** The checklist (only while something is missing), the schedule,
the rules, the groups, the protection, the statistics, and at the bottom the
folded **Extra** section.

**History and statistics.** The current streak, the best streak, the success
rate, the guarded time, a map of the last five weeks, the bars of the last
fourteen nights and **what you used** - the apps of every day, in the order
they were opened.

---

## The one rule: On or Off

Every app has one switch. Tap **Apps that are on** to change it.

| Rule | What it means |
|---|---|
| **On** (green) | The app works at all times, also during the blocked hours, and is always on the home screen. |
| **Off** (grey) | The app is closed while the blocked hours run and hidden from the home screen while the blocker is armed. |

Tap the switch on the right of a row to flip it. The phone, the keyboard, the
launcher, the alarm app and your emergency apps are always on - they cannot be
switched off, and the app says so when you tap them.

---

## Setup (Realme 9i, Android 13)

1. Install the APK and open it.
2. Tap the ⚙ button and work through the checklist, top to bottom:
   * **Accessibility service** — enable *Serenity*.
   * **Device administrator** — activate it.
   * **Default home app** — press Home, choose *Serenity*, confirm. This is
     the step that makes the blocked apps disappear from the home screen.
   * **Notifications** — allow them. The guard tells you through a
     notification when something is wrong.
   * **Battery optimisation** — confirm the exemption, otherwise the system
     stops the guard.
3. On Realme also set *App info → Battery → Allow background activity* and
   *Auto-launch* on.
4. Set the blocked hours and the rules.
5. Switch the blocker on.
6. **Test it before you rely on it** — *Test the blocker* in the folded
   **Extra** section checks the whole chain, and you can try to open a
   blocked app to see it close.

From this point on the blocker arms itself and follows the schedule. The dot in
the top left corner says what it is doing: red = not armed, green = a timed
block is running, grey = armed but nothing is blocked at the moment.

When the sixth line of the checklist is green, the checklist folds itself into
one line at the bottom of the settings screen. Tap it to see the rows again.

---

## The guard — why the blocker cannot be stopped silently

An accessibility service can be stopped by the operating system at any time,
and then the blocker silently stops blocking. Serenity has a second service
next to it, the **guard**:

* it runs in the foreground with a permanent notification, so the system does
  not stop it;
* it watches the accessibility service every two seconds;
* the moment the accessibility service is not running any more, a **high
  priority notification** appears: *"Serenity stopped running — the phone is
  not protected"*. Tapping it opens the accessibility settings;
* while the blocked hours are running, the guard **fails closed**: the screen
  is locked once, so the phone cannot be used unprotected.

The guard stops by itself when the blocker is switched off.

---

## Closing a blocked app — the recents bypass

An app could be resumed from the recents screen without producing a usable
event, which was a real bypass. Serenity closes it in two independent ways:

1. every window change is checked, and the action is never skipped because
   something else happened a moment earlier (only the toast is throttled);
2. a watchdog looks at the top window every 700 ms, so an app that was
   resumed silently is closed as well.

A short vibration marks the closing of an app.

---

## Leaving the app

Outside the blocked hours, the **Exit and uninstall** row in the folded
**Remove** section becomes active. It switches the blocker off and opens the
app info screen so you can uninstall.

Nothing in the app gives your permissions back: the administrator rights and
the accessibility service stay with the app until it is uninstalled. There is
no battery exemption to revoke either — the guard needs it, and it is part of
the setup checklist.

### Locked In ZONE

The **Locked In ZONE** row starts a commitment period. Scroll the wheel to
choose the time — it snaps to the nearest one and runs from five minutes to
seven days (5, 10, 15, 30, 45 minutes, then hours and days); the four presets
(15 min, 1 h, 8 h, 1 day) are a tap away. One confirmation asks before it
starts.

While the zone runs it **closes the apps that are off**, and the blocker
cannot be switched off before the time is up, not even by a reboot.

### The free blocker

The **free blocker** closes the apps that are off and has **no time limit** —
it blocks until you switch it off. It can only be switched on while the
blocker is armed.

The deadline is measured on the monotonic clock, so changing the date of the
phone does not shorten it.

---

## Permissions

| Permission | Why |
|---|---|
| `RECEIVE_BOOT_COMPLETED` | To switch the automatic date and time back on after a restart |
| `FOREGROUND_SERVICE` + `FOREGROUND_SERVICE_SPECIAL_USE` | The guard that keeps the blocker alive |
| `POST_NOTIFICATIONS` | The guard's notification, and the warning when the blocker stopped |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | So the system does not stop the guard |
| `VIBRATE` | A short vibration when a blocked app is closed |

The app has no network permission at all.

---

## Install

1. Unzip the archive and take **`Serenity-2.3.0-debug.apk`** out of it (the
   ZIP itself cannot be installed).
2. Allow your file manager to install apps: *Settings → Apps → Special app
   access → Install unknown apps → your file manager → Allow*.
3. Open the APK and confirm the installation.

### "App blocked to protect your device" (Google Play Protect)

Expected. Play Protect blocks every sideloaded app that ships an
**accessibility service** or a **device administrator** — Serenity needs
both, so the warning cannot be designed away. The app is not malware.

To install it anyway, open the Play Store → your profile → **Play Protect →
Settings** and switch off *"Scan apps using Play Protect"*, install the APK,
and switch the protection back on afterwards.

Over ADB the warning does not appear at all — `install-apk.sh` does it for
you:

```bash
./install-apk.sh
```

---

## Upgrading from Detox Lock 1.x

The package name changed from `com.detox.lock` to `com.serenity.lock`, so
Android treats this as a **new app**:

1. Uninstall the old *Detox Lock* first — otherwise two blockers fight over
   the accessibility service.
2. Install Serenity and set it up again. The old schedule is not carried
   over; the new *Export / Import the configuration* rows make a backup
   easy.

---

## How it works

| Component | Purpose |
|---|---|
| `MainActivity` | Home screen, settings and history, one black surface. |
| `BlockerService` | Accessibility service: closes what is not allowed, hides the Settings screens that name Serenity, filters the notifications of blocked apps. |
| `KeepAliveService` | The guard: keeps the process alive, warns when the blocker stops, fails closed. |
| `AdminReceiver` | Device administrator: warns before it is revoked, disarms the app if it is, keeps the automatic date and time on. |
| `BootReceiver` | Handles the restart and brings the guard back. |
| `AllowList` | The rules, the shared allow list and the letter tiles. |
| `Schedule` | Pure logic for the blocked window. |
| `Stats` | Pure logic for the history: nights, streaks, totals and the chart. |
| `Wheel` | The scrollable wheel for the commitment period. |

`Schedule`, `Stats` and `AppIcons` contain no Android code and are covered by
the unit tests in `app/src/test` (`./gradlew test`).

---

## Notes

* The app never talks to the network.
* The blocked window is half open: it starts at the start time and ends at the
  end time, so two windows never overlap.
* The statistics are counted locally, on the phone, and stay there.
* The counters survive a restart and a broken counter file cannot make the
  history screen crash: a missing night is shown as a night with zeroes.
