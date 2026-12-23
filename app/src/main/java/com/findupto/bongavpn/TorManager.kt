package com.findupto.bongavpn

import android.content.Context
import android.util.Log
import kotlinx.coroutines.delay
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

class TorManager(private val context: Context) {
    companion object {
        private const val TAG = "TorManager"
        const val SOCKS_PORT = 9050
        const val DNS_PORT = 5400
    }

    private var torProcess: Process? = null
    val isRunning: Boolean get() = torProcess?.isAlive == true

    private fun torBinaryPath(): String {
        val path = File(context.applicationInfo.nativeLibraryDir, "libtor.so")
        check(path.exists()) { "Tor engine is missing from this installation" }
        return path.absolutePath
    }

    private fun writeTorrc(): File {
        val dataDir = File(context.filesDir, "tor-data").apply { mkdirs() }
        val selected = context.getSharedPreferences("vpn_state", Context.MODE_PRIVATE)
            .getString("exit_country", "AUTO") ?: "AUTO"
        val country = selected.uppercase().takeIf { it.matches(Regex("[A-Z]{2}")) && it != "AUTO" }
        val countryRules = if (country == null) "" else
            "ExitNodes {$country}\nStrictNodes 1\n"
        val torrc = File(context.filesDir, "torrc")
        torrc.writeText(
            """
            SocksPort 127.0.0.1:$SOCKS_PORT
            DNSPort 127.0.0.1:$DNS_PORT
            AutomapHostsOnResolve 1
            DataDirectory ${dataDir.absolutePath}
            AvoidDiskWrites 1
            ClientOnly 1
            $countryRules
            Log notice stdout
            """.trimIndent()
        )
        return torrc
    }

    suspend fun start(timeoutMs: Long = 75_000, onProgress: (String) -> Unit = {}): Boolean {
        if (isRunning) return true
        val torrc = writeTorrc()
        val process = ProcessBuilder(torBinaryPath(), "-f", torrc.absolutePath)
            .redirectErrorStream(true).directory(context.filesDir).start()
        torProcess = process
        val reader = BufferedReader(InputStreamReader(process.inputStream))
        val startedAt = System.currentTimeMillis()
        var bootstrapped = false
        var lastProgress = ""
        while (System.currentTimeMillis() - startedAt < timeoutMs) {
            if (reader.ready()) {
                val line = reader.readLine() ?: break
                Log.d(TAG, line)
                val match = Regex("Bootstrapped (\\d+)%").find(line)
                if (match != null) {
                    val percent = match.groupValues[1]
                    val progress = "Securing connection · $percent%"
                    if (progress != lastProgress) {
                        lastProgress = progress
                        onProgress(progress)
                    }
                    if (percent == "100") {
                        bootstrapped = true
                        break
                    }
                }
            } else {
                delay(150)
            }
            if (!process.isAlive) break
        }
        if (!bootstrapped) {
            Log.e(TAG, "Tor bootstrap timed out or process stopped")
            process.destroy()
            try { process.waitFor() } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
            }
            torProcess = null
        }
        return bootstrapped
    }

    fun stop() {
        torProcess?.destroy()
        torProcess = null
    }
}
