package org.dirtome.core

import java.util.concurrent.CancellationException

const val TREE_MAX_DEPTH = 8
const val TREE_DEFAULT_DEPTH = 6
const val TREE_MAX_ENTRIES = 1500

/** 資料夾裡的一列。[entry] 為 null 代表有東西但讀不到或無法辨識；[link] 一律不跟隨。 */
class TreeRow(val entry: Entry?, val link: Boolean = false)

/** [path] 從使用者選的項目開始算，不含上層位置；尚未遮罩，送出前要經過 [maskedPath]。 */
data class TreeItem(val entry: Entry, val path: String)

/** 展開結果；沒有列入的部分都有計數，由畫面說明，不可默默略過。 */
class TreeExport(
    val items: List<TreeItem>,
    /** 已達總數上限，還有項目沒有列入。 */
    val full: Boolean,
    /** 到達層數上限、裡面還有內容的資料夾。 */
    val deeper: Int,
    /** 受保護而只列名稱的資料夾。 */
    val closed: Int,
    val links: Int,
    /** 隱藏或名稱可能敏感而略過的項目。 */
    val hidden: Int,
    val unreadable: Int,
    /** 只列資料夾時略過的檔案。 */
    val files: Int,
)

/**
 * 逐層（BFS）展開 [roots]，只處理名稱與類型。使用者親自選的項目一定保留名稱；[allowed] 不同意的資料夾不打開。
 * [rows] 逐列交出資料夾內容，收到 false 就停止列舉；[check] 在取消時拋出例外。
 */
fun expandTree(
    roots: List<Entry>,
    maxDepth: Int,
    includeFiles: Boolean,
    maxEntries: Int = TREE_MAX_ENTRIES,
    allowed: (Entry) -> Boolean,
    check: () -> Unit,
    rows: (Entry, (TreeRow) -> Boolean) -> Unit,
): TreeExport = expandTree(roots, maxDepth, includeFiles, maxEntries, allowed, check, false, rows)

/** Explicit full export keeps filtering, cancellation and duplicate protection, without preview caps. */
fun expandTree(
    roots: List<Entry>,
    maxDepth: Int,
    includeFiles: Boolean,
    maxEntries: Int = TREE_MAX_ENTRIES,
    allowed: (Entry) -> Boolean,
    check: () -> Unit,
    complete: Boolean,
    rows: (Entry, (TreeRow) -> Boolean) -> Unit,
): TreeExport {
    val depthLimit = if (complete) Int.MAX_VALUE else maxDepth.coerceIn(1, TREE_MAX_DEPTH)
    val limit = if (complete) Int.MAX_VALUE else maxEntries.coerceIn(1, TREE_MAX_ENTRIES)
    val picked = roots.distinctBy { it.id }
    val items = picked.take(limit).mapTo(ArrayList()) { TreeItem(it, it.name) }
    val seen = items.mapTo(hashSetOf()) { it.entry.id }
    val pending = ArrayDeque(items.filter { it.entry.directory }.map { it to 0 })
    var full = picked.size > limit
    var deeper = 0
    var closed = 0
    var links = 0
    var hidden = 0
    var unreadable = 0
    var files = 0

    fun visit(folder: Entry, row: (TreeRow) -> Boolean) {
        try {
            rows(folder) {
                check()
                row(it)
            }
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            // 其他資料夾仍可使用；中途失敗時保留已讀到的部分。
            unreadable++
        }
    }

    while (!full && pending.isNotEmpty()) {
        check()
        val (parent, depth) = pending.removeFirst()
        if (!allowed(parent.entry)) {
            closed++
            continue
        }
        if (depth == depthLimit) {
            var more = false
            visit(parent.entry) { row ->
                val entry = row.entry
                more =
                    entry != null &&
                        !row.link &&
                        !isPrivateName(entry.name) &&
                        (includeFiles || entry.directory)
                !more
            }
            if (more) deeper++
            continue
        }
        val found = mutableListOf<Entry>()
        visit(parent.entry) { row ->
            val entry = row.entry
            when {
                row.link -> links++
                entry == null -> unreadable++
                isPrivateName(entry.name) -> hidden++
                !includeFiles && !entry.directory -> files++
                entry.id in seen -> Unit
                items.size + found.size == limit -> full = true
                else -> {
                    seen += entry.id
                    found += entry
                }
            }
            !full
        }
        found.sortWith(
            compareByDescending<Entry> { it.directory }
                .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
        )
        for (entry in found) {
            val item = TreeItem(entry, parent.path + "/" + entry.name)
            items += item
            if (entry.directory) pending += item to depth + 1
        }
    }
    return TreeExport(items, full, deeper, closed, links, hidden, unreadable, files)
}

/** 每一段名稱各自遮罩，中間的資料夾名稱才不會被當成絕對路徑整段隱藏。 */
fun maskedPath(path: String): String = path.split('/').joinToString("/", transform = ::maskedName)
