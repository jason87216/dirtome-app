package org.dirtome.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class DiscoveryTest {
    private val context = RuntimeEnvironment.getApplication()

    @Test
    fun indexAcceptsOnlyPrimaryRegularFiles() {
        val root = context.cacheDir
        val file = root.resolve("new.jpg").apply { writeText("test") }
        val link = root.resolve("other.jpg")
        java.nio.file.Files.createSymbolicLink(link.toPath(), file.toPath())
        assertEquals("file:${file.path}", localEntry(root, file.path)?.id)
        assertNull(localEntry(root, link.path))
        assertNull(localEntry(root, root.path))
        assertNull(localEntry(root, root.path + "/../cache/new.jpg"))
        assertNull(
            localEntry(root, context.filesDir.resolve("private").apply { writeText("x") }.path)
        )
    }

    @Test
    fun recentKeepsLatestDistinctAndClears() {
        val history = Recent(context)
        val a = Entry("file:/abc/a", "a", false, note = "secret")
        val b = Entry("file:/abc/b", "b", true)
        listOf(a, b, a).forEach(history::record)
        assertEquals(listOf(a.id, b.id), Recent(context).read().map { it.id })
        assertEquals("", history.read().first().note)
        history.clear()
        assertTrue(history.read().isEmpty())
    }

    @Test
    fun packagedAliasesPreserveOriginal() {
        val entry = Entry("file:/DCIM", "DCIM", true)
        assertEquals("相機照片", readAliases(context).alias(entry))
        assertNull(readAliases(context).alias(entry.copy(directory = false)))
        assertEquals("DCIM", entry.name)
    }

    @Test
    fun rejectCrossBatchAndAmbiguousLines() {
        val ids = listOf("abc-1", "abc-2")
        assertEquals(
            mapOf("abc-2" to "valid"),
            parseReplies("abc-1: x\nabc-1: y\nxyz-2: z\nabc-2: valid", ids),
        )
    }
}
