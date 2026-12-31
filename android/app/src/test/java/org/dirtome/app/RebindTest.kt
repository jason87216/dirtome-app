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
class RebindTest {
    private val source=Entry("file:/test/old","old",true)
    private val target=Entry("file:/test/other","other",true)
    private val child=Entry(source.id+"/name","name",false)
    private fun checkWithDb(block:(LibraryDao)->Unit) {
        val db=Room.inMemoryDatabaseBuilder(RuntimeEnvironment.getApplication(),LibraryDb::class.java)
            .allowMainThreadQueries().build()
        try {
            val dao=db.library()
            dao.update(source,source.copy(note="original",tags="work",favorite=true,ai="test"))
            dao.update(child,child.copy(note="child"))
            block(dao)
        } finally { db.close() }
    }
    @Test fun updateWholeFolderOnly()=checkWithDb { dao ->
        val sibling=Entry(source.id+"more","oldmore",true)
        dao.update(sibling,sibling.copy(note="keep"))
        dao.rebind(source,target)
        val index=dao.entries().associateBy { it.id }
        assertEquals(3,index.size)
        assertEquals(target.copy(note="original",tags="work",favorite=true,ai="test"),index[target.id])
        assertEquals("child",index[target.id+"/name"]!!.note)
        assertEquals("keep",index[sibling.id]!!.note)
    }
    @Test fun conflictRollsBackAll()=checkWithDb { dao ->
        val collision=child.copy(id=target.id+"/name")
        dao.update(collision,collision.copy(note="do not overwrite"))
        val before=dao.entries()
        assertThrows(IllegalArgumentException::class.java) { dao.rebind(source,target) }
        assertEquals(before,dao.entries())
    }
    @Test fun rejectNestedAndChangedType()=checkWithDb { dao ->
        assertThrows(IllegalArgumentException::class.java) { dao.rebind(source,target.copy(directory=false)) }
        assertThrows(IllegalArgumentException::class.java) { dao.rebind(source,target.copy(id=source.id+"/new")) }
    }
}
