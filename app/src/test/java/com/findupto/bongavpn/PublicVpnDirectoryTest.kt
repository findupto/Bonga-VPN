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
    fun rejectsUnknownDirectoryFormat() {
        assertThrows(IllegalStateException::class.java) {
            PublicVpnDirectory.parseResponse("not a VPN Gate response")
        }
    }
}
