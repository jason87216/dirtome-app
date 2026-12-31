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
    val atRoot: Boolean = true,
)

internal fun UiState.failedRead(): UiState = copy(title = "", items = emptyList(), atRoot = true)

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val mutable = MutableStateFlow(UiState())
    val state = mutable.asStateFlow()
    private val db = Room.databaseBuilder(app, LibraryDb::class.java, "library.db").build()
    private val files = Browser(app)
    private val serial = Mutex()
    private var stack = emptyList<Entry>()

    init {
        runIo {
            refreshSaved()
            val indexed = db.library().history().map(files::describe)
            mutable.update { it.copy(indexed = merge(indexed, it.saved)) }
        }
    }

    fun clearIndex() = runIo {
        db.library().clearHistory()
        mutable.update { it.copy(indexed = emptyList()) }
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
                    mutable.update { it.copy(error = "請重新授權這個位置") }
                } catch (_: Exception) {
                    if (browsing) resetFolder()
                    complete(false)
                    mutable.update { it.copy(error = "操作未完成，請檢查儲存空間或重新選取資料夾") }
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
        val rows = files.list(target)
        val indexed =
            try {
                val dao = db.library()
                dao.rememberFolder(target.id, rows)
                val known = (state.value.indexed + rows).associateBy { it.id }
                dao.history().map { known[it.id] ?: files.describe(it) }
            } catch (_: android.database.sqlite.SQLiteException) {
                // A full cache must not prevent browsing.
                state.value.indexed
            }
        stack = next
        mutable.update {
            it.copy(
                title = target.name,
                items = merge(rows, it.saved),
                indexed = merge(indexed, it.saved),
                atRoot = next.size == 1,
            )
        }
    }

    fun openTree(uri: Uri) = runIo(browsing = true) { show(listOf(files.tree(uri))) }

    fun openInternal() = runIo(browsing = true) { show(listOf(files.internal())) }

    fun enter(entry: Entry) =
        runIo(browsing = true) {
            require(entry.directory)
            show(if (state.value.items.any { it.id == entry.id }) stack + entry else listOf(entry))
        }

    internal fun mediaVerdict(path: String) = files.mediaVerdict(path)

    fun reload() = runIo(browsing = true) { if (stack.isNotEmpty()) show(stack) }

    fun back() = runIo(browsing = true) { if (stack.size > 1) show(stack.dropLast(1)) }

    fun clearError() = mutable.update { it.copy(error = null) }

    override fun onCleared() {
        db.close()
    }
}
