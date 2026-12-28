package io.github.abdullahkaraman.pano

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class IncomingFileTest {
    private val limit = 1_073_741_824L

    @Test fun names() {
        for (name in listOf("Öğle yemeği.JPG", "a.b.pdf", "film.mp4", "belge.docx")) {
            assertEquals(name, IncomingFile.accept(name, limit)?.name)
        }
        for (name in listOf("", "file", ".hidden.txt", "../a.pdf", "a\\b.pdf", "a\n.pdf", "a\u202Ecod.pdf",
            "a.jpg.command", "installer.pkg", "run.sh", "macro.docm", "site.html",
            "image.jpg ", "ü".repeat(99) + ".jpg")) {
            assertNull(IncomingFile.accept(name, 1))
        }
    }

    @Test fun apkDownloads() {
        for (name in listOf("Pano-android-0.4.2.apk", "My App.APK")) {
            assertEquals(name, IncomingFile.accept(name, limit)?.name)
        }
        for (name in listOf(".apk", "../app.apk", "app.apk.sh", "app.apks", "app.xapk", "app.aab")) {
            assertNull(IncomingFile.accept(name, 1))
        }
        assertNull(IncomingFile.accept("app.apk", limit + 1))
        assertEquals(false, IncomingFile.accept("app.apk", -1)?.permits(limit + 1, false))
    }

    @Test fun declaredSize() {
        for (size in listOf(-2L, limit + 1, Long.MAX_VALUE)) assertNull(IncomingFile.accept("a.pdf", size))
    }

    @Test fun streamLimit() {
        fun allowed(size: Long, total: Long, last: Boolean) =
            requireNotNull(IncomingFile.accept("a.pdf", size)).permits(total, last)
        assertEquals(true, allowed(0, 0, true))
        assertEquals(true, allowed(8, 7, false))
        assertEquals(false, allowed(8, 7, true))
        assertEquals(false, allowed(8, 9, false))
        assertEquals(true, allowed(8, 8, true))
        assertEquals(true, allowed(-1, limit, true))
        assertEquals(false, allowed(-1, limit + 1, false))
    }
}
