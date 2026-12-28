package io.github.abdullahkaraman.pano

import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.security.MessageDigest

/** Sürüm ya da dosya beklenen kurallara uymuyor; ağ hatasından ayrı tutulur. */
class RejectedUpdate(message: String) : Exception(message)

class ReleaseAsset(val name: String, val url: String, val size: Long, val digest: String)

data class ApkIdentity(val packageName: String, val versionCode: Long, val versionName: String?, val signers: Set<String>)

/** GitHub'daki resmi sürümün doğrulanmış tanımı; adres ve dosya adı yalnız sürümden türetilir. */
class UpdateRelease private constructor(val version: String, val code: Int, val size: Long, val sha256: String) {
    val fileName: String get() = nameFor(version)

    val url: String get() = urlFor(version)

    /** Yalnız kurulu uygulamayla aynı paket ve imza, duyurulan sürümle aynı sürüm kabul edilir. */
    fun trusts(apk: ApkIdentity, installed: ApkIdentity): Boolean =
        apk.packageName == installed.packageName &&
            apk.versionCode == code.toLong() && apk.versionCode > installed.versionCode &&
            apk.versionName == version &&
            installed.signers.isNotEmpty() && apk.signers == installed.signers

    /** Boyutu ve SHA-256 özeti tutmayan içeriği reddeder. */
    fun receive(input: InputStream, output: OutputStream, alive: () -> Unit) {
        val digest = MessageDigest.getInstance("SHA-256")
        val total = copy(input, size, alive) { bytes, count ->
            digest.update(bytes, 0, count)
            output.write(bytes, 0, count)
        }
        val actual = digest.digest().joinToString("") { "%02x".format(it) }
        if (total != size || actual != sha256) throw RejectedUpdate("content")
    }

    companion object {
        const val API = "https://api.github.com/repos/iyigirisim/pano/releases/latest"
        const val MAX_APK = 64L shl 20
        private val tagPattern = Regex("v([0-9]{1,5})\\.([0-9]{1,2})\\.([0-9]{1,2})")
        private val digestPattern = Regex("sha256:([0-9a-f]{64})")
        private val assetHosts = setOf("release-assets.githubusercontent.com", "objects.githubusercontent.com")

        private fun nameFor(version: String) = "Pano-android-$version.apk"

        private fun urlFor(version: String) =
            "https://github.com/iyigirisim/pano/releases/download/v$version/${nameFor(version)}"

        /** build.gradle.kts ile aynı kural; kararlı vX.Y.Z değilse null. */
        fun versionCode(tag: String): Int? {
            val (major, minor, patch) = tagPattern.matchEntire(tag)?.destructured ?: return null
            return major.toInt() * 10000 + minor.toInt() * 100 + patch.toInt()
        }

        /** Kurulu sürüm güncelse null döner; duyuru kurallara uymuyorsa hata atar. */
        fun newer(tag: String, unstable: Boolean, assets: List<ReleaseAsset>, installed: Long): UpdateRelease? {
            val code = versionCode(tag)
            if (code == null || unstable) throw RejectedUpdate("version")
            if (code <= installed) return null
            val version = tag.drop(1)
            val asset = assets.singleOrNull { it.name == nameFor(version) } ?: throw RejectedUpdate("asset")
            val sha256 = digestPattern.matchEntire(asset.digest)?.groupValues?.get(1)
            if (asset.url != urlFor(version) || asset.size !in 1..MAX_APK || sha256 == null) throw RejectedUpdate("asset")
            return UpdateRelease(version, code, asset.size, sha256)
        }

        /** github.com indirmeyi yalnız bu sunuculara yönlendirebilir. */
        fun isAssetHost(location: String): Boolean {
            val uri = runCatching { URI(location) }.getOrNull() ?: return false
            return uri.scheme == "https" && uri.host in assetHosts && uri.port == -1 && uri.userInfo == null
        }

        /** En çok `limit` bayt okur; `alive` süre dolunca ya da iptalde hata atar. */
        fun copy(input: InputStream, limit: Long, alive: () -> Unit, sink: (ByteArray, Int) -> Unit): Long {
            val buffer = ByteArray(64 * 1024)
            var total = 0L
            while (true) {
                alive()
                val count = input.read(buffer)
                if (count < 0) return total
                total += count
                if (total > limit) throw RejectedUpdate("size")
                sink(buffer, count)
            }
        }
    }
}
