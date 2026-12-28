package io.github.abdullahkaraman.pano

import java.io.ByteArrayOutputStream
import java.io.IOException
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class UpdateReleaseTest {
    private val url = "https://github.com/iyigirisim/pano/releases/download/v0.5.0/Pano-android-0.5.0.apk"
    private val content = "abc".toByteArray()
    private val sha = "ba7816bf8f01cfea414140de5dae2223b00361a396177a9cb410ff61f20015ad"

    private fun asset(
        name: String = "Pano-android-0.5.0.apk", url: String = this.url, size: Long = 3, digest: String = "sha256:$sha",
    ) = ReleaseAsset(name, url, size, digest)

    private fun newer(vararg assets: ReleaseAsset, tag: String = "v0.5.0", unstable: Boolean = false, installed: Long = 402) =
        UpdateRelease.newer(tag, unstable, assets.toList(), installed)

    private fun release() = requireNotNull(newer(asset()))

    private fun rejected(work: () -> Unit) {
        assertThrows(RejectedUpdate::class.java) { work() }
    }

    @Test fun versionCodes() {
        assertEquals(402, UpdateRelease.versionCode("v0.4.2"))
        assertEquals(10203, UpdateRelease.versionCode("v1.2.3"))
        assertEquals(129999, UpdateRelease.versionCode("v12.99.99"))
        for (tag in listOf("", "0.5.0", "V0.5.0", "v0.5", "v0.5.0-beta", "v0.5.0\n", "v0.100.0", "v0.0.100", "v999999.0.0", "v٠.5.0")) {
            assertNull(tag, UpdateRelease.versionCode(tag))
        }
    }

    @Test fun onlyNewerStableReleases() {
        assertEquals(500, release().code)
        assertEquals(url, release().url)
        assertNull(newer(asset(), installed = 500))
        assertNull(newer(asset(), installed = 10000))
        assertNull(newer(installed = 500)) // güncelken eksik dosya hata sayılmaz
        rejected { newer(asset(), unstable = true) }
        rejected { newer(asset(), tag = "v0.5.0-rc1") }
    }

    @Test fun onlyTheCanonicalAsset() {
        assertEquals(sha, newer(asset(name = "Pano-mac-0.5.0.zip"), asset())?.sha256)
        rejected { newer() }
        rejected { newer(asset(), asset()) }
        for (name in listOf("Pano-android-0.5.1.apk", "pano-android-0.5.0.apk", "Pano-android-0.5.0.apk.zip")) {
            rejected { newer(asset(name = name)) }
        }
        for (other in listOf(
            url.replace("https:", "http:"), url.replace("iyigirisim", "someone"), url.replace("github.com", "github.com.evil.test"),
            url.replace("v0.5.0", "v0.4.9"), "$url?x=1",
        )) {
            rejected { newer(asset(url = other)) }
        }
        for (digest in listOf("", "null", sha, "sha512:$sha", "sha256:${sha.dropLast(1)}", "sha256:${sha.uppercase()}")) {
            rejected { newer(asset(digest = digest)) }
        }
        for (size in listOf(-1L, 0L, UpdateRelease.MAX_APK + 1)) rejected { newer(asset(size = size)) }
    }

    @Test fun redirectHosts() {
        assertTrue(UpdateRelease.isAssetHost("https://release-assets.githubusercontent.com/a/b?sp=r&sig=x%2Fy%3D"))
        assertTrue(UpdateRelease.isAssetHost("https://objects.githubusercontent.com/a"))
        for (location in listOf(
            "", "/a", "http://objects.githubusercontent.com/a", "https://raw.githubusercontent.com/a", "https://evil.test/a",
            "https://objects.githubusercontent.com@evil.test/a", "https://objects.githubusercontent.com.evil.test/a",
            "https://objects.githubusercontent.com:8443/a", "not a url",
        )) {
            assertFalse(location, UpdateRelease.isAssetHost(location))
        }
    }

    @Test fun contentMustMatchSizeAndDigest() {
        val saved = ByteArrayOutputStream()
        release().receive(content.inputStream(), saved) {}
        assertArrayEquals(content, saved.toByteArray())
        for (bad in listOf("", "ab", "abd", "abcd")) {
            rejected { release().receive(bad.toByteArray().inputStream(), ByteArrayOutputStream()) {} }
        }
    }

    @Test fun oversizedContentIsNotWritten() {
        val saved = ByteArrayOutputStream()
        rejected { release().receive(ByteArray(1 shl 20).inputStream(), saved) {} }
        assertEquals(0, saved.size())
    }

    @Test fun downloadStopsWhenCancelled() {
        val saved = ByteArrayOutputStream()
        assertThrows(IOException::class.java) {
            release().receive(content.inputStream(), saved) { throw IOException("stopped") }
        }
        assertEquals(0, saved.size())
    }

    @Test fun apkMustMatchInstalledPackage() {
        val installed = ApkIdentity("pano", 402, "0.4.2", setOf("cert"))
        val apk = ApkIdentity("pano", 500, "0.5.0", setOf("cert"))
        assertTrue(release().trusts(apk, installed))
        for (bad in listOf(
            apk.copy(packageName = "other"), apk.copy(versionCode = 501), apk.copy(versionCode = 402),
            apk.copy(versionName = "0.5.1"), apk.copy(versionName = null),
            apk.copy(signers = setOf("other")), apk.copy(signers = setOf("cert", "other")), apk.copy(signers = emptySet()),
        )) {
            assertFalse(bad.toString(), release().trusts(bad, installed))
        }
        assertFalse(release().trusts(apk, installed.copy(versionCode = 500)))
        assertFalse(release().trusts(apk.copy(signers = emptySet()), installed.copy(signers = emptySet())))
    }
}
