package org.dirtome.app

import android.app.Activity
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getOrNull
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.time.Duration
import javax.xml.parsers.DocumentBuilderFactory
import kotlinx.coroutines.CompletableDeferred
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer
import org.w3c.dom.Element

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1200dp-xhdpi", shadows = [AccessShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class AssistantSafetyTest {
    @Before
    fun pauseFrames() {
        // 等待中的轉圈動畫會一直要求重畫；改由測試推進時間，idle 才會結束。
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After
    fun deny() {
        AccessShadow.allowed = false
    }

    private fun ComposeProbe.nav() = ViewModelProvider(activity)[UiNav::class.java]

    private fun ComposeProbe.question() =
        nodes().firstNotNullOf { it.config.getOrNull(SemanticsProperties.EditableText)?.text }

    private class Asked(val text: String, val reply: CompletableDeferred<String>)

    private fun ComposeProbe.showAssistant(tab: Int): MutableList<Asked> {
        AiStore(activity).put(AiProfile("demo", "sandbox", "https://example.invalid/v1", "m", ""))
        val asked = mutableListOf<Asked>()
        activity.setContent {
            DirTomeTheme(false) {
                AssistantPage(
                    listOf(Entry("file:/a", "alpha.pdf", false)),
                    emptyMap(),
                    EntryActions({}, {}, {}),
                    tab,
                    onSettings = {},
                    onClose = {},
                    ask = { _, text ->
                        val item = Asked(text, CompletableDeferred())
                        asked += item
                        item.reply.await()
                    },
                )
            }
        }
        idle()
        return asked
    }

    private fun ComposeProbe.sendQuestion(text: String) {
        type(text)
        click(text(R.string.assistant_ask))
        clickDialog(text(R.string.assistant_send))
    }

    @Test
    fun appInfoReturnContinuesToTheRequestedFolder() = withApp {
        val nav = nav()
        nav.openAfterGrant = StorageTarget.Downloads
        nav.permissionDialog = true
        idle()
        clickDialog(text(R.string.perm_guide_open_app_info))
        val first = Shadows.shadowOf(activity).nextStartedActivityForResult
        Shadows.shadowOf(activity).receiveResult(first.intent, Activity.RESULT_CANCELED, null)
        idle()
        assertEquals("尚未授權時保留目標", StorageTarget.Downloads, nav.openAfterGrant)
        assertTrue(nav.permissionDialog)
        assertEquals(Screen.Home, nav.screen)

        clickDialog(text(R.string.perm_guide_open_app_info))
        File(Environment.getExternalStorageDirectory(), Environment.DIRECTORY_DOWNLOADS).mkdirs()
        val second = Shadows.shadowOf(activity).nextStartedActivityForResult
        AccessShadow.allowed = true
        Shadows.shadowOf(activity).receiveResult(second.intent, Activity.RESULT_CANCELED, null)
        idle()
        assertNull(nav.openAfterGrant)
        assertFalse(nav.permissionDialog)
        assertEquals(Screen.Browse, nav.screen)
        val state = ViewModelProvider(activity)[AppViewModel::class.java].state
        waitUntil("downloads") { state.value.title == Environment.DIRECTORY_DOWNLOADS }
    }

    @Test
    fun pickingAFolderClosesTheAssistant() = withApp {
        val nav = nav()
        nav.openAssistant(0)
        nav.permissionDialog = true
        idle()
        clickDialog(text(R.string.perm_guide_pick_folder))
        val request = Shadows.shadowOf(activity).nextStartedActivityForResult
        val tree =
            DocumentsContract.buildTreeDocumentUri(
                "com.android.externalstorage.documents",
                "primary:Work",
            )
        Shadows.shadowOf(activity)
            .receiveResult(request.intent, Activity.RESULT_OK, Intent().setData(tree as Uri))
        idle()
        assertFalse(nav.assistant)
        assertEquals(Screen.Browse, nav.screen)
    }

    @Test
    fun answersNeverOutliveTheirQuestion() = withApp {
        val asked = showAssistant(1)
        sendQuestion("first")
        assertEquals("first", asked.single().text)

        // 關閉開關：請求取消，晚到的回答不顯示。
        click(text(R.string.assistant_ai_toggle))
        assertTrue(asked[0].reply.complete("late one"))
        idle()
        click(text(R.string.assistant_ai_toggle))
        assertNull(find("late one"))
        assertNotNull(find(text(R.string.assistant_ask)))

        // 詢問中改寫問題。
        sendQuestion("second")
        type("second, changed")
        asked[1].reply.complete("late two")
        idle()
        assertNull(find("late two"))
        assertNotNull(find(text(R.string.assistant_ask)))

        // 已有回答後點快捷句。
        sendQuestion("third")
        asked[2].reply.complete("answer three")
        waitUntil("answer") { find("answer three") != null }
        click(text(R.string.assistant_quick_folder))
        assertNull(find("answer three"))
    }

    @Test
    fun askInsteadLeavesPrivateKeywordsOnTheDevice() = withApp {
        showAssistant(0)
        type("my-private-keyword")
        click(text(R.string.assistant_confirm_filter))
        click(text(R.string.assistant_ask_ai_instead))
        assertEquals(missingQuestion(activity, null, null), question())
        assertFalse("my-private-keyword" in question())
        val long = missingQuestion(activity, "x".repeat(QUESTION_LIMIT * 2), "PDF")
        assertEquals(QUESTION_LIMIT, long.length)
    }

    @Test
    fun singleQuestionUsesTheChosenLineCount() = withApp {
        AccessShadow.allowed = true
        val file = File(Environment.getExternalStorageDirectory(), "Work/memo.txt")
        file.parentFile!!.mkdirs()
        file.writeText((1..8).joinToString("\n") { "row $it" })
        val nav = nav()
        val entry = Entry("file:${file.path}", file.name, false)
        nav.startAsk(entry, "question")
        activity.setContent {
            DirTomeTheme(false) { AskAi(nav, entry, previewLines = 5, onSave = {}, onClose = {}) }
        }
        idle()
        click(text(R.string.ai_add_lines, 5))
        assertTrue(inDialog(text(R.string.ai_read_text, 5)))
        assertEquals("同意前不讀取", "question", nav.prompt)
        clickDialog(text(R.string.ai_add_preview))
        waitUntil("preview") { nav.prompt != "question" }
        assertTrue("row 5" in nav.prompt)
        assertFalse("row 6" in nav.prompt)
    }

    @Test
    fun translationsShareKeysAndPlaceholders() {
        fun read(folder: String): Map<String, Set<String>> =
            File("src/main/res/$folder")
                .listFiles { file -> file.extension == "xml" }!!
                .flatMap { file ->
                    val children =
                        DocumentBuilderFactory.newInstance()
                            .newDocumentBuilder()
                            .parse(file)
                            .documentElement
                            .childNodes
                    (0 until children.length)
                        .mapNotNull { children.item(it) as? Element }
                        .filter { it.tagName == "string" || it.tagName == "plurals" }
                        .filter { it.getAttribute("translatable") != "false" }
                        .map { item ->
                            "${file.name}/${item.tagName}/${item.getAttribute("name")}" to
                                Regex("""%\d+\$[a-z]|%[a-z]""")
                                    .findAll(item.textContent)
                                    .map { it.value }
                                    .toSet()
                        }
                }
                .toMap()
        val base = read("values")
        assertTrue(base.isNotEmpty())
        for (folder in listOf("values-zh-rCN", "values-en")) assertEquals(
            folder,
            base,
            read(folder),
        )
    }
}
