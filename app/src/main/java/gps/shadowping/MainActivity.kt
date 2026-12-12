package gps.shadowping

import android.Manifest
import android.annotation.SuppressLint
import android.app.Notification
import android.app.ActivityManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.BroadcastReceiver
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.PowerManager
import android.provider.Settings
import android.view.ViewGroup
import android.webkit.GeolocationPermissions
import android.webkit.JavascriptInterface
import android.webkit.PermissionRequest
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import org.json.JSONObject

private const val SHADOWPING_HOST = "shadowping.twils.de"
private const val START_URL = "https://shadowping.twils.de"
private const val AUTH_CALLBACK_SCHEME = "shadowping"
private const val AUTH_CALLBACK_HOST = "auth-callback"
private const val CHECK_APP_HOST = "check-app"
private const val ACTION_LOCATION_UPDATE = "gps.shadowping.LOCATION_UPDATE"
private const val ACTION_UPDATE_INTERVAL = "gps.shadowping.UPDATE_INTERVAL"
private const val PERMISSION_PREFS = "permission_setup"
private const val KEY_BACKGROUND_PROMPTED = "background_prompted"
private const val KEY_BATTERY_PROMPTED = "battery_prompted"
private const val KEY_RELEASE_NOTIFICATIONS_PROMPTED = "release_notifications_prompted"
private const val LOCATION_SENT_CHANNEL_ID = "shadowping_location_sent"
private const val LOCATION_SENT_NOTIFICATION_ID = 1202

class MainActivity : ComponentActivity() {
    private var webView: WebView? = null
    private var launchUrl by mutableStateOf(START_URL)
    private var isDarkTheme by mutableStateOf(true)
    private val nativeBridge by lazy { AndroidBridge(this) }
    private val locationReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            val payload = JSONObject().apply {
                put("latitude", intent?.getDoubleExtra("latitude", 0.0))
                put("longitude", intent?.getDoubleExtra("longitude", 0.0))
                put("accuracy", intent?.getFloatExtra("accuracy", 0f))
                put("heading", intent?.getFloatExtra("heading", Float.NaN)?.takeIf { it.isFinite() })
                put("speed", intent?.getFloatExtra("speed", Float.NaN)?.takeIf { it.isFinite() })
                put("timestamp", intent?.getLongExtra("timestamp", System.currentTimeMillis()))
            }
            webView?.post {
                webView?.evaluateJavascript(
                    "window.dispatchEvent(new CustomEvent('shadowping-native-location',{detail:$payload}))",
                    null
                )
            }
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        ReleaseUpdateScheduler.schedule(applicationContext)
        val systemIsDark = (resources.configuration.uiMode and Configuration.UI_MODE_NIGHT_MASK) == Configuration.UI_MODE_NIGHT_YES
        isDarkTheme = getSharedPreferences("appearance", MODE_PRIVATE).getBoolean("dark_mode", systemIsDark)
        ContextCompat.registerReceiver(this, locationReceiver, IntentFilter(ACTION_LOCATION_UPDATE), ContextCompat.RECEIVER_NOT_EXPORTED)
        val data = intent?.data
        if (data?.scheme == AUTH_CALLBACK_SCHEME && data.host == CHECK_APP_HOST) {
            finish()
            return
        }
        launchUrl = resolveLaunchUrl(intent?.data)

