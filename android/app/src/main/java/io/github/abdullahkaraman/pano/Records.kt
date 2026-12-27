package io.github.abdullahkaraman.pano

import java.io.DataInputStream
import java.io.IOException
import java.nio.ByteBuffer
import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

// Dosya akışının şifreli kayıtları (PROTOCOL.md)

const val MAX_PLAIN = 64 * 1024
const val TAG_BYTES = 16
const val MAC_TO_PHONE: Byte = 1
const val PHONE_TO_MAC: Byte = 2

/** Tek yönün şifresi; sayaç her başarılı kayıtta artar, nonce hiç yinelenmez. */
class RecordCipher(key: ByteArray, private val direction: Byte) {
    private val key = SecretKeySpec(key, "AES")
    private val cipher = Cipher.getInstance("AES/GCM/NoPadding")
    private var counter = 0L

    private fun prepare(mode: Int, last: Boolean) {
        val nonce = ByteBuffer.allocate(12).put(direction).put(ByteArray(3)).putLong(counter).array()
        cipher.init(mode, key, GCMParameterSpec(TAG_BYTES * 8, nonce))
        cipher.updateAAD(byteArrayOf(if (last) 1 else 0))
    }

    /** `plain`in ilk `size` baytı; uzunluk öneki dahil, gönderilmeye hazır kayıt döner. */
    fun seal(plain: ByteArray, last: Boolean, size: Int = plain.size): ByteArray {
        require(size <= MAX_PLAIN)
        prepare(Cipher.ENCRYPT_MODE, last)
        val out = ByteArray(4 + size + TAG_BYTES)
        ByteBuffer.wrap(out).putInt(size + TAG_BYTES)
        cipher.doFinal(plain, 0, size, out, 4)
        counter++
        return out
    }

    /** `body`: uzunluk öneki olmadan kayıt. Doğrulanmazsa null döner, sayaç ilerlemez. */
    fun open(body: ByteArray, last: Boolean): ByteArray? {
        prepare(Cipher.DECRYPT_MODE, last)
        val plain = try {
            cipher.doFinal(body)
        } catch (_: GeneralSecurityException) {
            return null
        }
        counter++
        return plain
    }

    /** Son kayıt akışta ayrıca işaretlenmez; hangi AAD ile doğrulandığından anlaşılır. */
    fun openData(body: ByteArray): Pair<ByteArray, Boolean> {
        open(body, false)?.let { return it to false }
        open(body, true)?.let { return it to true }
        throw IOException("bad record")
    }
}

/** Bir kaydın gövdesini okur; sınır dışı uzunluk yer ayrılmadan reddedilir. */
fun readRecord(input: DataInputStream): ByteArray {
    val len = input.readInt()
    if (len < TAG_BYTES || len > MAX_PLAIN + TAG_BYTES) throw IOException("bad record length")
    return ByteArray(len).also(input::readFully)
}
