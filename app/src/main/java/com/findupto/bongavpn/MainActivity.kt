package com.findupto.bongavpn

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.Gravity
import android.view.View
import android.widget.ArrayAdapter
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.Spinner
import android.widget.TextView
import android.widget.Toast

class MainActivity : Activity() {
    private val orbotPackage = "org.torproject.android"
    private val countries = listOf(
        "Automatic (Tor chooses)",
        "United States",
        "Germany",
        "United Kingdom",
        "France",
        "Netherlands",
        "Switzerland",
        "Sweden",
        "Canada",
        "Japan",
        "Singapore"
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
    }

    private fun render() {
        val scroll = ScrollView(this)
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(24), dp(28), dp(24), dp(28))
            setBackgroundColor(0xFF101820.toInt())
        }

        val title = text("BONGA VPN", 30f, 0xFFFFFFFF.toInt(), true)
        root.addView(title)
        root.addView(text("Free international routing • Android", 14f, 0xFFB8C7D9.toInt()))
        root.addView(space(28))

        val status = text("No VPN tunnel is running from Bonga VPN.", 16f, 0xFFFFFFFF.toInt(), true)
        root.addView(status)
        root.addView(space(12))
        root.addView(text(
            "Bonga VPN uses Orbot as its free Tor-powered routing engine. " +
                "Orbot creates the Android VPN tunnel; this app does not run its own VPN servers.",
            14f, 0xFFB8C7D9.toInt()
        ))
        root.addView(space(24))

        root.addView(text("Preferred exit location", 17f, 0xFFFFFFFF.toInt(), true))
        root.addView(space(8))
        val spinner = Spinner(this).apply {
            adapter = ArrayAdapter(
                this@MainActivity,
                android.R.layout.simple_spinner_dropdown_item,
                countries
            )
        }
        root.addView(spinner)
        root.addView(space(8))
        root.addView(text(
            "This is a reminder for your Orbot selection. Bonga cannot remotely set Orbot's exit country. " +
                "Choose the same location manually inside Orbot. Some countries may have no usable exit relays.",
            12f, 0xFFB8C7D9.toInt()
        ))
        root.addView(space(24))

        val open = Button(this).apply {
            text = "OPEN ORBOT"
            isAllCaps = false
            setOnClickListener { openOrbot() }
        }
        root.addView(open, matchWidth())

        val install = Button(this).apply {
            text = "GET ORBOT"
            isAllCaps = false
            setOnClickListener {
                openUrl("https://orbot.app/")
            }
        }
        root.addView(install, matchWidth())

        root.addView(space(18))
        root.addView(text("How to connect", 18f, 0xFFFFFFFF.toInt(), true))
        root.addView(space(8))
        root.addView(text(
            "1. Install Orbot from the official Tor Project website.\n" +
                "2. Tap OPEN ORBOT above.\n" +
                "3. In Orbot, choose an available exit location.\n" +
                "4. Enable Orbot VPN mode and press Start.\n" +
                "5. Approve Android's VPN permission prompt.\n" +
                "6. Check your public IP in a browser.",
            14f, 0xFFE0E8F0.toInt()
        ))
        root.addView(space(24))
        root.addView(text(
            "Privacy note: Tor is not a conventional VPN. It can be slower, exit locations are best-effort, " +
                "and logging into personal accounts can still identify you. Bonga VPN does not collect browsing data.",
            12f, 0xFFB8C7D9.toInt()
        ))
        root.addView(space(16))
        root.addView(text("Bonga VPN • Open-source starter • v0.1.0", 11f, 0xFF8193A8.toInt()))

        scroll.addView(root)
        setContentView(scroll)
    }

    private fun openOrbot() {
        val launchIntent = packageManager.getLaunchIntentForPackage(orbotPackage)
        if (launchIntent != null) {
            try {
                startActivity(launchIntent)
            } catch (_: ActivityNotFoundException) {
                Toast.makeText(this, "Could not open Orbot.", Toast.LENGTH_LONG).show()
            }
        } else {
            Toast.makeText(this, "Orbot is not installed. Opening the official website.", Toast.LENGTH_LONG).show()
            openUrl("https://orbot.app/")
        }
    }

    private fun openUrl(url: String) {
        try {
            startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url)))
        } catch (_: ActivityNotFoundException) {
            Toast.makeText(this, "No browser found.", Toast.LENGTH_LONG).show()
        }
    }

    private fun text(value: String, size: Float, color: Int, bold: Boolean = false) =
        TextView(this).apply {
            text = value
            textSize = size
            setTextColor(color)
            if (bold) setTypeface(typeface, android.graphics.Typeface.BOLD)
            setPadding(0, dp(4), 0, dp(4))
        }

    private fun space(height: Int) = View(this).apply {
        layoutParams = LinearLayout.LayoutParams(1, dp(height))
    }

    private fun matchWidth() = LinearLayout.LayoutParams(
        LinearLayout.LayoutParams.MATCH_PARENT,
        LinearLayout.LayoutParams.WRAP_CONTENT
    ).apply { bottomMargin = dp(8) }

    private fun dp(value: Int): Int =
        (value * resources.displayMetrics.density).toInt()
}
