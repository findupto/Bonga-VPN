package com.findupto.bongavpn

import android.content.Context
import android.util.Log
import kotlinx.coroutines.delay
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader

/**
 * Avvia e ferma il processo Tor usando il binario fornito dalla libreria
 * info.guardianproject:tor-android.
 *
 * L'AAR di tor-android contiene i binari nativi come librerie eseguibili
 * (PIE) con nome "libtor.so" per ogni ABI; Android li estrae in
 * applicationInfo.nativeLibraryDir (richiede extractNativeLibs=true,
 * garantito qui da packaging.jniLibs.useLegacyPackaging = true nel
 * build.gradle). Stesso approccio di sampletorapp nel repo tor-android.
 *
 * SocksPort e DNSPort sono legati a 127.0.0.1: il traffico ci arriva solo
 * tramite la TorVpnService (hev-socks5-tunnel), non direttamente da altre app.
 */
class TorManager(private val context: Context) {

    companion object {
        private const val TAG = "TorManager"
        const val SOCKS_PORT = 9050
        const val DNS_PORT = 5400
    }

    private var torProcess: Process? = null

    val isRunning: Boolean
        get() = torProcess?.isAlive == true

    private fun torBinaryPath(): String {
        val path = File(context.applicationInfo.nativeLibraryDir, "libtor.so")
        if (!path.exists()) {
            throw IllegalStateException("libtor.so non trovata in ${context.applicationInfo.nativeLibraryDir}")
        }
        return path.absolutePath
    }

    private fun writeTorrc(): File {
        val dataDir = File(context.filesDir, "tor-data").apply { mkdirs() }
        val torrc = File(context.filesDir, "torrc")
        torrc.writeText(
            """
            SocksPort 127.0.0.1:$SOCKS_PORT
            DNSPort 127.0.0.1:$DNS_PORT
            AutomapHostsOnResolve 1
            DataDirectory ${dataDir.absolutePath}
            AvoidDiskWrites 1
            ClientOnly 1
            Log notice stdout
            """.trimIndent()
        )
        return torrc
    }

    /** Avvia Tor e sospende finché il bootstrap non è al 100% (o va in timeout). */
    suspend fun start(timeoutMs: Long = 120_000): Boolean {
        if (isRunning) return true
        val torrc = writeTorrc()
        val pb = ProcessBuilder(torBinaryPath(), "-f", torrc.absolutePath)
        pb.redirectErrorStream(true)
        pb.directory(context.filesDir)
        val process = pb.start()
        torProcess = process

        val reader = BufferedReader(InputStreamReader(process.inputStream))
        val start = System.currentTimeMillis()
        var bootstrapped = false
        while (System.currentTimeMillis() - start < timeoutMs) {
            if (reader.ready()) {
                val line = reader.readLine() ?: break
                Log.d(TAG, line)
                if (line.contains("Bootstrapped 100%")) {
                    bootstrapped = true
                    break
                }
            } else {
                delay(200)
            }
            if (!process.isAlive) break
        }
        if (!bootstrapped) {
            Log.e(TAG, "bootstrap non completato entro ${timeoutMs}ms")
            process.destroy()
            try { process.waitFor() } catch (_: InterruptedException) { Thread.currentThread().interrupt() }
            torProcess = null
        }
        return bootstrapped
    }

    fun stop() {
        torProcess?.destroy()
        torProcess = null
    }
}
