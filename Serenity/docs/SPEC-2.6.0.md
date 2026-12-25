# Serenity 2.6.0 — specification and change plan

Status: **planned, not built.** No source or README file is changed. Based on a
read of the 2.4.1 source; nothing was compiled or run on a device. The project is
native Kotlin, with no database and no weekly-schedule alarms.

## 0. Agreed scope

| # | Change | Decision |
|---|---|---|
| 1 | Enforcement after reboot | Do. No one-minute Settings lock |
| 2 | Weekly schedule | Remove. Keep More blocks |
| 3 | Emergency apps | Remove the list; move those apps to the on list |
| 4 | Hardening | Move the existing options into the Checklist |
| 5 | Saturday window | Dropped |
| 6 | Schedule | One rule list for the nightly block and More blocks |

Device-owner mode is dropped. Screen labels, including "Emergency release", stay
as they are unless a section below says otherwise.

## 1. Findings and conflicts

Addressed by this plan:

- Nothing blocks per app until the accessibility service is bound. The fallback
  is a screen lock, then one every 15 s.
- Likely crash on Android 8–10 with device admin active:
  `AdminReceiver.syncSystemSettings` calls methods added in API 30, before
  `BootReceiver` starts the guard. On 11+ a plain admin may not call them.
- Unreadable saved data can read as "off" or "no blocks" (fail-open).
- More blocks uses the `Weekly` day/time engine, so that code cannot be deleted.
- Emergency apps are open in every block. The on list alone does not cover More
  blocks, which have their own lists (handled in 3.3).

Found, **not** part of this plan:

- Clock edits combined with a reboot can end a Zone or turn-off delay early.
- A temporary release also lifts the free blocker.
- README describes self-repair, which is not in the code.
- Turn-off confirmation says "within an hour"; the code allows 30 minutes.

## 2. Precedence (first match wins)

| P | Condition | Result |
|---|---|---|
| 0 | Call UI, telecom, emergency dialer, system UI, keyboard, Serenity | Allow (the blocked-notification shade rule still applies) |
| 1 | Blocker off | Allow |
| 2 | Date & time screen while automatic time and zone are on | Block |
| 3 | Protected screen that names Serenity | Block |
| 4 | Engine not ready, a block is active or unknown, app not boot-safe | Block |
| 5 | Launcher, alarm, dialer | Allow |
| 6 | No active block | Allow |
| 7 | App is on in **every** active list | Allow, else Block |

`permissioncontroller` stays subject to P3, as today.

Blocks: Zone, free blocker, nightly rule, More blocks. Emergency release behaves
as today: never lifts a Zone, never applies during the strict night window.

## 3. Changes

### 3.1 Enforcement after reboot

A short bypass gap remains: Android does not guarantee when the accessibility
service starts.

```
OFF
BEFORE_UNLOCK -> unlock                      -> INITIALIZING
INITIALIZING  -> bound, rules loaded, scanned -> ENFORCING
INITIALIZING  -> 60 s pass                    -> DEGRADED
ENFORCING     -> unbound or heartbeat > 3 s   -> DEGRADED
DEGRADED      -> healthy again                -> ENFORCING
```

| State | During a block, or if it cannot be evaluated |
|---|---|
| BEFORE_UNLOCK | Android lock screen; emergency calls |
| INITIALIZING | Guard locks at once, then every 3 s |
| ENFORCING | Normal rules |
| DEGRADED | Guard locks every 15 s, leaving time to switch the service on |

Outside a block the guard does not lock. Missing or corrupt data, with a marker
that Blocker was on, counts as blocked. A failed admin check never turns Blocker
off.

| Hook | Action |
|---|---|
| `Application.onCreate` (new) | Load rules, run migrations, try to start guard |
| `LOCKED_BOOT_COMPLETED` (new, direct-boot aware) | Read rules, start guard |
| `BOOT_COMPLETED`, `QUICKBOOT_POWERON`, `MY_PACKAGE_REPLACED` | Same, safe to repeat |
| `USER_UNLOCKED` | Re-check |
| `onServiceConnected` | Load rules, scan all windows including protected screens, then mark ready |
| `onUnbind`, `onDestroy` | DEGRADED, tell guard at once |
| `MainActivity.onResume` | Ensure guard; while initializing during a block, show only boot-safe apps |
| Guard tick (2 s) | Check bound, ready, heartbeat |
| `WatchdogJob` (15 min) | Backstop |

Rules, deadlines and clock anchors move to one device-protected preferences file.
Usage history and release reasons stay in normal storage.

