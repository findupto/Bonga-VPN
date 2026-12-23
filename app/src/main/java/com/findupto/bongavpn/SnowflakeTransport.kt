package com.findupto.bongavpn

import android.content.Context
import IPtProxy.Controller
import java.io.File

/**
 * Owns the embedded Snowflake pluggable transport.
 * Tor connects to its local SOCKS listener; Snowflake then reaches volunteer proxies.
 */
class SnowflakeTransport(context: Context) {
    private val stateDir = File(context.noBackupFilesDir, "snowflake-state").apply {
        mkdirs()
    }
    private var controller: Controller? = null

    @Synchronized
    fun start(): Int {
        controller?.let { existing ->
            val port = existing.port("snowflake").toInt()
            if (port > 0) return port
        }

        val instance = Controller(
            stateDir.absolutePath,
            true,
            false,
            "WARN",
            null
        )

        try {
            instance.start("snowflake", "")
            val port = instance.port("snowflake").toInt()
            check(port in 1..65535) { "Snowflake did not open its local SOCKS listener" }
            controller = instance
            return port
        } catch (error: Exception) {
            try { instance.stop("snowflake") } catch (_: Exception) {}
            throw error
        }
    }

    @Synchronized
    fun stop() {
        val current = controller ?: return
        try { current.stop("snowflake") } catch (_: Exception) {}
        controller = null
    }
}
