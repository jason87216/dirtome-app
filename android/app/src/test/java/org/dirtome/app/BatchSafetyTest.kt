package org.dirtome.app

import android.content.ClipboardManager
import android.content.Intent
import android.os.Environment
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsProperties
import java.io.File
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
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

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1200dp-xhdpi", shadows = [AccessShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatchSafetyTest {
    private val root
        get() = Environment.getExternalStorageDirectory().absolutePath

    private fun folder(name: String) = Entry("file:$root/Work/$name", name, true)

    private fun file(name: String) = Entry("file:$root/Work/$name", name, false)

    /** 記錄每次呼叫；第一個資料夾可以卡住，用來重現切換與返回的時間差。 */
    private class Probe(blocked: Boolean = false) {
        val listed = AtomicInteger()
        val finished = AtomicInteger()
        val read = AtomicInteger()
        val cancelled = AtomicInteger()
        val started = CountDownLatch(1)
        val release = CountDownLatch(if (blocked) 1 else 0)
        val source =
            DetailSource(
                children = { _, check ->
                    listed.incrementAndGet()
                    started.countDown()
                    release.await(10, TimeUnit.SECONDS)
                    try {
                        check()
                    } catch (e: CancellationException) {
                        cancelled.incrementAndGet()
                        throw e
                    }
                    finished.incrementAndGet()
                    listOf("child.jpg")
                },
                preview = { _, _ ->
                    read.incrementAndGet()
                    BODY
                },
            )
    }

    @Before
    fun allow() {
        AccessShadow.allowed = true
        // 等待中的轉圈動畫會一直要求重畫；改由測試推進時間，idle 才會結束。
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After
    fun deny() {
        AccessShadow.allowed = false
    }

    private fun ComposeProbe.show(session: BatchSession) {
        val prefs = UiPrefs(activity)
        activity.setContent {
            DirTomeTheme(false) {
                BatchPage(session, session.entries.value, { _, done -> done(true) }, prefs) {}
            }
        }
        idle()
    }

    private fun ComposeProbe.openAsk(level: Int, session: BatchSession) {
        UiPrefs(activity).aiLevel = level
        AiStore(activity).put(AiProfile("demo", "sandbox", "https://example.invalid/v1", "m", ""))
        show(session)
        click(text(R.string.batch_select_all))
        click(text(R.string.batch_ask_title))
    }

    @Test
    fun manualExportNeverReadsOrCarriesFileText() = withApp {
        val probe = Probe()
        val session = BatchSession(listOf(folder("Trip"), file("memo.txt")), probe.source)
        openAsk(3, session)
        assertTrue(inDialog(text(R.string.batch_export_limit)))
        clickDialog(text(R.string.batch_export_button))
        waitUntil("export") { !session.preparing.value }

        assertEquals(MANUAL_MAX_LEVEL, session.exportLevel.intValue)
        assertNotNull(find(text(R.string.batch_level_2_short)))
        assertNull(find(text(R.string.batch_level_3_short)))
        assertTrue("child.jpg" in session.exportText.value)

        click(text(R.string.batch_copy_all))
        val clip = activity.getSystemService(ClipboardManager::class.java).primaryClip!!
        val copied = clip.getItemAt(0).text.toString()
        click(text(R.string.ai_share))
        val chooser = Shadows.shadowOf(activity).nextStartedActivity
        val shared =
            chooser
                .getParcelableExtra(Intent.EXTRA_INTENT, Intent::class.java)!!
                .getStringExtra(Intent.EXTRA_TEXT)!!
        for (sent in listOf(session.exportText.value, copied, shared)) {
            assertTrue("memo.txt" in sent)
            assertFalse(BODY in sent)
        }
        assertEquals(0, probe.read.get())
        assertEquals("匯出不改動保存的預設", 3, UiPrefs(activity).aiLevel)
    }

    @Test
    fun savedLevelThreeStillAsksBeforeEveryRead() = withApp {
        val probe = Probe()
        val session =
            BatchSession(
                listOf(folder("Trip"), file("memo.txt"), file("password.txt"), file("a.pdf")),
                probe.source,
            )
        UiPrefs(activity).previewLines = 5
        openAsk(3, session)
        val question = activity.resources.getQuantityString(R.plurals.batch_read_text, 1, 1, 5)

        clickDialog(text(R.string.batch_ask_direct))
        assertTrue("只計入會讀取的檔案", inDialog(question))
        assertEquals(0, probe.listed.get() + probe.read.get())
        assertNull(session.plan.value)

        clickDialog(text(R.string.batch_cancel))
        assertEquals(BatchStep.Select, session.step.value)
        assertEquals(0, probe.listed.get() + probe.read.get())
        assertEquals(3, UiPrefs(activity).aiLevel)

        click(text(R.string.batch_ask_title))
        clickDialog(text(R.string.batch_ask_direct))
        clickDialog(text(R.string.batch_read_names_only))
        waitUntil("names") { session.plan.value?.ready == true }
        assertEquals(0, probe.read.get())
        assertTrue(session.plan.value!!.prompts.values.none { BODY in it })
        click(text(R.string.batch_back))

        // 上次的選擇不延續，仍要再問一次。
        click(text(R.string.batch_ask_title))
        clickDialog(text(R.string.batch_ask_direct))
        assertTrue(inDialog(question))
        assertEquals(0, probe.read.get())
        clickDialog(text(R.string.batch_read_agree))
        waitUntil("read") { session.plan.value?.ready == true }
        assertEquals(1, probe.read.get())
        val prompts = session.plan.value!!.prompts
        assertTrue(BODY in prompts.getValue(file("memo.txt").id))
        assertFalse(BODY in prompts.getValue(file("password.txt").id))
    }

    @Test
    fun leavingPreviewStopsReadingAndDropsLateResults() = withApp {
        val probe = Probe(blocked = true)
        val session = BatchSession(listOf(folder("A"), folder("B")), probe.source)
        openAsk(2, session)
        clickDialog(text(R.string.batch_ask_direct))
        assertTrue(probe.started.await(5, TimeUnit.SECONDS))
        idle()
        assertEquals(BatchStep.Preview, session.step.value)
        assertFalse(session.plan.value!!.ready)
        val label = activity.resources.getQuantityString(R.plurals.batch_send, 2, 2)
        val send = nodes().first { label in labels(it) }
        assertTrue(SemanticsProperties.Disabled in send.config)

        click(text(R.string.batch_back))
        assertFalse(session.preparing.value)
        probe.release.countDown()
        waitUntil("cancelled") { probe.cancelled.get() == 1 }
        idle()
        assertNull(session.plan.value)
        assertEquals(BatchStep.Select, session.step.value)
        assertEquals("下一個項目不再讀取", 1, probe.listed.get())
        assertEquals(0, probe.finished.get())
    }

    @Test
    fun switchingLevelIgnoresTheOlderExport() = withApp {
        val probe = Probe(blocked = true)
        val session = BatchSession(listOf(folder("A"), folder("B")), probe.source)
        openAsk(2, session)
        clickDialog(text(R.string.batch_export_button))
        assertTrue(probe.started.await(5, TimeUnit.SECONDS))
        idle()
        val field = nodes().first { SemanticsProperties.EditableText in it.config }
        assertTrue("整理時不可編輯", SemanticsProperties.Disabled in field.config)

        click(text(R.string.batch_level_1_short))
        val current = session.exportText.value
        assertTrue(current.isNotBlank())
        probe.release.countDown()
        waitUntil("cancelled") { probe.cancelled.get() == 1 }
        idle()
        assertEquals(current, session.exportText.value)
        assertEquals(1, probe.listed.get())
    }

    @Test
    fun preparationSurvivesScreenRecreation() = withApp {
        val probe = Probe(blocked = true)
        val session = BatchSession(listOf(folder("A"), folder("B")), probe.source)
        openAsk(2, session)
        clickDialog(text(R.string.batch_ask_direct))
        assertTrue(probe.started.await(5, TimeUnit.SECONDS))
        activity.setContent {}
        idle()
        show(session)
        assertTrue(session.preparing.value)
        assertFalse(session.plan.value!!.ready)
        probe.release.countDown()
        waitUntil("ready") { session.plan.value?.ready == true }
        assertFalse(session.preparing.value)
        assertTrue(session.plan.value!!.prompts.values.all { "child.jpg" in it })
    }

    @Test
    fun usedExportIsKeptUnlessRegenerationIsConfirmed() = withApp {
        val changes =
            listOf<(BatchSession) -> Unit>(
                { it.copied.value = true },
                { it.replyText.value = "pasted" },
                { it.exportText.value += "edited" },
            )
        for (change in changes) {
            val session = BatchSession(listOf(folder("A")), Probe().source)
            openAsk(1, session)
            clickDialog(text(R.string.batch_export_button))
            change(session)
            idle()
            val codes = session.exported.value
            val exported = session.exportText.value
            val reply = session.replyText.value

            click(text(R.string.batch_level_2_short))
            assertTrue(inDialog(text(R.string.batch_relevel_title)))
            clickDialog(text(R.string.batch_cancel))
            assertEquals(codes, session.exported.value)
            assertEquals(exported, session.exportText.value)
            assertEquals(reply, session.replyText.value)
            assertEquals(1, session.exportLevel.intValue)

            click(text(R.string.batch_level_2_short))
            clickDialog(text(R.string.batch_relevel_confirm))
            waitUntil("export") { !session.preparing.value }
            assertNotEquals(codes, session.exported.value)
            assertEquals("", session.replyText.value)
            assertFalse(session.copied.value)
            assertEquals(2, session.exportLevel.intValue)
            activity.setContent {}
            idle()
        }
    }

    @Test
    fun echoedDetailsAndForeignCodesAreRejected() {
        val ids = listOf("ab12-1", "ab12-2")
        for (line in
            listOf(
                "  [ab12-1]: copied",
                "  - ab12-1: echoed",
                "\tab12-1: echoed",
                ">   - ab12-1: quoted",
                "ab12-1: ans xyz9-2: stale",
                "xyz9-2: stale ab12-1: ans",
                "ab12-1: one ab12-2: two",
            )) assertEquals(line, emptyMap<String, String>(), parseReplies(line, ids))
        for (line in listOf("ab12-1: ok", "- **ab12-1**: ok", "1. [ab12-1]: ok", "> ab12-1: ok")) {
            assertEquals(line, mapOf("ab12-1" to "ok"), parseReplies(line, ids))
        }
    }

    @Test
    fun childNamesAreBoundedCancellableAndSkipPrivateFolders() = withApp {
        val browser = Browser(activity)
        val open = File(root, "Work/Many").apply { mkdirs() }
        repeat(150) { File(open, "f$it.jpg").writeText("x") }
        val entry = Entry("file:${open.path}", "Many", true)
        assertEquals(100, browser.childNames(entry).size)
        assertEquals(5, browser.childNames(entry, 5).size)

        var checks = 0
        assertThrows(CancellationException::class.java) {
            browser.childNames(entry) { if (++checks == 4) throw CancellationException() }
        }
        assertEquals(4, checks)

        for (path in listOf("Passwords", "wallet/2026", "Android/media")) {
            val dir = File(root, path).apply { mkdirs() }
            File(dir, "plain.jpg").writeText("x")
            val target = Entry("file:${dir.path}", dir.name, true)
            assertEquals(path, emptyList<String>(), browser.childNames(target))
        }
    }

    private companion object {
        const val BODY = "PRIVATE BODY"
    }
}
