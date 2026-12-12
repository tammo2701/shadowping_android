package gps.shadowping

import android.Manifest
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.TimeUnit
import org.json.JSONObject

private const val RELEASE_CHECK_URL = "https://api.github.com/repos/tammo2701/shadowping_android/releases/latest"
private const val RELEASE_PAGE_URL = "https://github.com/tammo2701/shadowping_android/releases"
private const val RELEASE_WORK_NAME = "shadowping_release_update_check"
private const val RELEASE_PERIODIC_WORK_NAME = "shadowping_periodic_release_update_check"
private const val RELEASE_PREFS = "release_update_checker"
private const val KEY_NOTIFIED_TAG = "last_notified_release_tag"
private const val RELEASE_CHANNEL_ID = "shadowping_app_updates"
private const val RELEASE_NOTIFICATION_ID = 1201

class ReleaseUpdateWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val release = try {
            fetchLatestRelease()
        } catch (_: Exception) {
            return Result.retry()
        } ?: return Result.success()

        val currentVersion = currentVersionName(applicationContext) ?: return Result.failure()
        val releaseVersion = parseVersion(release.tagName) ?: return Result.success()
        val installedVersion = parseVersion(currentVersion) ?: return Result.failure()
        if (compareVersions(releaseVersion, installedVersion) <= 0) return Result.success()

        val prefs = applicationContext.getSharedPreferences(RELEASE_PREFS, Context.MODE_PRIVATE)
        if (prefs.getString(KEY_NOTIFIED_TAG, null) == release.tagName) return Result.success()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(applicationContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) return Result.success()

        postUpdateNotification(release)
        prefs.edit().putString(KEY_NOTIFIED_TAG, release.tagName).apply()
        return Result.success()
    }

    private fun fetchLatestRelease(): ReleaseInfo? {
        val connection = (URL(RELEASE_CHECK_URL).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 10_000
            readTimeout = 10_000
            setRequestProperty("Accept", "application/vnd.github+json")
            setRequestProperty("User-Agent", "ShadowPing-Android")
        }

        return try {
            when (val status = connection.responseCode) {
                HttpURLConnection.HTTP_OK -> {
                    val body = connection.inputStream.bufferedReader().use { it.readText() }
                    val json = JSONObject(body)
                    val tag = json.optString("tag_name").takeIf { it.isNotBlank() } ?: return null
                    val url = json.optString("html_url").takeIf { it.startsWith("https://github.com/") }
                        ?: RELEASE_PAGE_URL
                    val title = json.optString("name").takeIf { it.isNotBlank() } ?: tag
                    ReleaseInfo(tag, title, url)
                }
                HttpURLConnection.HTTP_NOT_FOUND -> null
                in 500..599 -> throw IllegalStateException("GitHub returned HTTP $status")
                else -> null
            }
        } finally {
            connection.disconnect()
        }
    }

    private fun postUpdateNotification(release: ReleaseInfo) {
        val manager = applicationContext.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    RELEASE_CHANNEL_ID,
                    "App-Updates",
                    NotificationManager.IMPORTANCE_DEFAULT
                ).apply { description = "Hinweise auf neue ShadowPing-Versionen." }
            )
        }

        val intent = Intent(Intent.ACTION_VIEW, Uri.parse(release.url))
        val pendingIntent = PendingIntent.getActivity(
            applicationContext,
            release.tagName.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val text = "Version ${release.tagName} ist jetzt verfügbar. Tippe hier, um das GitHub-Release anzusehen."
        manager.notify(
            RELEASE_NOTIFICATION_ID,
            NotificationCompat.Builder(applicationContext, RELEASE_CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_shadowping_foreground_png)
                .setContentTitle("ShadowPing-Update verfügbar")
                .setContentText(text)
                .setStyle(NotificationCompat.BigTextStyle().bigText("${release.title}\n$text"))
                .setContentIntent(pendingIntent)
                .setAutoCancel(true)
                .setPriority(NotificationCompat.PRIORITY_DEFAULT)
                .build()
        )
    }
}

private data class ReleaseInfo(val tagName: String, val title: String, val url: String)

private fun currentVersionName(context: Context): String? =
    runCatching { context.packageManager.getPackageInfo(context.packageName, 0).versionName }.getOrNull()

private fun parseVersion(value: String): List<Int>? {
    val normalized = value.trim().removePrefix("v").removePrefix("V")
    if (!normalized.matches(Regex("\\d+(\\.\\d+){0,3}"))) return null
    return normalized.split('.').mapNotNull(String::toIntOrNull).takeIf { it.size == normalized.count { c -> c == '.' } + 1 }
}

private fun compareVersions(left: List<Int>, right: List<Int>): Int {
    val partCount = maxOf(left.size, right.size)
    for (index in 0 until partCount) {
        val comparison = (left.getOrElse(index) { 0 }).compareTo(right.getOrElse(index) { 0 })
        if (comparison != 0) return comparison
    }
    return 0
}

object ReleaseUpdateScheduler {
    private val networkConstraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun schedule(context: Context) {
        val workManager = WorkManager.getInstance(context)
        val immediateCheck = OneTimeWorkRequestBuilder<ReleaseUpdateWorker>()
            .setConstraints(networkConstraints)
            .build()
        workManager.enqueueUniqueWork(RELEASE_WORK_NAME, ExistingWorkPolicy.KEEP, immediateCheck)

        val periodicCheck = PeriodicWorkRequestBuilder<ReleaseUpdateWorker>(12, TimeUnit.HOURS)
            .setConstraints(networkConstraints)
            .build()
        workManager.enqueueUniquePeriodicWork(
            RELEASE_PERIODIC_WORK_NAME,
            ExistingPeriodicWorkPolicy.KEEP,
            periodicCheck
        )
    }
}
