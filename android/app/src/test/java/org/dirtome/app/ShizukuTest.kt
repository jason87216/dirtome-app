package org.dirtome.app

import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.TextLayoutResult
import androidx.lifecycle.ViewModelProvider
import java.io.File
import java.nio.file.Files
import java.time.Duration
import javax.xml.parsers.DocumentBuilderFactory
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", shadows = [AccessShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShizukuTest {
    private val actions = EntryActions({}, {}, {})
    private val root
        get() = Environment.getExternalStorageDirectory().absolutePath

    @Before
    fun clock() {
        // 轉圈動畫會一直要求重畫；由測試推進時間，idle 才會結束。
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
    }

    @After
    fun deny() {
        AccessShadow.allowed = false
    }

    private fun folder(path: String) = Entry("file:$root/$path", path.substringAfterLast('/'), true)

    @Test
    fun statusFollowsInstallServiceAndPermission() {
        assertEquals(ShizukuStatus.NotInstalled, shizukuStatus(false, false, false, false))
        assertEquals(ShizukuStatus.NotRunning, shizukuStatus(true, false, false, false))
        assertEquals(ShizukuStatus.NotRunning, shizukuStatus(true, false, false, true))
        assertEquals(ShizukuStatus.NeedsPermission, shizukuStatus(true, true, false, false))
        assertEquals(ShizukuStatus.Ready, shizukuStatus(true, true, false, true))
        // 太舊的版本不支援這套授權，不得視為可用。
        assertEquals(ShizukuStatus.NotInstalled, shizukuStatus(true, true, true, true))
    }

    @Test
    fun restrictedPathsMatchWholeSegmentsIgnoringCase() {
        val base = "/storage/emulated/0"
        for (path in
            listOf(
                "Android/data",
                "Android/obb",
                "android/DATA",
                "Android/data/com.demo/files",
                "Android/OBB/com.demo",
            )) assertTrue(path, isRestrictedAndroidPath("$base/$path", base))
        for (path in
            listOf(
                "Android",
                "Android/media",
                "Android/database",
                "Android/obb2",
                "Download/Android/data",
                "Android/../Android/data",
                "Android/data/../../Download",
                "Android//data",
            )) assertFalse(path, isRestrictedAndroidPath("$base/$path", base))
        assertFalse(isRestrictedAndroidPath("/storage/emulated/01/Android/data", base))
        assertFalse(isRestrictedAndroidPath("/data/Android/data", base))
        assertFalse(isRestrictedAndroidPath(base, base))
    }

    @Test
    fun remoteListingIsOneLevelSkipsLinksAndRejectsEscapes() {
        val top = Files.createTempDirectory("dt-shizuku").toRealPath()
        try {
            val base = Files.createDirectory(top.resolve("root"))
            val outside = Files.createDirectory(top.resolve("root2"))
            Files.createFile(outside.resolve("secret.txt"))
            Files.createDirectories(base.resolve("pkg/deep"))
            Files.createFile(base.resolve("a.txt"))
            Files.createSymbolicLink(base.resolve("dirlink"), outside)
            Files.createSymbolicLink(base.resolve("filelink"), base.resolve("a.txt"))

            assertEquals(setOf("D:pkg", "F:a.txt"), listOneLevel("$base", "$base").toSet())
            assertEquals(listOf("D:deep"), listOneLevel("$base/pkg", "$base"))
            assertEquals(1, listOneLevel("$base", "$base", limit = 1).size)
            for (path in
                listOf(
                    "$outside",
                    "$top",
                    "$base/dirlink",
                    "$base/pkg/..",
                    "$base/../root2",
                    "$base/./pkg",
                    "$base//pkg",
                    "$base/a.txt",
                    "$base/missing",
                    "",
                )) assertThrows(path, IllegalArgumentException::class.java) {
                listOneLevel(path, "$base")
            }
            assertThrows(IllegalArgumentException::class.java) {
                ShizukuDirService().listDirectory("$base")
            }
        } finally {
            top.toFile().deleteRecursively()
        }
    }

    @Test
    fun remoteInterfaceOnlyListsAndStops() {
        assertEquals(
            setOf("listDirectory", "destroy"),
            IShizukuDirService::class.java.declaredMethods.map { it.name }.toSet(),
        )
    }

    @Test
    fun restrictedFolderUsesShizukuOnlyForBrowsing() {
        AccessShadow.allowed = true
        File(root, "Android/data/com.demo").mkdirs()
        File(root, "Download/x").mkdirs()
        val asked = mutableListOf<String>()
        val browser =
            Browser(RuntimeEnvironment.getApplication()) { path ->
                asked += path
                listOf("F:b.txt", "D:com.other", "F:../evil", "X:bad", "D:")
            }
        val rows = browser.list(folder("Android/data"))
        assertEquals(listOf("com.other", "b.txt"), rows.map { it.name })
        assertEquals("file:$root/Android/data/com.other", rows[0].id)
        assertEquals(browser.describe(rows[0].copy(light = "", description = "")), rows[0])

        // 一般資料夾、AI 用的名稱與刪除判斷都不經過 Shizuku。
        assertEquals(listOf("x"), browser.list(folder("Download")).map { it.name })
        assertEquals(emptyList<String>(), browser.childNames(folder("Android/data")))
        browser.mediaVerdict("$root/Android/data/com.demo/a.jpg")
        assertEquals(listOf("$root/Android/data"), asked)
    }

    @Test
    fun unavailableShizukuFallsBackWithoutCrashing() {
        AccessShadow.allowed = true
        File(root, "Android/data/com.demo").mkdirs()
        val app = RuntimeEnvironment.getApplication()
        val browser = Browser(app) { null }
        assertEquals(listOf("com.demo"), browser.list(folder("Android/data")).map { it.name })
        assertEquals(emptyList<Entry>(), browser.list(folder("Android/obb/com.unreadable")))
        assertNull(ShizukuBridge.list(app, "$root/Android/data"))
        assertEquals(ShizukuStatus.NotInstalled, ShizukuBridge.status(app))
    }

    @Test
    fun folderPickerStartsAtTheRestrictedFolder() {
        val uri: Uri = folderHint(folder("Android/data"))!!
        assertEquals("primary:Android/data", DocumentsContract.getDocumentId(uri))
        val app = folderHint(folder("Android/data/com.demo"))!!
        assertEquals(
            "content://com.android.externalstorage.documents/tree/" +
                "primary%3AAndroid%2Fdata%2Fcom.demo/document/primary%3AAndroid%2Fdata%2Fcom.demo",
            app.toString(),
        )
        assertTrue(DocumentsContract.isTreeUri(app))
        assertEquals("primary:Android/data/com.demo", DocumentsContract.getTreeDocumentId(app))
        assertNull(folderHint(Entry("volume:1234-5678:x", "x", true)))
    }

    private fun ComposeProbe.browse(path: String, status: ShizukuStatus, busy: Boolean = false) {
        var used = 0
        var picked: Entry? = null
        val target = folder(path)
        activity.setContent {
            DirTomeTheme(false) {
                BrowseScreen(
                    UiState(trail = listOf(target), busy = busy),
                    UiPrefs(activity),
                    actions,
                    {},
                    status,
                    { used++ },
                    { picked = it },
                )
            }
        }
        idle()
        val label = shizukuAction(status)
        if (label != null && find(text(label)) != null) {
            click(text(label))
            assertEquals(1, used)
            click(text(R.string.shizuku_pick_folder))
            assertEquals(target, picked)
        }
    }

    @Test
    fun emptyRestrictedFolderShowsTheNextShizukuStep() = withApp {
        for ((status, label) in
            listOf(
                ShizukuStatus.NotInstalled to R.string.shizuku_download,
                ShizukuStatus.NotRunning to R.string.shizuku_open,
                ShizukuStatus.NeedsPermission to R.string.shizuku_grant,
            )) {
            browse("Android/data", status)
            assertNotNull(find(text(label)))
            assertNull(find(text(R.string.browse_folder_empty)))
        }
        browse("Android/obb/com.demo", ShizukuStatus.Ready)
        assertNotNull(find(text(R.string.browse_folder_empty)))
        assertNull(find(text(R.string.shizuku_pick_folder)))

        browse("Download", ShizukuStatus.NotInstalled)
        assertNotNull(find(text(R.string.browse_folder_empty)))
        assertNull(find(text(R.string.shizuku_download)))

        browse("Android/data", ShizukuStatus.NotInstalled, busy = true)
        assertNull(find(text(R.string.shizuku_download)))
    }

    @Test
    fun advancedSettingsShowShizukuStatus() = withApp {
        ViewModelProvider(activity)[UiNav::class.java].go(Screen.Settings)
        idle()
        click(text(R.string.settings_tab_advanced))
        assertNotNull(find(text(R.string.shizuku_settings_title)))
        assertNotNull(find(text(R.string.shizuku_status_not_installed)))
        assertNotNull(find(text(R.string.shizuku_download)))
    }

    private fun assertFits(node: SemanticsNode?, label: String, oneLine: Boolean) {
        assertNotNull(label, node)
        val results = mutableListOf<TextLayoutResult>()
        node!!.config.getOrNull(SemanticsActions.GetTextLayoutResult)?.action?.invoke(results)
        assertTrue(label, results.isNotEmpty())
        for (result in results) {
            // 語意樹給的結果以可用寬度重排，不能用 hasVisualOverflow；改看每行實際寬度。
            assertFalse("$label is cut off", result.didOverflowHeight)
            for (line in 0 until result.lineCount) {
                assertFalse("$label is cut off", result.isLineEllipsized(line))
                val width = result.getLineRight(line) - result.getLineLeft(line)
                assertTrue("$label is cut off", width <= result.layoutInput.constraints.maxWidth)
            }
            if (oneLine) assertEquals("$label wraps", 1, result.lineCount)
        }
    }

    private fun batchTextFits(language: String, oneLine: Boolean = true) =
        withApp(language) {
            val items = listOf(folder("Trip"))
            val session = BatchSession(items)
            activity.setContent {
                DirTomeTheme(false) {
                    BatchPage(session, items, { _, done -> done(true) }, UiPrefs(activity)) {}
                }
            }
            idle()
            for (id in listOf(R.string.batch_add_title, R.string.batch_ask_title)) assertFits(
                find(text(id)),
                text(id),
                oneLine,
            )
            click(text(R.string.batch_select_all))
            click(text(R.string.batch_ask_title))
            for (id in
                listOf(
                    R.string.batch_pick_level_1,
                    R.string.batch_pick_level_2,
                    R.string.batch_pick_level_3,
                )) {
                val node = dialogNodes().firstOrNull { text(id) in labels(it) }
                assertFits(node, text(id), oneLine = false)
                clickDialog(text(id))
            }
            assertEquals(3, UiPrefs(activity).aiLevel)
            clickDialog(text(R.string.batch_export_button))
            waitUntil("export") { find(text(R.string.batch_level_2_short)) != null }
            for (id in
                listOf(R.string.batch_level_1_short, R.string.batch_level_2_short)) assertFits(
                find(text(id)),
                text(id),
                oneLine,
            )
        }

    @Test fun batchTextFitsTraditional() = batchTextFits("zh-TW")

    @Test fun batchTextFitsSimplified() = batchTextFits("zh-CN")

    @Test fun batchTextFitsEnglish() = batchTextFits("en")

    @Test
    @Config(fontScale = 1.3f)
    fun batchTextFitsLargeFont() {
        batchTextFits("zh-CN")
    }

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.5f)
    fun batchTextFitsNarrowTraditional() = batchTextFits("zh-TW", oneLine = false)

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.5f)
    fun batchTextFitsNarrowSimplified() = batchTextFits("zh-CN", oneLine = false)

    @Test
    @Config(qualifiers = "w320dp-h640dp-xhdpi", fontScale = 1.5f)
    fun batchTextFitsNarrowEnglish() = batchTextFits("en", oneLine = false)

    @Test
    fun allLanguagesShareKeysAndArguments() {
        fun read(dir: String): Map<String, Set<String>> =
            File("src/main/res/$dir")
                .listFiles { file -> file.extension == "xml" }!!
                .flatMap { file ->
                    val nodes =
                        DocumentBuilderFactory.newInstance()
                            .newDocumentBuilder()
                            .parse(file)
                            .documentElement
                            .childNodes
                    (0 until nodes.length).map(nodes::item).filterIsInstance<org.w3c.dom.Element>()
                }
                .filter { it.tagName in setOf("string", "plurals", "string-array") }
                .filter { it.getAttribute("translatable") != "false" }
                .associate { node ->
                    node.getAttribute("name") to
                        Regex("""%\d+\$[a-z]""").findAll(node.textContent).map { it.value }.toSet()
                }
        val base = read("values")
        assertTrue("shizuku_download" in base)
        assertEquals(base, read("values-en"))
        assertEquals(base, read("values-zh-rCN"))
    }
}
