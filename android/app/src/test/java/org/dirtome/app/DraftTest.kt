package org.dirtome.app
import org.junit.Assert.*
import org.junit.Test

class DraftTest {
    @Test fun redactedPromptSurvivesSettingsUntilExit() {
        val nav=UiNav()
        val source=Entry("1","sensitive",false)
        nav.startAsk(source)
        nav.prompt="edited"
        nav.aiSettings=true
        nav.aiSettings=false
        assertEquals("edited",nav.prompt)
        nav.finishAsk()
        assertTrue(nav.prompt.isEmpty())
        nav.startAsk(source.copy(id="2",name="public"))
        assertTrue(nav.prompt.contains("public"))
        assertFalse(nav.prompt.contains("sensitive"))
    }
}
