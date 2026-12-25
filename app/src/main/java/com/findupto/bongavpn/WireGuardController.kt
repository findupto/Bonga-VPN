package com.findupto.bongavpn

import android.content.Context
import com.wireguard.android.backend.GoBackend
import com.wireguard.android.backend.Tunnel
import com.wireguard.config.Config
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import java.io.InputStream
import java.nio.ByteBuffer
import java.nio.charset.CodingErrorAction
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * WireGuard userspace engine backed by the official embeddable WireGuard Android tunnel library.
 * Imported private-key configuration is encrypted with an Android Keystore AES-GCM key.
 */
object WireGuardController {
    private const val PREFS = "wireguard_secure"
    private const val CONFIG = "encrypted_config"
    private const val IV = "config_iv"
    private const val KEY_ALIAS = "bonga_wireguard_config_v1"
    private const val TUNNEL_NAME = "Bonga-WireGuard"
    internal const val MAX_CONFIG_BYTES = 64 * 1024

    internal fun readLimited(input: InputStream): ByteArray {
        val output = ByteArrayOutputStream()
        val buffer = ByteArray(8 * 1024)
        var total = 0
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            total += count
            require(total <= MAX_CONFIG_BYTES) { "Profile must not exceed 64 KB" }
            output.write(buffer, 0, count)
        }
        return output.toByteArray()
    }

    internal fun decodeUtf8Profile(bytes: ByteArray): String = try {
        StandardCharsets.UTF_8.newDecoder()
            .onMalformedInput(CodingErrorAction.REPORT)
            .onUnmappableCharacter(CodingErrorAction.REPORT)
            .decode(ByteBuffer.wrap(bytes))
            .toString()
    } catch (_: Exception) {
        throw IllegalArgumentException("WireGuard profile is not valid UTF-8 text")
    }

    private val tunnel = object : Tunnel {
        override fun getName(): String = TUNNEL_NAME
        override fun onStateChange(newState: Tunnel.State) = Unit
    }

    @Volatile private var backend: GoBackend? = null

    @Synchronized
    fun validateAndSave(context: Context, bytes: ByteArray) {
        require(bytes.isNotEmpty() && bytes.size <= MAX_CONFIG_BYTES) { "Profile must be between 1 byte and 64 KB" }
        val text = decodeUtf8Profile(bytes)
        require(text.contains("[Interface]") && text.contains("[Peer]")) {
            "Expected a WireGuard configuration with [Interface] and [Peer] sections"
        }
        Config.parse(ByteArrayInputStream(bytes))
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val encrypted = cipher.doFinal(bytes)
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .putString(CONFIG, android.util.Base64.encodeToString(encrypted, android.util.Base64.NO_WRAP))
            .putString(IV, android.util.Base64.encodeToString(cipher.iv, android.util.Base64.NO_WRAP))
            .apply()
    }

    @Synchronized
    fun clearSavedConfig(context: Context) {
        runCatching { disconnect(context) }
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
            .remove(CONFIG)
            .remove(IV)
            .apply()
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (store.containsAlias(KEY_ALIAS)) store.deleteEntry(KEY_ALIAS)
    }

    fun hasSavedConfig(context: Context): Boolean =
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).contains(CONFIG)

    @Synchronized
    fun connect(context: Context) {
        val prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        val encrypted = prefs.getString(CONFIG, null) ?: error("No WireGuard profile imported")
        val iv = prefs.getString(IV, null) ?: error("Encrypted profile is incomplete")
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(
            Cipher.DECRYPT_MODE,
            getExistingKey() ?: error("WireGuard encryption key is missing; re-import the profile"),
            GCMParameterSpec(128, android.util.Base64.decode(iv, android.util.Base64.DEFAULT))
        )
        val clear = cipher.doFinal(android.util.Base64.decode(encrypted, android.util.Base64.DEFAULT))
        val config = try {
            decodeUtf8Profile(clear)
            Config.parse(ByteArrayInputStream(clear))
        } finally {
            clear.fill(0)
        }
        val engine = backend ?: GoBackend(context.applicationContext).also { backend = it }
        engine.setState(tunnel, Tunnel.State.UP, config)
    }

    @Synchronized
    fun disconnect(context: Context) {
        val engine = backend ?: return
        engine.setState(tunnel, Tunnel.State.DOWN, null)
    }

    private fun getExistingKey(): SecretKey? {
        val store = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        return store.getKey(KEY_ALIAS, null) as? SecretKey
    }

    private fun getOrCreateKey(): SecretKey {
        getExistingKey()?.let { return it }
        val generator = KeyGenerator.getInstance("AES", "AndroidKeyStore")
        generator.init(
            android.security.keystore.KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                android.security.keystore.KeyProperties.PURPOSE_ENCRYPT or
                    android.security.keystore.KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(android.security.keystore.KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(android.security.keystore.KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .build()
        )
        return generator.generateKey()
    }
}
