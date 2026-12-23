package com.findupto.bongavpn

import androidx.activity.ComponentActivity
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.net.VpnService
import android.os.Build
import android.os.Bundle
import android.view.Gravity
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.activity.result.contract.ActivityResultContracts

class MainActivity : ComponentActivity() {
    private lateinit var status: TextView
    private lateinit var connect: Button
    private var connecting = false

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
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            gravity = Gravity.CENTER
            setPadding(dp(28), dp(30), dp(28), dp(30))
            setBackgroundColor(0xFF101820.toInt())
        }
        val title = TextView(this).apply {
            text = "BONGA VPN"
            textSize = 30f
            setTextColor(0xFFFFFFFF.toInt())
            gravity = Gravity.CENTER
        }
        status = TextView(this).apply {
            textSize = 16f
            setTextColor(0xFFB8C7D9.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, dp(24))
        }
        connect = Button(this).apply {
            text = "CONNECT"
            isAllCaps = false
            setOnClickListener { toggleVpn() }
        }
        val note = TextView(this).apply {
            text = "Standalone Tor-powered VPN. TCP traffic is routed through Tor. UDP-based apps may not work. If Tor cannot connect, Bonga keeps traffic blocked inside the VPN tunnel and retries; it never falls back to an unprotected connection."
            textSize = 13f
            setTextColor(0xFF9AABBD.toInt())
            gravity = Gravity.CENTER
            setPadding(0, dp(24), 0, 0)
        }
        root.addView(title)
        root.addView(status)
        root.addView(connect, LinearLayout.LayoutParams(-1, -2))
        root.addView(note)
        setContentView(root)
        val saved = getSharedPreferences("vpn_state", MODE_PRIVATE)
            .getString("status", "Disconnected") ?: "Disconnected"
        showStatus(saved)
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
        if (connecting) {
            startService(Intent(this, TorVpnService::class.java).setAction(TorVpnService.ACTION_DISCONNECT))
            showStatus("Disconnecting…")
        } else {
            val permission = VpnService.prepare(this)
            if (permission == null) startVpn() else permissionLauncher.launch(permission)
        }
    }

    private fun startVpn() {
        connecting = true
        showStatus("Connecting to Tor…")
        startForegroundService(
            Intent(this, TorVpnService::class.java).setAction(TorVpnService.ACTION_CONNECT)
        )
    }

    private fun showStatus(value: String) {
        if (!::status.isInitialized) return
        status.text = value
        connecting = value !in listOf("Disconnected", "VPN permission was not granted")
        connect.text = if (connecting) "DISCONNECT" else "CONNECT"
    }

    private fun dp(value: Int) = (value * resources.displayMetrics.density).toInt()
}
