package com.findupto.bongavpn

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.delay
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.util.concurrent.TimeUnit

class TorManager(private val context: Context) {
    companion object {
        private const val TAG = "TorManager"
        const val SOCKS_PORT = 9050
        const val DNS_PORT = 5400
        private const val DIRECT_TIMEOUT_MS = 25_000L
        private const val SNOWFLAKE_TIMEOUT_MS = 45_000L
        private const val SNOWFLAKE_BRIDGE = "192.0.2.3:1 2B280B23E1107BB62ABFC40DDCC8824814F80A72"
        private const val SNOWFLAKE_BROKER = "https://1098762253.rsc.cdn77.org"
        private const val SNOWFLAKE_FRONT = "www.phpmyadmin.net,cdn.zk.mk"
        private const val SNOWFLAKE_ICE = "stun:stun.antisip.com:3478,stun:stun.epygi.com:3478,stun:stun.uls.co.za:3478,stun:stun.voipgate.com:3478,stun:stun.mixvoip.com:3478,stun:stun.nextcloud.com:3478,stun:stun.bethesda.net:3478,stun:stun.nextcloud.com:443"
    }

    private var torProcess: Process? = null
    private val snowflake = SnowflakeTransport(context)
    private var activeTransport = "direct"
    val isRunning: Boolean get() = torProcess?.isAlive == true
    val transportName: String get() = activeTransport

    private fun torBinaryPath(): String {
        val path = File(context.applicationInfo.nativeLibraryDir, "libtor.so")
        check(path.exists()) { "Tor engine is missing from this installation" }
        return path.absolutePath
    }

