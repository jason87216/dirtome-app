package org.dirtome.core

import java.nio.file.Path
import org.junit.Assert.*
import org.junit.Test

class PreviewPathTest {
    @Test
    fun sensitiveFolderOrAncestorIsBlocked() {
        for (path in listOf("", "Documents", "Documents/work", "Download/Android")) {
            assertTrue(path, previewPathAllowed(path))
        }
        for (path in
            listOf(
                "Android",
                "android/data/org.example",
                "passwords",
                "Documents/wallet/2026",
                ".hidden/photos",
                "密碼備份/舊檔",
            )) assertFalse(path, previewPathAllowed(path))
    }

    @Test
    fun candidateCheckMatchesTheReaderRules() {
        val root = Path.of("/storage/emulated/0")
        assertTrue(textPreviewAllowed(root, root.resolve("Documents/readme.TXT")))
        for (path in
            listOf("Documents/a.pdf", "Documents/token.md", "Android/a.txt", "a/../b.txt")) {
            assertFalse(path, textPreviewAllowed(root, root.resolve(path)))
        }
        assertFalse(textPreviewAllowed(root, Path.of("/data/a.txt")))
    }
}
