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
        private const val SNOWFLAKE_TIMEOUT_MS = 120_000L
        private const val SNOWFLAKE_BRIDGE = "192.0.2.3:1"
        private const val SNOWFLAKE_BROKER = "https://snowflake-broker.torproject.net.global.prod.fastly.net/"
        private const val SNOWFLAKE_FRONT = "cdn.sstatic.net"
        private const val SNOWFLAKE_ICE = "stun:stun.l.google.com:19302,stun:stun.voip.blackberry.com:3478,stun:stun.altar.com.pl:3478,stun:stun.antisip.com:3478,stun:stun.bluesip.net:3478,stun:stun.dus.net:3478,stun:stun.epygi.com:3478,stun:stun.sonetel.com:3478,stun:stun.sonetel.net:3478,stun:stun.stunprotocol.org:3478,stun:stun.uls.co.za:3478,stun:stun.voipgate.com:3478,stun:stun.voys.nl:3478"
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

    private fun writeTorrc(snowflakePort: Int? = null): File {
        val dataDir = File(context.filesDir, "tor-data").apply { mkdirs() }
        val selected = context.getSharedPreferences("vpn_state", Context.MODE_PRIVATE)
            .getString("exit_country", "AUTO") ?: "AUTO"
        val country = selected.uppercase().takeIf { it.matches(Regex("[A-Z]{2}")) && it != "AUTO" }
        val countryRules = if (country == null) "" else
            "ExitNodes {$country}\nStrictNodes 1\n"
        val transportRules = if (snowflakePort == null) "" else """
            UseBridges 1
            ClientTransportPlugin snowflake socks5 127.0.0.1:$snowflakePort
            Bridge snowflake $SNOWFLAKE_BRIDGE url=$SNOWFLAKE_BROKER front=$SNOWFLAKE_FRONT ice=$SNOWFLAKE_ICE
        """.trimIndent()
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

    suspend fun start(timeoutMs: Long = 75_000, onProgress: (String) -> Unit = {}): Boolean {
        if (isRunning) return true

        onProgress("Trying direct Tor route…")
        if (startAttempt(writeTorrc(), timeoutMs, onProgress)) {
            activeTransport = "Direct Tor"
            return true
        }

        onProgress("Direct route unavailable · starting Snowflake…")
        val port = try {
            snowflake.start()
        } catch (error: Exception) {
            Log.e(TAG, "Could not start Snowflake", error)
            onProgress("Snowflake could not start")
            return false
        }

        val connected = startAttempt(
            writeTorrc(port),
            SNOWFLAKE_TIMEOUT_MS,
            onProgress
        )
        if (connected) {
            activeTransport = "Snowflake"
            return true
        }

        snowflake.stop()
        onProgress("Tor routes unavailable")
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
