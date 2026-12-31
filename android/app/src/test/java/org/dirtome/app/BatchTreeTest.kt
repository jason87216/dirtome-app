package org.dirtome.app

import android.content.ClipboardManager
import android.content.Intent
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.room.Room
import java.io.File
import java.nio.file.Files
import java.time.Duration
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import org.dirtome.core.TreeRow
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

/** 多層匯出：真實走訪、分批、貼回配對與保存。 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h1600dp-xhdpi", shadows = [AccessShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class BatchTreeTest {
    private val root
        get() = Environment.getExternalStorageDirectory().absolutePath

    private fun folder(path: String) = Entry("file:$root/$path", path.substringAfterLast('/'), true)

    private fun write(path: String) =
        File(root, path).apply {
            parentFile!!.mkdirs()
            writeText("PRIVATE BODY")
        }

    @Before
    fun allow() {
        AccessShadow.allowed = true
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After
    fun deny() {
        AccessShadow.allowed = false
    }

    private fun ComposeProbe.show(
        session: BatchSession,
        records: () -> List<Entry> = { emptyList() },
        onChange: (List<Pair<Entry, Entry>>, (Boolean) -> Unit) -> Unit = { _, done -> done(true) },
    ) {
        val items = session.entries.value
        activity.setContent {
            DirTomeTheme(false) {
                BatchPage(session, items, onChange, UiPrefs(activity), records()) {}
            }
        }
        idle()
    }

    private fun ComposeProbe.export(session: BatchSession, level: Int = 2) {
        click(text(R.string.batch_select_all))
        click(text(R.string.batch_ask_title))
        val choices = listOf(R.string.batch_pick_level_1, R.string.batch_pick_level_2)
        clickDialog(text(choices[level - 1]))
        clickDialog(text(R.string.batch_export_button))
        waitUntil("export") { !session.preparing.value }
        idle()
    }

    private fun source(rows: (Entry, () -> Unit, (TreeRow) -> Boolean) -> Unit) =
        DetailSource({ _, _ -> emptyList() }, { _, _ -> fail("不可讀取內容").toString() }, rows)

    /** 一個資料夾裡有 [count] 個檔案。 */
    private fun flat(count: Int) = source { folder, check, visit ->
        for (index in 1..count) {
            check()
            val name = "f%04d.jpg".format(index)
            if (!visit(TreeRow(Entry("${folder.id}/$name", name, false)))) break
        }
    }

    @Test
    fun realFoldersAreWalkedWithoutLinksPrivateNamesOrAppFolders() = withApp {
        write("Work/Trip/a/b/c/deep.txt")
        write("Work/Trip/a/one.jpg")
        write("Work/Trip/Passwords/bank.txt")
        write("Work/Trip/.hidden/x.txt")
        write("Outside/secret-plan.txt")
        write("Android/data/com.demo/files/save.dat")
        Files.createSymbolicLink(
            File(root, "Work/Trip/linkdir").toPath(),
            File(root, "Outside").toPath(),
        )
        Files.createSymbolicLink(
            File(root, "Work/Trip/linkfile").toPath(),
            File(root, "Outside/secret-plan.txt").toPath(),
        )
        val source = deviceDetails(activity)
        fun expand(scope: ExportScope, vararg paths: String) = runBlocking {
            expandPicked(paths.map(::folder), scope, source)
        }
        val tree = expand(ExportScope(2), "Work/Trip", "Android")
        assertEquals(
            listOf(
                "Trip",
                "Android",
                "Trip/a",
                "Trip/a/b",
                "Trip/a/one.jpg",
                "Trip/a/b/c",
                "Trip/a/b/c/deep.txt",
            ),
            tree.items.map { it.path },
        )
        assertEquals("file:$root/Work/Trip/a/b/c/deep.txt", tree.items.last().entry.id)
        assertEquals(2, tree.links)
        assertEquals(2, tree.hidden)
        assertEquals("Android 只列名稱", 1, tree.closed)
        assertEquals(0, tree.unreadable)

        val shallow = expand(ExportScope(2, depth = 1, files = false), "Work/Trip")
        assertEquals(listOf("Trip", "Trip/a"), shallow.items.map { it.path })
        assertEquals(1, shallow.deeper)

        // 直接選到連結、App 資料夾或敏感資料夾時，也不會打開。
        for (path in listOf("Work/Trip/linkdir", "Android/data/com.demo", "Work/Trip/Passwords")) {
            assertEquals(path, 1, expand(ExportScope(2), path).items.size)
        }
        for (path in listOf("Android", "Android/data/com.demo", "Work/Trip/Passwords")) {
            Browser(activity).walk(folder(path), {}) { fail(path) as Boolean }
        }
    }

    @Test
    fun grantedMemoryCardFoldersAreWalkedToo() = withApp {
        val authority = "com.android.externalstorage.documents"
        val provider = Robolectric.setupContentProvider(FakeDocuments::class.java, authority)
        provider.rows = listOf("a", "b", "token")
        activity.contentResolver.takePersistableUriPermission(
            DocumentsContract.buildTreeDocumentUri(authority, "1234-5678:Photos"),
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
        val source = deviceDetails(activity)
        val picked = Entry("volume:1234-5678:Photos", "Photos", true)
        val scope = ExportScope(2, depth = 2)
        val tree = runBlocking { expandPicked(listOf(picked), scope, source) }
        assertEquals(
            listOf("", "/a", "/b", "/a/a", "/a/b", "/b/a", "/b/b").map { "Photos$it" },
            tree.items.map { it.path },
        )
        assertEquals("volume:1234-5678:Photos/b/b", tree.items.last().entry.id)
        assertEquals(3, tree.hidden)
        assertEquals(4, tree.deeper)

        // 記憶卡上的 Android/ 同樣不打開；沒有授權的位置算成無法讀取。
        val apps = Entry("volume:1234-5678:Android/data", "data", true)
        val other = Entry("volume:9999-0000:x", "x", true)
        val closed = runBlocking { expandPicked(listOf(apps, other), scope, source) }
        assertEquals(2, closed.items.size)
        assertEquals(1, closed.closed)
        assertEquals(1, closed.unreadable)
    }

    @Test
    fun deepAnswersAreSavedWithoutTouchingNotes() = withApp {
        write("Work/Trip/a/b/deep.txt")
        val deepId = "file:$root/Work/Trip/a/b/deep.txt"
        val db =
            Room.inMemoryDatabaseBuilder(activity, LibraryDb::class.java)
                .allowMainThreadQueries()
                .build()
        try {
            val blank = Entry(deepId, "deep.txt", false)
            db.library().update(blank, blank.copy(note = "my note", tags = "mine", ai = "old"))
            val session = BatchSession(listOf(folder("Work/Trip")))
            show(session, { db.library().entries() }) { changes, done ->
                for ((before, after) in changes) db.library().update(before, after)
                done(true)
            }
            export(session)
            val codes = session.exported.value.entries.associate { (code, id) -> id to code }
            assertEquals(4, codes.size)
            val exported = session.exportText.value
            assertTrue("[${codes[deepId]}] Trip/a/b/deep.txt" in exported)
            assertTrue("[${codes[folder("Work/Trip/a").id]}] Trip/a/" in exported)
            assertFalse(root in exported || "PRIVATE BODY" in exported || "my note" in exported)

            session.replyText.value =
                "${codes[deepId]}: new text\n${codes[folder("Work/Trip/a").id]}: folder text"
            idle()
            click(text(R.string.batch_check_answers))
            assertEquals(BatchStep.Review, session.step.value)
            assertTrue("預設不勾選", session.keep.value.isEmpty())
            assertNotNull("顯示完整的相對位置", find("Trip/a/b/deep.txt"))
            assertNotNull("並列原本的回答", find("old"))

            // 一次勾選只包含還沒有回答的項目，不會默默取代舊回答。
            click(activity.resources.getQuantityString(R.plurals.batch_pick_new, 1, 1))
            assertEquals(setOf(folder("Work/Trip/a").id), session.keep.value)
            session.keep.value += deepId
            idle()
            click(activity.resources.getQuantityString(R.plurals.batch_save_selected, 2, 2))
            val stored = db.library().entries().associateBy { it.id }
            assertEquals("folder text", stored.getValue(folder("Work/Trip/a").id).ai)
            assertTrue(stored.getValue(folder("Work/Trip/a").id).directory)
            assertEquals("new text", stored.getValue(deepId).ai)
            assertEquals("my note", stored.getValue(deepId).note)
            assertEquals("mine", stored.getValue(deepId).tags)
            assertEquals(2, stored.size)
        } finally {
            db.close()
        }
    }

    @Test
    fun staleDeepAnswersMustBeCheckedAgain() = withApp {
        write("Work/Trip/deep.txt")
        val deep = Entry("file:$root/Work/Trip/deep.txt", "deep.txt", false)
        var records = emptyList<Entry>()
        var saves = 0
        val session = BatchSession(listOf(folder("Work/Trip")))
        fun open() = show(session, { records }) { _, done -> saves++.also { done(true) } }
        open()
        export(session)
        val code = session.exported.value.entries.first { it.value == deep.id }.key
        session.replyText.value = "$code: pasted"
        idle()
        click(text(R.string.batch_check_answers))
        session.keep.value = setOf(deep.id)
        records = listOf(deep.copy(ai = "changed meanwhile"))
        open()
        val save = activity.resources.getQuantityString(R.plurals.batch_save_selected, 1, 1)
        click(save)
        assertEquals(0, saves)
        assertTrue(session.keep.value.isEmpty())
        assertNotNull(find("changed meanwhile"))
        session.keep.value = setOf(deep.id)
        idle()
        click(save)
        assertEquals(1, saves)
    }

    @Test
    fun largeExportsAreSplitIntoIndependentParts() = withApp {
        val saved = mutableMapOf<String, String>()
        val session = BatchSession(listOf(folder("Work/Big")), flat(300))
        show(session) { changes, done ->
            for ((_, after) in changes) saved[after.id] = after.ai
            done(true)
        }
        export(session)
        val parts = session.parts.value
        assertEquals(listOf(120, 120, 61), parts.map { it.codes.size })
        assertEquals(301, parts.flatMap { it.codes.values }.toSet().size)
        assertEquals(
            "每批各有批號",
            3,
            parts.map { it.codes.keys.map { code -> code.substringBefore('-') }.toSet().single() }
                .toSet()
                .size,
        )
        assertNotNull(find(text(R.string.batch_tree_split, 301, 3, 120)))
        assertNotNull(find(text(R.string.batch_part_position, 1, 3, 1, 120)))

        val first = session.exported.value
        click(text(R.string.batch_copy_all))
        val clip = activity.getSystemService(ClipboardManager::class.java).primaryClip!!
        assertEquals(parts[0].generated, clip.getItemAt(0).text.toString())
        assertTrue(first.keys.all { "[$it]" in parts[0].generated })
        assertTrue(parts[1].codes.keys.none { "[$it]" in parts[0].generated })

        // 把第二批的回覆貼在第一批：不配對，並指出是哪一批。
        val (code, id) = parts[1].codes.entries.first()
        session.replyText.value = "$code: second"
        idle()
        click(text(R.string.batch_check_answers))
        assertEquals(BatchStep.Export, session.step.value)
        assertNotNull(find(text(R.string.batch_part_other, 2)))

        session.replyText.value = "${first.keys.first()}: first"
        idle()
        click(text(R.string.batch_part_next))
        assertEquals(parts[1].codes, session.exported.value)
        assertEquals("", session.replyText.value)
        assertFalse(session.copied.value)
        session.replyText.value = "$code: second"
        idle()
        click(text(R.string.batch_check_answers))
        session.keep.value = setOf(id)
        idle()
        click(activity.resources.getQuantityString(R.plurals.batch_save_selected, 1, 1))
        assertEquals(mapOf(id to "second"), saved)

        // 保存後仍可繼續其他批，已貼上的文字不會不見。
        click(text(R.string.batch_back))
        assertEquals(BatchStep.Export, session.step.value)
        assertEquals(1, session.partIndex.intValue)
        click(text(R.string.batch_part_previous))
        assertEquals(first, session.exported.value)
        assertEquals("${first.keys.first()}: first", session.replyText.value)
        assertTrue(session.copied.value)

        // 離開前要先確認。
        click(text(R.string.batch_part_next))
        click(text(R.string.batch_back))
        assertTrue(inDialog(text(R.string.batch_leave_export_title)))
        clickDialog(text(R.string.batch_leave))
        assertTrue(session.parts.value.isEmpty())
    }

    @Test
    fun everythingLeftOutIsExplained() = withApp {
        val counts = source { folder, _, visit ->
            fun child(name: String, directory: Boolean) = Entry("${folder.id}/$name", name, directory)
            val rows =
                listOf(
                    TreeRow(child("link", true), link = true),
                    TreeRow(child(".secret", false)),
                    TreeRow(null),
                    TreeRow(child("file.txt", false)),
                    TreeRow(child("next", true)),
                )
            for (row in rows) if (!visit(row)) break
        }
        val session = BatchSession(listOf(folder("Work/Mix"), folder("Android")), counts)
        session.treeDepth.intValue = 1
        session.treeFiles.value = false
        show(session)
        export(session)
        fun count(id: Int, value: Int) = activity.resources.getQuantityString(id, value, value)
        assertNotNull(find(count(R.plurals.batch_tree_total, 3)))
        assertNotNull(find(count(R.plurals.batch_tree_deeper, 1)))
        assertNotNull(find(count(R.plurals.batch_tree_closed, 1)))
        val skipped =
            listOf(
                    R.string.batch_tree_links,
                    R.string.batch_tree_hidden,
                    R.string.batch_tree_unreadable,
                    R.string.batch_tree_files_skipped,
                )
                .joinToString(text(R.string.batch_tag_separator)) { text(it, 1) }
        assertNotNull(find(text(R.string.batch_tree_skipped, skipped)))

        // 改層數或改列檔案會重新整理；用過的匯出要先確認。
        click(text(R.string.batch_tree_depth_choice, 2))
        waitUntil("deeper") { !session.preparing.value }
        assertEquals(2, session.treeDepth.intValue)
        assertEquals(4, session.exported.value.size)
        val codes = session.exported.value
        session.copied.value = true
        idle()
        click(text(R.string.batch_tree_files))
        assertTrue(inDialog(text(R.string.batch_relevel_title)))
        clickDialog(text(R.string.batch_cancel))
        assertEquals(codes, session.exported.value)
        assertFalse(session.treeFiles.value)
        click(text(R.string.batch_tree_files))
        clickDialog(text(R.string.batch_relevel_confirm))
        waitUntil("files") { !session.preparing.value }
        assertTrue(session.treeFiles.value)
        assertEquals(6, session.exported.value.size)
    }

    @Test
    fun completeButtonIncludesEveryItemAndDoesNotChangeLevel() = withApp {
        val session = BatchSession(listOf(folder("Work/Huge")), flat(3000))
        val prefs = UiPrefs(activity)
        val before = prefs.aiLevel
        show(session)
        click(text(R.string.batch_select_all))
        click(text(R.string.batch_ask_title))
        clickDialog(text(R.string.batch_export_all))
        waitUntil("full export") { !session.preparing.value }
        idle()
        val parts = session.parts.value
        assertEquals(26, parts.size)
        assertEquals(3001, parts.flatMap { it.codes.values }.toSet().size)
        assertTrue(parts.last().text.contains("f3000.jpg"))
        assertEquals(before, prefs.aiLevel)
    }

    @Test
    fun theTotalLimitIsVisible() = withApp {
        val session = BatchSession(listOf(folder("Work/Huge")), flat(3000))
        show(session)
        export(session)
        assertEquals(1500, session.parts.value.sumOf { it.codes.size })
        assertEquals(13, session.parts.value.size)
        assertNotNull(find(text(R.string.batch_tree_full, 1500)))
    }

    @Test
    fun namesOnlyExportStaysSimpleAndKeepsEveryPick() = withApp {
        val few = BatchSession(listOf(folder("Work/A"), folder("Work/B")), flat(5))
        show(few)
        export(few, 1)
        assertEquals(1, few.parts.value.size)
        assertEquals(2, few.exported.value.size)
        assertNull(find(text(R.string.batch_tree_depth)))
        assertNull(find(text(R.string.batch_part_next)))
        activity.setContent {}
        idle()

        val many = BatchSession((1..1600).map { folder("Work/n$it") }, flat(5))
        show(many)
        export(many, 1)
        assertEquals(1600, many.parts.value.sumOf { it.codes.size })
        assertNotNull(find(text(R.string.batch_tree_split, 1600, 14, 120)))
    }

    @Test
    fun cancellingTheWalkDropsItsResult() = withApp {
        val started = CountDownLatch(1)
        val release = CountDownLatch(1)
        val cancelled = AtomicInteger()
        val opened = AtomicInteger()
        val slow = source { folder, check, visit ->
            opened.incrementAndGet()
            started.countDown()
            release.await(10, TimeUnit.SECONDS)
            try {
                check()
            } catch (e: CancellationException) {
                cancelled.incrementAndGet()
                throw e
            }
            visit(TreeRow(Entry("${folder.id}/late", "late", false)))
        }
        val session = BatchSession(listOf(folder("Work/A"), folder("Work/B")), slow)
        show(session)
        click(text(R.string.batch_select_all))
        click(text(R.string.batch_ask_title))
        clickDialog(text(R.string.batch_pick_level_2))
        clickDialog(text(R.string.batch_export_button))
        assertTrue(started.await(5, TimeUnit.SECONDS))
        idle()
        assertTrue(session.preparing.value)
        assertTrue(
            "整理完成前不能貼回",
            nodes()
                .filter { SemanticsProperties.EditableText in it.config }
                .all { SemanticsProperties.Disabled in it.config },
        )
        click(text(R.string.batch_cancel))
        assertEquals(BatchStep.Select, session.step.value)
        release.countDown()
        waitUntil("cancelled") { cancelled.get() == 1 }
        idle()
        assertEquals("下一個資料夾不再讀取", 1, opened.get())
        assertTrue(session.parts.value.isEmpty())
        assertEquals("", session.exportText.value)
    }

    @Test
    fun appListReminderIsShownWhereNamesLeaveThePhone() = withApp {
        AiStore(activity).put(AiProfile("demo", "sandbox", "https://example.invalid/v1", "m", ""))
        for (appList in listOf(true, false)) {
            val session = BatchSession(listOf(folder("Android/data/com.demo")), appList = appList)
            show(session)
            export(session)
            // App 資料夾裡面不展開，只有勾選的名稱。
            assertEquals(1, session.exported.value.size)
            assertEquals(appList, find(text(R.string.batch_app_list_notice)) != null)
            click(text(R.string.batch_back))
            click(text(R.string.batch_ask_title))
            clickDialog(text(R.string.batch_ask_direct))
            waitUntil("plan") { session.plan.value?.ready == true }
            idle()
            assertEquals(appList, find(text(R.string.batch_app_list_notice)) != null)
            assertTrue(nodes().any { SemanticsActions.OnClick in it.config })
            activity.setContent {}
            idle()
        }
    }

    @Test
    fun directQuestionsSayWhenNamesAreLeftOut() = withApp {
        AiStore(activity).put(AiProfile("demo", "sandbox", "https://example.invalid/v1", "m", ""))
        val names = (1..30).map { "f$it.jpg" }
        val session =
            BatchSession(listOf(folder("Work/A")), DetailSource({ _, _ -> names }, { _, _ -> null }))
        show(session)
        click(text(R.string.batch_select_all))
        click(text(R.string.batch_ask_title))
        clickDialog(text(R.string.batch_pick_level_2))
        clickDialog(text(R.string.batch_ask_direct))
        waitUntil("plan") { session.plan.value?.ready == true }
        assertTrue(
            session.plan.value!!.prompts.values.single().endsWith(text(R.string.ai_more_items, 10))
        )
    }
}
