package com.findupto.bongavpn

import android.content.Context
import IPtProxy.Controller
import java.io.File

/** Owns the embedded Tor pluggable transports used by Bonga. */
class SnowflakeTransport(context: Context) {
    private val stateDir = File(context.noBackupFilesDir, "pt-state").apply { mkdirs() }
    private var controller: Controller? = null
    private val running = mutableSetOf<String>()

    @Synchronized
    fun startTransport(name: String, args: String = ""): Int {
        val instance = controller ?: Controller(stateDir.absolutePath, true, false, "WARN", null)
            .also { controller = it }
        if (name !in running) {
            instance.start(name, args)
            running.add(name)
        }
        val port = instance.port(name).toInt()
        check(port in 1..65535) { "$name did not open its local SOCKS listener" }
        return port
    }

    fun start(): Int = startTransport("snowflake")

    @Synchronized
    fun stop() {
        val current = controller ?: return
        running.toList().forEach { name ->
            try { current.stop(name) } catch (_: Exception) {}
        }
        running.clear()
        controller = null
    }
}
