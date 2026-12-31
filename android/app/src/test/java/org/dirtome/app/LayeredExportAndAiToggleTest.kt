package org.dirtome.app

import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import java.nio.file.Files
import org.dirtome.core.localPreview
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LayeredExportAndAiToggleTest {
    private val actions = EntryActions({}, {}, {})

    @Test
    fun collectEntryDetailRespectsAllThreeLevels() {
        val folder = Entry("file:/storage/emulated/0/MyFolder", "MyFolder", true)
        val noteFile = Entry("file:/storage/emulated/0/readme.txt", "readme.txt", false)
        val children = listOf("sub1", ".env", "api_key.txt", "photo.jpg")

        assertEquals(
            "",
            collectEntryDetail(folder, 1, 3, { children }, { _, _ -> "preview" }),
        )
        assertEquals(
            "",
            collectEntryDetail(noteFile, 1, 3, { children }, { _, _ -> "preview" }),
        )

        val l2Folder = collectEntryDetail(folder, 2, 3, { children }, { _, _ -> "preview" })
        assertTrue(l2Folder.contains("- sub1"))
        assertTrue(l2Folder.contains("- photo.jpg"))
        assertFalse(l2Folder.contains(".env"))
        assertFalse(l2Folder.contains("api_key"))
        assertEquals(
            "",
            collectEntryDetail(noteFile, 2, 3, { children }, { _, _ -> "preview" }),
        )

        val l3Folder = collectEntryDetail(folder, 3, 5, { children }, { _, _ -> "preview" })
        assertTrue(l3Folder.contains("- sub1"))
        var requestedLines = 0
        val l3File =
            collectEntryDetail(
                noteFile,
                3,
                5,
                { children },
                { _, lines ->
                    requestedLines = lines
                    "line 1\nline 2"
                },
            )
        assertEquals(5, requestedLines)
        assertEquals("line 1\nline 2", l3File)
    }

    @Test
    fun layeredBatchExportPreservesCodesAndRepliesMatch() {
        val text =
            batchExportLayered(
                listOf(
                    ExportEntry("ab12-1", "ProjectDir", "- docs\n- notes.md"),
                    ExportEntry("ab12-2", "todo.txt", "Buy milk\nCall mom"),
                ),
                "Instruction",
            )
        assertTrue(text.contains("[ab12-1] ProjectDir\n  - docs\n  - notes.md"))
        assertTrue(text.contains("[ab12-2] todo.txt\n  Buy milk\n  Call mom"))
        val parsed =
            parseReplies(
                "ab12-1: Project folder\nab12-2: Personal task list",
                listOf("ab12-1", "ab12-2"),
            )
        assertEquals(
            mapOf("ab12-1" to "Project folder", "ab12-2" to "Personal task list"),
            parsed,
        )
    }

    @Test
    fun localPreviewRespectsCustomLineLimit() {
        val root = Files.createTempDirectory("dt-root").toRealPath()
        try {
            val file = root.resolve("notes.txt")
            file.toFile().writeText("L1\nL2\nL3\nL4\nL5\nL6")
            assertEquals("L1\nL2\nL3", localPreview(root, file))
            assertEquals("L1\nL2\nL3\nL4\nL5", localPreview(root, file, 5))
            assertEquals("L1", localPreview(root, file, 1))
        } finally {
            root.toFile().deleteRecursively()
        }
    }

    @Test
    fun aiLevelPrefsClampAndPersist() {
        val app = RuntimeEnvironment.getApplication()
        val prefs = UiPrefs(app)
        assertEquals(1, prefs.aiLevel)
        assertEquals(3, prefs.previewLines)

        prefs.aiLevel = 3
        prefs.previewLines = 10
        val reloaded = UiPrefs(app)
        assertEquals(3, reloaded.aiLevel)
        assertEquals(10, reloaded.previewLines)

        prefs.aiLevel = 99
        prefs.previewLines = 0
        assertEquals(3, prefs.aiLevel)
        assertEquals(1, prefs.previewLines)
    }

    @Test
    fun assistantSwitchSupportsFreeFormQuestionAndFallbackFromFilter() = withApp {
        val entries = listOf(Entry("file:/a", "alpha.pdf", false))
        activity.setContent {
            DirTomeTheme(false) {
                AssistantPage(entries, emptyMap(), actions, 0, onSettings = {}, onClose = {})
            }
        }
        idle()
        assertNotNull(find(text(R.string.assistant_confirm_filter)))
        assertNotNull(find(text(R.string.assistant_ai_toggle)))

        // Toggle AI switch on -> free-form question input without download restriction
        click(text(R.string.assistant_ai_toggle))
        assertNull(find(text(R.string.assistant_confirm_filter)))
        assertNotNull(find(text(R.string.assistant_quick_folder)))
        type("Android DCIM 資料夾可以刪嗎？")
        assertTrue(
            nodes().any {
                it.config.getOrNull(SemanticsProperties.EditableText)?.text ==
                    "Android DCIM 資料夾可以刪嗎？"
            }
        )

        // Toggle back off -> filter controls return
        click(text(R.string.assistant_ai_toggle))
        assertNotNull(find(text(R.string.assistant_confirm_filter)))

        // Filter yields no match -> one-tap fallback switches AI on with prefilled question
        type("nonexistent")
        click(text(R.string.assistant_confirm_filter))
        click(text(R.string.assistant_ask_ai_instead))
        assertNull(find(text(R.string.assistant_confirm_filter)))
        assertNotNull(find(text(R.string.assistant_ask)))
    }

    @Test
    fun settingsAiTabShowsExportLevelsAndLineCountForLevel3() = withApp {
        val nav = ViewModelProvider(activity)[UiNav::class.java]
        nav.go(Screen.Settings)
        idle()
        click(text(R.string.settings_tab_ai))
        assertNotNull(find(text(R.string.batch_level_title)))
        assertNull(find(text(R.string.batch_level_lines)))
        click(text(R.string.batch_level_3))
        assertNotNull(find(text(R.string.batch_level_lines)))
        assertEquals(3, UiPrefs(activity).aiLevel)
    }
}
