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
class IndexTest {
    @Test fun snapshotDoesNotStorePrivateFieldsOrDeleteNotes() {
        val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LibraryDb::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao=db.library()
            val a=Entry("a/file","file",false)
            val b=Entry("b/file","file",false)
            val edited=a.copy(note="keep",tags="personal",ai="private")
            dao.update(a,edited)
            dao.rememberFolder("a",listOf(edited))
            dao.rememberFolder("b",listOf(b))
            assertEquals(setOf(a,b),dao.history().toSet())
            dao.rememberFolder("b", emptyList())
            assertEquals(listOf(a),dao.history())
            dao.clearHistory()
            assertTrue(dao.history().isEmpty())
            assertEquals(edited,dao.entries().single())
        } finally { db.close() }
    }
}
