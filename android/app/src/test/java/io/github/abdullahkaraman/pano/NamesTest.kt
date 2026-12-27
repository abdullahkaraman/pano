package io.github.abdullahkaraman.pano

import org.junit.Assert.assertEquals
import org.junit.Test

class NamesTest {
    @Test fun nastyNames() {
        val names = listOf(
            "rapor.pdf" to "rapor.pdf",
            "../../etc/passwd" to "passwd",
            "a/" to "file",
            "" to "file",
            ".." to "file",
            ".bashrc" to "bashrc",
            " . .x.txt " to "x.txt",
            "a\u0000b\r\n\u007f.txt" to "ab.txt",
            "10:30.png" to "10-30.png",
            "evil/\u0301x" to "\u0301x",
            "ü".repeat(300) + ".pdf" to "ü".repeat(98) + ".pdf",
            "a." + "x".repeat(300) to "a." + "x".repeat(198),
            "😀".repeat(100) to "😀".repeat(50),
        )
        for ((raw, want) in names) assertEquals(want, sanitizeName(raw))
    }
}
