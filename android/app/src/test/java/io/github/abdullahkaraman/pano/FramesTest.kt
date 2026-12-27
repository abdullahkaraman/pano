package io.github.abdullahkaraman.pano

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class FramesTest {
    @Test fun mixedTextAndControlInSmallChunks() {
        val long = "ğ".repeat(100)
        val hello = """{"t":"hello"}"""
        val stream = listOf(frame("merhaba", 20), frame(hello, 20, control = true), frame(long, 20), frame("", 20))
            .flatMap { it!! }.reduce(ByteArray::plus)

        val inbox = Reassembler()
        val messages = (stream.indices step 20).flatMap {
            inbox.feed(stream.copyOfRange(it, minOf(it + 20, stream.size)))
        }

        assertEquals(
            listOf(Message.Text("merhaba"), Message.Control(hello), Message.Text(long), Message.Text("")),
            messages,
        )
    }

    @Test fun rejectsOversizeControl() {
        assertNull(frame("a".repeat(MAX_BYTES + 1), 20, control = true))
    }
}
