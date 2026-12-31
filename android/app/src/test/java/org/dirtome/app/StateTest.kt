package org.dirtome.app
import org.junit.Assert.*
import org.junit.Test

class StateTest {
    private val item=Entry("work", "work",true)
    @Test fun dirtyDraftSurvivesFailure() {
        val ui=UiNav()
        ui.select(item)
        ui.note="new"
        assertFalse(ui.dismissDraft())
        ui.committed(item.copy(note="new"),false)
        assertEquals(item,ui.selected)
        assertEquals("new",ui.note)
        ui.committed(item.copy(note="new"),true)
        assertNull(ui.selected)
    }
    @Test fun changedWhileSaving() {
        val ui=UiNav()
        ui.select(item)
        ui.note="even newer"
        ui.committed(item.copy(note="new"),true)
        assertEquals("even newer",ui.note)
        assertNotNull(ui.selected)
    }
    @Test fun inaccessibleFolderNeverShowsPreviousContents() {
        val state=UiState(title="old",items=listOf(item),saved=listOf(item),atRoot=false)
        val failed=state.failedRead()
        assertTrue(failed.items.isEmpty() && failed.title.isEmpty() && failed.atRoot)
        assertEquals(state.saved,failed.saved)
    }
}
