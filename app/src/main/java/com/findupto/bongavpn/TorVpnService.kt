package com.findupto.bongavpn

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.net.VpnService
import android.os.Build
import android.os.ParcelFileDescriptor
import android.system.OsConstants
import android.util.Log
import androidx.core.app.NotificationCompat
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.io.File
import java.io.FileOutputStream
import java.net.InetSocketAddress
import java.net.Socket
import java.net.Proxy
import java.net.URL
import org.json.JSONObject

/**
 * Cattura tutto il traffico del telefono (IPv4 e IPv6) con una VpnService,
 * lo consegna a hev-socks5-tunnel (vendored, vedi src/main/jni) che lo
 * traduce in connessioni SOCKS5 verso il processo Tor locale avviato da
 * TorManager (127.0.0.1:9050).
 *
 * DNS: il resolver di sistema viene puntato all'IP finto 198.18.0.2, che
 * hev risponde internamente (feature "mapdns"): assegna IP virtuali ai
 * domini e quando la connessione TCP parte, manda al SOCKS5 di Tor il NOME
 * dominio invece dell'IP -> la risoluzione vera avviene sull'exit node.
 * L'UDP (a parte il DNS intercettato da mapdns) viene droppato: non gli
 * passiamo alcun relay UDP.
 *
 * Kill-switch: il tunnel VPN viene stabilito SUBITO, prima di avviare Tor.
 * Finché Tor non è raggiungibile, il traffico dentro il tunnel viene
 * scartato (blackhole): non c'e' nessuna finestra in cui esce in clearnet,
 * neanche durante bootstrap o riavvii.
 *
 * Watchdog: ogni WATCHDOG_INTERVAL_MS verifica che (a) il fd del TUN sia
 * ancora valido, (b) il processo Tor sia vivo, (c) il SOCKS5 risponda a un
 * handshake vero. Se qualcosa e' morto si riavvia SOLO la parte rotta,
 * lasciando in piedi il tunnel: nessun leak, al massimo qualche secondo di
 * traffico bloccato mentre Tor ribootstrappa (riusa la cache del
 * DataDirectory, quindi di solito e' rapido).
 */
class TorVpnService : VpnService() {

    companion object {
        const val ACTION_CONNECT = "com.findupto.bongavpn.CONNECT"
        const val ACTION_DISCONNECT = "com.findupto.bongavpn.DISCONNECT"
        const val ACTION_STATUS = "com.findupto.bongavpn.STATUS"
        const val EXTRA_STATUS = "status"
        private const val TAG = "TorVpnService"
        private const val CHANNEL_ID = "tor_button_channel"
        private const val NOTIF_ID = 1
        private const val WATCHDOG_INTERVAL_MS = 30_000L
        private const val TOR_RESTART_COOLDOWN_MS = 5_000L
        private const val SOCKS_PROBE_TIMEOUT_MS = 4_000
    }

    private var tunFd: ParcelFileDescriptor? = null
    private lateinit var torManager: TorManager
    private var scope: CoroutineScope? = null
    private var hevStarted = false
    private var lastTorRestartMs = 0L
    private var engineReady = false