        setContent {
            MaterialTheme(colorScheme = if (isDarkTheme) darkColorScheme() else lightColorScheme()) {
                Surface(modifier = Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
                    AppRoot()
                }
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        val data = intent.data
        if (data?.scheme == AUTH_CALLBACK_SCHEME && data.host == CHECK_APP_HOST) {
            finish()
            return
        }
        launchUrl = resolveLaunchUrl(data)
        webView?.let {
            it.tag = launchUrl
            it.loadUrl(launchUrl)
        }
    }

    override fun onDestroy() {
        runCatching { unregisterReceiver(locationReceiver) }
        webView?.destroy()
        webView = null
        if (isFinishing) stopService(Intent(this, ShadowPingForegroundService::class.java))
        super.onDestroy()
    }

    private fun resolveLaunchUrl(uri: Uri?): String {
        if (uri == null) return START_URL
        return when {
            uri.scheme == AUTH_CALLBACK_SCHEME && uri.host == AUTH_CALLBACK_HOST -> {
                buildString {
                    append(START_URL)
                    append("/auth")
                    uri.query?.takeIf { it.isNotBlank() }?.let { append("?"); append(it) }
                    uri.fragment?.takeIf { it.isNotBlank() }?.let { append("#"); append(it) }
                }
            }
            uri.scheme == "https" && uri.host == SHADOWPING_HOST -> uri.toString()
            else -> START_URL
        }
    }

    private fun openExternal(uri: Uri) {
        runCatching {
            startActivity(Intent(Intent.ACTION_VIEW, uri).apply { addCategory(Intent.CATEGORY_BROWSABLE) })
        }
    }

    private fun hasForegroundLocationPermission(): Boolean =
        ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun hasBackgroundLocationPermission(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
            ContextCompat.checkSelfPermission(this, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED

    private fun isIgnoringBatteryOptimizations(): Boolean =
        Build.VERSION.SDK_INT < Build.VERSION_CODES.M ||
            getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(packageName) == true

    internal fun openAppLocationSettings() {
        runCatching {
            startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                data = Uri.parse("package:$packageName")
            })
        }
    }

    internal fun requestBatteryOptimizationExemption() {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M || isIgnoringBatteryOptimizations()) return
        runCatching {
            startActivity(Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS).apply {
                data = Uri.parse("package:$packageName")
            })
        }.onFailure {
            runCatching { startActivity(Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS)) }
        }
    }

    internal fun setAppTheme(isDark: Boolean) {
        runOnUiThread {
            isDarkTheme = isDark
            getSharedPreferences("appearance", MODE_PRIVATE).edit().putBoolean("dark_mode", isDark).apply()
        }
    }

    @Composable
    private fun AppRoot() {
        val context = LocalContext.current
        var isLoading by remember { mutableStateOf(true) }
        var showPermissionDialog by remember { mutableStateOf(false) }
        var showBackgroundDialog by remember { mutableStateOf(false) }
        var showBatteryDialog by remember { mutableStateOf(false) }
        var showReleaseNotificationDialog by remember { mutableStateOf(false) }
        val permissionPrefs = remember { getSharedPreferences(PERMISSION_PREFS, MODE_PRIVATE) }

        fun showBatteryPromptIfNeeded() {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M && !isIgnoringBatteryOptimizations() &&
                !permissionPrefs.getBoolean(KEY_BATTERY_PROMPTED, false)
            ) showBatteryDialog = true
        }

        val backgroundSettingsLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.StartActivityForResult()
        ) {
            if (hasBackgroundLocationPermission()) showBatteryPromptIfNeeded() else showBackgroundDialog = true
        }
        val backgroundPermissionLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            if (granted) showBatteryPromptIfNeeded() else showBackgroundDialog = true
        }
        val notificationLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { granted ->
            webView?.evaluateJavascript(
                "window.dispatchEvent(new CustomEvent('shadowping-notification-permission',{detail:{granted:$granted}}))",
                null
            )
        }
        val releaseNotificationLauncher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestPermission()
        ) { }
        DisposableEffect(notificationLauncher) {
            nativeBridge.notificationPermissionRequester = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            }
            onDispose { nativeBridge.notificationPermissionRequester = null }
        }

        val permissions = remember {
            mutableListOf(
                Manifest.permission.ACCESS_FINE_LOCATION,
                Manifest.permission.ACCESS_COARSE_LOCATION
            ).toTypedArray()
        }

        val launcher = rememberLauncherForActivityResult(
            ActivityResultContracts.RequestMultiplePermissions()
        ) { result ->
            val locationGranted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
                result[Manifest.permission.ACCESS_COARSE_LOCATION] == true || hasForegroundLocationPermission()
            showPermissionDialog = !locationGranted
            if (!locationGranted) {
                Toast.makeText(context, "Standortzugriff wird für eine Spielrunde benötigt.", Toast.LENGTH_LONG).show()
            } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasBackgroundLocationPermission()) {
                permissionPrefs.edit().putBoolean(KEY_BACKGROUND_PROMPTED, true).apply()
                if (Build.VERSION.SDK_INT == Build.VERSION_CODES.Q) {
                    backgroundPermissionLauncher.launch(Manifest.permission.ACCESS_BACKGROUND_LOCATION)
                } else {
                    backgroundSettingsLauncher.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                        data = Uri.parse("package:$packageName")
                    })
                }
            } else {
                showBatteryPromptIfNeeded()
            }
        }

        LaunchedEffect(Unit) {
            val hasLocation = hasForegroundLocationPermission()
            showPermissionDialog = !hasLocation
            if (hasLocation) {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q && !hasBackgroundLocationPermission() &&
                    !permissionPrefs.getBoolean(KEY_BACKGROUND_PROMPTED, false)
                ) showBackgroundDialog = true else showBatteryPromptIfNeeded()
            }

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                hasLocation && hasBackgroundLocationPermission() &&
                (isIgnoringBatteryOptimizations() || permissionPrefs.getBoolean(KEY_BATTERY_PROMPTED, false)) &&
                ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED &&
                !permissionPrefs.getBoolean(KEY_RELEASE_NOTIFICATIONS_PROMPTED, false)
            ) showReleaseNotificationDialog = true
        }

        if (showReleaseNotificationDialog) {
            AlertDialog(
                onDismissRequest = {
                    showReleaseNotificationDialog = false
                    permissionPrefs.edit().putBoolean(KEY_RELEASE_NOTIFICATIONS_PROMPTED, true).apply()
                },
                title = { Text("Update-Hinweise erlauben") },
                text = { Text("ShadowPing kann dich benachrichtigen, wenn auf GitHub eine neuere App-Version erscheint.") },
                confirmButton = {
                    Button(onClick = {
                        showReleaseNotificationDialog = false
                        permissionPrefs.edit().putBoolean(KEY_RELEASE_NOTIFICATIONS_PROMPTED, true).apply()
                        releaseNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                    }) { Text("Benachrichtigungen erlauben") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showReleaseNotificationDialog = false
                        permissionPrefs.edit().putBoolean(KEY_RELEASE_NOTIFICATIONS_PROMPTED, true).apply()
                    }) { Text("Später") }
                }
            )
        }

        if (showPermissionDialog) {
            AlertDialog(
                onDismissRequest = { },
                title = { Text("Berechtigungen benötigt") },
                text = {
                    Column {
                        Text("ShadowPing braucht deinen Standort für aktive Spielrunden. Nach der Freigabe öffnet sich die Android-Berechtigungsseite. Wähle dort unter Standort die Option ‚Immer zulassen‘, damit das Spiel bei gesperrtem Bildschirm weiterlaufen kann.")
                    }
                },
                confirmButton = {
                    Button(onClick = {
                        showPermissionDialog = false
                        launcher.launch(permissions)
                    }) { Text("Weiter") }
                }
            )
        }

        if (showBackgroundDialog) {
            AlertDialog(
                onDismissRequest = {
                    showBackgroundDialog = false
                    permissionPrefs.edit().putBoolean(KEY_BACKGROUND_PROMPTED, true).apply()
                    showBatteryPromptIfNeeded()
                },
                title = { Text("Standort im Hintergrund erlauben") },
                text = { Text("Öffne die App-Berechtigungen und stelle den Standort auf ‚Immer zulassen‘. Android zeigt diese Auswahl auf einer eigenen Einstellungsseite.") },
                confirmButton = {
                    Button(onClick = {
                        showBackgroundDialog = false
                        permissionPrefs.edit().putBoolean(KEY_BACKGROUND_PROMPTED, true).apply()
                        backgroundSettingsLauncher.launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS).apply {
                            data = Uri.parse("package:$packageName")
                        })
                    }) { Text("Standort-Einstellung öffnen") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showBackgroundDialog = false
                        permissionPrefs.edit().putBoolean(KEY_BACKGROUND_PROMPTED, true).apply()
                        showBatteryPromptIfNeeded()
                    }) { Text("Später") }
                }
            )
        }

        if (showBatteryDialog) {
            AlertDialog(
                onDismissRequest = {
                    showBatteryDialog = false
                    permissionPrefs.edit().putBoolean(KEY_BATTERY_PROMPTED, true).apply()
                },
                title = { Text("Akku-Optimierung anpassen") },
                text = { Text("Android kann Standort- und Netzwerkaktivität im Hintergrund einschränken. Erlaube ShadowPing, die Akku-Optimierung zu ignorieren, damit eine laufende Runde bei gesperrtem Bildschirm zuverlässiger aktualisiert wird.") },
                confirmButton = {
                    Button(onClick = {
                        showBatteryDialog = false
                        permissionPrefs.edit().putBoolean(KEY_BATTERY_PROMPTED, true).apply()
                        requestBatteryOptimizationExemption()
                    }) { Text("Akku-Einstellung öffnen") }
                },
                dismissButton = {
                    TextButton(onClick = {
                        showBatteryDialog = false
                        permissionPrefs.edit().putBoolean(KEY_BATTERY_PROMPTED, true).apply()
                    }) { Text("Später") }
                }
            )
        }

        Surface(modifier = Modifier.fillMaxSize(), color = Color(0xFF121212)) {
            Box(modifier = Modifier.fillMaxSize()) {
                WebScreen(
                    startUrl = launchUrl,
                    bridge = nativeBridge,
                    onWebViewCreated = {
                        webView = it
                        it.webViewClient = object : WebViewClient() {
                            override fun onPageFinished(view: WebView?, url: String?) {
                                super.onPageFinished(view, url); isLoading = false
                            }
                            override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean = handleUrl(request.url)
                            override fun shouldOverrideUrlLoading(view: WebView, url: String): Boolean = handleUrl(Uri.parse(url))
                            private fun handleUrl(uri: Uri): Boolean {
                                return when {
                                    uri.scheme == "https" && uri.host == SHADOWPING_HOST -> false
                                    uri.scheme == AUTH_CALLBACK_SCHEME && uri.host == AUTH_CALLBACK_HOST -> {
                                        launchUrl = resolveLaunchUrl(uri)
                                        true
                                    }
                                    else -> { openExternal(uri); true }
                                }
                            }
                        }
                    }
                )
                if (isLoading) {
                    CircularProgressIndicator(modifier = Modifier.align(Alignment.Center), color = Color(0xFF03DAC6))
                }
            }
        }
    }
}

