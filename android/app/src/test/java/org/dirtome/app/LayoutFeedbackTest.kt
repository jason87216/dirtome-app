package org.dirtome.app

import android.os.Environment
import androidx.activity.compose.setContent
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.requiredSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.mutableStateOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.unit.Density
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModelProvider
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowStatFs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class LayoutFeedbackTest {
    private val languages = listOf("zh-TW", "zh-CN", "en")
    private val actions = EntryActions({}, {}, {})

    /** 扣掉狀態列、標題列與三鍵導覽列後，640dp 高的手機約剩 500dp。 */
    @Test
    fun homeFitsOnePageInBothModes() {
        ShadowStatFs.registerStats(Environment.getExternalStorageDirectory(), 60_000_000, 9, 9)
        val saved = List(3) { Entry("file:/$it", "$it", false, note = "n", favorite = true) }
        for (language in languages) withApp(language) {
            for (friendly in listOf(false, true)) for (allFiles in listOf(false, true)) for ((
                height, scale) in
                listOf(500 to 1f, 560 to 1.15f, 580 to 1f, 690 to 1f, 700 to 1.3f)) {
                val prefs = UiPrefs(activity)
                prefs.friendly = friendly
                activity.setContent {
                    CompositionLocalProvider(
                        LocalDensity provides Density(LocalDensity.current.density, scale)
                    ) {
                        DirTomeTheme(false) {
                            Box(Modifier.requiredSize(360.dp, height.dp)) {
                                HomeScreen(
                                    state = UiState(saved = saved),
                                    prefs = prefs,
                                    actions = actions,
                                    folders = emptyList(),
                                    canContinue = true,
                                    onGo = {},
                                    onFindByApp = {},
                                    onInternal = {},
                                    onDownloads = {},
                                    allFiles = allFiles,
                                    onPickFolder = {},
                                    onFolder = {},
                                )
                            }
                        }
                    }
                }
                idle()
                assertNotNull(find(text(R.string.browse_home_folders)))
                val overflow =
                    nodes()
                        .mapNotNull {
                            it.config.getOrNull(SemanticsProperties.VerticalScrollAxisRange)
                        }
                        .maxOf { it.maxValue() }
                assertEquals("$language friendly=$friendly $height x$scale", 0f, overflow)
            }
        }
    }

    @Test
    fun filterRunsOnlyAfterConfirmAndResetClears() = withApp {
        val entries =
            listOf(Entry("file:/a", "alpha.pdf", false), Entry("file:/b", "beta.pdf", false))
        activity.setContent {
            DirTomeTheme(false) {
                AssistantPage(entries, emptyMap(), actions, 0, onSettings = {}, onClose = {})
            }
        }
        idle()
        fun shown() = entries.map { entry -> nodes().any { entry.name in labels(it) } }
        val confirm = text(R.string.assistant_confirm_filter)
        assertEquals(listOf(false, false), shown())
        type("alpha")
        assertEquals("輸入條件不會直接篩選", listOf(false, false), shown())
        click(confirm)
        assertEquals(listOf(true, false), shown())
        type("beta")
        assertEquals("改條件後維持上次結果，直到再次確定", listOf(true, false), shown())
        click(confirm)
        assertEquals(listOf(false, true), shown())
        click(text(R.string.assistant_reset_filter))
        assertEquals(listOf(false, false), shown())
        click(confirm)
        assertEquals("重設後是不限條件", listOf(true, true), shown())
    }

    @Test
    fun filterSessionTracksPendingChanges() {
        val session = FilterSession()
        assertTrue(session.isDirty)
        assertFalse(session.hasAny)
        session.draft = LocalFilter("LINE", Category.Pictures, "x")
        assertNull(session.applied)
        session.confirm()
        assertFalse(session.isDirty)
        session.draft = session.draft.copy(keyword = "y")
        assertTrue(session.isDirty)
        assertEquals("x", session.applied?.keyword)
        session.reset()
        assertNull(session.applied)
        assertEquals(LocalFilter(), session.draft)
    }

    @Test
    fun selectorsKeepTheSameFrameForAnyChoice() = withApp {
        val app = mutableStateOf<String?>(null)
        val type = mutableStateOf<String?>(null)
        activity.setContent {
            DirTomeTheme(false) { FixedFilterPair(app.value, type.value, {}, {}) }
        }
        idle()
        fun frames() =
            nodes()
                .filter { it.config.getOrNull(SemanticsProperties.Role) == Role.Button }
                .map { it.boundsInRoot }
        val before = frames()
        assertEquals(2, before.size)
        app.value = "A very long application name that cannot fit ".repeat(3)
        type.value = "很長的檔案類型名稱".repeat(5)
        idle()
        assertEquals(before, frames())
    }

    @Test
    fun settingsTabsRenderInEveryLanguageWithNoticesFolded() {
        val tabs =
            listOf(
                R.string.settings_tab_general to R.string.settings_mode,
                R.string.settings_tab_ai to R.string.settings_ai_manage,
                R.string.settings_tab_data to R.string.nav_export_backup,
                R.string.settings_tab_advanced to R.string.settings_notices_title,
            )
        for (language in languages) withApp(language) {
            val nav = ViewModelProvider(activity)[UiNav::class.java]
            nav.go(Screen.Settings)
            idle()
            for ((tab, content) in tabs) {
                click(text(tab))
                for ((_, other) in tabs) {
                    assertEquals("$language", other == content, find(text(other)) != null)
                }
            }
            assertNull(find(text(R.string.settings_notice_ai)))
            click(text(R.string.settings_notices_expand))
            assertNotNull(find(text(R.string.settings_notice_ai)))
            click(text(R.string.settings_notices_collapse))
            assertNull(find(text(R.string.settings_notice_ai)))
        }
    }

    @Test
    fun batchStepsRenderInEveryLanguage() {
        val item = Entry("file:/a", "a.pdf", false)
        for (language in languages) withApp(language) {
            val session = BatchSession(listOf(item))
            activity.setContent {
                DirTomeTheme(false) {
                    BatchPage(session, listOf(item), { _, done -> done(true) }) {}
                }
            }
            idle()
            click(text(R.string.batch_select_all))
            assertEquals(setOf(item.id), session.picked.value)
            click(text(R.string.batch_add_title))
            click(text(R.string.batch_ask_title))
            session.exported.value = mapOf("abcd-1" to item.id)
            session.exportText.value = "[abcd-1] a.pdf"
            session.replyText.value = "abcd-1: ok"
            session.step.value = BatchStep.Export
            idle()
            click(text(R.string.batch_check_answers))
            assertEquals(BatchStep.Review, session.step.value)
            assertEquals("ok", session.results.value[item.id]?.answer)
        }
    }
}
