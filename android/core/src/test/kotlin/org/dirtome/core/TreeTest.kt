package org.dirtome.core

import java.util.concurrent.CancellationException
import org.junit.Assert.*
import org.junit.Test

class TreeTest {
    private fun dir(path: String) = Entry("file:/$path", path.substringAfterLast('/'), true)

    private fun file(path: String) = Entry("file:/$path", path.substringAfterLast('/'), false)

    /** 只列舉登錄過的資料夾；沒有登錄的視為無法讀取。 */
    private class Disk(private val folders: Map<String, List<TreeRow>>) {
        val opened = mutableListOf<String>()

        fun rows(folder: Entry, visit: (TreeRow) -> Boolean) {
            opened += folder.name
            val rows = folders[folder.id] ?: throw java.io.IOException()
            for (row in rows) if (!visit(row)) return
        }
    }

    private fun disk(vararg folders: Pair<String, List<Entry>>) =
        Disk(folders.associate { (path, rows) -> "file:/$path" to rows.map { TreeRow(it) } })

    private fun Disk.expand(
        roots: List<Entry>,
        depth: Int = TREE_DEFAULT_DEPTH,
        files: Boolean = true,
        limit: Int = TREE_MAX_ENTRIES,
        allowed: (Entry) -> Boolean = { true },
        check: () -> Unit = {},
    ) = expandTree(roots, depth, files, limit, allowed, check, ::rows)

    private fun TreeExport.paths() = items.map { it.path }

    @Test
    fun everyLevelUpToTheChosenDepthIsIncluded() {
        val names = (0..10).map { "d$it" }
        val paths = names.indices.map { names.take(it + 1).joinToString("/") }
        fun chain() =
            Disk(
                paths.zipWithNext().associate { (parent, child) ->
                    "file:/$parent" to listOf(TreeRow(dir(child)))
                }
            )
        for (depth in 1..TREE_MAX_DEPTH) {
            val tree = chain().expand(listOf(dir("d0")), depth)
            assertEquals(paths.take(depth + 1), tree.paths())
            assertEquals("較深的內容要說明", 1, tree.deeper)
            assertFalse(tree.full)
        }
        assertEquals(2, chain().expand(listOf(dir("d0")), 0).items.size)
        assertEquals(TREE_MAX_DEPTH + 1, chain().expand(listOf(dir("d0")), 99).items.size)
    }

    @Test
    fun foldersWithoutVisibleContentsAreNotReportedAsDeeper() {
        val tree =
            Disk(
                    mapOf(
                        "file:/a" to listOf("x", "y", "z").map { TreeRow(dir("a/$it")) },
                        "file:/a/x" to emptyList(),
                        "file:/a/y" to listOf(TreeRow(file("a/y/.nomedia"))),
                        "file:/a/z" to listOf(TreeRow(file("a/z/one.txt"))),
                    )
                )
        assertEquals(1, tree.expand(listOf(dir("a")), 1).deeper)
        assertEquals("只列資料夾時，檔案不算更深的內容", 0, tree.expand(listOf(dir("a")), 1, false).deeper)
    }

    @Test
    fun moreThanTwentyChildrenAreAllKept() {
        val many = (1..300).map { file("a/f%03d.jpg".format(it)) }
        val tree = disk("a" to many.shuffled()).expand(listOf(dir("a")))
        assertEquals(listOf("a") + many.map { "a/${it.name}" }, tree.paths())
        assertEquals(many.toSet(), tree.items.drop(1).map { it.entry }.toSet())
        assertFalse(tree.full)
    }

    @Test
    fun foldersOnlySkipsInnerFilesButKeepsPickedOnes() {
        val disk = disk("a" to listOf(file("a/1.txt"), dir("a/b")), "a/b" to listOf(file("a/b/2")))
        val roots = listOf(dir("a"), file("picked.txt"))
        assertEquals(listOf("a", "picked.txt", "a/b", "a/1.txt", "a/b/2"), disk.expand(roots).paths())
        val folders = disk.expand(roots, files = false)
        assertEquals(listOf("a", "picked.txt", "a/b"), folders.paths())
        assertEquals(2, folders.files)
    }

    @Test
    fun linksPrivateNamesAndUnreadableRowsAreCountedAndNeverOpened() {
        val disk =
            Disk(
                mapOf(
                    "file:/a" to
                        listOf(
                            TreeRow(dir("a/link"), link = true),
                            TreeRow(dir("a/passwords")),
                            TreeRow(file("a/.env")),
                            TreeRow(null),
                            TreeRow(dir("a/locked")),
                            TreeRow(dir("a/open")),
                        ),
                    "file:/a/open" to listOf(TreeRow(file("a/open/ok.txt"))),
                )
            )
        val tree = disk.expand(listOf(dir("a")))
        assertEquals(listOf("a", "a/locked", "a/open", "a/open/ok.txt"), tree.paths())
        assertEquals(1, tree.links)
        assertEquals(2, tree.hidden)
        assertEquals("一個無法辨識、一個打不開", 2, tree.unreadable)
        assertEquals(listOf("a", "locked", "open"), disk.opened)
    }

    @Test
    fun protectedFoldersKeepTheirNameButStayClosed() {
        val disk = disk("Android" to listOf(dir("Android/data")), "b" to emptyList())
        val tree = disk.expand(listOf(dir("Android"), dir("b")), allowed = { it.name != "Android" })
        assertEquals(listOf("Android", "b"), tree.paths())
        assertEquals(1, tree.closed)
        assertEquals(listOf("b"), disk.opened)
    }

    @Test
    fun theTotalLimitIsReportedOnlyWhenSomethingIsLeftOut() {
        val disk = disk("a" to (1..4).map { file("a/$it") })
        assertFalse(disk.expand(listOf(dir("a")), limit = 5).full)
        val cut = disk.expand(listOf(dir("a")), limit = 4)
        assertTrue(cut.full)
        assertEquals(4, cut.items.size)
        val roots = (1..3).map { file("$it") }
        assertTrue(disk.expand(roots, limit = 2).full)
        assertEquals(TREE_MAX_ENTRIES, disk("a" to (1..2000).map { file("a/$it") })
            .expand(listOf(dir("a")), limit = 9999).items.size)
    }

    @Test
    fun cancellingStopsTheWalk() {
        val disk = disk("a" to (1..50).map { dir("a/$it") })
        var checks = 0
        assertThrows(CancellationException::class.java) {
            disk.expand(listOf(dir("a")), check = { if (++checks == 10) throw CancellationException() })
        }
        assertEquals(10, checks)
        assertEquals(listOf("a"), disk.opened)
    }

    @Test
    fun pathsAreMaskedPerSegment() {
        assertEquals("Trip/data/home/a.jpg", maskedPath("Trip/data/home/a.jpg"))
        val masked = maskedPath("me@example.org/0912-345-678/a.txt")
        assertFalse("example" in masked || "0912" in masked)
        assertEquals(3, masked.split('/').size)
        assertTrue(masked.endsWith("/a.txt"))
    }

    @Test
    fun shortSummarySaysHowManyNamesWereLeftOut() {
        val names = (1..25).map { "f$it.jpg" } + "password.txt"
        assertEquals(20, childSummary(names).lines().size)
        assertEquals("+5", childSummary(names) { "+$it" }.lines().last())
        assertEquals("- a.jpg", childSummary(listOf("a.jpg")) { "+$it" })
    }
}
