package org.dirtome.app

import android.os.Environment
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class PhoneFeedbackTest {
    @Test
    fun downloadsTargetIsIndependentOfHistory() {
        val browser = Browser(RuntimeEnvironment.getApplication())
        val target = browser.downloads()
        assertTrue(target.directory)
        assertEquals(browser.internal().id + "/" + Environment.DIRECTORY_DOWNLOADS, target.id)
    }

    @Test
    fun offlineExportUsesOnlyMaskedNamesInOrder() {
        val text = batchExport(listOf("one.pdf", "0912-345-678.txt", "last.jpg"))
        assertTrue(text.contains("one.pdf"))
        assertTrue(text.indexOf("one.pdf") < text.indexOf(".txt"))
        assertTrue(text.indexOf(".txt") < text.indexOf("last.jpg"))
        assertFalse(text.contains("0912"))
    }
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [30, 36], shadows = [AccessShadow::class])
class DownloadAccessTest {
    @Test
    fun permissionResultRefreshesBeforeResumeAndReadsOneLevel() {
        val nav = UiNav()
        val browser = Browser(RuntimeEnvironment.getApplication())
        val target = browser.downloads()
        val dir = Environment.getExternalStorageDirectory().resolve("Download")
        dir.resolve("nested").mkdirs()
        dir.resolve("nested/private.txt").writeText("mock")
        dir.resolve("new.pdf").writeText("mock")
        try {
            AccessShadow.allowed = false
            nav.refreshAccess()
            assertFalse(nav.allFiles)
            assertThrows(SecurityException::class.java) { browser.list(target) }
            AccessShadow.allowed = true
            nav.refreshAccess()
            assertTrue(nav.allFiles)
            val names = browser.list(target).map { it.name }
            assertTrue("new.pdf" in names)
            assertFalse("private.txt" in names)
        } finally {
            AccessShadow.allowed = false
        }
    }
}
