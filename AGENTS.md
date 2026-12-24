# Project notes

## Serenity (Android app)

- The Android project is in `Serenity/` (Kotlin, Gradle 8.7, AGP 8.5.2,
  Kotlin 1.9.24, Java 17, compileSdk 34 / minSdk 26 / targetSdk 34).
- Build: `cd Serenity && ./gradlew assembleDebug` → `app/build/outputs/apk/debug/app-debug.apk`.
- Tests: `./gradlew test` (pure logic: Schedule/Stats/Features/Blocks/ClockMath).
- The sandbox has **no network access** (DNS fails) — cannot download the
  Android SDK or Gradle dependencies, so the APK cannot be built here. Use the
  included GitHub Actions workflow or a local machine.
- The app has no network permission; it is a launcher + accessibility service +
  device admin + foreground guard service.
- Pure logic files (Schedule, Stats, Features, Blocks, ClockMath, AllowList
  merge/icon helpers) contain no Android code and are unit-tested.
