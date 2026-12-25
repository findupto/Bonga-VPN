package com.findupto.bongavpn

import java.io.ByteArrayInputStream
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertThrows
import org.junit.Test

class WireGuardProfileReaderTest {
    @Test
    fun readsSmallProfileCompletely() {
        val bytes = "[Interface]\nPrivateKey = example\n".toByteArray()
        assertArrayEquals(bytes, WireGuardController.readLimited(ByteArrayInputStream(bytes)))
    }

    @Test
    fun rejectsInputLargerThan64KbWhileReading() {
        val bytes = ByteArray(WireGuardController.MAX_CONFIG_BYTES + 1)
        assertThrows(IllegalArgumentException::class.java) {
            WireGuardController.readLimited(ByteArrayInputStream(bytes))
        }
    }

    @Test
    fun rejectsMalformedUtf8ProfileText() {
        val malformed = byteArrayOf(0xC3.toByte(), 0x28)
        assertThrows(IllegalArgumentException::class.java) {
            WireGuardController.decodeUtf8Profile(malformed)
        }
    }

    @Test
    fun decodesValidUtf8ProfileText() {
        val bytes = "[Interface]\n# café\n".toByteArray(Charsets.UTF_8)
        org.junit.Assert.assertEquals(
            "[Interface]\n# café\n",
            WireGuardController.decodeUtf8Profile(bytes)
        )
    }

    @Test
    fun acceptsExactly64Kb() {
        val bytes = ByteArray(WireGuardController.MAX_CONFIG_BYTES)
        assertArrayEquals(bytes, WireGuardController.readLimited(ByteArrayInputStream(bytes)))
    }
}
