package io.github.abdullahkaraman.pano

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer

const val MAX_BYTES = 256 * 1024

/** Bir metni uzunluk önekli çerçeveye çevirip `chunkSize` baytlık parçalara böler. */
fun frame(text: String, chunkSize: Int): List<ByteArray>? {
    val payload = text.toByteArray(Charsets.UTF_8)
    if (payload.size > MAX_BYTES) return null
    val all = ByteBuffer.allocate(4 + payload.size).putInt(payload.size).put(payload).array()
    val size = chunkSize.coerceAtLeast(20)
    return (all.indices step size).map { all.copyOfRange(it, minOf(it + size, all.size)) }
}

/** Parçaları biriktirir; tamamlanan mesajları döndürür. */
class Reassembler {
    private val buf = ByteArrayOutputStream()

    fun reset() = buf.reset()

    fun feed(chunk: ByteArray): List<String> {
        buf.write(chunk)
        val out = mutableListOf<String>()
        var bytes = buf.toByteArray()
        while (bytes.size >= 4) {
            val len = ByteBuffer.wrap(bytes, 0, 4).int
            if (len < 0 || len > MAX_BYTES) { buf.reset(); return out }
            if (bytes.size < 4 + len) break
            out += String(bytes, 4, len, Charsets.UTF_8)
            bytes = bytes.copyOfRange(4 + len, bytes.size)
        }
        buf.reset()
        buf.write(bytes)
        return out
    }
}
