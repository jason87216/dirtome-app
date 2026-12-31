package org.dirtome.app

import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class BackupTest {
    private val root = "/storage/emulated/0"
    private val entry =
        Entry(
            "file:$root/DCIM/a.txt",
            "a.txt",
            false,
            note = "mine",
            tags = "work",
            ai = "AI",
            favorite = true,
        )

    @Test
    fun restoreOnlyMissingRecords() {
        val original = entry.copy(description = "rule description", light = "green")
        val text = backupText(listOf(original))
        assertFalse(text.contains(original.description))
        assertEquals(listOf(entry), readBackup(text, root))
        assertTrue(missingRecords(listOf(entry), listOf(entry.copy(note = "new"))).isEmpty())
    }

    @Test
    fun rejectInvalidLocationsAndDuplicates() {
        for (items in
            listOf(
                listOf(entry, entry),
                listOf(entry.copy(id = "file:$root/../a.txt")),
                listOf(entry.copy(id = "file:/system/a.txt")),
                listOf(entry.copy(name = "wrong.txt")),
            )) {
            assertThrows(IllegalArgumentException::class.java) {
                readBackup(backupText(items), root)
            }
        }
    }
}
