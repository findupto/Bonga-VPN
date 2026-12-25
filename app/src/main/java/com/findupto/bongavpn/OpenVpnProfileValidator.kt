package com.findupto.bongavpn

import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.util.Base64

/**
 * Validates VPN Gate's Base64-encoded OpenVPN client profile before it is written
 * to a user-selected document. This does not establish an OpenVPN connection.
 */
internal object OpenVpnProfileValidator {
    private const val MAX_PROFILE_BYTES = 512 * 1024
    private val unsafeDirectives = setOf("up", "down", "route-up", "route-pre-down", "ipchange", "iproute", "plugin", "management", "client-connect", "client-disconnect", "learn-address", "tls-verify", "tls-crypt-v2-verify", "auth-user-pass-verify", "client-config-dir", "script-security", "config", "cd", "chroot")
    private val remotePattern = Regex(
        """^remote\s+([A-Za-z0-9.-]+)\s+(\d{1,5})(?:\s+(udp|udp4|udp6|tcp|tcp4|tcp6|tcp-client))?\s*$""",
        RegexOption.IGNORE_CASE
    )

    fun decodeAndValidate(encoded: String): ByteArray {
        require(encoded.isNotBlank()) { "OpenVPN profile is empty" }
        require(encoded.length <= MAX_PROFILE_BYTES * 2) { "Encoded profile is too large" }
        require(encoded.none { it.isWhitespace() }) { "Encoded profile contains whitespace" }

        val bytes = try {
            Base64.getDecoder().decode(encoded)
        } catch (_: IllegalArgumentException) {
            throw IllegalArgumentException("OpenVPN profile is not valid Base64")
        }
        require(bytes.isNotEmpty() && bytes.size <= MAX_PROFILE_BYTES) {
            "OpenVPN profile must be between 1 byte and 512 KB"
        }

        val text = try {
            StandardCharsets.UTF_8.newDecoder()
                .onMalformedInput(CodingErrorAction.REPORT)
                .onUnmappableCharacter(CodingErrorAction.REPORT)
                .decode(ByteBuffer.wrap(bytes)).toString()
        } catch (_: Exception) {
            throw IllegalArgumentException("OpenVPN profile is not valid UTF-8 text")
        }

        val directives = text.lineSequence()
            .map { it.substringBefore('#').substringBefore(';').trim() }
            .filter { it.isNotEmpty() }
            .toList()
        val unsafe = directives.firstOrNull { it.trim().split(Regex("""\s+"""), limit = 2).first().lowercase() in unsafeDirectives }
        require(unsafe == null) { "OpenVPN profile contains a blocked local command: " + unsafe?.trim()?.split(Regex("""\s+"""), limit = 2)?.first() }
        require(directives.any { it.equals("client", ignoreCase = true) }) {
            "OpenVPN client profile is missing the client directive"
        }
        require(directives.any { it.matches(Regex("""^dev\s+tun\w*$""")) }) {
            "OpenVPN profile must use a TUN device"
        }
        val remotes = directives.filter { Regex("""^remote\s+""", RegexOption.IGNORE_CASE).containsMatchIn(it) }
        require(remotes.isNotEmpty()) { "OpenVPN profile is missing a remote server" }
        remotes.forEach { remote ->
            val match = remotePattern.matchEntire(remote)
                ?: throw IllegalArgumentException("OpenVPN remote server or port is invalid")
            val port = match.groupValues[2].toIntOrNull()
            require(port != null && port in 1..65535) { "OpenVPN remote port is out of range" }
        }
        return bytes
    }
}
