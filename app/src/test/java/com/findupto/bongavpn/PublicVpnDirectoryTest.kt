package com.findupto.bongavpn

import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class PublicVpnDirectoryTest {
    private fun row(host: String, ip: String, ping: String, config: String): String =
        listOf(host, ip, "10", ping, "1000000", "United States", "US", "2",
            "1000", "10", "100", "0", "operator", "message", config).joinToString(",")

    @Test
    fun parsesQuotedCsvAndSortsByPing() {
        val csv = "# comment\n#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64\n" +
            row("\"relay, east\"", "1.2.3.4", "45", "YWJj") + "\n" +
            row("relay-west", "5.6.7.8", "12", "ZGVm")
        val result = PublicVpnDirectory.parseResponse(csv)
        assertEquals(2, result.size)
        assertEquals("5.6.7.8", result[0].ip)
        assertEquals("relay, east", result[1].hostName)
    }

    @Test
    fun rejectsInvalidIpAndUnsafeProfileFields() {
        val header = "#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64\n"
        val csv = header +
            row("bad-ip", "999.1.1.1", "1", "YWJj") + "\n" +
            row("bad-profile", "2.2.2.2", "2", "YW Jj") + "\n" +
            row("good", "3.3.3.3", "3", "YWJj")
        val result = PublicVpnDirectory.parseResponse(csv)
        assertEquals(listOf("3.3.3.3"), result.map { it.ip })
    }

    @Test
    fun rejectsInvalidBase64Profiles() {
        val header = "#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64\n"
        val csv = header + row("bad-profile", "4.4.4.4", "4", "not-base64!")
        assertEquals(0, PublicVpnDirectory.parseResponse(csv).size)
    }

    @Test
    fun keepsUpToFiveThousandUniquePublicRelays() {
        val header = "#HostName,IP,Score,Ping,Speed,CountryLong,CountryShort,NumVpnSessions,Uptime,TotalUsers,TotalTraffic,LogType,Operator,Message,OpenVPN_ConfigData_Base64\n"
        val rows = (1..5_005).joinToString("\n") { index ->
            val ip = "10.${index / 65_536}.${(index / 256) % 256}.${index % 256}"
            row("relay-$index", ip, "20", "YWJj")
        }
        assertEquals(PublicVpnDirectory.MAX_SERVERS, PublicVpnDirectory.parseResponse(header + rows).size)
    }

    @Test
    fun skipsProfilesThatRequireInteractiveCredentialsOrVerification() {
        assertEquals(false, PublicVpnDirectory.isNoInteractiveVerificationProfile(
            "client\ndev tun\nremote example.com 1194\nauth-user-pass\n".toByteArray()
        ))
        assertEquals(false, PublicVpnDirectory.isNoInteractiveVerificationProfile(
            "client\ndev tun\nremote example.com 1194\nstatic-challenge OTP 1\n".toByteArray()
        ))
        assertEquals(false, PublicVpnDirectory.isNoInteractiveVerificationProfile(
            "client\ndev tun\nremote example.com 1194\nauth-retry interact\n".toByteArray()
        ))
    }

    @Test
    fun acceptsProfilesWithoutInteractiveVerification() {
        assertEquals(true, PublicVpnDirectory.isNoInteractiveVerificationProfile(
            "client\ndev tun\nremote example.com 1194 udp\n".toByteArray()
        ))
    }

    @Test
    fun rejectsResponseBeyondReadLimit() {
        assertThrows(IllegalArgumentException::class.java) {
            PublicVpnDirectory.readLimited(java.io.ByteArrayInputStream(ByteArray(5)), 4)
        }
    }

    @Test
    fun rejectsUnknownDirectoryFormat() {
        assertThrows(IllegalStateException::class.java) {
            PublicVpnDirectory.parseResponse("not a VPN Gate response")
        }
    }
}
