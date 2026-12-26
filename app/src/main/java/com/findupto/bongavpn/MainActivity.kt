package com.findupto.bongavpn

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.Uri
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.AdapterView
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.work.WorkManager

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var connect: Button
    private lateinit var countryPicker: Spinner
    private lateinit var protocolPicker: Spinner
    private var activeProtocol = 0
    private lateinit var progress: ProgressBar
    private lateinit var bridgeInput: EditText
    private lateinit var publicServerList: LinearLayout
    private lateinit var serverDirectoryStatus: TextView
    private var connecting = false
    private var cachedPublicServers: List<PublicVpnServer> = emptyList()
    private var sortBySpeed = false
    private var displayedServerCount = 50
    private lateinit var showMoreServers: Button
    private lateinit var serverSearch: EditText

    private val countries = listOf(
        "Auto · Tor selects exit (not speed-tested)" to "AUTO",
        "United States" to "US", "United Kingdom" to "GB",
        "Germany" to "DE", "Netherlands" to "NL", "France" to "FR",
        "Switzerland" to "CH", "Sweden" to "SE", "Canada" to "CA",
        "Singapore" to "SG", "Japan" to "JP", "Australia" to "AU"
    )

    private val wireGuardFilePicker = registerForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) {
            try {
                val config = contentResolver.openInputStream(uri)?.use {
                    WireGuardController.readLimited(it)
                } ?: error("Could not read selected file")
                WireGuardController.validateAndSave(this, config)
                showStatus("WireGuard profile imported securely · ready to connect")
            } catch (error: Exception) {
                showStatus("WireGuard import failed · ${error.message ?: "invalid profile"}")
            }
        }
    }

    private val openVpnExportPicker = registerForActivityResult(ActivityResultContracts.CreateDocument("application/x-openvpn-profile")) { uri ->
        if (uri != null) {
            try {
                val encoded = getSharedPreferences("vpn_state", MODE_PRIVATE)
                    .getString("selected_vpngate_config", null)
                    ?: error("Select a VPN Gate relay first")
                val profile = OpenVpnProfileValidator.decodeAndValidate(encoded)
                contentResolver.openOutputStream(uri)?.use { it.write(profile) }
                    ?: error("Could not write the profile")
                showStatus("OpenVPN profile exported · import it into an OpenVPN client")
            } catch (error: Exception) {
                showStatus("Profile export failed · ${error.message ?: "file error"}")
            }
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) startVpn()
        else showStatus("VPN permission was not granted")
    }

    private val statusReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context?, intent: Intent?) {
            showStatus(intent?.getStringExtra(TorVpnService.EXTRA_STATUS) ?: "Disconnected")
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val prefs = getSharedPreferences("vpn_state", MODE_PRIVATE)
        PublicServerRefreshWorker.schedule(this)
        cachedPublicServers = PublicServerRefreshWorker.readCached(this)
        val bg = Color.rgb(8, 16, 31)
        val white = Color.WHITE
        val muted = Color.rgb(157, 174, 198)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(24), dp(34), dp(24), dp(26))
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.rgb(13, 31, 55), bg)
            )
        }
        val brand = TextView(this).apply {
            text = "◈"
            textSize = 54f
            gravity = Gravity.CENTER
            setTextColor(Color.rgb(61, 220, 190))
        }
        val title = TextView(this).apply {
            text = "BONGA"
            textSize = 30f
            letterSpacing = .18f
            typeface = Typeface.create("sans-serif-black", Typeface.BOLD)
            setTextColor(white)
            gravity = Gravity.CENTER
        }
        val subtitle = TextView(this).apply {
            text = "PRIVATE CONNECTION"
            textSize = 11f
            letterSpacing = .22f
            setTextColor(muted)
            gravity = Gravity.CENTER
        }
        val panel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(20), dp(20), dp(20), dp(20))
            background = rounded(Color.rgb(20, 37, 60), dp(20))
        }
        val statusLabel = TextView(this).apply {
            text = "CONNECTION STATUS"
            textSize = 11f
            letterSpacing = .12f
            setTextColor(muted)
        }
        status = TextView(this).apply {
            text = "Disconnected"
            textSize = 17f
            maxLines = 3
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(white)
            setPadding(0, dp(9), 0, dp(22))
            gravity = Gravity.CENTER_VERTICAL
        }
        progress = ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 100
            isIndeterminate = true
            progressTintList = android.content.res.ColorStateList.valueOf(Color.rgb(61, 220, 190))
            indeterminateTintList = android.content.res.ColorStateList.valueOf(Color.rgb(61, 220, 190))
        }
        val bridgeLabel = TextView(this).apply {
            text = "OPTIONAL CUSTOM TOR BRIDGE"
            textSize = 11f
            letterSpacing = .12f
            setTextColor(muted)
        }
        bridgeInput = EditText(this).apply {
            hint = "Paste bridge lines (one per line): obfs4 or webtunnel"
            setHintTextColor(Color.rgb(135, 153, 177))
            setTextColor(Color.WHITE)
            textSize = 13f
            minLines = 3
            maxLines = 5
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = rounded(Color.rgb(12, 27, 46), dp(10))
            setText(prefs.getString("bridge_pool", prefs.getString("bridge_line", "")) ?: "")
        }
        val protocolLabel = TextView(this).apply {
            text = "VPN PROTOCOL"
            textSize = 11f
            letterSpacing = .12f
            setTextColor(muted)
        }
        protocolPicker = Spinner(this).apply {
            val options = listOf("Tor · Snowflake / obfs4 / WebTunnel", "WireGuard · import .conf", "OpenVPN · VPN Gate profile (engine pending)")
            adapter = ArrayAdapter(this@MainActivity, android.R.layout.simple_spinner_item, options).also {
                it.setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item)
            }
            setSelection(prefs.getInt("selected_protocol", 0).coerceIn(0, 2))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    activeProtocol = position
                    prefs.edit().putInt("selected_protocol", position).apply()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        val importWireGuard = Button(this).apply {
            text = "IMPORT WIREGUARD CONFIG (.CONF)"
            isAllCaps = false
            setOnClickListener { wireGuardFilePicker.launch(arrayOf("text/plain", "application/octet-stream", "*/*")) }
        }
        val removeWireGuard = Button(this).apply {
            text = "REMOVE SAVED WIREGUARD PROFILE"
            isAllCaps = false
            setOnClickListener {
                WireGuardController.clearSavedConfig(this@MainActivity)
                showStatus("Saved WireGuard profile removed")
            }
        }
        val freeWireGuardGuide = Button(this).apply {
            text = "GET FREE WIREGUARD PROFILE · PROTON"
            isAllCaps = false
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://protonvpn.com/support/wireguard-configurations")))
            }
        }
        val freeVpnOptions = Button(this).apply {
            text = "FREE VPN PLANS · WINDscribe"
            isAllCaps = false
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://windscribe.com/features/windows")))
            }
        }
        val saveBridge = Button(this).apply {
            text = "SAVE BRIDGE POOL"
            isAllCaps = false
            setOnClickListener {
                val lines = bridgeInput.text.toString().lines().map { it.trim() }.filter { it.isNotBlank() }
                val invalid = lines.firstOrNull { line ->
                    val type = line.removePrefix("Bridge ").trim().substringBefore(' ').lowercase()
                    type !in setOf("obfs4", "webtunnel")
                }
                if (invalid != null) {
                    showStatus("Every line must be an obfs4 or webtunnel bridge")
                } else if (lines.size > 6) {
                    showStatus("Save up to 6 bridge lines")
                } else {
                    prefs.edit().remove("bridge_line").putString("bridge_pool", lines.joinToString("\n")).apply()
                    showStatus(if (lines.isEmpty()) "Custom bridge pool cleared" else "${lines.size} bridge(s) saved · rotation enabled")
                }
            }
        }
        val getBridges = Button(this).apply {
            text = "GET OFFICIAL TOR BRIDGES"
            isAllCaps = false
            setOnClickListener {
                startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://bridges.torproject.org/options/")))
            }
        }
        val countryLabel = TextView(this).apply {
            text = "EXIT COUNTRY"
            textSize = 11f
            letterSpacing = .12f
            setTextColor(muted)
        }
        countryPicker = Spinner(this).apply {
            adapter = object : ArrayAdapter<String>(
                this@MainActivity, android.R.layout.simple_spinner_item, countries.map { it.first }
            ) {
                override fun getView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                    return (super.getView(position, convertView, parent) as TextView).apply {
                        setTextColor(Color.WHITE)
                        textSize = 15f
                    }
                }
                override fun getDropDownView(position: Int, convertView: View?, parent: android.view.ViewGroup): View {
                    return (super.getDropDownView(position, convertView, parent) as TextView).apply {
                        setTextColor(Color.WHITE)
                        setBackgroundColor(Color.rgb(20, 37, 60))
                        textSize = 15f
                        setPadding(dp(12), dp(12), dp(12), dp(12))
                    }
                }
            }.apply { setDropDownViewResource(android.R.layout.simple_spinner_dropdown_item) }
            val saved = prefs.getString("exit_country", "AUTO") ?: "AUTO"
            setSelection(countries.indexOfFirst { it.second == saved }.coerceAtLeast(0))
            onItemSelectedListener = object : AdapterView.OnItemSelectedListener {
                override fun onItemSelected(parent: AdapterView<*>?, view: View?, position: Int, id: Long) {
                    prefs.edit().putString("exit_country", countries[position].second).apply()
                }
                override fun onNothingSelected(parent: AdapterView<*>?) {}
            }
        }
        connect = Button(this).apply {
            text = "CONNECT SECURELY"
            isAllCaps = false
            textSize = 16f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.rgb(5, 25, 35))
            background = rounded(Color.rgb(61, 220, 190), dp(14))
            setPadding(0, dp(14), 0, dp(14))
            setOnClickListener { toggleVpn() }
        }
        val note = TextView(this).apply {
            text = "Bonga verifies the Tor exit IP. Add up to six obfs4/WebTunnel bridges; Bonga tries them in order. Get bridge lines from the official Tor page (verification may be required). Country Auto is not a fastest-country benchmark. IPv4 and IPv6 are routed into the tunnel; UDP-only apps may not work. Enable Android Always-on VPN and Block connections without VPN."
            textSize = 12f
            setTextColor(muted)
            gravity = Gravity.CENTER
            setPadding(dp(8), dp(20), dp(8), 0)
        }
        panel.addView(statusLabel)
        panel.addView(status)
        panel.addView(progress, LinearLayout.LayoutParams(-1, dp(5)).apply { bottomMargin = dp(22) })
        panel.addView(protocolLabel)
        panel.addView(protocolPicker, LinearLayout.LayoutParams(-1, dp(52)))
        panel.addView(importWireGuard, LinearLayout.LayoutParams(-1, dp(46)))
        panel.addView(removeWireGuard, LinearLayout.LayoutParams(-1, dp(44)))
        panel.addView(freeWireGuardGuide, LinearLayout.LayoutParams(-1, dp(44)))
        panel.addView(freeVpnOptions, LinearLayout.LayoutParams(-1, dp(44)))
        panel.addView(bridgeLabel)
        panel.addView(bridgeInput, LinearLayout.LayoutParams(-1, dp(76)).apply { topMargin = dp(8) })
        panel.addView(saveBridge, LinearLayout.LayoutParams(-1, dp(46)))
        panel.addView(getBridges, LinearLayout.LayoutParams(-1, dp(44)))
        panel.addView(countryLabel)
        panel.addView(countryPicker, LinearLayout.LayoutParams(-1, dp(54)))
        root.addView(brand)
        root.addView(title)
        root.addView(subtitle)
        root.addView(panel, LinearLayout.LayoutParams(-1, -2).apply {
            topMargin = dp(34); bottomMargin = dp(20)
        })
        val serverPanel = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(16), dp(16), dp(16))
            background = rounded(Color.rgb(20, 37, 60), dp(18))
        }
        val serverTitle = TextView(this).apply {
            text = "FREE PUBLIC RELAYS · OPENVPN PROFILES"
            textSize = 12f
            letterSpacing = .08f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(Color.WHITE)
        }
        serverDirectoryStatus = TextView(this).apply {
            text = "Public volunteer servers · tap Refresh to load"
            textSize = 12f
            setTextColor(muted)
            setPadding(0, dp(8), 0, dp(8))
        }
        val refreshServers = Button(this).apply {
            text = "REFRESH FREE SERVERS"
            isAllCaps = false
            setOnClickListener { refreshPublicServers() }
        }
        serverSearch = EditText(this).apply {
            hint = "Search country or server IP"
            setSingleLine(true)
            setTextColor(Color.WHITE)
            setHintTextColor(muted)
            setPadding(dp(12), dp(8), dp(12), dp(8))
            background = rounded(Color.rgb(12, 27, 46), dp(10))
            addTextChangedListener(object : android.text.TextWatcher {
                override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) {}
                override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) {
                    displayedServerCount = 50
                    renderPublicServers()
                }
                override fun afterTextChanged(s: android.text.Editable?) {}
            })
        }
        val sortServers = Button(this).apply {
            text = "SORT: LOWEST REPORTED PING"
            isAllCaps = false
            setOnClickListener {
                sortBySpeed = !sortBySpeed
                text = if (sortBySpeed) "SORT: HIGHEST REPORTED SPEED" else "SORT: LOWEST REPORTED PING"
                displayedServerCount = 50
                renderPublicServers()
            }
        }
        showMoreServers = Button(this).apply {
            text = "SHOW MORE SERVERS"
            isAllCaps = false
            setOnClickListener {
                displayedServerCount = (displayedServerCount + 50).coerceAtMost(PublicVpnDirectory.MAX_SERVERS)
                renderPublicServers()
            }
        }
        val exportOpenVpn = Button(this).apply {
            text = "EXPORT SELECTED .OVPN PROFILE"
            isAllCaps = false
            setOnClickListener {
                val selected = getSharedPreferences("vpn_state", MODE_PRIVATE)
                    .getString("selected_vpngate_config", null)
                if (selected.isNullOrBlank()) {
                    showStatus("Select a VPN Gate relay before exporting")
                } else {
                    openVpnExportPicker.launch("bonga-vpngate-profile.ovpn")
                }
            }
        }
        val moreSources = Button(this).apply {
            text = "MORE PUBLIC SERVER DIRECTORIES"
            isAllCaps = false
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://ip8.com/vpngate/servers"))) }
        }
        val officialDirectory = Button(this).apply {
            text = "OPEN OFFICIAL VPN GATE DIRECTORY"
            isAllCaps = false
            setOnClickListener { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://www.vpngate.net/en/"))) }
        }
        publicServerList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        serverPanel.addView(serverTitle)
        serverPanel.addView(serverDirectoryStatus)
        serverPanel.addView(refreshServers)
        val autoSelectServer = Button(this).apply {
            text = "AUTO SELECT BEST NO-LOGIN SERVER"
            isAllCaps = false
            setOnClickListener { selectBestPublicServer() }
        }
        serverPanel.addView(autoSelectServer)
        serverPanel.addView(exportOpenVpn)
        serverPanel.addView(serverSearch, LinearLayout.LayoutParams(-1, dp(48)))
        serverPanel.addView(sortServers)
        serverPanel.addView(moreSources)
        serverPanel.addView(officialDirectory)
        serverPanel.addView(publicServerList)
        serverPanel.addView(showMoreServers)
        root.addView(serverPanel, LinearLayout.LayoutParams(-1, -2).apply {
            bottomMargin = dp(18)
        })
        root.addView(connect, LinearLayout.LayoutParams(-1, dp(58)))
        root.addView(note)
        val scroll = ScrollView(this).apply { addView(root) }
        setContentView(scroll)
        showStatus(prefs.getString("status", "Disconnected") ?: "Disconnected")
        if (cachedPublicServers.isNotEmpty()) {
            serverDirectoryStatus.text = "Showing " + cachedPublicServers.size + " saved relays · checking for updates…"
            renderPublicServers()
        }
        refreshPublicServers()
    }

    private fun refreshPublicServers() {
        displayedServerCount = 50
        serverDirectoryStatus.text = "Loading live VPN Gate server list…"
        publicServerList.removeAllViews()
        Thread {
            try {
                val servers = PublicVpnDirectory.fetch()
                runOnUiThread {
                    cachedPublicServers = servers
                    PublicServerRefreshWorker.saveCached(this@MainActivity, servers)
                    serverDirectoryStatus.text = if (servers.isEmpty()) "No servers returned. Try again later."
                    else "${servers.size} VPN Gate profiles · volunteer relays · directory-reported metrics, not phone tests."
                    renderPublicServers()
                }
            } catch (error: Exception) {
                runOnUiThread { serverDirectoryStatus.text = "Could not load VPN Gate: " + (error.message ?: "network error") }
            }
        }.start()
    }

    private fun selectBestPublicServer() {
        val best = cachedPublicServers
            .filter { it.pingMs > 0 }
            .sortedWith(compareBy<PublicVpnServer> { it.pingMs }.thenByDescending { it.speedBps })
            .firstOrNull()
        if (best == null) {
            showStatus("No eligible no-login relay loaded · refresh the server list")
            return
        }
        getSharedPreferences("vpn_state", MODE_PRIVATE).edit()
            .putString("selected_vpngate_ip", best.ip)
            .putString("selected_vpngate_country", best.country)
            .putString("selected_vpngate_config", best.openVpnConfigBase64)
            .putInt("selected_protocol", 2)
            .apply()
        protocolPicker.setSelection(2)
        serverDirectoryStatus.text = "Best directory-ranked no-login relay selected: \${best.country} · \${best.ip}. Ranking uses published ping/speed, not a live phone test."
        showStatus("Best public relay selected · OpenVPN engine still required to connect")
    }

    private fun renderPublicServers() {
        if (!::publicServerList.isInitialized) return
        publicServerList.removeAllViews()
        val query = if (::serverSearch.isInitialized) serverSearch.text.toString().trim().lowercase() else ""
        val filtered = cachedPublicServers
            .filter { query.isBlank() || it.country.lowercase().contains(query) || it.countryCode.lowercase().contains(query) || it.ip.contains(query) }
            .let { list ->
                if (sortBySpeed) list.sortedByDescending { it.speedBps }
                else list.sortedWith(compareBy<PublicVpnServer> { if (it.pingMs > 0) it.pingMs else Int.MAX_VALUE }.thenByDescending { it.speedBps })
            }
        if (filtered.isEmpty()) {
            showMoreServers.visibility = View.GONE
            val empty = TextView(this).apply {
                text = if (cachedPublicServers.isEmpty()) "No cached servers. Refresh to retry." else "No servers match this search."
                setTextColor(Color.LTGRAY)
                setPadding(0, dp(12), 0, dp(12))
            }
            publicServerList.addView(empty)
            return
        }
        val visibleServers = filtered.take(displayedServerCount)
        serverDirectoryStatus.text = "Showing ${visibleServers.size} of ${filtered.size} matching relays · ${cachedPublicServers.size} loaded. Directory metrics are not phone tests."
        showMoreServers.visibility = if (visibleServers.size < filtered.size) View.VISIBLE else View.GONE
        showMoreServers.isEnabled = visibleServers.size < PublicVpnDirectory.MAX_SERVERS
        visibleServers.forEachIndexed { index, server ->
            val item = Button(this).apply {
                isAllCaps = false
                textSize = 12f
                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                text = (index + 1).toString() + ". " + server.country + " (" + server.countryCode + ") · " + server.ip +
                    "\nPing: " + (if (server.pingMs > 0) server.pingMs.toString() + " ms" else "unknown") +
                    " · Reported: " + server.speedMbps + " Mbps · sessions: " + server.sessions
                setOnClickListener {
                    getSharedPreferences("vpn_state", MODE_PRIVATE).edit()
                        .putString("selected_vpngate_ip", server.ip)
                        .putString("selected_vpngate_country", server.country)
                        .putString("selected_vpngate_config", server.openVpnConfigBase64)
                        .putInt("selected_protocol", 2)
                        .apply()
                    protocolPicker.setSelection(2)
                    serverDirectoryStatus.text = "Saved profile: " + server.country + " · " + server.ip +
                        ". OpenVPN engine is not installed, so this relay cannot connect yet."
                    showStatus("OpenVPN profile selected · connection engine unavailable")
                }
            }
            publicServerList.addView(item, LinearLayout.LayoutParams(-1, dp(70)))
        }
    }

    override fun onStart() {
        super.onStart()
        val filter = IntentFilter(TorVpnService.ACTION_STATUS)
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(statusReceiver, filter, RECEIVER_NOT_EXPORTED)
        else @Suppress("DEPRECATION") registerReceiver(statusReceiver, filter)
    }

    override fun onStop() {
        try { unregisterReceiver(statusReceiver) } catch (_: Exception) {}
        super.onStop()
    }

    private fun toggleVpn() {
        val connected = status.text.toString().startsWith("Connected ·")
        activeProtocol = getSharedPreferences("vpn_state", MODE_PRIVATE)
            .getInt("selected_protocol", activeProtocol).coerceIn(0, 2)
        if (connecting || connected) {
            if (activeProtocol == 1) {
                Thread {
                    runCatching { WireGuardController.disconnect(this) }
                    runOnUiThread { showStatus("Disconnected") }
                }.start()
            } else {
                startService(Intent(this, TorVpnService::class.java).setAction(TorVpnService.ACTION_DISCONNECT))
                showStatus("Disconnecting…")
            }
        } else {
            val permission = VpnService.prepare(this)
            if (permission == null) startVpn() else permissionLauncher.launch(permission)
        }
    }

    private fun selectedProtocol(): Int = if (::protocolPicker.isInitialized) protocolPicker.selectedItemPosition else 0

    private fun startVpn() {
        connecting = true
        activeProtocol = selectedProtocol()
        if (selectedProtocol() == 1) {
            if (!WireGuardController.hasSavedConfig(this)) {
                connecting = false
                showStatus("Import a valid WireGuard .conf profile first")
                return
            }
            showStatus("Starting WireGuard tunnel…")
            Thread {
                try {
                    WireGuardController.connect(this)
                    runOnUiThread { showStatus("Connected · WireGuard") }
                } catch (error: Exception) {
                    runOnUiThread { showStatus("Connection failed · WireGuard · ${error.message ?: "engine error"}") }
                }
            }.start()
            return
        }
        if (selectedProtocol() == 2) {
            connecting = false
            showStatus("Connection failed · OpenVPN engine is not integrated yet")
            return
        }
        showStatus("Starting secure Tor tunnel…")
        startForegroundService(Intent(this, TorVpnService::class.java).setAction(TorVpnService.ACTION_CONNECT))
    }

    private fun showStatus(value: String) {
        if (!::status.isInitialized) return
        status.text = value
        getSharedPreferences("vpn_state", MODE_PRIVATE).edit().putString("status", value).apply()
        val connected = value.startsWith("Connected ·")
        val percent = Regex("(\\d{1,3})%").find(value)?.groupValues?.get(1)?.toIntOrNull()
        connecting = value.startsWith("Starting") || value.startsWith("Preparing") || value.startsWith("Bootstrapping") || value.startsWith("Checking") || value.startsWith("Tor route ready") || value.startsWith("Disconnecting") || percent != null
        progress.isIndeterminate = connecting && percent == null
        progress.progress = (percent ?: if (value.startsWith("Connected ·")) 100 else 0).coerceIn(0, 100)
        progress.visibility = if (connecting || value.startsWith("Connected ·")) View.VISIBLE else View.GONE
        connect.text = if (connecting) "CANCEL CONNECTION" else if (connected) "DISCONNECT" else "CONNECT VPN"
        if (::protocolPicker.isInitialized) protocolPicker.isEnabled = !connecting && !connected
        if (::countryPicker.isInitialized) countryPicker.isEnabled = !connecting && !connected
    }

    private fun rounded(color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color); cornerRadius = radius.toFloat()
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
