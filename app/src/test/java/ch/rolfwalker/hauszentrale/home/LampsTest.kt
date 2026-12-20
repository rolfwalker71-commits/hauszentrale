package ch.rolfwalker.hauszentrale.home

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test
import java.security.MessageDigest

class LampsTest {
    private val token = "00112233445566778899aabbccddeeff"

    @Test fun packetLayoutAndChecksum() {
        val body = """{"id":1,"method":"get_prop","params":["power"]}"""
        val p = Lamps.testPacket(token, "0648c00f", 0x12345678, body)
        assertEquals(0x21, p[0].toInt() and 0xFF); assertEquals(0x31, p[1].toInt() and 0xFF)
        assertEquals(p.size, ((p[2].toInt() and 0xFF) shl 8) or (p[3].toInt() and 0xFF))
        assertArrayEquals(byteArrayOf(0x06, 0x48, 0xc0.toByte(), 0x0f), p.copyOfRange(8, 12))
        assertArrayEquals(byteArrayOf(0x12, 0x34, 0x56, 0x78), p.copyOfRange(12, 16))
        // checksum = md5(header with token in the checksum field + data)
        val t = ByteArray(16) { token.substring(it * 2, it * 2 + 2).toInt(16).toByte() }
        val check = p.copyOf().also { t.copyInto(it, 16) }
        assertArrayEquals(MessageDigest.getInstance("MD5").digest(check), p.copyOfRange(16, 32))
        assertEquals(0, (p.size - 32) % 16)
        assertEquals(body, Lamps.testDecrypt(token, p))
    }
}
