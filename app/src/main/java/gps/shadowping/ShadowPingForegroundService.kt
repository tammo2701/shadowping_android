package gps.shadowping

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.IBinder
import android.os.Looper
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat

private const val CHANNEL_ID = "shadowping_background_location"
private const val NOTIFICATION_ID = 1001
private const val ACTION_STOP_SERVICE = "gps.shadowping.STOP_SERVICE"
private const val ACTION_LOCATION_UPDATE = "gps.shadowping.LOCATION_UPDATE"
private const val ACTION_UPDATE_INTERVAL = "gps.shadowping.UPDATE_INTERVAL"
private const val DEFAULT_INTERVAL_SECONDS = 30

class ShadowPingForegroundService : Service() {
    private lateinit var locationManager: LocationManager
    private val locationListener = LocationListener(::publishLocation)
    private val intervalReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val seconds = intent?.getIntExtra("interval_seconds", DEFAULT_INTERVAL_SECONDS) ?: DEFAULT_INTERVAL_SECONDS
            startLocationUpdates(seconds.coerceIn(5, 900))
        }
    }

    override fun onCreate() {
        super.onCreate()
        locationManager = getSystemService(LocationManager::class.java)
        ContextCompat.registerReceiver(this, intervalReceiver, IntentFilter(ACTION_UPDATE_INTERVAL), ContextCompat.RECEIVER_NOT_EXPORTED)
        createNotificationChannel()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(NOTIFICATION_ID, buildNotification(), ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION)
        } else {
            startForeground(NOTIFICATION_ID, buildNotification())
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP_SERVICE) {
            stopSelf()
            return START_NOT_STICKY
        }

        val intervalSeconds = intent?.getIntExtra("interval_seconds", DEFAULT_INTERVAL_SECONDS)
            ?: getSharedPreferences("tracking", Context.MODE_PRIVATE)
                .getInt("interval_seconds", DEFAULT_INTERVAL_SECONDS)
        startLocationUpdates(intervalSeconds.coerceIn(5, 900))
        return START_STICKY
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(intervalReceiver) }
        runCatching { locationManager.removeUpdates(locationListener) }
        stopForeground(STOP_FOREGROUND_REMOVE)
        super.onDestroy()
    }

    override fun onTaskRemoved(rootIntent: Intent?) {
        stopSelf()
        super.onTaskRemoved(rootIntent)
    }

    private fun startLocationUpdates(intervalSeconds: Int) {
        getSharedPreferences("tracking", Context.MODE_PRIVATE).edit()
            .putInt("interval_seconds", intervalSeconds)
            .apply()
        runCatching { locationManager.removeUpdates(locationListener) }

        val hasFine = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val hasCoarse = ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasFine && !hasCoarse) {
            stopSelf()
            return
        }

        val providers = runCatching { locationManager.getProviders(true) }
            .getOrDefault(emptyList())
            .filter { it == LocationManager.GPS_PROVIDER || it == LocationManager.NETWORK_PROVIDER }
        if (providers.isEmpty()) {
            stopSelf()
            return
        }

        // Request every available provider. GPS alone can leave the app without
        // a fix indoors; network location remains a fallback in that case.
        var startedProviderCount = 0
        for (provider in providers) {
            runCatching {
                locationManager.getLastKnownLocation(provider)
                    ?.takeIf { System.currentTimeMillis() - it.time <= maxOf(intervalSeconds * 2_000L, 60_000L) }
                    ?.let(::publishLocation)
                locationManager.requestLocationUpdates(
                    provider,
                    intervalSeconds * 1000L,
                    0f,
                    locationListener,
                    Looper.getMainLooper()
                )
                startedProviderCount += 1
            }
        }
        if (startedProviderCount == 0) stopSelf()
    }

    private fun publishLocation(location: Location) {
        sendBroadcast(Intent(ACTION_LOCATION_UPDATE).setPackage(packageName).apply {
            putExtra("latitude", location.latitude)
            putExtra("longitude", location.longitude)
            putExtra("accuracy", location.accuracy)
            putExtra("heading", if (location.hasBearing()) location.bearing else Float.NaN)
            putExtra("speed", if (location.hasSpeed()) location.speed else Float.NaN)
            putExtra("timestamp", location.time)
        })
    }

    private fun buildNotification(): Notification {
        val openIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val stopIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, ShadowPingForegroundService::class.java).apply { action = ACTION_STOP_SERVICE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shadowping_foreground_png)
            .setContentTitle("ShadowPing-Spiel läuft")
            .setContentText("Standort wird entsprechend der Lobby-Einstellung aktualisiert.")
            .setContentIntent(openIntent)
            .addAction(0, "Beenden", stopIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(Notification.CATEGORY_SERVICE)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "ShadowPing-Spielstandort",
                NotificationManager.IMPORTANCE_LOW
            ).apply { description = "Zeigt an, wenn ShadowPing während einer Runde den Standort aktualisiert." }
            getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
        }
    }
}
