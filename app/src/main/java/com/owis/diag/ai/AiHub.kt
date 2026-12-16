package com.owis.diag.ai

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.nsd.NsdManager
import android.net.nsd.NsdServiceInfo
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import com.owis.diag.MainActivity
import com.owis.diag.MainViewModel
import com.owis.diag.R
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import java.net.Inet4Address
import java.net.NetworkInterface
import java.security.SecureRandom

data class AiState(val on: Boolean = false, val running: Boolean = false, val access: AiAccess = AiAccess.Full, val token: String = "",
                   val port: Int = AiHub.PORT, val addresses: List<String> = emptyList(), val error: String? = null) {
    val url get() = addresses.firstOrNull()?.let { "http://$it:$port/mcp" } ?: ""
}

/** AI access: the MCP server, its settings and the service that keeps it reachable while the screen is off. */
@SuppressLint("StaticFieldLeak")
object AiHub {
    const val PORT = 8484
    private lateinit var app: Context
    @Volatile var vm: MainViewModel? = null
    private val _state = MutableStateFlow(AiState())
    val state = _state.asStateFlow()
    private var server: McpServer? = null
    private var tools: OwisTools? = null
    private val prefs get() = app.getSharedPreferences("owis", Context.MODE_PRIVATE)

    fun init(ctx: Context, model: MainViewModel) {
        val first = !::app.isInitialized
        vm = model; load(ctx)
        if (first && _state.value.on) startService()
    }
    /** Settings only (the service may be restarted by Android before the app's screen exists). */
    @Synchronized internal fun load(ctx: Context) {
        if (::app.isInitialized) return
        app = ctx.applicationContext
        var t = prefs.getString("ai_token", "") ?: ""
        if (t.isEmpty()) { t = newToken(); prefs.edit().putString("ai_token", t).apply() }
        val acc = runCatching { AiAccess.valueOf(prefs.getString("ai_access", "Full")!!) }.getOrDefault(AiAccess.Full)
        _state.update { it.copy(token = t, access = acc, on = prefs.getBoolean("ai_on", false)) }
    }
    fun detach(model: MainViewModel) { if (vm === model) vm = null }

    private fun newToken(): String {
        val abc = "abcdefghjkmnpqrstuvwxyz23456789"; val r = SecureRandom()
        return (1..24).map { abc[r.nextInt(abc.length)] }.joinToString("")
    }
    fun newPairing() { val t = newToken(); prefs.edit().putString("ai_token", t).apply(); _state.update { it.copy(token = t) } }
    fun setAccess(a: AiAccess) { prefs.edit().putString("ai_access", a.name).apply(); _state.update { it.copy(access = a) }
        if (_state.value.on) startService() }            // refresh the notification text
    fun setOn(on: Boolean) {
        prefs.edit().putBoolean("ai_on", on).apply(); _state.update { it.copy(on = on, error = null) }
        if (on) startService() else app.stopService(Intent(app, AiService::class.java))
    }
    /** "Ask on the phone" with the screen off or OWIS in the background: a notification that opens the question. */
    fun notifyAsk(title: String, text: String) = runCatching {
        if (!::app.isInitialized) return@runCatching
        val nm = app.getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel("ai_ask", "AI asks to change something", NotificationManager.IMPORTANCE_HIGH))
        val open = PendingIntent.getActivity(app, 2, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(app, "ai_ask") else @Suppress("DEPRECATION") Notification.Builder(app))
            .setSmallIcon(R.drawable.ic_launcher_monochrome).setContentTitle("AI: $title").setContentText("Tap to allow or decline")
            .setStyle(Notification.BigTextStyle().bigText(text)).setContentIntent(open).setAutoCancel(true)
            .setCategory(Notification.CATEGORY_CALL).build()
        nm.notify(ASK_ID, n)
    }
    fun clearAsk() { runCatching { app.getSystemService(NotificationManager::class.java).cancel(ASK_ID) } }
    private const val ASK_ID = 8

    fun recent(): List<String> = server?.recent?.toList() ?: emptyList()
    fun refreshAddresses() = _state.update { it.copy(addresses = addresses()) }

    private fun startService() {
        val i = Intent(app, AiService::class.java)
        runCatching { if (Build.VERSION.SDK_INT >= 26) app.startForegroundService(i) else app.startService(i) }
            .onFailure { e -> _state.update { it.copy(error = "Could not start: ${e.message}") } }
    }

    /** Called by the service. */
    internal fun startServer(): Boolean {
        val version = runCatching { app.packageManager.getPackageInfo(app.packageName, 0).versionName }.getOrNull() ?: "?"
        val t = tools ?: OwisTools({ vm }, { _state.value.access }, app.cacheDir, version).also { tools = it }
        val s = server ?: McpServer(t, PORT, { _state.value.token }, version).also { server = it }
        val ok = s.start()
        _state.update { it.copy(running = ok, addresses = addresses(), error = if (ok) null else "Port $PORT is in use") }
        return ok
    }
    internal fun stopServer() { server?.stop(); server = null; _state.update { it.copy(running = false) } }

    /** This phone's IPv4 addresses on Wi-Fi / hotspot / Ethernet (not mobile data). */
    fun addresses(): List<String> = runCatching {
        NetworkInterface.getNetworkInterfaces().toList().filter { it.isUp && !it.isLoopback }
            .sortedBy { n -> when { n.name.startsWith("wlan") -> 0; n.name.startsWith("ap") || n.name.startsWith("swlan") -> 1; n.name.startsWith("eth") -> 2; else -> 3 } }
            .filter { n -> !n.name.startsWith("rmnet") && !n.name.startsWith("ccmni") && !n.name.startsWith("dummy") && !n.name.startsWith("tun") }
            .flatMap { n -> n.inetAddresses.toList().filterIsInstance<Inet4Address>().filter { it.isSiteLocalAddress }.map { it.hostAddress ?: "" } }
            .filter { it.isNotEmpty() }.distinct()
    }.getOrDefault(emptyList())

    /** The text to paste into an AI client's setup. */
    fun setupText(s: AiState = _state.value): String {
        val url = s.url.ifEmpty { "http://<phone-ip>:$PORT/mcp" }
        return """OWIS AI access (same Wi-Fi as the phone)
URL:    $url
Token:  ${s.token}
Header: Authorization: Bearer ${s.token}

Claude Code:
claude mcp add --transport http owis $url --header "Authorization: Bearer ${s.token}"

Claude Desktop / other clients that start a local command (claude_desktop_config.json → mcpServers):
"owis": { "command": "npx", "args": ["-y", "mcp-remote", "$url", "--allow-http", "--header", "Authorization: Bearer ${s.token}"] }

Cursor / VS Code / LM Studio (mcp.json):
"owis": { "url": "$url", "headers": { "Authorization": "Bearer ${s.token}" } }

Any other AI or script (plain HTTP + JSON):
GET  ${url.removeSuffix("/mcp")}/tools        POST ${url.removeSuffix("/mcp")}/call/<tool>
GET  ${url.removeSuffix("/mcp")}/openapi.json GET  ${url.removeSuffix("/mcp")}/guide
(send the same Authorization header)"""
    }
}

