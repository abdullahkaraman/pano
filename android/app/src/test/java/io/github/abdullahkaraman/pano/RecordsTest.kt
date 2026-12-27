package io.github.abdullahkaraman.pano

import java.io.DataInputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class RecordsTest {
    private companion object {
        /** mac/tools/tests/main.swift ile aynı olmalı: anahtar 00..1f, yön 1, sayaç 0, AAD 0, "pano". */
        const val VECTOR = "00000014924dec50d915f7e6af2b1eb7a2b2675e0e5f5cfb"
    }

    private val key = ByteArray(32) { it.toByte() }
    private val pano = "pano".toByteArray()
    private fun cipher(direction: Byte = MAC_TO_PHONE) = RecordCipher(key, direction)
    private fun read(bytes: ByteArray) = readRecord(DataInputStream(bytes.inputStream()))

    @Test fun fixedVector() {
        val record = cipher().seal(pano, last = false)
        assertEquals(VECTOR, record.joinToString("") { "%02x".format(it) })
    }

    @Test fun rejectsTamperWrongAadAndDirection() {
        val body = read(cipher().seal(pano, last = false))
        val rx = cipher()
        assertNull(rx.open(body, last = true))
        val tampered = body.clone().also { it[0] = (it[0].toInt() xor 1).toByte() }
        assertNull(rx.open(tampered, last = false))
        assertThrows(IOException::class.java) { rx.openData(tampered) }
        assertNull(cipher(PHONE_TO_MAC).open(body, last = false))
        assertArrayEquals(pano, rx.open(body, last = false))
        assertNull("replayed", rx.open(body, last = false))
    }

    @Test fun marksFinalRecord() {
        val tx = cipher()
        val rx = cipher()
        val (data, dataLast) = rx.openData(read(tx.seal(pano, last = false)))
        assertArrayEquals(pano, data)
        assertEquals(false, dataLast)
        val (end, endLast) = rx.openData(read(tx.seal(ByteArray(0), last = true)))
        assertEquals(0, end.size)
        assertTrue(endLast)
    }

    @Test fun rejectsBadLengths() {
        assertThrows(IllegalArgumentException::class.java) { cipher().seal(ByteArray(MAX_PLAIN + 1), last = false) }
        val bad = listOf(byteArrayOf(0, 1, 0, 17), byteArrayOf(-1, -1, -1, -1), byteArrayOf(0, 0, 0, 15))
        for (header in bad) {
            // Gövde tam gelse de uzunluk yüzünden reddedilmeli.
            val e = assertThrows(IOException::class.java) { read(header + ByteArray(MAX_PLAIN + 100)) }
            assertEquals("bad record length", e.message)
        }
        assertEquals(MAX_PLAIN + TAG_BYTES, read(cipher().seal(ByteArray(MAX_PLAIN), last = false)).size)
    }
}