Edge cases: phone makers may delay or drop the boot broadcast; a killed process
should be restarted but may lag; force stop switches the service off; a refused
foreground start is retried on the next hook. Locking needs device admin, and is
weak without a PIN. Safe mode, adb and factory reset are not covered.

Crash fix: call the automatic-time methods only on API 30+, and handle refusal.

### 3.2 Remove the weekly schedule

Remove the `row_weekly` row, `weeklyDialog()`, `gap()`, `weeklyOn`, `weeklyPlan`,
`effectivePlan`, `trySetWeekly`, weekly branches and conditions, and weekly
strings. Keep the day names, time picker and day/time engine (rename `Weekly` to
`DayWindows`).

One-time migration, atomic, before the first evaluation:

1. If weekly was off, delete `weeklyOn`, `wdOn_0..6`, `wdS_0..6`, `wdE_0..6`.
2. If on, keep the daily window. Turn each weekday window it does not cover into
   a More block, grouping equal times, with a copy of the on list.
3. Keep them locked under strict night mode.
4. Keep one free hour per day. List any block that could not be created.
5. Delete old keys and show one notice. Days formerly off now use the daily window.

### 3.3 Remove Emergency apps

Remove the row, picker, `Prefs.emergency` / `setEmergency`, their place in the
mandatory set, related strings, and the mention in the strict night mode text.

Migration, atomic, in the same pass and after 3.2: add the saved emergency apps
to the on list **and to every More block's list**, then delete the `emergency`
key. It writes directly, so an update during a block does not drop them. They
then behave like other apps and can be switched off. Importing an old backup adds
its emergency apps to the on list. New exports omit the field.

Phone, keyboard, home screen and alarm remain always on. Emergency release stays.

### 3.4 Hardening into the Checklist

Move Automatic time, USB debugging, Wireless debugging, and Clone apps and extra
users into the Checklist and remove the separate section. No new items. Rows keep
their current tap actions.

"Everything is in place" also requires automatic time and zone on and both
debugging options off. Clone apps is information only. First-time auto-on still
depends only on the existing setup items.

### 3.5 One rule list

Each rule: `{name, days, start, end, allowed, locked}`. The nightly window is one
rule using the main on list; More blocks are the others. One pure function
returns `{blocked, reasons, allowedApps, nextChangeAt}` for the service,
launcher, guard and notification. Screens look the same. Existing limits stay:
while Blocker is on, rules only get stricter; strict night mode locks the nightly
rule; extra blocks must leave one free hour each day.

## 4. File-by-file plan

Paths are under `app/src/main/java/com/serenity/lock/` unless noted.

| File | Change |
|---|---|
| `SerenityApp.kt` (new) | Early load and migrations |
| `Policy.kt` (new, pure) | Rule list, precedence, engine states |
| `AndroidManifest.xml` | Application class, direct-boot flags and action |
| `BlockerService.kt` | Ready flag, heartbeat, immediate scan, use `Policy` |
| `KeepAliveService.kt` | State-based lock timing |
| `BootReceiver.kt`, `WatchdogJob.kt` | Early load, engine state |
| `AdminReceiver.kt` | API 30 guard |
| `Prefs.kt` | Protected storage, safe reads, migrations, removals |
| `TrustedClock.kt` | Read anchors from protected storage |
| `Features.kt`, `Blocks.kt`, `Schedule.kt` | Rename engine, merge into `Policy` |
| `AllowList.kt` | Drop emergency set, add boot-safe set |
| `MainActivity.kt` | Remove weekly and emergency UI, move hardening, starting view |
| `res/values/strings.xml` | Remove unused strings, update affected text |
| `app/src/test/` | Update tests; add policy, boot state and migration tests |

Order: crash fix, weekly, emergency, checklist, rule list, reboot.

## 5. Test checklist

- [ ] Reboot during a block, with and without PIN; try a blocked app and the accessibility page at once. Record the gap.
- [ ] Repeat with accessibility off and with auto-launch off.
- [ ] Android 8–10 with admin active: no crash.
- [ ] Kill the process and update the app during a block.
- [ ] Corrupt the rules: stays restricted, emergency calls work.
- [ ] Weekly migration: off, stricter days, looser days, no free hour, night mode.
- [ ] Former emergency apps open in the nightly block and each More block.
- [ ] Interrupted migration repeats safely; no old keys remain.
- [ ] Old backup import keeps its emergency apps on the on list.
- [ ] USB debugging on: checklist does not report all OK.
- [ ] Nightly window crossing midnight and overlapping More blocks behave as before.
