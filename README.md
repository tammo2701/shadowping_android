# ShadowPing Android App

A GPS tag game client for Android built with Kotlin and Jetpack Compose.

## 📱 Features
- Real-time GPS tracking with WebSocket support
- Hunter vs Runner gameplay
- Push notifications for game events
- QR code scanning to join lobbies
- Customizable game settings (radius, time limits, modes)
- Team system with colored markers

## 🏗️ Tech Stack
- **Language**: Kotlin 1.9+ + Jetpack Compose
- **UI**: Jetpack Compose + WebView
- **Location**: FusedLocationProviderClient with Priority High
- **Notifications**: Firebase Messaging / NotificationCompat
- **Network**: OkHttp + WebSocket (Java-WebSocket)
- **Architecture**: MVVM with ViewModel + StateFlow

## 🛠️ Quick Start

```bash
# Open in Android Studio
open -a "Android Studio" .

# Or from command line
./gradlew assembleDebug

# Run on device/emulator
./gradlew installDebug
```

## 📦 Requirements
- Android API 21+ (min SDK) / API 33+ (target SDK)
- Android Studio 2023.1+
- Kotlin 1.9+

## 📋 Permissions Required (AndroidManifest.xml)
| Permission | Purpose |
|------------|---------|
| `ACCESS_FINE_LOCATION` | Precise GPS tracking |
| `ACCESS_COARSE_LOCATION` | Network-based location |
| `ACCESS_BACKGROUND_LOCATION` | Background tracking (Q+) |
| `FOREGROUND_SERVICE` | GPS tracking when app is hidden |
| `POST_NOTIFICATIONS` | Game event notifications (Tiramisu+) |
| `CAMERA` | QR code scanning |

## 🔧 Configuration

### MainActivity Constants
Edit `app/src/main/java/gps/shadowping/MainActivity.kt` to change:
- `SHADOWPING_HOST`: Your Cloudflare Workers domain (`shadowping.twils.de`)
- `START_URL`: Your web app URL
- `AUTH_CALLBACK_SCHEME`: Custom scheme (`shadowping`)
- `AUTH_CALLBACK_HOST`: Auth callback host (`auth-callback`)

### Gradle Properties
```properties
# local.properties
org.gradle.jvmargs=-Xmx2048m
kotlin.code.style=official
```

### AndroidManifest.xml
Ensure these settings:
- `android:allowBackup="true"`
- `android:icon="@mipmap/ic_launcher"`
- `android:label="@string/app_name"`
- `android:theme="@style/Theme.ShadowPing.NoActionBar`

## 📡 WebSocket Real-Time
The app uses WebSocket connections to `wss://shadowping.twils.de/ws` for:
- Live GPS position updates (every 5-30 seconds configurable)
- Player proximity alerts (Hunter nearby warnings)
- Game state changes (start/end, catch events)
- Hunter/Runner role transitions

WebSocket channels:
- `shadowping-alerts` - Proximity warnings
- `shadowping-location` - GPS position broadcasts
- `shadowping-game` - Game state events

## 📦 Building

```bash
# Debug build
./gradlew assembleDebug

# Release build (signed)
./gradlew assembleRelease

# Install debug on connected device
./gradlew installDebug
```

## 🛠️ Development Notes

### Notification Permission
```kotlin
// Request POST_NOTIFICATIONS permission (Android 13+)
if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
    ActivityCompat.requestPermissions(
        this,
        arrayOf(Manifest.permission.POST_NOTIFICATIONS),
        REQUEST_CODE_NOTIFICATION_PERMISSION
    )
}
```

### Background Location
```kotlin
// Add to manifest
<uses-permission android:name="android.permission.ACCESS_BACKGROUND_LOCATION" />

// Request at runtime (Android 13+)
val launcher = rememberLauncherForActivityResult(
    contract = ActivityResultContracts.RequestPermission()
) { granted ->
    if (granted) {
        // Permission granted - start foreground service
        startForegroundService(intent)
    }
}
```

### Android Bridge
The `AndroidBridge` class exposes these methods to JavaScript:
- `isNativeWrapper()` - Always returns `true`
- `setTheme(isDark: Boolean)` - Toggle light/dark mode
- `setGameTracking(enabled: Boolean, intervalSeconds: Int)` - Start/stop game tracking
- `getAppStatus()` - Return status JSON (location, battery, notifications)
- `openLocationSettings()` - Open app settings
- `requestBatteryOptimizationExemption()` - Request battery optimization exemption
- `showNotification(title, body, tag)` - Send system notification
- `showLocationSentNotification(title, body)` - Send quiet location update notification

## 🌐 Deployment
- Google Play Store submission via Android Studio
- Or direct APK install from https://shadowping.twils.de on Android

## 📄 License
MIT License - see LICENSE file for details.