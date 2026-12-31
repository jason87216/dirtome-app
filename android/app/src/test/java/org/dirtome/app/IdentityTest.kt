package org.dirtome.app

import androidx.room.Room
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34])
class IdentityTest {
    private val folder = Entry("file:/shared/item","item",true,note="private",tags="tag",ai="old",favorite=true)
    private val replacement = Entry(folder.id,"item",false)

    @Test fun changedTypeDoesNotInheritMetadata() {
        val merged = knownEntries(UiState(items=listOf(replacement),saved=listOf(folder)))
        assertEquals(replacement,merged.single())
    }

    @Test fun conflictCannotReplaceExistingFolderRecord() {
        val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),LibraryDb::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao=db.library()
            dao.update(folder.copy(note="",tags="",ai="",favorite=false),folder)
            assertThrows(IllegalArgumentException::class.java) {
                dao.update(replacement,replacement.copy(note="replaced"))
            }
            assertEquals(folder,dao.entries().single())
        } finally { db.close() }
    }
}
