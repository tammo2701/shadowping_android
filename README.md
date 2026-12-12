# ShadowPing Android

Native Android shell for the ShadowPing web app, built with Kotlin, Jetpack Compose, and a WebView bridge.

## Architecture

The Android app deliberately shares the web application's account and game implementation:

- Cloudflare Workers serves `https://shadowping.twils.de` and its static assets.
- Supabase provides Auth, Postgres, and Realtime game/GPS updates.
- The Android WebView uses the same Supabase Realtime channels as the browser.
- Native Android code supplies foreground GPS tracking, permissions, local notifications, deep links, and release-update checks.

There is no separate Android WebSocket client and no second realtime backend. Running GPS updates through both Cloudflare and Supabase would duplicate state and would not inherently improve latency.

## Native functionality

- `MainActivity.kt` — WebView, JavaScript bridge, permissions, theme, camera/geolocation prompts, and auth deep links
- `ShadowPingForegroundService.kt` — GPS/network location updates through Android `LocationManager`
- `ReleaseUpdateWorker.kt` — periodic GitHub Release checks with WorkManager
- `ui/theme/` — Compose theme resources

## Requirements

- JDK 21 (Java 17 source/target compatibility)
- Android SDK Platform 36 and corresponding build tools
- Android Studio or the Android command-line SDK tools
- Minimum device version: Android 8.0 / API 26
- Target and compile SDK: API 36

The project includes the Gradle wrapper; a system-wide Gradle installation is not required.

## Configure the Android SDK

Android Studio normally writes `local.properties` automatically. For command-line builds, create it locally:

```properties
sdk.dir=C:\\Users\\YOUR_NAME\\AppData\\Local\\Android\\Sdk
```

`local.properties` is machine-specific and excluded from git. JDK and SDK locations must not be committed.

## Build and test

Windows:

```powershell
.\gradlew.bat assembleDebug
.\gradlew.bat testDebugUnitTest
.\gradlew.bat installDebug
```

macOS/Linux:

```bash
./gradlew assembleDebug
./gradlew testDebugUnitTest
./gradlew installDebug
```

`installDebug` requires a connected device or running emulator with USB debugging enabled.

## Continuous integration

`.github/workflows/android.yml` builds the app and runs JVM unit tests on GitHub Actions with JDK 21 and Android SDK 36. Each successful run uploads `shadowping-debug-apk` as a workflow artifact. This allows build verification without requiring a local JDK or Android SDK.

## Release builds

Use Android Studio's signing workflow or a local, non-committed signing configuration. Never commit keystore files or passwords.

```powershell
.\gradlew.bat assembleRelease
```

The repository does not include release signing credentials. Publish APK/AAB artifacts through GitHub Releases in `tammo2701/shadowping_android`, not as files in the source repository.

The update checker reads the latest release from that Android repository. Create a release with a numeric tag such as `1.3` or `v1.3` and increment `versionCode`/`versionName` in `app/build.gradle.kts` before publishing.

## Supabase Auth configuration

Set the Supabase Site URL to:

```text
https://shadowping.twils.de
```

Allow both redirect URLs:

```text
https://shadowping.twils.de/auth
shadowping://auth-callback
```

The app converts the native callback back into `https://shadowping.twils.de/auth` while preserving its query string and fragment.

The manifest also declares HTTPS app links for `shadowping.twils.de`. Verified Android App Links require a matching `/.well-known/assetlinks.json` on the website with the release certificate's SHA-256 fingerprint. The custom `shadowping://auth-callback` scheme does not depend on that verification.

## Permissions

| Permission | Purpose |
| --- | --- |
| `ACCESS_FINE_LOCATION` / `ACCESS_COARSE_LOCATION` | Gameplay location |
| `ACCESS_BACKGROUND_LOCATION` | Location while the screen is off or the app is backgrounded |
| `FOREGROUND_SERVICE` / `FOREGROUND_SERVICE_LOCATION` | Active-game foreground GPS service |
| `POST_NOTIFICATIONS` | Game and update notifications on Android 13+ |
| `CAMERA` | WebView capture-code scanning |
| `REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` | Optional background-reliability prompt |

Location tracking starts only when the web app calls `setGameTracking(true, intervalSeconds)` through the native bridge.

## JavaScript bridge

`window.AndroidShadowPing` exposes native functions including:

- `isNativeWrapper()`
- `setTheme(isDark)`
- `setGameTracking(enabled, intervalSeconds)`
- `getAppStatus()`
- `openLocationSettings()`
- `requestBatteryOptimizationExemption()`
- `getNotificationPermission()` / `requestNotificationPermission()`
- `showNotification(title, body, tag)`
- `showLocationSentNotification(title, body)`

## Repository policy

Commit application source, resources, tests, version catalogs, and the Gradle wrapper. Do not commit `build/`, `.gradle/`, `.idea/`, `local.properties`, signing credentials, `.env` files, generated release packages, or local audit artifacts.