/** Keeps the AI server reachable while the screen is off: foreground service, Wi-Fi and CPU locks, network discovery. */
class AiService : Service() {
    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var nsd: NsdManager? = null
    private var nsdListener: NsdManager.RegistrationListener? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        AiHub.load(this)
        val nm = getSystemService(NotificationManager::class.java)
        if (Build.VERSION.SDK_INT >= 26) nm.createNotificationChannel(NotificationChannel(CHANNEL, "AI access", NotificationManager.IMPORTANCE_LOW))
        val ok = AiHub.startServer()
        val st = AiHub.state.value
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        val n = (if (Build.VERSION.SDK_INT >= 26) Notification.Builder(this, CHANNEL) else @Suppress("DEPRECATION") Notification.Builder(this))
            .setSmallIcon(R.drawable.ic_launcher_monochrome).setContentTitle("AI access is on (${st.access.label})")
            .setContentText(if (ok) st.url.ifEmpty { "Waiting for Wi-Fi" } else (st.error ?: "Could not start"))
            .setContentIntent(open).setOngoing(true).build()
        if (Build.VERSION.SDK_INT >= 29) startForeground(NOTE_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE)
        else startForeground(NOTE_ID, n)
        if (!ok) { stopSelf(); return START_NOT_STICKY }
        lock(); advertise()
        return START_STICKY
    }

    @Suppress("DEPRECATION")
    private fun lock() {
        if (wifiLock == null) wifiLock = (applicationContext.getSystemService(WIFI_SERVICE) as WifiManager)
            .createWifiLock(if (Build.VERSION.SDK_INT >= 29) WifiManager.WIFI_MODE_FULL_LOW_LATENCY else WifiManager.WIFI_MODE_FULL_HIGH_PERF, "owis:ai")
            .apply { setReferenceCounted(false); acquire() }
        if (wakeLock == null) wakeLock = (getSystemService(POWER_SERVICE) as PowerManager).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "owis:ai")
            .apply { setReferenceCounted(false); acquire() }
    }

    /** "_owis._tcp" (and the MCP path in the TXT record), so tools on the network can find the phone. */
    private fun advertise() {
        if (nsdListener != null) return
        runCatching {
            val info = NsdServiceInfo().apply { serviceName = "OWIS"; serviceType = "_owis._tcp"; port = AiHub.PORT
                setAttribute("path", "/mcp"); setAttribute("proto", "mcp-streamable-http") }
            val l = object : NsdManager.RegistrationListener {
                override fun onServiceRegistered(i: NsdServiceInfo) {}
                override fun onRegistrationFailed(i: NsdServiceInfo, e: Int) {}
                override fun onServiceUnregistered(i: NsdServiceInfo) {}
                override fun onUnregistrationFailed(i: NsdServiceInfo, e: Int) {}
            }
            nsd = getSystemService(NSD_SERVICE) as NsdManager
            nsd!!.registerService(info, NsdManager.PROTOCOL_DNS_SD, l); nsdListener = l
        }
    }

    override fun onDestroy() {
        runCatching { nsdListener?.let { nsd?.unregisterService(it) } }; nsdListener = null
        runCatching { wifiLock?.release() }; wifiLock = null
        runCatching { wakeLock?.release() }; wakeLock = null
        AiHub.stopServer()
        super.onDestroy()
    }

    companion object { private const val CHANNEL = "ai"; private const val NOTE_ID = 7 }
}