@SuppressLint("SetJavaScriptEnabled")
@Composable
private fun WebScreen(
    startUrl: String,
    bridge: AndroidBridge,
    onWebViewCreated: (WebView) -> Unit
) {
    val context = LocalContext.current
    var jsDialogState by remember { mutableStateOf<JsDialogData?>(null) }
    var pendingCameraRequest by remember { mutableStateOf<PermissionRequest?>(null) }
    val cameraPermissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission()
    ) { granted ->
        val request = pendingCameraRequest
        pendingCameraRequest = null
        if (request != null) {
            if (granted) request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE)) else request.deny()
        }
    }

    jsDialogState?.let { dialog ->
        AlertDialog(
            onDismissRequest = { dialog.result.cancel(); jsDialogState = null },
            title = { Text("Hinweis") },
            text = { Text(dialog.message) },
            confirmButton = { TextButton(onClick = { dialog.result.confirm(); jsDialogState = null }) { Text("OK") } },
            dismissButton = {
                if (dialog.isConfirm) TextButton(onClick = { dialog.result.cancel(); jsDialogState = null }) { Text("Abbrechen") }
            }
        )
    }

    AndroidView(
        modifier = Modifier.fillMaxSize(),
        factory = {
            WebView(context).apply {
                layoutParams = ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT
                )
                configureShadowPingWebView(this)
                addJavascriptInterface(bridge, "AndroidShadowPing")
                webChromeClient = object : WebChromeClient() {
                    override fun onGeolocationPermissionsShowPrompt(origin: String, callback: GeolocationPermissions.Callback) {
                        val uri = runCatching { Uri.parse(origin) }.getOrNull()
                        val hasLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
                        callback.invoke(origin, uri?.scheme == "https" && uri.host == SHADOWPING_HOST && hasLocation, false)
                    }
                    override fun onPermissionRequest(request: PermissionRequest) {
                        val isOwnOrigin = request.origin.scheme == "https" && request.origin.host == SHADOWPING_HOST
                        val onlyCamera = request.resources.isNotEmpty() && request.resources.all { it == PermissionRequest.RESOURCE_VIDEO_CAPTURE }
                        if (!isOwnOrigin || !onlyCamera) {
                            request.deny()
                        } else if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                            request.grant(arrayOf(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                        } else {
                            pendingCameraRequest?.deny()
                            pendingCameraRequest = request
                            cameraPermissionLauncher.launch(Manifest.permission.CAMERA)
                        }
                    }
                    override fun onJsConfirm(v: WebView?, u: String?, m: String?, res: android.webkit.JsResult?): Boolean {
                        if (m != null && res != null) { jsDialogState = JsDialogData(m, res, true); return true }
                        return super.onJsConfirm(v, u, m, res)
                    }
                    override fun onJsAlert(v: WebView?, u: String?, m: String?, res: android.webkit.JsResult?): Boolean {
                        if (m != null && res != null) { jsDialogState = JsDialogData(m, res, false); return true }
                        return super.onJsAlert(v, u, m, res)
                    }
                }
                onWebViewCreated(this)
                tag = startUrl
                loadUrl(startUrl)
            }
        },
        update = {
            if (it.tag != startUrl) {
                it.tag = startUrl
                it.loadUrl(startUrl)
            }
        }
    )
}

