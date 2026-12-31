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
class LibraryDbTest {
    @Test fun staleAnswerCannotOverwriteANewNote() {
        val db = Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(), LibraryDb::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao=db.library()
            val base=Entry("example","example",true)
            dao.update(base,base.copy(note="mine",tags="work"))
            dao.update(base,base.copy(ai="answer"))
            dao.update(base,base.copy(favorite=true))
            val item=dao.entries().single()
            assertEquals("mine",item.note)
            assertEquals("work",item.tags)
            assertEquals("answer",item.ai)
            assertTrue(item.favorite)
            dao.update(item,item.copy(note="",tags="",favorite=false))
            assertEquals("answer",dao.entries().single().ai)
            dao.update(item,item.copy(ai=""))
            assertTrue(dao.entries().isEmpty())
        } finally { db.close() }
    }
}
