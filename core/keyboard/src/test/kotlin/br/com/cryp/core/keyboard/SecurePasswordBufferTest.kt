package br.com.cryp.core.keyboard

import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.nio.charset.StandardCharsets

class SecurePasswordBufferTest {

    @Test
    fun `cursor editing inserts accents in NFC and wipes buffers after UTF-8 consumption`() {
        val buf = SecurePasswordBuffer()
        "SenhaSegura1".forEach { buf.insert(it) }
        buf.moveCursorLeft()
        buf.insert('\u00E7') // ç NFC

        assertEquals(13, buf.length)
        assertTrue(buf.isValidLength())

        var observed: ByteArray? = null
        val matched = buf.withUtf8Bytes(wipeSelfAfter = true) { utf8 ->
            observed = utf8
            utf8.contentEquals("SenhaSeguraç1".toByteArray(StandardCharsets.UTF_8))
        }

        assertTrue(matched)
        assertEquals(0, buf.length)
        assertEquals(0, buf.cursorIndex)
        assertArrayEquals(ByteArray(observed!!.size), observed)
    }

    @Test
    fun `constant time comparison compares two SecurePasswordBuffers accurately`() {
        val a = SecurePasswordBuffer()
        val b = SecurePasswordBuffer()
        val c = SecurePasswordBuffer()

        "MinhaFrase#2026".forEach { a.insert(it); b.insert(it) }
        "MinhaFrase#2027".forEach { c.insert(it) }

        assertTrue(a.constantTimeEquals(b))
        assertFalse(a.constantTimeEquals(c))

        a.clear(); b.clear(); c.clear()
        assertEquals(0, a.length)
    }
}
