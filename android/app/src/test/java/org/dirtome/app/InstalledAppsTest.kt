package org.dirtome.app

import android.content.pm.ApplicationInfo
import android.content.pm.PackageInfo
import android.os.Environment
import android.os.Looper
import androidx.activity.compose.setContent
import androidx.compose.ui.semantics.SemanticsActions
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import java.io.File
import java.nio.file.Files
import java.time.Duration
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", shadows = [AccessShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class InstalledAppsTest {
    private val app
        get() = RuntimeEnvironment.getApplication()

    private val root
        get() = Environment.getExternalStorageDirectory().absolutePath

    private fun folder(path: String) = Entry("file:$root/$path", path.substringAfterLast('/'), true)

    @Before
    fun setUp() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        // 沒有一般讀取權限，等同系統擋住目錄列舉。
        AccessShadow.allowed = false
    }

    @After
    fun tearDown() {
        AccessShadow.allowed = false
    }

    private fun install(vararg names: String) {
        for (name in names) {
            val info =
                PackageInfo().apply {
                    packageName = name
                    applicationInfo = ApplicationInfo().apply { packageName = name }
                }
            Shadows.shadowOf(app.packageManager).installPackage(info)
        }
    }

    @Test
    fun containerMatchesOnlyTheTwoFoldersThemselves() {
        val base = "/storage/emulated/0"
        for (path in
            listOf("Android/data", "Android/obb", "android/DATA", "ANDROID/Obb")) assertTrue(
            path,
            isAppContainerDir("$base/$path", base),
        )
        for (path in
            listOf(
                "Android",
                "Android/data/com.foo",
                "Android/obb/com.foo",
                "Android/media",
                "Android/data/",
                "Android/data/..",
                "Download",
                "Download/Android/data",
            )) assertFalse(path, isAppContainerDir("$base/$path", base))
        assertFalse(isAppContainerDir(base, base))
        assertFalse(isAppContainerDir("/data/Android/data", base))
    }

    @Test
    fun onlyRealFoldersAreListedUnderTheirExactNames() {
        val top = Files.createTempDirectory("dt-apps").toRealPath()
        try {
            val data = Files.createDirectories(top.resolve("Android/data"))
            val outside = Files.createDirectories(top.resolve("outside/com.inner"))
            Files.createDirectory(data.resolve("com.Real"))
            Files.createFile(data.resolve("com.file"))
            Files.createSymbolicLink(data.resolve("com.link"), outside)
            Files.createSymbolicLink(data.resolve("com.dangling"), top.resolve("none"))
            val names =
                listOf(
                    "com.Real",
                    "com.Real",
                    "com.missing",
                    "com.file",
                    "com.link",
                    "com.dangling",
                    "..",
                    ".",
                    "",
                    "../../outside",
                    "com.Real/../com.Real",
                    "bad\u0000name",
                )
            assertEquals(
                listOf(Entry("file:$data/com.Real", "com.Real", true)),
                installedAppFolders("$data", names),
            )

            // 容器本身或上層是連結時不穿透。
            Files.createSymbolicLink(top.resolve("Android/obb"), outside.parent)
            assertTrue(installedAppFolders("$top/Android/obb", listOf("com.inner")).isEmpty())
            Files.createSymbolicLink(top.resolve("Linked"), top.resolve("Android"))
            assertTrue(installedAppFolders("$top/Linked/data", names).isEmpty())
        } finally {
            top.toFile().deleteRecursively()
        }
    }

    @Test
    fun blockedContainerListsInstalledAppsWithRules() {
        install("com.demo", "com.absent")
        val headlessSystem =
            PackageInfo().apply {
                packageName = "com.android.headless.sys"
                applicationInfo =
                    ApplicationInfo().apply {
                        packageName = "com.android.headless.sys"
                        flags = ApplicationInfo.FLAG_SYSTEM
                    }
            }
        Shadows.shadowOf(app.packageManager).installPackage(headlessSystem)
        File(root, "Android/data/com.demo").mkdirs()
        File(root, "Android/data/com.leftover").mkdirs()
        val browser = Browser(app) { null }
        val listing = browser.read(folder("Android/data"))
        assertEquals(Access.InstalledOnly, listing.access)
        // 使用者 App 即使被 Android 15 FUSE 隱藏（ENOENT）也會列出；無桌面入口的系統服務不會塞入清單。
        assertEquals(listOf("com.absent", "com.demo"), listing.items.map { it.name })
        assertEquals("file:$root/Android/data/com.demo", listing.items[1].id)
        assertEquals("", listing.items[1].note)
        assertEquals(browser.describe(folder("Android/data/com.demo")), listing.items[1])

        // Android/obb 同樣可列出已安裝使用者 App，不會因為 FUSE 隱藏而卡在鎖定頁；更深一層不套用。
        File(root, "Android/obb").mkdirs()
        val obb = browser.read(folder("Android/obb"))
        assertEquals(Access.InstalledOnly, obb.access)
        assertEquals(listOf("com.absent", "com.demo"), obb.items.map { it.name })
        File(root, "Android/data/com.demo/com.demo").mkdirs()
        val inside = browser.read(folder("Android/data/com.demo"))
        assertEquals(Access.Blocked, inside.access)
        assertTrue(inside.items.isEmpty())
    }

    @Test
    fun appContainerEntriesStillRejectSymlinksRegularFilesAndSymlinkContainers() {
        val top = Files.createTempDirectory("dt-zarchiver-fallback").toRealPath()
        try {
            val data = Files.createDirectories(top.resolve("Android/data"))
            val outside = Files.createDirectories(top.resolve("outside/com.inner"))
            Files.createDirectory(data.resolve("com.sys.real"))
            Files.createFile(data.resolve("com.user.file"))
            Files.createSymbolicLink(data.resolve("com.user.link"), outside)
            Files.createSymbolicLink(data.resolve("com.user.dangling"), top.resolve("none"))
            val result =
                appContainerEntries(
                    "$data",
                    allPackages = listOf("com.sys.real", "com.sys.hidden", "com.user.hidden"),
                    userPackages =
                        setOf(
                            "com.user.hidden",
                            "com.user.file",
                            "com.user.link",
                            "com.user.dangling",
                            "..",
                            "bad/name",
                        ),
                )
            assertEquals(
                listOf("com.sys.real", "com.user.hidden"),
                result.map { it.name },
            )
            // 容器本身是符號連結時一律拒絕。
            Files.createSymbolicLink(top.resolve("Android/obb"), outside.parent)
            assertTrue(
                appContainerEntries(
                        "$top/Android/obb",
                        allPackages = listOf("com.inner"),
                        userPackages = setOf("com.inner", "com.user.hidden"),
                    )
                    .isEmpty()
            )
        } finally {
            top.toFile().deleteRecursively()
        }
    }

    @Test
    fun shizukuStillWinsAndPartialRowsAreKept() {
        install("com.demo")
        File(root, "Android/data/com.demo").mkdirs()
        val full = Browser(app) { listOf("D:com.leftover") }.read(folder("Android/data"))
        assertEquals(Access.Complete, full.access)
        assertEquals(listOf("com.leftover"), full.items.map { it.name })

        val empty = Browser(app) { emptyList() }.read(folder("Android/data"))
        assertEquals(Access.InstalledOnly, empty.access)

        AccessShadow.allowed = true
        File(root, "Android/data/extra").mkdirs()
        val merged = Browser(app) { null }.read(folder("Android/data"))
        assertEquals(Access.InstalledOnly, merged.access)
        assertEquals(listOf("com.demo", "extra"), merged.items.map { it.name })
        // 詢問 AI 用的名稱不受影響。
        assertTrue(Browser(app) { null }.childNames(folder("Android/data")).isEmpty())
    }

    @Test
    fun installedOnlyListingKeepsTheSearchIndex() {
        install("com.demo")
        File(root, "Android/data/com.demo").mkdirs()
        var answer: List<String>? = listOf("D:com.demo", "D:com.leftover")
        val store = ViewModelStore()
        val factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    AppViewModel(app, Browser(app) { answer }) as T
            }
        val vm = ViewModelProvider(store, factory)[AppViewModel::class.java]
        fun settle() {
            repeat(1_000) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                if (!vm.state.value.busy) return
                Thread.sleep(5)
            }
            fail("busy")
        }
        fun indexed() = vm.state.value.indexed.map { it.name }.toSet()
        try {
            settle()
            vm.shizukuChanged(ShizukuStatus.Ready, true)
            vm.enter(folder("Android/data"))
            settle()
            assertEquals(setOf("com.demo", "com.leftover"), indexed())

            answer = null
            vm.reload()
            settle()
            assertEquals(Access.InstalledOnly, vm.state.value.access)
            assertEquals(listOf("com.demo"), vm.state.value.items.map { it.name })
            assertEquals(setOf("com.demo", "com.leftover"), indexed())

            // Shizuku 中斷後再次可用時，換回完整清單。
            vm.shizukuChanged(ShizukuStatus.NotRunning, true)
            assertTrue(vm.state.value.awaitsShizuku)
            answer = listOf("D:com.demo", "D:com.leftover")
            vm.shizukuChanged(ShizukuStatus.Ready, true)
            settle()
            assertEquals(Access.Complete, vm.state.value.access)
        } finally {
            settle()
            store.clear()
        }
    }

    private fun ComposeProbe.show(
        state: UiState,
        status: ShizukuStatus,
        onShizuku: () -> Unit = {},
        onPick: (Entry) -> Unit = {},
    ) {
        activity.setContent {
            DirTomeTheme(false) {
                BrowseScreen(
                    state,
                    UiPrefs(activity),
                    EntryActions({}, {}, {}),
                    {},
                    status,
                    onShizuku,
                    onPick,
                )
            }
        }
        idle()
    }

    @Test
    fun installedOnlyScreenShowsRowsAndOneCaption() = withApp {
        val state =
            UiState(
                trail = listOf(folder("Android/data")),
                items = listOf(folder("Android/data/com.demo")),
                access = Access.InstalledOnly,
            )
        for (status in ShizukuStatus.entries) {
            show(state, status)
            assertNotNull(find("com.demo"))
            assertNotNull(find(text(R.string.shizuku_installed_only)))
            for (id in
                listOf(
                    R.string.browse_folder_empty,
                    R.string.shizuku_guide_title,
                    R.string.shizuku_failed_title,
                    R.string.shizuku_pick_folder,
                )) assertNull(find(text(id)))
        }
        show(state.copy(access = Access.Complete), ShizukuStatus.Ready)
        assertNull(find(text(R.string.shizuku_installed_only)))
    }

    private fun blockedFolderOffersBothWays(language: String) =
        withApp(language) {
            for (path in
                listOf("Android/data/com.example", "Android/data", "Android/obb")) for (status in
                ShizukuStatus.entries) {
                val target = folder(path)
                var picked: Entry? = null
                var used = 0
                show(
                    UiState(trail = listOf(target), access = Access.Blocked),
                    status,
                    { used++ },
                    { picked = it },
                )
                assertNull(find(text(R.string.browse_folder_empty)))
                val pick = text(R.string.shizuku_pick_folder)
                val other = text(shizukuAction(status) ?: R.string.shizuku_retry)
                fun top(label: String) =
                    nodes()
                        .first { label in labels(it) && SemanticsActions.OnClick in it.config }
                        .boundsInRoot
                        .top
                assertTrue("folder access comes first", top(pick) < top(other))
                click(pick)
                assertEquals(target, picked)
                if (status != ShizukuStatus.Ready) {
                    assertNotNull(find(text(R.string.shizuku_optional_hint)))
                    click(other)
                    assertEquals(1, used)
                }
            }
        }

    @Test fun blockedFolderTraditional() = blockedFolderOffersBothWays("zh-TW")

    @Test fun blockedFolderSimplified() = blockedFolderOffersBothWays("zh-CN")

    @Test fun blockedFolderEnglish() = blockedFolderOffersBothWays("en")

    /** 使用者裁決：可以詢問與匯出，但只送出親自勾選的名稱，並提醒內容含有已安裝的 App。 */
    @Test
    fun installedAppListCanBeAskedAboutWithAReminder() = withApp {
        val items = listOf(folder("Android/data/com.demo"), folder("Android/data/com.other"))
        val session = BatchSession(items, appList = true)
        activity.setContent {
            DirTomeTheme(false) {
                BatchPage(session, items, { _, done -> done(true) }, UiPrefs(activity)) {}
            }
        }
        idle()
        assertNotNull(find(text(R.string.batch_add_title)))
        assertTrue("不預選任何項目", session.picked.value.isEmpty())
        click("com.demo")
        click(text(R.string.batch_ask_title))
        clickDialog(text(R.string.batch_export_button))
        assertNotNull(find(text(R.string.batch_app_list_notice)))
        assertTrue("com.demo" in session.exportText.value)
        assertFalse("com.other" in session.exportText.value)
    }

    @Test
    fun reminderStaysWithTheSessionEvenAfterAccessChanges() {
        val nav = UiNav()
        val items = listOf(folder("Android/data/com.demo"))
        val session = nav.batchSession(items, appList = true)
        assertSame(session, nav.batchSession(items, appList = false))
        assertTrue(session.appList)
        nav.batch = false
        assertFalse(nav.batchSession(items, appList = false).appList)
        nav.batch = false
    }

    @Test
    fun readableAppFolderIsNotReportedAsBlocked() {
        AccessShadow.allowed = true
        File(root, "Android/data/com.baidu.input_mi/files").mkdirs()
        File(root, "Android/data/com.empty").mkdirs()
        val browser = Browser(app) { null }
        val open = browser.read(folder("Android/data/com.baidu.input_mi"))
        assertEquals(Access.Complete, open.access)
        assertEquals(listOf("files"), open.items.map { it.name })
        // 空的結果無法分辨是真的沒有內容還是被擋住；容器本身也不能因為讀到一部分就當成完整。
        assertEquals(Access.Blocked, browser.read(folder("Android/data/com.empty")).access)
        assertNotEquals(Access.Complete, browser.read(folder("Android/data")).access)
    }

    @Test
    fun readableAppFolderScreenHasNoLockCard() = withApp {
        AccessShadow.allowed = true
        File(root, "Android/data/com.baidu.input_mi/files").mkdirs()
        val target = folder("Android/data/com.baidu.input_mi")
        val listing = Browser(app) { null }.read(target)
        for (status in ShizukuStatus.entries) {
            show(
                UiState(trail = listOf(target), items = listing.items, access = listing.access),
                status,
            )
            assertNotNull(find("files"))
            assertNull(find(text(R.string.shizuku_guide_title)))
            assertNull(find(text(R.string.shizuku_pick_folder)))
        }
    }

    @Test
    fun installedAppFoldersWorksWhenContainerDeniesOpendirLikeAndroid15Fuse() {
        val base = Files.createTempDirectory("dt-fuse-sim").toFile()
        val androidDir = File(base, "Android").apply { mkdirs() }
        val dataDir = File(androidDir, "data").apply { mkdirs() }
        val realApp = File(dataDir, "com.example.demo").apply { mkdirs() }
        val target = File(base, "outside").apply { mkdirs() }
        Files.createSymbolicLink(File(dataDir, "com.example.link").toPath(), target.toPath())
        try {
            // 模擬 Android 14/15 FUSE：Android/data 不可 opendir（無 r 權限），但允許穿越 lstat 子目錄（有 x 權限）。
            assertTrue(dataDir.setReadable(false, false))
            assertTrue(dataDir.setExecutable(true, false))
            val listed =
                installedAppFolders(
                    dataDir.absolutePath,
                    listOf("com.example.demo", "com.example.missing", "com.example.link"),
                )
            assertEquals(listOf("com.example.demo"), listed.map { it.name })
            assertEquals("file:" + realApp.absolutePath, listed.single().id)
        } finally {
            dataDir.setReadable(true, false)
            base.deleteRecursively()
        }
    }
}
