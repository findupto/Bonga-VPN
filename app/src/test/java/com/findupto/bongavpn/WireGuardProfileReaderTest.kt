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
    fun acceptsExactly64Kb() {
        val bytes = ByteArray(WireGuardController.MAX_CONFIG_BYTES)
        assertArrayEquals(bytes, WireGuardController.readLimited(ByteArrayInputStream(bytes)))
    }
}
