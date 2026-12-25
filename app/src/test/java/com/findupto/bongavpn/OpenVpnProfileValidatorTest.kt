package com.findupto.bongavpn

import java.util.Base64
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class OpenVpnProfileValidatorTest {
    private val validProfile = """
        client
        dev tun
        proto udp
        remote vpn.example.org 1194 udp
        resolv-retry infinite
        nobind
        persist-key
        persist-tun
    """.trimIndent()

    private fun encoded(profile: String): String =
        Base64.getEncoder().encodeToString(profile.toByteArray(Charsets.UTF_8))

    @Test
    fun acceptsValidClientTunnelProfile() {
        val bytes = validProfile.toByteArray(Charsets.UTF_8)
        assertArrayEquals(bytes, OpenVpnProfileValidator.decodeAndValidate(encoded(validProfile)))
    }

    @Test
    fun rejectsInvalidBase64() {
        assertThrows(IllegalArgumentException::class.java) {
            OpenVpnProfileValidator.decodeAndValidate("not base64!")
        }
    }

    @Test
    fun rejectsProfileWithoutRemote() {
        assertThrows(IllegalArgumentException::class.java) {
            OpenVpnProfileValidator.decodeAndValidate(encoded("client\ndev tun\nproto udp"))
        }
    }

    @Test
    fun rejectsInvalidRemotePort() {
        val profile = validProfile.replace("1194", "70000")
        assertThrows(IllegalArgumentException::class.java) {
            OpenVpnProfileValidator.decodeAndValidate(encoded(profile))
        }
    }

    @Test
    fun rejectsTapProfiles() {
        val profile = validProfile.replace("dev tun", "dev tap")
        assertThrows(IllegalArgumentException::class.java) {
            OpenVpnProfileValidator.decodeAndValidate(encoded(profile))
        }
    }

    @Test
    fun rejectsProfilesWithScriptHooks() {
        val profile = validProfile + "\nscript-security 2\nup /tmp/evil.sh"
        assertThrows(IllegalArgumentException::class.java) {
            OpenVpnProfileValidator.decodeAndValidate(encoded(profile))
        }
    }

    @Test
    fun rejectsTabSeparatedScriptDirectives() {
        val profile = validProfile + "\nup\t/tmp/unsafe.sh"
        assertThrows(IllegalArgumentException::class.java) {
            OpenVpnProfileValidator.decodeAndValidate(encoded(profile))
        }
    }

    @Test
    fun acceptsTabSeparatedRemoteDirective() {
        val profile = validProfile.replace("remote vpn.example.org 1194 udp", "remote\tvpn.example.org\t1194\tudp")
        assertArrayEquals(profile.toByteArray(Charsets.UTF_8), OpenVpnProfileValidator.decodeAndValidate(encoded(profile)))
    }

    @Test
    fun rejectsInvalidSecondaryRemoteEndpoint() {
        val profile = validProfile + "\nremote backup.example.org 70000 udp"
        assertThrows(IllegalArgumentException::class.java) {
            OpenVpnProfileValidator.decodeAndValidate(encoded(profile))
        }
    }

    @Test
    fun rejectsAdditionalLocalExecutionDirectives() {
        listOf(
            "route-pre-down /tmp/cleanup.sh",
            "iproute /tmp/custom-route",
            "tls-crypt-v2-verify /tmp/verify.sh"
        ).forEach { command ->
            assertThrows(IllegalArgumentException::class.java) {
                OpenVpnProfileValidator.decodeAndValidate(encoded(validProfile + "\n" + command))
            }
        }
    }

    @Test
    fun rejectsProfilesWithPluginOrManagementCommands() {
        listOf("plugin /tmp/evil.so", "management 127.0.0.1 7505").forEach { command ->
            assertThrows(IllegalArgumentException::class.java) {
                OpenVpnProfileValidator.decodeAndValidate(encoded(validProfile + "\n" + command))
            }
        }
    }

    @Test
    fun rejectsOversizedProfiles() {
        val profile = validProfile + "\n" + "x".repeat(520 * 1024)
        assertThrows(IllegalArgumentException::class.java) {
            OpenVpnProfileValidator.decodeAndValidate(encoded(profile))
        }
    }
}
