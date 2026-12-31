package org.dirtome.app

import android.content.ContentProvider
import android.content.ContentValues
import android.content.Intent
import android.content.ServiceConnection
import android.database.Cursor
import android.database.MatrixCursor
import android.net.Uri
import android.os.DeadObjectException
import android.os.Environment
import android.os.Looper
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import androidx.activity.compose.setContent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.ViewModelStore
import java.io.File
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import java.util.concurrent.CompletableFuture
import java.util.concurrent.CountDownLatch
import java.util.concurrent.atomic.AtomicInteger
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode
import org.robolectric.shadows.ShadowChoreographer

private const val DOCUMENTS = "com.android.externalstorage.documents"

/** 模擬系統的資料夾授權來源。 */
internal class FakeDocuments : ContentProvider() {
    var rows = emptyList<String>()

    override fun onCreate() = true

    override fun query(
        uri: Uri,
        projection: Array<String>?,
        selection: String?,
        args: Array<String>?,
        order: String?,
    ): Cursor {
        val parent = DocumentsContract.getDocumentId(uri)
        return MatrixCursor(projection).also { cursor ->
            for (name in rows) {
                val row = cursor.newRow()
                row.add(Document.COLUMN_DOCUMENT_ID, "$parent/$name")
                row.add(Document.COLUMN_DISPLAY_NAME, name)
                row.add(Document.COLUMN_MIME_TYPE, Document.MIME_TYPE_DIR)
                row.add(Document.COLUMN_FLAGS, 0)
            }
        }
    }

    override fun getType(uri: Uri): String? = null

    override fun insert(uri: Uri, values: ContentValues?): Uri? = null

    override fun delete(uri: Uri, where: String?, args: Array<String>?) = 0