    override fun onCreate() {
        super.onCreate()
        torManager = TorManager(applicationContext)
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                disconnect()
                return START_NOT_STICKY
            }
            else -> connect()
        }
        return START_STICKY
    }

    private fun connect() {
        if (scope != null) return // già connesso/connesso in corso

        startForeground(NOTIF_ID, buildNotification(getString(R.string.notif_connecting)))
        publishStatus(getString(R.string.notif_connecting))

        // 1) Tunnel subito: da qui in poi il traffico e' intrappolato.
        //    Se establish() fallisse (permessi ritirati ecc.) usciamo.
        if (!establishTunnel()) {
            Log.e(TAG, "establish() fallito, chiudo")
            disconnect()
            return
        }

        // 2) Tor + watchdog in coroutine proprie
        val s = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        scope = s
        s.launch { startTorUntilWorking() }
        s.launch { watchdogLoop() }
    }

    /**
     * Ciclo di avvio di Tor: riprova all'infinito (con cooldown) finché il
     * bootstrap non riesce e il SOCKS non risponde. Il tunnel resta sempre
     * su: i tentativi falliti bloccano il traffico, non lo filtrano in
     * clearnet.
     */
    private suspend fun startTorUntilWorking() {
        try {
            updateNotification("Preparing protected tunnel · 1/4")
            val started = torManager.start { progress -> updateNotification(progress) }
            if (!started || !torManager.isRunning || !socksAlive()) {
                failConnection("Connection failed · no Tor route available")
                return
            }
            updateNotification("Tor route ready · starting traffic bridge · 3/4")
            if (!hevStarted && !startHev()) {
                failConnection("Connection failed · traffic bridge could not start")
                return
            }
            updateNotification("Checking exit IP and country · 4/4")
            val exitInfo = fetchVerifiedTorExit()
            if (exitInfo == null) {
                Log.e(TAG, "Startup stopped: Tor Project could not verify this exit")
                failConnection("Connection failed · Tor exit verification failed")
                return
            }
            if (!ensureTrafficBridgeRunning()) {
                Log.e(TAG, "Startup stopped: Tor exit verified, but native TUN bridge is not running")
                failConnection("Connection failed · traffic bridge stopped after Tor verification")
                return
            }
            engineReady = true
            updateNotification("Connected · ${torManager.transportName} · $exitInfo")
        } catch (e: CancellationException) {
            throw e
        } catch (e: Exception) {
            Log.e(TAG, "VPN startup failed", e)
            failConnection("Connection failed · ${e.message ?: "startup error"}")
        }
    }

    private fun failConnection(reason: String) {
        engineReady = false
        stopHev()
        torManager.stop()
        try { tunFd?.close() } catch (_: Exception) {}
        tunFd = null
        scope?.coroutineContext?.cancelChildren()
        scope = null
        publishStatus(reason)
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }
    /** Verifica vera del SOCKS5: connessione + handshake iniziale. */
    private fun socksAlive(): Boolean {
        return try {
            Socket().use { sock ->
                sock.connect(InetSocketAddress("127.0.0.1", TorManager.SOCKS_PORT), SOCKS_PROBE_TIMEOUT_MS)
                sock.soTimeout = SOCKS_PROBE_TIMEOUT_MS
                val out = sock.getOutputStream()
                val inp = sock.getInputStream()
                out.write(byteArrayOf(0x05, 0x01, 0x00)) // greeting SOCKS5, no auth
                out.flush()
                val reply = ByteArray(2)
                var read = 0
                while (read < 2) {
                    val n = inp.read(reply, read, 2 - read)
                    if (n < 0) break
                    read += n
                }
                read == 2 && reply[0] == 0x05.toByte() && reply[1] == 0x00.toByte()
            }
        } catch (e: Exception) {
            false
        }
    }

    /**
     * Controllo periodico dello stato: fd del TUN, processo Tor, SOCKS.
     * Riavvia solo la componente rotta; il tunnel resta su.
     */
    private suspend fun watchdogLoop() {
        while (true) {
            delay(WATCHDOG_INTERVAL_MS)
            val fd = tunFd ?: break // servizio in chiusura
            try {
                if (!fd.fileDescriptor.valid()) {
                    Log.e(TAG, "watchdog: fd TUN non valido, ristabilisco il tunnel")
                    hardReconnect()
                    continue
                }
                if (!torManager.isRunning) {
                    if (engineReady) {
                        Log.e(TAG, "watchdog: Tor process died after connection, restarting")
                        restartTor()
                    }
                    // During first bootstrap, startTorUntilWorking owns retries.
                    continue
                }
                if (hevStarted && !TProxyService.TProxyIsRunning()) {
                    Log.e(TAG, "watchdog: native TUN bridge stopped, restarting")
                    hevStarted = false
                }
                if (!hevStarted && torManager.isRunning && socksAlive()) {
                    if (!startHev()) Log.e(TAG, "watchdog: TUN bridge restart failed")
                }
                if (!socksAlive()) {
                    val now = System.currentTimeMillis()
                    if (now - lastTorRestartMs > TOR_RESTART_COOLDOWN_MS) {
                        Log.e(TAG, "watchdog: SOCKS $SOCKS_PROBE_TIMEOUT_MS ms non risponde, riavvio Tor")
                        restartTor()
                    }
                }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Log.e(TAG, "watchdog: errore ciclo", e)
            }
        }
    }

    /** Riavvio del solo processo Tor, dentro il tunnel esistente. */
    private suspend fun restartTor() {
        lastTorRestartMs = System.currentTimeMillis()
        engineReady = false
        updateNotification(getString(R.string.notif_retrying))
        torManager.stop()
        startTorUntilWorking()
    }

    /**
     * Verify that the exit is genuinely Tor. Country lookup is deliberately
     * best-effort: geo-IP providers frequently rate-limit or block Tor exits.
     * A geo-IP outage must never tear down an otherwise healthy VPN tunnel.
     */
    private fun fetchVerifiedTorExit(): String? {
        val proxy = Proxy(Proxy.Type.SOCKS, InetSocketAddress("127.0.0.1", TorManager.SOCKS_PORT))
        val ip = try {
            val check = (URL("https://check.torproject.org/api/ip").openConnection(proxy) as javax.net.ssl.HttpsURLConnection).apply {
                connectTimeout = 15_000
                readTimeout = 15_000
                setRequestProperty("User-Agent", "BongaVPN/0.9")
            }
            try {
                val json = check.inputStream.bufferedReader().use { JSONObject(it.readText()) }
                if (!json.optBoolean("IsTor", false)) {
                    Log.e(TAG, "Tor exit verification returned IsTor=false")
                    return null
                }
                json.optString("IP").takeIf { it.isNotBlank() } ?: run {
                    Log.e(TAG, "Tor exit verification returned no IP")
                    return null
                }
            } finally {
                check.disconnect()
            }
        } catch (error: Exception) {
            Log.e(TAG, "Tor exit verification request failed", error)
            return null
        }

        val country = try {
            val geo = (URL("https://ipapi.co/$ip/country_name/").openConnection(proxy) as javax.net.ssl.HttpsURLConnection).apply {
                connectTimeout = 5_000
                readTimeout = 5_000
                setRequestProperty("User-Agent", "BongaVPN/0.9")
            }
            try {
                geo.inputStream.bufferedReader().use { it.readText().trim() }
                    .takeIf { it.isNotBlank() && it.length < 80 && !it.startsWith("{") }
            } finally {
                geo.disconnect()
            }
        } catch (error: Exception) {
            Log.w(TAG, "Tor exit country lookup unavailable; keeping verified tunnel up", error)
            null
        }
        return if (country != null) "$country · $ip" else "Verified Tor exit · $ip · country unavailable"
    }

    private fun establishTunnel(): Boolean {
        val builder = Builder()
            .setSession("Bonga VPN")
            .setMtu(TProxyService.TUNNEL_MTU)
            // Gateway virtuale della rete VPN: qui finisce tutto il traffico
            .addAddress(TProxyService.VIRTUAL_GATEWAY_IPV4, 32)
            .addRoute("0.0.0.0", 0)
            // IPv6 dentro il tunnel, altrimenti traffico v6 bypasserebbe la VPN
            .addAddress(TProxyService.IPV6_GATEWAY, 128)
            .addRoute("::", 0)
            // DNS finto: gestito da mapdns dentro hev-socks5-tunnel
            .addDnsServer(TProxyService.FAKE_DNS)

        // La nostra app deve parlare direttamente con Tor (loopback),
        // altrimenti Tor si instraderebbe attraverso se stesso
        builder.addDisallowedApplication(packageName)

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            builder.setMetered(false)
            builder.allowFamily(OsConstants.AF_INET)
            builder.allowFamily(OsConstants.AF_INET6)
        }

        val fd = builder.establish()
        if (fd == null) {
            Log.e(TAG, "establish() ha restituito null")
            return false
        }
        tunFd = fd
        return true
    }

    /** Ristabilisce tunnel+hev dopo la morte del fd (caso raro). */
    private suspend fun hardReconnect() {
        stopHev()
        try { tunFd?.close() } catch (_: Exception) {}
        tunFd = null
        if (establishTunnel() && torManager.isRunning && socksAlive()) {
            startHev()
        }
        // se Tor non fosse sano ci pensa startTorUntilWorking via watchdog
    }

    /** Config YAML per hev-socks5-tunnel, stesso schema di Orbot. */
    private fun writeHevConfig(): File {
        val file = File(cacheDir, "tproxy.conf")
        FileOutputStream(file).use { fos ->
            val conf =
                "misc:\n" +
                    "  log-level: warn\n" +
                    "  task-stack-size: ${TProxyService.TASK_SIZE}\n" +
                    "tunnel:\n" +
                    "  ipv4: ${TProxyService.VIRTUAL_GATEWAY_IPV4}\n" +
                    "  ipv6: '${TProxyService.IPV6_GATEWAY}'\n" +
                    "  mtu: ${TProxyService.TUNNEL_MTU}\n" +
                    "socks5:\n" +
                    "  address: 127.0.0.1\n" +
                    "  port: ${TorManager.SOCKS_PORT}\n" +
                    "  udp: ''\n" + // niente relay UDP: droppato by design
                    "mapdns:\n" +
                    "  address: ${TProxyService.FAKE_DNS}\n" +
                    "  port: 53\n" +
                    "  network: 240.0.0.0\n" +
                    "  netmask: 240.0.0.0\n" +
                    "  cache-size: 10000\n"
            Log.d(TAG, conf)
            fos.write(conf.toByteArray())
        }
        return file
    }

    /**
     * The native bridge can report a successful start before its worker thread
     * is fully running. Confirm it after Tor exit verification and retry cleanly.
     */
    private suspend fun ensureTrafficBridgeRunning(): Boolean {
        repeat(3) { attempt ->
            if (TProxyService.TProxyIsRunning()) return true
            Log.w(TAG, "Native TUN bridge not running; restart attempt ${attempt + 1}/3")
            stopHev()
            delay(500)
            if (startHev()) {
                delay(750)
                if (TProxyService.TProxyIsRunning()) return true
            }
        }
        return TProxyService.TProxyIsRunning()
    }

    private fun startHev(): Boolean {
        val fd = tunFd ?: return false
        val conf = writeHevConfig()
        val started = TProxyService.TProxyStartService(conf.absolutePath, fd.fd)
        Log.i(TAG, "TProxyStartService: $started")
        hevStarted = started
        return started
    }

    private fun stopHev() {
        if (!hevStarted) return
        try {
            TProxyService.TProxyStopService()
        } catch (e: Exception) {
            Log.w(TAG, "stop tun2socks", e)
        }
        hevStarted = false
    }

    private fun disconnect() {
        engineReady = false
        scope?.coroutineContext?.cancelChildren()
        scope = null
        stopHev()
        try { tunFd?.close() } catch (_: Exception) {}
        tunFd = null
        torManager.stop()
        publishStatus(getString(R.string.notif_disconnected))
        stopForeground(STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    override fun onDestroy() {
        disconnect()
        super.onDestroy()
    }

    override fun onRevoke() {
        disconnect()
        super.onRevoke()
    }

    private fun createNotificationChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID,
            getString(R.string.notif_channel),
            NotificationManager.IMPORTANCE_LOW
        )
        getSystemService(NotificationManager::class.java).createNotificationChannel(channel)
    }

    private fun buildNotification(text: String): Notification {
        val stopIntent = Intent(this, TorVpnService::class.java).apply { action = ACTION_DISCONNECT }
        val stopPending = PendingIntent.getService(
            this, 0, stopIntent, PendingIntent.FLAG_IMMUTABLE
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(text)
            .setSmallIcon(android.R.drawable.stat_sys_warning)
            .setOngoing(true)
            .addAction(0, getString(R.string.notif_disconnect), stopPending)
            .build()
    }

    private fun updateNotification(text: String) {
        getSystemService(NotificationManager::class.java).notify(NOTIF_ID, buildNotification(text))
        publishStatus(text)
    }

    private fun publishStatus(text: String) {
        getSharedPreferences("vpn_state", MODE_PRIVATE).edit().putString("status", text).apply()
        sendBroadcast(Intent(ACTION_STATUS).setPackage(packageName).putExtra(EXTRA_STATUS, text))
    }
}
