# SERENITY-4.2

This workspace contains **Serenity** — a scheduled-hours phone blocker for
Android 8–14. The full source lives in [`Serenity/`](Serenity/).

## What the app is

Serenity turns your phone into a "digital curfew" launcher. While the blocker
is armed and the blocked hours are running, the home screen shows **only the
apps that are allowed** — blocked apps are not greyed out, they simply are not
there. Pressing Home lands on the Serenity screen, and anything you try to
open from elsewhere is closed immediately.

- Package: `com.serenity.lock`
- Version: **2.4.1** (versionCode 12)
- Requires: Android 8.0 (API 26) or newer
- **No network permission, no analytics** — it never talks to the internet.

## Analysis — how it works

| Component | Role |
|---|---|
| `MainActivity` | The one black screen: home launcher, settings and history. |
| `BlockerService` | Accessibility service — the enforcement engine. Closes non-allowed apps, hides settings screens that name Serenity, filters blocked-app notifications, checks every window (incl. split screen / floating / PiP). |
| `KeepAliveService` | The "guard": foreground service that keeps the process alive, watches the accessibility service every 2 s, warns with a high-priority notification if it dies, and **fails closed** (locks the screen) while a block runs. |
| `AdminReceiver` | Device administrator: warns before revocation, disarms if revoked, keeps automatic date/time on. |
| `BootReceiver` | Restarts the guard after boot / package replacement. |
| `WatchdogJob` | Persisted 15-minute job that restores the guard. |
| `AllowList` | The on/off rule, mandatory apps (phone, keyboard, launcher, alarm, emergency), letter tiles. |
| `Schedule` | Pure blocked-window logic (half-open window). |
| `ClockMath` / `TrustedClock` | **Tamper-resistant clock**: blends the wall clock (only while automatic date/time is on) with the monotonic clock, so editing the date cannot shorten or skip a block. |
| `Stats` | Pure history logic: nights, streaks, success rate, heat map. |
| `Features` | Pure logic for the weekly schedule, emergency release, and the disarm delay. |
| `Blocks` | Pure logic for the strict night mode and extra blocks. |
| `Wheel` | The scrollable time wheel for the Locked-In Zone. |

### Key design properties (from the code)

- **Nothing blocks unless armed.** The accessibility service ignores every event
  while disarmed; the free blocker and zone require arming.
- **The guard fails closed.** If the accessibility service is stopped during a
  block, the screen is re-locked at boot and every 15 s.
- **Two independent closing mechanisms** close a blocked app: the window-change
  event *and* a 700 ms watchdog (closes the recents-screen bypass).
- **Locked-In Zone** is a commitment: it closes off-apps and cannot be undone
  before the time is up (5 min – 7 days), not even by reboot.
- **Disarm delay** (default 24 h) means switching the blocker off takes time —
  ask, wait, confirm within an hour.
- **Schedule can only get stricter while armed** (also on import); during a
  block apps can be added to the blocked list, never taken out.
- **Emergency release** (optional): per-week frequency, wait time, and a
  phrase to confirm.
- **Self-repair** (optional, needs one adb command for
  `WRITE_SECURE_SETTINGS`): switches the accessibility service back on, keeps
  automatic date/time on, and turns USB/wireless debugging off while armed.

## Getting the APK

The source builds a debug APK. There are two ways to get it:

### Option A — GitHub Actions (no local setup)

Push this `Serenity/` folder to a GitHub repo. The included
[`.github/workflows/build.yml`](Serenity/.github/workflows/build.yml) runs
`./gradlew assembleDebug` on every push and uploads the APK as a build
artifact (`app/build/outputs/apk/debug/app-debug.apk`).

### Option B — build locally

Requirements: JDK 17, Android SDK (compileSdk 34), and network access to
download Gradle 8.7 and the dependencies.

```bash
cd Serenity
./gradlew test          # unit tests (pure logic)
./gradlew assembleDebug  # produces app/build/outputs/apk/debug/app-debug.apk
```

Install over ADB (skips Play Protect): `./install-apk.sh`.

> Note: building here in the sandbox is not possible — it has no network
> access to download the Android SDK / Gradle dependencies.

## Setup on the phone

1. Install the APK and open it.
2. Tap ⚙ and work through the checklist: **Accessibility service**,
   **Device administrator**, **Default home app** (press Home → choose
   Serenity), **Notifications**, **Battery optimisation**.
3. Set the blocked hours and the rules (On/Off per app).
4. Switch the blocker on and **test it** (Test the blocker in Extra).

See [`Serenity/README.md`](Serenity/README.md) for the full guide, the
permission list, and the upgrade notes from Detox Lock 1.x.
