package org.dirtome.core

import org.junit.Assert.*
import org.junit.Test

class FullTreeTest {
    @Test fun fullTraversalIncludesLateRootsAndDeepFiles() {
        val roots = (1..1601).map { Entry("root$it","root$it",true) }
        val result = expandTree(roots, 1, true, allowed = { true }, check = {}, complete = true) { dir, emit ->
            if (dir.id.startsWith("root1601") && dir.id.count { it == '/' } < 14) {
                emit(TreeRow(Entry(dir.id + "/sub","sub",true)))
            } else emit(TreeRow(Entry(dir.id + "/end.txt","end.txt",false)))
        }
        assertFalse(result.full)
        assertEquals(0,result.deeper)
        assertEquals(3216,result.items.size)
        assertTrue(result.items.any { it.path == "root1601" + "/sub".repeat(14) + "/end.txt" })
    }
}
