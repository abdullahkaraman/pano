package io.github.abdullahkaraman.pano

import java.io.Closeable
import java.io.DataInputStream
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.ServerSocket
import java.net.Socket
import java.net.SocketTimeoutException
import java.util.Timer
import kotlin.concurrent.schedule

private const val ACCEPT_MS = 30_000L
private const val HELLO_MS = 5_000L
private const val STALL_MS = 30_000L
private val HELLO = "pano".toByteArray()
private val OK = "ok".toByteArray()

private fun now() = System.nanoTime() / 1_000_000

/** Mac'in açtığı şifreli dosya akışı (PROTOCOL.md). Çağrılar bekletir; ana thread'de kullanılmaz. */
class FileLink private constructor(private val socket: Socket, private val rx: RecordCipher, key: ByteArray) : Closeable {

    companion object {
        /** Geçerli "pano" kaydı gösteren ilk bağlantıyı döndürür, ötekileri kapatır. */
        fun accept(server: ServerSocket, key: ByteArray): FileLink {
            val end = now() + ACCEPT_MS
            while (true) {
                val left = end - now()
                if (left <= 0) throw SocketTimeoutException()
                server.soTimeout = left.toInt()
                val socket = server.accept()
                try {
                    val rx = RecordCipher(key, MAC_TO_PHONE)
                    if (rx.open(readHello(socket), last = false).contentEquals(HELLO)) return FileLink(socket, rx, key)
                } catch (_: IOException) {
                }
                socket.close()
            }
        }

        /** Süre bütün kayıt içindir: bayt bayt yazan bir istemci sırayı uzatamaz. */
        private fun readHello(socket: Socket): ByteArray {
            val end = now() + HELLO_MS
            val record = ByteArray(4 + HELLO.size + TAG_BYTES)
            var count = 0
            while (count < record.size) {
                val left = end - now()
                if (left <= 0) throw SocketTimeoutException()
                socket.soTimeout = left.toInt()
                val n = socket.getInputStream().read(record, count, record.size - count)
                if (n < 0) throw IOException("closed")
                count += n
            }
            return readRecord(DataInputStream(record.inputStream()))
        }
    }

    private val tx = RecordCipher(key, PHONE_TO_MAC)
    private val input = DataInputStream(socket.getInputStream().buffered())
    private val output = socket.getOutputStream()

    // Soketlerde yazma süresi sınırı yok: karşı taraf yok olursa takılan yazma bağlantıyı kapatarak çözülür.
    @Volatile private var writingSince = 0L
    private val watchdog = Timer(true)

    init {
        socket.soTimeout = STALL_MS.toInt()
        watchdog.schedule(5_000, 5_000) {
            val since = writingSince
            if (since != 0L && now() - since > STALL_MS) socket.close()
        }
    }

    /** `size` negatifse bilinmiyor. Mac dosyayı kaydettiğini bildirince döner. */
    fun send(file: InputStream, size: Long, progress: (Long) -> Unit) {
        val buf = ByteArray(MAX_PLAIN)
        var total = 0L
        var last = false
        while (!last) {
            val n = file.readNBytes(buf, 0, buf.size)
            total += n
            last = n < buf.size
            if (size >= 0 && (total > size || last && total != size)) throw IOException("size changed")
            write(tx.seal(buf, last, n))
            progress(total)
        }
        if (!rx.open(readRecord(input), last = false).contentEquals(OK)) throw IOException("not confirmed")
    }

    fun receive(file: OutputStream, size: Long, progress: (Long) -> Unit) {
        var total = 0L
        var last = false
        while (!last) {
            val (plain, isLast) = rx.openData(readRecord(input))
            last = isLast
            total += plain.size
            if (size >= 0 && total > size) throw IOException("too long")
            file.write(plain)
            progress(total)
        }
        if (size >= 0 && total != size) throw IOException("too short")
    }

    /** Dosya kaydedildi. */
    fun confirm() = write(tx.seal(OK, last = false))

    private fun write(record: ByteArray) {
        writingSince = now()
        output.write(record)
        writingSince = 0L
    }

    override fun close() {
        watchdog.cancel()
        socket.close()
    }
}
