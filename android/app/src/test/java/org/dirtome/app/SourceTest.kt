package org.dirtome.app

import org.junit.Assert.*
import org.junit.Test

class SourceTest {
    @Test
    fun onlyUseRecognizableParentFoldersWhenOwnerIsMissing() {
        assertEquals("Telegram", sourceFolder("DCIM/Telegram/image.jpg"))
        assertEquals("WeChat", sourceFolder("Pictures/WeChat/image.jpg"))
        assertEquals("org.example", sourceFolder("Android/media/org.example/Documents/demo.pdf"))
        assertNull(sourceFolder("Download/Private/receipt.pdf"))
        assertNull(sourceFolder("DCIM/Camera/image.jpg"))
        assertNull(sourceFolder("Pictures/NotWeChat/image.jpg"))
    }
}
