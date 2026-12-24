# Serenity 2.3.1 - blocking-time fixes

1. Free blocker could not be switched off: its row was disabled while it was on. Now enabled; "Exit" also tells you to switch it off first.
2. "Blocked until 06:00" was shown for every block. The label now names the real reason: free blocker / zone (time left) / schedule (end time). Same in the guard notification.
3. Blocking continued after the end: the "apps that posted a notification" list was never cleared and the shade was dismissed even outside a block. Now only during a block, and cleared when it ends.
4. Free blocker / zone could be "on" while the blocker was disarmed (nothing blocked, but UI said locked, and re-arming revived the free blocker). Nothing is blocking unless armed; zone and free blocker require armed; any arm/disarm ends the free blocker; arming is no longer refused because of a zone.
5. Clock editing: the schedule and the zone trusted the editable phone clock. New TrustedClock/ClockMath: wall clock only while automatic date & time is ON, otherwise the monotonic clock; after reboot never earlier than the last trusted time; time zone frozen while automatic zone is OFF. Zone deadline stored on this clock (old deadline is migrated).
6. History: "night kept"/uptime counted only for the scheduled window (a 13:00 free block was counted as last night).

7. During a block the on/off list is open, but only one way: an app can be switched Off (blocked) and cannot be switched On until the block ends. Enforced in Prefs.setRuleOn as well as in the picker.

Tests: ClockLogicTest (16 cases, run locally). Not built here: no Android SDK - build with ./gradlew assembleDebug or the GitHub workflow.
