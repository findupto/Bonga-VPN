package com.findupto.bongavpn

import java.net.HttpURLConnection
import java.net.URL

data class PublicVpnServer(
    val hostName: String,
    val ip: String,
    val pingMs: Int,
    val speedBps: Long,
    val country: String,
    val countryCode: String,
    val sessions: Int,
    val openVpnConfigBase64: String
) {
    val speedMbps: String
        get() = "%.1f".format(speedBps / 1_000_000.0)
}

/** Reads the public volunteer relay directory published by VPN Gate. */
object PublicVpnDirectory {
    private const val API = "https://www.vpngate.net/api/iphone/"

    fun fetch(): List<PublicVpnServer> {
        val connection = (URL(API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("User-Agent", "BongaVPN/0.9.2 Android")
        }
        try {
            val body = connection.inputStream.bufferedReader(Charsets.UTF_8).use { it.readText() }
            return parseResponse(body)
        } finally {
            connection.disconnect()
        }
    }

    /** Pure parser so directory input validation can be regression-tested without network access. */
    internal fun parseResponse(body: String): List<PublicVpnServer> {
        val lines = body.lineSequence().filter { it.isNotBlank() }.toList()
        val headerIndex = lines.indexOfFirst { it.trimStart().startsWith("#HostName,") }
        if (headerIndex < 0) error("VPN Gate returned an unknown server-list format")
        return lines.drop(headerIndex + 1).mapNotNull { line ->
                runCatching {
                    val c = parseCsvLine(line)
                    if (c.size < 15) return@runCatching null
                    val ip = c[1].trim()
                    val octets = ip.split(".")
                    if (octets.size != 4 || octets.any { it.toIntOrNull()?.let { value -> value !in 0..255 } != false }) return@runCatching null
                    val config = c[14].trim()
                    if (config.length > 250_000 || config.any { it.isWhitespace() }) return@runCatching null
                    if (config.isBlank()) return@runCatching null
                    PublicVpnServer(
                        hostName = c[0],
                        ip = ip,
                        pingMs = c[3].toIntOrNull() ?: 0,
                        speedBps = c[4].toLongOrNull() ?: 0L,
                        country = c[5],
                        countryCode = c[6],
                        sessions = c[7].toIntOrNull() ?: 0,
                        openVpnConfigBase64 = config
                    )
                }.getOrNull()
            }.distinctBy { it.ip }
                .sortedWith(compareBy<PublicVpnServer> { if (it.pingMs > 0) it.pingMs else Int.MAX_VALUE }
                    .thenByDescending { it.speedBps })
                .take(100)
    }

    private fun parseCsvLine(line: String): List<String> {
        val values = mutableListOf<String>()
        val field = StringBuilder()
        var quoted = false
        var i = 0
        while (i < line.length) {
            val ch = line[i]
            when {
                ch == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> {
                    field.append('"'); i++
                }
                ch == '"' -> quoted = !quoted
                ch == ',' && !quoted -> {
                    values += field.toString(); field.setLength(0)
                }
                else -> field.append(ch)
            }
            i++
        }
        values += field.toString()
        return values
    }
}