    private fun writeTorrc(snowflakePort: Int? = null, forceAuto: Boolean = false, bridgeLine: String? = null, transportName: String? = null): File {
        val dataDir = File(context.filesDir, "tor-data").apply { mkdirs() }
        val selected = context.getSharedPreferences("vpn_state", Context.MODE_PRIVATE)
            .getString("exit_country", "AUTO") ?: "AUTO"
        val country = selected.uppercase().takeIf { !forceAuto && it.matches(Regex("[A-Z]{2}")) && it != "AUTO" }
        val countryRules = if (country == null) "" else
            "ExitNodes {$country}\nStrictNodes 1\n"
        val transportRules = when {
            bridgeLine != null && transportName != null && snowflakePort != null -> """
                UseBridges 1
                ClientTransportPlugin $transportName socks5 127.0.0.1:$snowflakePort
                Bridge ${bridgeLine.removePrefix("Bridge ").trim()}
            """.trimIndent()
            snowflakePort != null -> """
                UseBridges 1
                ClientTransportPlugin snowflake socks5 127.0.0.1:$snowflakePort
                Bridge snowflake $SNOWFLAKE_BRIDGE url=$SNOWFLAKE_BROKER front=$SNOWFLAKE_FRONT ice=$SNOWFLAKE_ICE
            """.trimIndent()
            else -> ""
        }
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
            $transportRules
            Log notice stdout
            """.trimIndent()
        )
        return torrc
    }

    suspend fun start(onProgress: (String) -> Unit = {}): Boolean {
        if (isRunning) return true

        val selected = context.getSharedPreferences("vpn_state", Context.MODE_PRIVATE)
            .getString("exit_country", "AUTO") ?: "AUTO"
        val prefs = context.getSharedPreferences("vpn_state", Context.MODE_PRIVATE)
        val bridgePool = prefs.getString("bridge_pool", null)?.lines()?.map { it.trim() }?.filter { it.isNotBlank() }?.take(6)
            ?: prefs.getString("bridge_line", "")?.trim()?.takeIf { it.isNotBlank() }?.let { listOf(it) }.orEmpty()
        if (bridgePool.isNotEmpty()) {
            bridgePool.forEachIndexed { index, bridgeLine ->
                val normalized = bridgeLine.removePrefix("Bridge ").trim()
                val bridgeType = normalized.substringBefore(' ').lowercase()
                if (bridgeType !in setOf("obfs4", "webtunnel")) {
                    onProgress("Bridge ${index + 1} skipped · unsupported type")
                    return@forEachIndexed
                }
                onProgress("Testing bridge ${index + 1}/${bridgePool.size} · $bridgeType")
                try {
                    val port = snowflake.startTransport(bridgeType)
                    if (startAttempt(writeTorrc(port, bridgeLine = normalized, transportName = bridgeType), SNOWFLAKE_TIMEOUT_MS, onProgress)) {
                        activeTransport = "Bridge ${index + 1} · $bridgeType"
                        return true
                    }
                    if (selected != "AUTO" && startAttempt(writeTorrc(port, forceAuto = true, bridgeLine = normalized, transportName = bridgeType), SNOWFLAKE_TIMEOUT_MS, onProgress)) {
                        activeTransport = "Bridge ${index + 1} · $bridgeType · automatic exit"
                        return true
                    }
                } catch (error: Exception) {
                    Log.e(TAG, "Bridge ${index + 1} startup failed", error)
                }
                snowflake.stop()
            }
            onProgress("Saved bridge pool unavailable · trying direct Tor and Snowflake")
        }

        onProgress("Step 1/4 · testing direct Tor route")
        if (startAttempt(writeTorrc(), DIRECT_TIMEOUT_MS, onProgress)) {
            activeTransport = "Direct Tor"
            return true
        }
        if (selected != "AUTO") {
            onProgress("Selected exit unavailable · retrying automatic country selection")
            if (startAttempt(writeTorrc(forceAuto = true), DIRECT_TIMEOUT_MS, onProgress)) {
                activeTransport = "Direct Tor · automatic exit"
                return true
            }
        }
        onProgress("Direct route unavailable · starting built-in Snowflake")
        val port = try {
            snowflake.start()
        } catch (error: Exception) {
            Log.e(TAG, "Could not start Snowflake", error)
            onProgress("Attempt 2 failed · Snowflake could not start")
            return false
        }

        onProgress("Step 2/4 · testing built-in Snowflake bridge")
        var connected = startAttempt(writeTorrc(port), SNOWFLAKE_TIMEOUT_MS, onProgress)
        if (!connected && selected != "AUTO") {
            onProgress("Snowflake selected exit unavailable · retrying automatic country selection")
            connected = startAttempt(writeTorrc(port, forceAuto = true), SNOWFLAKE_TIMEOUT_MS, onProgress)
        }
        if (connected) {
            activeTransport = "Snowflake"
            return true
        }

        snowflake.stop()
        onProgress("Both routes failed · check your network and try again")
        return false
    }

    private suspend fun startAttempt(
        torrc: File,
        timeoutMs: Long,
        onProgress: (String) -> Unit
    ): Boolean {
        val process = ProcessBuilder(torBinaryPath(), "-f", torrc.absolutePath)
            .redirectErrorStream(true)
            .directory(context.filesDir)
            .apply { environment()["HOME"] = context.filesDir.absolutePath }
            .start()
        val reader = BufferedReader(InputStreamReader(process.inputStream))
        val startedAt = System.currentTimeMillis()
        var bootstrapped = false
        var lastProgress = ""

        try {
            while (System.currentTimeMillis() - startedAt < timeoutMs) {
                if (!process.isAlive) break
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
            }
        } catch (cancelled: CancellationException) {
            stopProcess(process)
            throw cancelled
        } finally {
            if (!bootstrapped) stopProcess(process)
        }

        if (bootstrapped && process.isAlive) {
            torProcess = process
            Thread({
                try {
                    reader.forEachLine { line -> Log.v(TAG, line) }
                } catch (error: Exception) {
                    Log.d(TAG, "Tor log stream closed", error)
                }
            }, "Bonga-Tor-Log").apply { isDaemon = true; start() }
            return true
        }
        Log.w(TAG, "Tor route did not bootstrap within ${timeoutMs}ms")
        return false
    }

    private fun stopProcess(process: Process) {
        try {
            process.destroy()
            if (!process.waitFor(2, TimeUnit.SECONDS)) process.destroyForcibly()
        } catch (_: Exception) {
            process.destroyForcibly()
        }
        if (torProcess === process) torProcess = null
    }

    fun stop() {
        torProcess?.let { stopProcess(it) }
        torProcess = null
        snowflake.stop()
        activeTransport = "direct"
    }
}
