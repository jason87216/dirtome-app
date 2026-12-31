package org.dirtome.app

import org.junit.Assert.*
import org.junit.Test

class ListOptionsTest {
    private val rows =
        listOf(Entry("1", "alpha", false), Entry("2", "beta", true), Entry("3", "gamma", false))

    @Test
    fun reversePreservesFolderPriority() {
        assertEquals(listOf("2", "3", "1"), sortEntries(rows, "name", true, true).map { it.id })
    }

    @Test
    fun rangeWorksInEitherDirectionWithoutClearingOthers() {
        assertEquals(setOf("1", "2", "3"), selectRange(rows, setOf("1", "3")))
        assertEquals(setOf("1"), selectRange(rows, setOf("1")))
    }
}
