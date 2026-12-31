package org.dirtome.app

import android.content.Context
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import org.dirtome.core.TREE_MAX_DEPTH
import org.dirtome.core.TreeExport
import org.dirtome.core.TreeItem
import org.dirtome.core.expandTree
import org.dirtome.core.maskedPath

/** 一次交給 AI 太多項容易漏答，超過就分批。 */
internal const val EXPORT_PART_SIZE = 120

/** 不限層數與總數，完整列出可讀的內容。 */
internal const val TREE_ALL_DEPTHS = 0

/** 匯出的範圍；層數與是否列檔案只在層級 2 有作用。 */
internal data class ExportScope(
    val level: Int,
    val depth: Int = TREE_ALL_DEPTHS,
    val files: Boolean = true,
) {
    val complete
        get() = depth == TREE_ALL_DEPTHS
}

/** 一批問題。批號各自獨立，「編號 → 項目 id」只留在本機。 */
internal class ExportPart(val codes: Map<String, String>, val generated: String) {
    var text = generated
    var reply = ""
    var copied = false

    val used
        get() = copied || reply.isNotEmpty() || text != generated
}

/** 每批都換新的短批號，其他批或舊匯出的回覆才不會配到這次的項目。 */
private fun newToken(used: MutableSet<String>): String {
    val letters = "abcdefghjkmnpqrstuvwxyz"
    while (true) {
        val token = letters.random() + String(CharArray(3) { (letters + "23456789").random() })
        if (used.add(token)) return token
    }
}

internal fun exportParts(
    context: Context,
    items: List<TreeItem>,
    tree: Boolean,
): List<ExportPart> {
    val tokens = mutableSetOf<String>()
    val chunks = items.chunked(EXPORT_PART_SIZE)
    val question =
        context.getString(if (tree) R.string.question_export_tree else R.string.question_export)
    return chunks.mapIndexed { index, chunk ->
        val token = newToken(tokens)
        val codes = chunk.indices.map { "$token-${it + 1}" }
        val instruction =
            if (chunks.size == 1) question
            else
                question + "\n" + context.getString(R.string.question_part, index + 1, chunks.size)
        val text =
            if (!tree) batchExport(chunk.map { it.entry.name }, codes, instruction)
            else
                instruction +
                    "\n" +
                    chunk.zip(codes).joinToString("\n") { (item, code) ->
                        "[$code] " + maskedPath(item.path) + if (item.entry.directory) "/" else ""
                    }
        ExportPart(codes.zip(chunk.map { it.entry.id }).toMap(), text)
    }
}

/** 只列名稱與類型；取消時立即停止。 */
internal suspend fun expandPicked(
    targets: List<Entry>,
    scope: ExportScope,
    source: DetailSource,
): TreeExport {
    val job = currentCoroutineContext()
    val check = { job.ensureActive() }
    return expandTree(
        roots = targets,
        maxDepth = scope.depth,
        includeFiles = scope.files,
        allowed = ::mayExpand,
        check = check,
        complete = scope.complete,
    ) { folder, visit ->
        source.rows(folder, check, visit)
    }
}

/** 套用保存過的內容；類型不同代表位置已換成別的東西，不沿用。 */
internal fun Entry.withRecord(record: Entry?): Entry {
    val stored = record?.takeIf { it.directory == directory }
    return copy(
        note = stored?.note.orEmpty(),
        tags = stored?.tags.orEmpty(),
        favorite = stored?.favorite == true,
        ai = stored?.ai.orEmpty(),
    )
}

@Composable
internal fun TreeOptions(scope: ExportScope, onChange: (ExportScope) -> Unit) {
    Column {
        Text(
            stringResource(R.string.batch_tree_depth),
            style = MaterialTheme.typography.labelLarge,
        )
        Row(
            Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            FilterChip(
                selected = scope.complete,
                onClick = { onChange(scope.copy(depth = TREE_ALL_DEPTHS)) },
                label = { Text(stringResource(R.string.batch_tree_depth_all)) },
            )
            for (depth in 1..TREE_MAX_DEPTH) FilterChip(
                selected = scope.depth == depth,
                onClick = { onChange(scope.copy(depth = depth)) },
                label = { Text(stringResource(R.string.batch_tree_depth_choice, depth)) },
            )
        }
        if (scope.complete)
            Text(
                stringResource(R.string.batch_tree_all_hint),
                style = MaterialTheme.typography.bodySmall,
            )
        CheckRow(scope.files, { onChange(scope.copy(files = it)) }) {
            Text(stringResource(R.string.batch_tree_files))
        }
    }
}

/** 收錄了多少、分成幾批，以及所有沒有列入的部分。 */
@Composable
internal fun ExportSummary(tree: TreeExport?, parts: List<ExportPart>) {
    val total = parts.sumOf { it.codes.size }
    if (tree == null && parts.size <= 1) return
    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(
            if (parts.size > 1)
                stringResource(R.string.batch_tree_split, total, parts.size, EXPORT_PART_SIZE)
            else pluralStringResource(R.plurals.batch_tree_total, total, total)
        )
        if (tree == null) return@Column
        if (tree.full)
            Text(
                stringResource(R.string.batch_tree_full, total),
                color = MaterialTheme.colorScheme.error,
            )
        if (tree.deeper > 0)
            Text(
                pluralStringResource(R.plurals.batch_tree_deeper, tree.deeper, tree.deeper),
                color = MaterialTheme.colorScheme.error,
            )
        val skipped =
            listOf(
                    R.string.batch_tree_links to tree.links,
                    R.string.batch_tree_hidden to tree.hidden,
                    R.string.batch_tree_unreadable to tree.unreadable,
                    R.string.batch_tree_files_skipped to tree.files,
                )
                .filter { it.second > 0 }
                .map { (label, count) -> stringResource(label, count) }
        if (skipped.isNotEmpty())
            Text(
                stringResource(
                    R.string.batch_tree_skipped,
                    skipped.joinToString(stringResource(R.string.batch_tag_separator)),
                ),
                style = MaterialTheme.typography.bodySmall,
            )
        if (tree.closed > 0)
            Text(
                pluralStringResource(R.plurals.batch_tree_closed, tree.closed, tree.closed),
                style = MaterialTheme.typography.bodySmall,
            )
    }
}

@Composable
internal fun PartSwitcher(index: Int, parts: List<ExportPart>, onOpen: (Int) -> Unit) {
    val first = index * EXPORT_PART_SIZE + 1
    Column {
        Text(
            stringResource(
                R.string.batch_part_position,
                index + 1,
                parts.size,
                first,
                first + parts[index].codes.size - 1,
            ),
            style = MaterialTheme.typography.labelLarge,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton({ onOpen(index - 1) }, Modifier.weight(1f), enabled = index > 0) {
                Text(stringResource(R.string.batch_part_previous), textAlign = TextAlign.Center)
            }
            OutlinedButton(
                { onOpen(index + 1) },
                Modifier.weight(1f),
                enabled = index < parts.lastIndex,
            ) {
                Text(stringResource(R.string.batch_part_next), textAlign = TextAlign.Center)
            }
        }
    }
}

@Composable
internal fun AppListNotice() =
    Text(
        stringResource(R.string.batch_app_list_notice),
        color = MaterialTheme.colorScheme.error,
        style = MaterialTheme.typography.bodySmall,
    )
