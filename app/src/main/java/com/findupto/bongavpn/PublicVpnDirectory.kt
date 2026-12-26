package com.findupto.bongavpn

import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.net.HttpURLConnection
import java.net.URL
import java.util.Base64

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
    internal const val MAX_SERVERS = 5_000
    internal const val MAX_RESPONSE_BYTES = 16 * 1024 * 1024
    private const val READ_BUFFER_BYTES = 8 * 1024

    fun fetch(): List<PublicVpnServer> {
        val connection = (URL(API).openConnection() as HttpURLConnection).apply {
            requestMethod = "GET"
            connectTimeout = 15_000
            readTimeout = 25_000
            setRequestProperty("User-Agent", "BongaVPN/0.9.2 Android")
        }
        try {
            val declaredLength = connection.contentLengthLong
            require(declaredLength <= MAX_RESPONSE_BYTES) { "VPN Gate response is too large" }
            val bytes = connection.inputStream.use { readLimited(it, MAX_RESPONSE_BYTES) }
            val body = bytes.toString(Charsets.UTF_8)
            return parseResponse(body)
        } finally {
            connection.disconnect()
        }
    }

    internal fun readLimited(input: InputStream, limit: Int): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(READ_BUFFER_BYTES)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= limit) { "VPN Gate response is too large" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    /** Pure parser so directory input validation can be regression-tested without network access. */
    internal fun parseResponse(body: String): List<PublicVpnServer> {
        require(body.toByteArray(Charsets.UTF_8).size <= MAX_RESPONSE_BYTES) {
            "VPN Gate response is too large"
        }
        val lines = body.lineSequence().filter { it.isNotBlank() }.take(MAX_SERVERS + 100).toList()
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
                    val decodedConfig = runCatching { Base64.getDecoder().decode(config) }.getOrNull()
                        ?: return@runCatching null
                    if (decodedConfig.isEmpty() || decodedConfig.size > 512 * 1024) return@runCatching null
                    if (!isNoInteractiveVerificationProfile(decodedConfig)) return@runCatching null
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
                .take(MAX_SERVERS)
    }

    /** Excludes profiles that prompt for credentials or an interactive auth challenge. */
    internal fun isNoInteractiveVerificationProfile(profileBytes: ByteArray): Boolean {
        val text = try {
            Charsets.UTF_8.newDecoder()
                .onMalformedInput(java.nio.charset.CodingErrorAction.REPORT)
                .onUnmappableCharacter(java.nio.charset.CodingErrorAction.REPORT)
                .decode(java.nio.ByteBuffer.wrap(profileBytes)).toString()
        } catch (_: Exception) {
            return false
        }
        val interactiveDirectives = setOf("auth-user-pass", "askpass", "static-challenge")
        return text.lineSequence()
            .map { it.substringBefore('#').substringBefore(';').trim() }
            .filter { it.isNotEmpty() }
            .none { line ->
                val parts = line.split(Regex("""\s+"""), limit = 2)
                val directive = parts.firstOrNull()?.lowercase() ?: return@none false
                directive in interactiveDirectives ||
                    (directive == "auth-retry" && parts.getOrNull(1)?.trim()?.equals("interact", true) == true)
            }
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