private data class JsDialogData(val message: String, val result: android.webkit.JsResult, val isConfirm: Boolean)

private fun configureShadowPingWebView(webView: WebView) {
    webView.settings.apply {
        javaScriptEnabled = true
        domStorageEnabled = true
        mediaPlaybackRequiresUserGesture = false
        allowFileAccess = false
        allowContentAccess = false
        javaScriptCanOpenWindowsAutomatically = true
        setGeolocationEnabled(true)
        cacheMode = WebSettings.LOAD_DEFAULT
        setSupportMultipleWindows(true)
    }
}

class AndroidBridge(private val context: Context) {
    @Volatile var notificationPermissionRequester: (() -> Unit)? = null

    private fun notificationsEnabled(): Boolean =
        NotificationManagerCompat.from(context).areNotificationsEnabled()

    private fun appContentIntent(): PendingIntent = PendingIntent.getActivity(
        context,
        0,
        Intent(context, MainActivity::class.java),
        PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
    )

    private fun openNotificationSettings() {
        runCatching {
            context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).apply {
                putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
            })
        }
    }

    @JavascriptInterface fun isNativeWrapper(): Boolean = true
    @JavascriptInterface fun setTheme(isDark: Boolean) {
        (context as? MainActivity)?.setAppTheme(isDark)
    }
    @JavascriptInterface fun setGameTracking(enabled: Boolean, intervalSeconds: Int): Boolean {
        if (!enabled) return runCatching {
            context.stopService(Intent(context, ShadowPingForegroundService::class.java))
        }.getOrDefault(false)
        val hasLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!hasLocation) return false
        val interval = intervalSeconds.coerceIn(5, 900)
        val activityManager = context.getSystemService(ActivityManager::class.java)
        val alreadyRunning = activityManager?.getRunningServices(Int.MAX_VALUE)
            ?.any { it.service.className == ShadowPingForegroundService::class.java.name } == true
        if (alreadyRunning) {
            context.sendBroadcast(Intent(ACTION_UPDATE_INTERVAL).setPackage(context.packageName).putExtra("interval_seconds", interval))
            return true
        }
        return runCatching {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ShadowPingForegroundService::class.java)
                    .putExtra("interval_seconds", interval)
            )
            true
        }.getOrDefault(false)
    }
    @JavascriptInterface fun getAppStatus(): String {
        return JSONObject().apply {
            put("isInstalled", true)
            val hasLocation = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
            val hasBackground = Build.VERSION.SDK_INT < Build.VERSION_CODES.Q ||
                ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_BACKGROUND_LOCATION) == PackageManager.PERMISSION_GRANTED
            put("locationPermission", if (!hasLocation) "denied" else if (hasBackground) "always" else "while-in-use")
            put("backgroundLocationPermission", hasBackground)
            put("cameraPermission", if (ContextCompat.checkSelfPermission(context, Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) "granted" else "denied")
            put("notificationPermission", if (notificationsEnabled()) "granted" else "denied")
            put("batteryOptimizationIgnored", (context.getSystemService(PowerManager::class.java)?.isIgnoringBatteryOptimizations(context.packageName) == true) || Build.VERSION.SDK_INT < Build.VERSION_CODES.M)
        }.toString()
    }
    @JavascriptInterface fun openLocationSettings() {
        (context as? MainActivity)?.runOnUiThread { (context as? MainActivity)?.openAppLocationSettings() }
    }
    @JavascriptInterface fun openSettings(type: String) {
        openLocationSettings()
    }
    @JavascriptInterface fun requestBatteryOptimizationExemption() {
        (context as? MainActivity)?.runOnUiThread { (context as? MainActivity)?.requestBatteryOptimizationExemption() }
    }
    @JavascriptInterface fun getNotificationPermission(): String =
        if (notificationsEnabled()) "granted" else "denied"

    @JavascriptInterface fun requestNotificationPermission(): Boolean {
        if (notificationsEnabled()) return true
        val runtimePermissionGranted = Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU ||
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        if (runtimePermissionGranted) {
            (context as? ComponentActivity)?.runOnUiThread { openNotificationSettings() }
            return false
        }
        val requester = notificationPermissionRequester ?: return false
        (context as? ComponentActivity)?.runOnUiThread { requester.invoke() }
        return false
    }
    @JavascriptInterface fun showNotification(title: String, body: String, tag: String?): Boolean {
        if (!notificationsEnabled()) return false
        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(NotificationChannel("shadowping_alerts", "ShadowPing Hinweise", NotificationManager.IMPORTANCE_HIGH))
        }
        val n = NotificationCompat.Builder(context, "shadowping_alerts")
            .setSmallIcon(R.drawable.ic_shadowping_foreground_png)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(appContentIntent())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_HIGH)
            .setAutoCancel(true)
            .setCategory(Notification.CATEGORY_MESSAGE)
            .build()
        manager.notify(tag?.hashCode() ?: (title.hashCode() xor body.hashCode()), n)
        return true
    }

    @JavascriptInterface fun showLocationSentNotification(title: String, body: String): Boolean {
        if (!notificationsEnabled()) return false

        val manager = context.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(
                NotificationChannel(
                    LOCATION_SENT_CHANNEL_ID,
                    "Standort-Updates",
                    NotificationManager.IMPORTANCE_LOW
                ).apply {
                    description = "Leiser Hinweis, wenn dein Standort erfolgreich gesendet wurde."
                    setShowBadge(false)
                    enableVibration(false)
                    setSound(null, null)
                }
            )
        }

        val notification = NotificationCompat.Builder(context, LOCATION_SENT_CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_shadowping_foreground_png)
            .setContentTitle(title)
            .setContentText(body)
            .setContentIntent(appContentIntent())
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setSilent(true)
            .setOnlyAlertOnce(true)
            .setAutoCancel(true)
            .setShowWhen(true)
            .setWhen(System.currentTimeMillis())
            .setCategory(Notification.CATEGORY_STATUS)
            .build()
        manager.notify(LOCATION_SENT_NOTIFICATION_ID, notification)
        return true
    }
}
