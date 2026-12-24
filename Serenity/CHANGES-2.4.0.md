# Serenity 2.4.0

## Blocking-time fixes (from 2.3.1)
1. Free blocker can be switched off (row was disabled while on).
2. "Blocked until ..." names the real reason (free blocker / zone time left / schedule end).
3. Notification-shade lock no longer outlives the block.
4. Nothing blocks unless armed; zone and free blocker need armed; arming/disarming ends the free blocker.
5. Tamper-resistant clock (ClockMath/TrustedClock) for the schedule and the zone.
6. History counts only scheduled nights as "kept".
7. During a block apps can be added to the blocked list, never taken out.

## Requested items 1-6
1. Allow-list cached (30 s, refreshed on package changes): far fewer package-manager calls per event.
2. Dead accessibility service during a block: screen re-locked every 15 s (was once).
3. Schedule locked while a block or release runs; while armed it can only get stricter (also by import).
4. Clock edits are counted (History) and announced by a notification.
5. Weekly schedule (option, off by default): own window per weekday. Armed: can only get stricter.
6. Emergency release (option, off by default): frequency (per week), length, strictness (wait 2/10/30 min, phrase). Schedule blocks only, never the zone. Armed: settings can only get stricter.

## Bypasses closed
- Reboot / accessibility switched off: 
  * optional self-repair (WRITE_SECURE_SETTINGS via one adb command) switches the service back on within seconds, at boot, on every settings change, and from a persisted 15-min job;
  * the service restarts the guard and the job on connect; the guard restarts after being stopped;
  * while a block runs and the service is not running, the screen is locked at boot and every 15 s.
- Split screen / floating / picture-in-picture windows of blocked apps are detected (all app windows are checked); a PiP window that stays gets the screen locked.
- Protected-screen detection also reads every window of the settings app, not only the focused one.
- Import of a backup is refused during a block or release (it could switch apps on).
- Release open => cannot disarm, cannot edit lists.
- Third-party apps that declare dial/alarm handlers are no longer allowed automatically (system apps only).
- Disarming takes time (default 24 h; 30 min / 6 h / 24 h / 3 days): ask, wait, confirm within an hour; a block in between refuses it. While armed the delay can only get longer.

## Known limits (cannot be fixed by an app)
Safe mode, user switching / guest user / clone-app features, factory reset, switching the phone off, USB debugging, and the "Active apps - Stop" list on Android 13+ (the service and the job bring the guard back).

Tests: ClockLogicTest, 35 cases, run locally. The Android code was not compiled here (no Android SDK).

# 2.4.1 - hardening
- Automatic date & time and time zone: with self-repair permission they are switched back on at once (observer + 2 s check + boot + 15-min job) and cannot stay off. While both are on, the Date & time settings screen is closed (by activity class and by Settings' own labels); if one is off the screen stays open so it can be fixed. Without the permission: warning notification and Hardening rows.
- USB debugging and wireless debugging: warning, and switched off by the app while armed when self-repair is on.
- Hardening section in Settings (state + shortcut for each), "Clone apps and extra users" explanation with a test, and "Set up self-repair without a computer" guide (LADB over the phone's own wireless debugging, with a copy button for the command).
- The date-screen detection and the settings-writing are untested on a device.
