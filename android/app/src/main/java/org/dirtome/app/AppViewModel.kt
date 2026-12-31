package org.dirtome.app

import android.app.Application
import android.net.Uri
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

data class UiState(
    val title: String = "",
    val items: List<Entry> = emptyList(),
    val saved: List<Entry> = emptyList(),
    val indexed: List<Entry> = emptyList(),
    val busy: Boolean = false,
    val error: String? = null,
    val trail: List<Entry> = emptyList(),
    val recent: List<Entry> = emptyList(),
    val catalog: List<Entry> = emptyList(),
    val apps: Map<String, String> = emptyMap(),
    val loadingCatalog: Boolean = false,
    val catalogError: Boolean = false,
    val atRoot: Boolean = true,
    val access: Access = Access.Complete,
    /** 目前的受限資料夾是在 Shizuku 還不能用時讀的，可用後要重新讀取一次。 */
    val awaitsShizuku: Boolean = false,
)

internal fun UiState.failedRead(): UiState =
    copy(
        trail = emptyList(),
        title = "",
        items = emptyList(),
        atRoot = true,
        access = Access.Complete,
        awaitsShizuku = false,
    )

class AppViewModel
@JvmOverloads
internal constructor(app: Application, private val files: Browser = Browser(app)) :
    AndroidViewModel(app) {
    private val mutable = MutableStateFlow(UiState())
    val state = mutable.asStateFlow()
    private val db = Room.databaseBuilder(app, LibraryDb::class.java, "library.db").build()
    private val serial = Mutex()
    private var stack = emptyList<Entry>()
    @Volatile private var shizukuReady = false

    private val history = Recent(app)
    var trackRecent = false
    private var scan: Job? = null

    fun refreshCatalog(allowed: Boolean) {
        scan?.cancel()
        mutable.update {
            it.copy(
                catalog = emptyList(),
                apps = emptyMap(),
                loadingCatalog = allowed,
                catalogError = false,
            )
        }
        if (!allowed) return
        scan =
            viewModelScope.launch {
                try {
                    val index = queryCatalog(getApplication())
                    mutable.update {
                        it.copy(catalog = index.entries, apps = index.apps, loadingCatalog = false)
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (_: Exception) {
                    mutable.update { it.copy(loadingCatalog = false, catalogError = true) }
                }
            }
    }

    fun opened(entry: Entry) {
        if (!trackRecent) return
        history.record(entry)
        mutable.update { it.copy(recent = merge(history.read(), it.saved)) }
    }

    fun jump(index: Int) =
        runIo(browsing = true) { if (index in stack.indices) show(stack.take(index + 1)) }

    init {
        runIo {
            refreshSaved()
            val indexed = db.library().history().map(files::describe)
            mutable.update {
                it.copy(
                    indexed = merge(indexed, it.saved),
                    recent = merge(history.read(), it.saved),
                )
            }
        }
    }

    fun clearIndex() = runIo {
        db.library().clearHistory()
        history.clear()
        mutable.update { it.copy(indexed = emptyList(), recent = emptyList()) }
    }

    private fun runIo(
        browsing: Boolean = false,
        complete: (Boolean) -> Unit = {},
        work: () -> Unit,
    ) {
        viewModelScope.launch {
            serial.withLock {
                mutable.update { it.copy(busy = true) }
                try {
                    withContext(Dispatchers.IO) { work() }
                    complete(true)
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: SecurityException) {
                    if (browsing) resetFolder()
                    complete(false)
                    mutable.update {
                        it.copy(
                            error =
                                getApplication<Application>()
                                    .getString(R.string.nav_grant_access_to_this_location)
                        )
                    }
                } catch (_: Exception) {
                    if (browsing) resetFolder()
                    complete(false)
                    mutable.update {
                        it.copy(
                            error =
                                getApplication<Application>()
                                    .getString(R.string.nav_operation_failed_check_storage_or)
                        )
                    }
                } finally {
                    mutable.update { it.copy(busy = false) }
                }
            }
        }
    }

    private fun refreshSaved() {
        val saved = db.library().entries().map(files::describe)
        mutable.update {
            it.copy(
                saved = saved,
                recent = merge(it.recent, saved),
                items = merge(it.items, saved),
                indexed = merge(it.indexed, saved),
            )
        }
    }

    private fun merge(items: List<Entry>, saved: List<Entry>): List<Entry> {
        val index = saved.associateBy { it.id }
        return items.map { row ->
            val stored = index[row.id]?.takeIf { it.directory == row.directory }
            row.copy(
                note = stored?.note.orEmpty(),
                tags = stored?.tags.orEmpty(),
                favorite = stored?.favorite == true,
                ai = stored?.ai.orEmpty(),
            )
        }
    }

    private fun resetFolder() {
        stack = emptyList()
        mutable.update { it.failedRead() }
    }

    fun save(before: Entry, after: Entry, complete: (Boolean) -> Unit = {}) =
        saveAll(listOf(before to after), complete)

    fun saveAll(changes: List<Pair<Entry, Entry>>, complete: (Boolean) -> Unit) =
        runIo(complete = complete) {
            db.runInTransaction {
                for ((before, after) in changes) db.library().update(before, after)
            }
            refreshSaved()
        }

    fun restore(rows: List<Entry>, complete: (Boolean) -> Unit) =
        runIo(complete = complete) {
            db.runInTransaction {
                val dao = db.library()
                for (entry in rows) {
                    check(dao.storedType(entry.id) == null)
                    dao.update(Entry(entry.id, entry.name, entry.directory), entry)
                }
            }
            refreshSaved()
        }

    fun rebind(before: Entry, target: Entry, complete: (Boolean) -> Unit) =
        runIo(complete = complete) {
            require(
                state.value.items.any { it.id == target.id && it.directory == target.directory }
            )
            db.library().rebind(before, target)
            mutable.update { state ->
                state.copy(
                    indexed =
                        state.indexed.filterNot {
                            it.id == before.id || it.id.startsWith(before.id + "/")
                        }
                )
            }
            refreshSaved()
        }

    private fun show(next: List<Entry>) {
        val target = next.last()
        val ready = shizukuReady
        val listing = files.read(target)
        val rows = listing.items
        val indexed =
            try {
                val dao = db.library()
                // 沒有完整讀到時，不拿不完整的清單蓋掉先前的紀錄。
                if (listing.access == Access.Complete) dao.rememberFolder(target.id, rows)
                val known = (state.value.indexed + rows).associateBy { it.id }
                dao.history().map { known[it.id] ?: files.describe(it) }
            } catch (_: android.database.sqlite.SQLiteException) {
                // A full cache must not prevent browsing.
                state.value.indexed
            }
        stack = next
        opened(target)
        mutable.update {
            it.copy(
                title = target.name,
                trail = next,
                items = merge(rows, it.saved),
                indexed = merge(indexed, it.saved),
                atRoot = next.size == 1,
                access = listing.access,
                awaitsShizuku = !ready && target.restrictedFolder(),
            )
        }
    }

    fun openTree(uri: Uri) = runIo(browsing = true) { show(listOf(files.tree(uri))) }

    fun openInternal(downloads: Boolean = false) =
        runIo(browsing = true) {
            show(listOf(if (downloads) files.downloads() else files.internal()))
        }

    fun enter(entry: Entry) =
        runIo(browsing = true) {
            require(entry.directory)
            show(if (state.value.items.any { it.id == entry.id }) stack + entry else listOf(entry))
        }

    internal fun mediaVerdict(path: String) = files.mediaVerdict(path)

    fun reload() = runIo(browsing = true) { if (stack.isNotEmpty()) show(stack) }

    /** 畫面、狀態或忙碌與否改變時呼叫；停在瀏覽頁且 Shizuku 剛變成可用時，重新讀取一次。 */
    internal fun shizukuChanged(status: ShizukuStatus, browsing: Boolean) {
        shizukuReady = status == ShizukuStatus.Ready
        if (!shizukuReady)
            mutable.update {
                if (it.access == Access.Blocked || it.access == Access.InstalledOnly)
                    it.copy(awaitsShizuku = true)
                else it
            }
        else if (browsing && state.value.awaitsShizuku && !state.value.busy) reload()
    }

    fun back() = runIo(browsing = true) { if (stack.size > 1) show(stack.dropLast(1)) }

    fun clearError() = mutable.update { it.copy(error = null) }

    override fun onCleared() {
        ShizukuBridge.release()
        db.close()
    }
}
