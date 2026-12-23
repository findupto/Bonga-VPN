package com.findupto.bongavpn

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import android.widget.Toast
import org.json.JSONObject
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

class MainActivity : Activity() {
    private val orbotPackage = "org.torproject.android"
    private lateinit var root: LinearLayout
    private lateinit var status: TextView
    private lateinit var countryList: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        render()
        loadExitCountries()
    }

    private fun render() {
        val scroll = ScrollView(this)
        root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(22), dp(26), dp(22), dp(28))
            setBackgroundColor(0xFF101820.toInt())
        }
        root.addView(text("BONGA VPN", 30f, 0xFFFFFFFF.toInt(), true))
        root.addView(text("Choose a Tor exit country", 15f, 0xFFB8C7D9.toInt()))
        root.addView(space(20))
        status = text("Loading available exit countries…", 14f, 0xFFFFFFFF.toInt(), true)
        root.addView(status)
        root.addView(space(12))
        root.addView(Button(this).apply {
            text = "Automatic / best available"
            isAllCaps = false
            setOnClickListener { selectExitCountry(null, "Automatic") }
        }, matchWidth())
        root.addView(space(12))
        root.addView(text("AVAILABLE EXIT COUNTRIES", 13f, 0xFF8FA5BC.toInt(), true))
        root.addView(space(6))
        countryList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        root.addView(countryList)
        root.addView(space(18))
        root.addView(Button(this).apply {
            text = "GET ORBOT"
            isAllCaps = false
            setOnClickListener { openUrl("https://orbot.app/") }
        }, matchWidth())
        root.addView(space(16))
        root.addView(text(
            "Countries are ranked by the number of currently listed Tor exit relays, not measured speed. " +
                "Tor does not publish reliable per-country live speed tests. After you select a country, " +
                "Bonga applies that exit preference in Orbot and opens Orbot so you can start/approve its VPN connection. " +
                "A country may fail if its relays are unavailable.",
            12f, 0xFFB8C7D9.toInt()
        ))
        root.addView(space(12))
        root.addView(text(
            "Bonga uses the free Tor network through Orbot. It does not operate private VPN servers. " +
                "Tor can be slower than a conventional VPN.",
            12f, 0xFF8193A8.toInt()
        ))
        scroll.addView(root)
        setContentView(scroll)
    }

    private fun loadExitCountries() {
        Thread {
            try {
                val connection = URL("https://onionoo.torproject.org/summary?flag=Exit")
                    .openConnection() as HttpURLConnection
                connection.connectTimeout = 12000
                connection.readTimeout = 15000
                connection.setRequestProperty("User-Agent", "BongaVPN/0.2")
                val body = connection.inputStream.bufferedReader().use { it.readText() }
                connection.disconnect()
                val relays = JSONObject(body).optJSONArray("relays")
                val counts = mutableMapOf<String, Int>()
                if (relays != null) {
                    for (i in 0 until relays.length()) {
                        val code = relays.optJSONObject(i)?.optString("cc", "")?.lowercase(Locale.ROOT).orEmpty()
                        if (code.matches(Regex("[a-z]{2}"))) counts[code] = (counts[code] ?: 0) + 1
                    }
                }
                val countries = counts.entries.sortedByDescending { it.value }.map { entry ->
                    ExitCountry(
                        entry.key,
                        Locale("", entry.key.uppercase(Locale.ROOT)).getDisplayCountry(Locale.getDefault()),
                        entry.value
                    )
                }
                runOnUiThread { showCountries(countries) }
            } catch (_: Exception) {
                runOnUiThread {
                    status.text = "Could not load live Tor relay data. Try again later or use Automatic."
                    addRetryButton()
                }
            }
        }.start()
    }

    private fun showCountries(countries: List<ExitCountry>) {
        countryList.removeAllViews()
        status.text = "${countries.size} countries with listed Tor exit relays • most relays first"
        if (countries.isEmpty()) {
            status.text = "No exit relay data returned. Try Automatic."
            return
        }
        countries.forEach { country ->
            countryList.addView(Button(this).apply {
                text = "${country.name}  •  ${country.relays} exit relays"
                isAllCaps = false
                setOnClickListener { selectExitCountry(country.code, country.name) }
            }, matchWidth())
        }
    }

    private fun addRetryButton() {
        countryList.addView(Button(this).apply {
            text = "RETRY"
            isAllCaps = false
            setOnClickListener {
                status.text = "Loading available exit countries…"
                loadExitCountries()
            }
        }, matchWidth())
    }

    private fun selectExitCountry(code: String?, name: String) {
        if (packageManager.getLaunchIntentForPackage(orbotPackage) == null) {
            Toast.makeText(this, "Install Orbot first. Opening the official website.", Toast.LENGTH_LONG).show()
            openUrl("https://orbot.app/")
            return
        }
        try {
            val setExit = Intent("setexit").apply {
                component = ComponentName(orbotPackage, "org.torproject.android.service.OrbotService")
                putExtra("exit", if (code == null) "" else "{$code}")
            }
            startService(setExit)
            Toast.makeText(this, "$name selected. Start Orbot to connect.", Toast.LENGTH_LONG).show()
            openOrbot()
        } catch (_: Exception) {
            Toast.makeText(
                this,
                "Could not apply the country automatically. Select $name in Orbot's Exit Nodes settings.",
                Toast.LENGTH_LONG
            ).show()
            openOrbot()
        }
    }

    private fun openOrbot() {
        val launchIntent = packageManager.getLaunchIntentForPackage(orbotPackage)
        if (launchIntent != null) {
            try { startActivity(launchIntent) }
            catch (_: ActivityNotFoundException) {
                Toast.makeText(this, "Could not open Orbot.", Toast.LENGTH_LONG).show()
            }
        } else openUrl("https://orbot.app/")
    }

    private fun openUrl(url: String) {
        try { startActivity(Intent(Intent.ACTION_VIEW, Uri.parse(url))) }
        catch (_: ActivityNotFoundException) {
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
    ).apply { bottomMargin = dp(7) }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()
    private data class ExitCountry(val code: String, val name: String, val relays: Int)
}