    override fun update(uri: Uri, values: ContentValues?, where: String?, args: Array<String>?) = 0
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34], qualifiers = "w360dp-h640dp-xhdpi", shadows = [AccessShadow::class])
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ShizukuSafetyTest {
    private val app
        get() = RuntimeEnvironment.getApplication()

    private val root
        get() = Environment.getExternalStorageDirectory().absolutePath

    private val looper
        get() = Shadows.shadowOf(Looper.getMainLooper())

    private fun folder(path: String) = Entry("file:$root/$path", path.substringAfterLast('/'), true)

    @Before
    fun setUp() {
        ShadowChoreographer.setPaused(true)
        ShadowChoreographer.setFrameDelay(Duration.ofMillis(16))
        AccessShadow.allowed = true
    }

    @After
    fun tearDown() {
        AccessShadow.allowed = false
    }

    private fun pump(what: String, done: () -> Boolean) {
        repeat(1_000) {
            looper.idle()
            if (done()) return
            Thread.sleep(5)
        }
        fail(what)
    }

    // --- 遠端服務 ---

    private fun withStorage(block: (Path) -> Unit) {
        val top = Files.createTempDirectory("dt-remote").toRealPath()
        try {
            block(Files.createDirectories(top.resolve("emulated/0")))
        } finally {
            top.toFile().deleteRecursively()
        }
    }

    private fun rejected(service: ShizukuDirService, path: String?) =
        assertThrows("$path", IllegalArgumentException::class.java) { service.listDirectory(path) }

    @Test
    fun serviceItselfOnlyListsRestrictedFolders() = withStorage { base ->
        for (path in
            listOf(
                "Android/data/com.demo/files",
                "Android/obb",
                "Android/media",
                "Download",
                "DCIM",
            )) Files.createDirectories(base.resolve(path))
        Files.createDirectories(base.resolveSibling("10").resolve("Android/data/com.other"))
        val service = ShizukuDirService { "$base" }
        assertEquals(listOf("D:com.demo"), service.listDirectory("$base/Android/data"))
        assertEquals(listOf("D:files"), service.listDirectory("$base/Android/data/com.demo"))
        assertEquals(emptyList<String>(), service.listDirectory("$base/Android/obb"))
        for (path in
            listOf(
                "$base",
                "$base/",
                "$base/Android",
                "$base/Android/media",
                "$base/Download",
                "$base/DCIM",
                "$base/Documents",
                "$base/Android/data/../../Download",
                "${base.parent}",
                "${base.parent}/10/Android/data",
                "$base/../10/Android/data",
                "/",
                "",
                null,
            )) rejected(service, path)
        // 無法判定使用者時，連正常位置也不接受。
        rejected(ShizukuDirService { null }, "$base/Android/data")
    }

    @Test
    fun serviceStorageFollowsTheCallingUser() {
        assertEquals("/storage/emulated/0", storageRoot(10_123))
        assertEquals("/storage/emulated/0", storageRoot(2_000))
        assertEquals("/storage/emulated/10", storageRoot(1_010_123))
        assertNull(storageRoot(-1))
        for (path in
            listOf(
                "/storage/emulated/0",
                "/storage/emulated/0/Download",
                "/storage/emulated/0/DCIM",
                "/storage/emulated/10/Android/data",
            )) {
            rejected(ShizukuDirService(), path)
        }
        rejected(ShizukuDirService { storageRoot(1_010_123) }, "/storage/emulated/0/Android/data")
    }

    @Test
    fun serviceNeverFollowsLinks() = withStorage { base ->
        val outside = Files.createDirectories(base.resolveSibling("outside/inner"))
        Files.createFile(outside.resolve("secret.txt"))
        val data = Files.createDirectories(base.resolve("Android/data"))
        Files.createDirectory(data.resolve("real"))
        Files.createSymbolicLink(data.resolve("link"), outside.parent)
        Files.createSymbolicLink(data.resolve("dangling"), base.resolve("missing"))
        Files.createSymbolicLink(base.resolve("Android/obb"), outside.parent)
        val service = ShizukuDirService { "$base" }

        assertEquals(listOf("D:real"), service.listDirectory("$base/Android/data"))
        rejected(service, "$base/Android/data/link")
        // 祖先是連結時，就算最後一層是真的目錄也拒絕。
        rejected(service, "$base/Android/data/link/inner")
        rejected(service, "$base/Android/obb")
        rejected(service, "$base/Android/obb/inner")

        Files.move(base.resolve("Android"), base.resolve("Moved"))
        Files.createSymbolicLink(base.resolve("Android"), base.resolve("Moved"))
        rejected(service, "$base/Android/data")
    }

    @Test
    fun unsafeDirectoryStreamIsRefusedAndClosed() {
        var closed = false
        val plain =
            object : DirectoryStream<Path> {
                override fun iterator() = mutableListOf<Path>().iterator()

                override fun close() {
                    closed = true
                }
            }
        assertThrows(IllegalStateException::class.java) { requireSecure(plain) }
        assertTrue(closed)
    }

    @Test
    fun oversizedFolderReportsTruncation() = withStorage { base ->
        val data = Files.createDirectories(base.resolve("Android/data"))
        val service = ShizukuDirService { "$base" }
        repeat(4_000) { Files.createFile(data.resolve("f$it")) }
        val full = service.listDirectory("$base/Android/data")
        assertEquals(4_000, full.size)
        assertFalse(TRUNCATED_ROW in full)
        Files.createFile(data.resolve("extra"))
        val cut = service.listDirectory("$base/Android/data")
        assertEquals(4_001, cut.size)
        assertEquals(TRUNCATED_ROW, cut.last())

        // 筆數不多但名稱很長時，由總大小先擋下。
        val long = Files.createDirectories(base.resolve("Android/obb"))
        repeat(700) { Files.createFile(long.resolve("$it".padEnd(240, 'x'))) }
        val sized = service.listDirectory("$base/Android/obb")
        assertEquals(TRUNCATED_ROW, sized.last())
        assertTrue(sized.size < 700)
        assertTrue(sized.sumOf { it.length * 2 + 12 } <= 256 * 1024)
    }

    // --- 連線管理 ---

    private class Remote(val answer: (String) -> List<String>) : IShizukuDirService.Stub() {
        override fun listDirectory(path: String) = answer(path)

        override fun destroy() = Unit
    }

    private inner class Links(private val onBind: (ServiceConnection) -> Unit) {
        val bound = mutableListOf<ServiceConnection>()
        val unbound = mutableListOf<ServiceConnection>()
        val client =
            ShizukuClient(
                bind = {
                    assertSame(Looper.getMainLooper(), Looper.myLooper())
                    bound += it
                    onBind(it)
                },
                unbind = {
                    assertSame(Looper.getMainLooper(), Looper.myLooper())
                    unbound += it
                },
                connectMillis = 300,
                listMillis = 300,
            )

        fun list(): List<String>? {
            val result = CompletableFuture.supplyAsync { client.list("x") }
            pump("list") { result.isDone }
            looper.idle()
            return result.get()
        }
    }

    @Test
    fun healthyConnectionIsReusedAndReleased() {
        val links = Links { it.onServiceConnected(null, Remote { listOf("D:a") }) }
        repeat(3) { assertEquals(listOf("D:a"), links.list()) }
        assertEquals(1, links.bound.size)
        assertEquals(0, links.unbound.size)
        links.client.release()
        links.client.release()
        looper.idle()
        assertEquals(links.bound, links.unbound)
    }

    @Test
    fun connectTimeoutUnbindsAndIgnoresLateCallbacks() {
        var answer = false
        val links = Links { if (answer) it.onServiceConnected(null, Remote { listOf("D:new") }) }
        assertNull(links.list())
        assertEquals(1, links.bound.size)
        assertEquals(links.bound, links.unbound)

        answer = true
        val stale = links.bound[0]
        stale.onServiceConnected(null, Remote { listOf("D:stale") })
        assertEquals(listOf("D:new"), links.list())
        assertEquals(2, links.bound.size)

        // 過期連線的中斷通知不得影響新的連線，也不得重複解除。
        stale.onServiceDisconnected(null)
        looper.idle()
        assertEquals(listOf("D:new"), links.list())
        assertEquals(2, links.bound.size)
        assertEquals(listOf(stale), links.unbound)
    }

    @Test
    fun stuckOrDeadServiceIsUnboundAndRecovers() {
        val hang = CountDownLatch(1)
        val calls = AtomicInteger()
        val links = Links {
            it.onServiceConnected(
                null,
                Remote {
                    when (calls.incrementAndGet()) {
                        1 -> {
                            hang.await()
                            emptyList()
                        }
                        2 -> throw DeadObjectException()
                        3 -> throw IllegalStateException()
                        else -> listOf("F:ok")
                    }
                },
            )
        }
        try {
            assertNull(links.list())
            assertEquals(1, links.unbound.size)
            assertNull(links.list())
            assertEquals(2, links.unbound.size)
            // 服務正常回覆「讀不到」時不需要重新連線。
            assertNull(links.list())
            assertEquals(2, links.unbound.size)
            assertEquals(listOf("F:ok"), links.list())
            assertEquals(3, links.bound.size)
        } finally {
            hang.countDown()
        }
    }

    @Test
    fun serviceDeathUnbindsAfterTheCallbackReturns() {
        val links = Links { it.onServiceConnected(null, Remote { listOf("D:a") }) }
        links.list()
        links.bound[0].onServiceDisconnected(null)
        assertEquals("Shizuku is still iterating", 0, links.unbound.size)
        looper.idle()
        assertEquals(links.bound, links.unbound)
        assertEquals(listOf("D:a"), links.list())
        assertEquals(2, links.bound.size)
    }

    @Test
    fun failedBindIsCleanedUp() {
        val links = Links { throw IllegalStateException() }
        assertNull(links.list())
        assertEquals(links.bound, links.unbound)
    }

    // --- 讀取結果與搜尋索引 ---

    @Test
    fun emptyGrantedFolderFallsBackToShizuku() {
        AccessShadow.allowed = false
        val documents =
            Robolectric.buildContentProvider(FakeDocuments::class.java).create(DOCUMENTS).get()
        app.contentResolver.takePersistableUriPermission(
            DocumentsContract.buildTreeDocumentUri(DOCUMENTS, "primary:Android/data"),
            Intent.FLAG_GRANT_READ_URI_PERMISSION,
        )
        var asked = 0
        var answer: List<String>? = listOf("D:remote")
        val browser =
            Browser(app) {
                asked++
                answer
            }
        documents.rows = listOf("granted")
        assertEquals(listOf("granted"), browser.read(folder("Android/data")).items.map { it.name })
        assertEquals(0, asked)

        documents.rows = emptyList()
        val fallback = browser.read(folder("Android/data"))
        assertEquals(listOf("remote"), fallback.items.map { it.name })
        assertEquals(Access.Complete, fallback.access)
        assertEquals(1, asked)

        answer = null
        assertEquals(Access.Blocked, browser.read(folder("Android/data")).access)
    }

    private fun withModel(
        answer: (String) -> List<String>?,
        block: (AppViewModel, () -> Unit) -> Unit,
    ) {
        val store = ViewModelStore()
        val factory =
            object : ViewModelProvider.Factory {
                @Suppress("UNCHECKED_CAST")
                override fun <T : ViewModel> create(modelClass: Class<T>): T =
                    AppViewModel(app, Browser(app, answer)) as T
            }
        val vm = ViewModelProvider(store, factory)[AppViewModel::class.java]
        val settle = { pump("idle") { !vm.state.value.busy } }
        try {
            settle()
            block(vm, settle)
        } finally {
            settle()
            store.clear()
        }
    }

    @Test
    fun onlyCompleteListingsReplaceTheSearchIndex() {
        var answer: List<String>? = listOf("D:one", "D:two")
        withModel({ answer }) { vm, settle ->
            fun indexed() = vm.state.value.indexed.map { it.name }.toSet()
            vm.shizukuChanged(ShizukuStatus.Ready, true)
            vm.enter(folder("Android/data"))
            settle()
            assertEquals(Access.Complete, vm.state.value.access)
            assertEquals(setOf("one", "two"), indexed())

            answer = null
            vm.reload()
            settle()
            assertEquals(Access.Blocked, vm.state.value.access)
            assertNull(vm.state.value.error)
            assertEquals("Android/data stays open", 1, vm.state.value.trail.size)
            assertEquals(setOf("one", "two"), indexed())

            answer = listOf("D:one", TRUNCATED_ROW)
            vm.reload()
            settle()
            assertEquals(Access.Truncated, vm.state.value.access)
            assertEquals(listOf("one"), vm.state.value.items.map { it.name })
            assertEquals(setOf("one", "two"), indexed())

            answer = emptyList()
            vm.reload()
            settle()
            assertEquals(Access.Complete, vm.state.value.access)
            assertEquals(emptySet<String>(), indexed())
        }
    }

    @Test
    fun becomingReadyReloadsTheRestrictedFolderOnce() {
        val asked = AtomicInteger()
        var answer: List<String>? = null
        withModel({
            asked.incrementAndGet()
            answer
        }) { vm, settle ->
            // 一般方式列得出部分內容，所以清單原本不是空的。
            File(root, "Android/data/com.demo").mkdirs()
            vm.shizukuChanged(ShizukuStatus.NeedsPermission, true)
            vm.enter(folder("Android/data"))
            settle()
            assertEquals(listOf("com.demo"), vm.state.value.items.map { it.name })
            assertEquals(1, asked.get())

            answer = listOf("D:com.demo", "D:com.more")
            // 在設定頁完成授權：先不動，回到瀏覽頁才重新讀取。
            vm.shizukuChanged(ShizukuStatus.Ready, false)
            settle()
            assertEquals(1, asked.get())
            repeat(3) {
                vm.shizukuChanged(ShizukuStatus.Ready, true)
                settle()
            }
            assertEquals(2, asked.get())
            assertEquals(2, vm.state.value.items.size)

            // 讀取失敗又中斷後，再次可用時也會重新讀取。
            answer = null
            vm.reload()
            settle()
            vm.shizukuChanged(ShizukuStatus.NotRunning, true)
            answer = listOf("D:back")
            vm.shizukuChanged(ShizukuStatus.Ready, true)
            settle()
            assertEquals(listOf("back"), vm.state.value.items.map { it.name })
            assertEquals(4, asked.get())
        }
    }

    @Test
    fun becomingReadyWhileLoadingReloadsAfterwards() {
        val gate = CountDownLatch(1)
        val asked = AtomicInteger()
        withModel({
            if (asked.incrementAndGet() == 1) {
                gate.await()
                null
            } else listOf("D:fresh")
        }) { vm, settle ->
            vm.enter(folder("Android/data"))
            pump("loading") { asked.get() == 1 }
            vm.shizukuChanged(ShizukuStatus.Ready, true)
            gate.countDown()
            settle()
            assertTrue(vm.state.value.awaitsShizuku)
            // 畫面在忙碌結束時會再通知一次。
            vm.shizukuChanged(ShizukuStatus.Ready, true)
            settle()
            assertEquals(listOf("fresh"), vm.state.value.items.map { it.name })
            assertFalse(vm.state.value.awaitsShizuku)
            assertEquals(2, asked.get())
        }
    }

    // --- 畫面 ---

    private fun ComposeProbe.show(state: UiState, onPick: (Entry) -> Unit, onRetry: () -> Unit) {
        activity.setContent {
            DirTomeTheme(false) {
                BrowseScreen(
                    state,
                    UiPrefs(activity),
                    EntryActions({}, {}, {}),
                    {},
                    ShizukuStatus.Ready,
                    {},
                    onPick,
                    onRetry,
                )
            }
        }
        idle()
    }

    @Test
    fun failureWhileReadyOffersRetryAndFolderGrant() = withApp {
        val target = folder("Android/data")
        var retried = 0
        var picked: Entry? = null
        show(UiState(trail = listOf(target), access = Access.Blocked), { picked = it }) {
            retried++
        }
        assertNull(find(text(R.string.browse_folder_empty)))
        click(text(R.string.shizuku_retry))
        click(text(R.string.shizuku_pick_folder))
        assertEquals(1, retried)
        assertEquals(target, picked)
    }

    @Test
    fun truncatedListingSaysHowManyAreShown() = withApp {
        val target = folder("Android/data")
        val rows = listOf(folder("Android/data/a"), folder("Android/data/b"))
        val state = UiState(trail = listOf(target), items = rows, access = Access.Truncated)
        show(state, {}, {})
        assertNotNull(find(text(R.string.shizuku_truncated, 2)))
        assertNull(find(text(R.string.shizuku_retry)))
        show(state.copy(access = Access.Complete), {}, {})
        assertNull(find(text(R.string.shizuku_truncated, 2)))
    }
}
