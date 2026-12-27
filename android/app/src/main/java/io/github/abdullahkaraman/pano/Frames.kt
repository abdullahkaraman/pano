package io.github.abdullahkaraman.pano

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

const val MAX_BYTES = 256 * 1024
private const val CONTROL_BIT = Int.MIN_VALUE // uzunluğun en üst biti

sealed interface Message {
    data class Text(val text: String) : Message
    data class Control(val json: String) : Message
}

/** Bir metni uzunluk önekli çerçeveye çevirip `chunkSize` baytlık parçalara böler. */
fun frame(text: String, chunkSize: Int, control: Boolean = false): List<ByteArray>? {
    val payload = text.toByteArray(Charsets.UTF_8)
    if (payload.size > MAX_BYTES) return null
    val word = if (control) payload.size or CONTROL_BIT else payload.size
    val all = ByteBuffer.allocate(4 + payload.size).putInt(word).put(payload).array()
    val size = chunkSize.coerceAtLeast(20)
    return (all.indices step size).map { all.copyOfRange(it, minOf(it + size, all.size)) }
}

/** Parçaları biriktirir; tamamlanan mesajları döndürür. */
class Reassembler {
    private val buf = ByteArrayOutputStream()

    fun reset() = buf.reset()

    fun feed(chunk: ByteArray): List<Message> {
        buf.write(chunk)
        val out = mutableListOf<Message>()
        var bytes = buf.toByteArray()
        while (bytes.size >= 4) {
            val word = ByteBuffer.wrap(bytes, 0, 4).int
            val len = word and CONTROL_BIT.inv()
            if (len > MAX_BYTES) { buf.reset(); return out }
            if (bytes.size < 4 + len) break
            val body = String(bytes, 4, len, Charsets.UTF_8)
            out += if (word < 0) Message.Control(body) else Message.Text(body)
            bytes = bytes.copyOfRange(4 + len, bytes.size)
        }
        buf.reset()
        buf.write(bytes)
        return out
    }
}
