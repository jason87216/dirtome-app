package org.dirtome.app

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Android
import androidx.compose.material.icons.rounded.Description
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.Image
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Movie
import androidx.compose.material.icons.rounded.MusicNote
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.drawscope.withTransform
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

/** 首頁的常用分類。只依名稱與路徑判斷，不讀取檔案內容。 */
internal enum class Category(
    val label: String,
    val icon: ImageVector,
    val color: Color,
    private val extensions: Set<String> = emptySet(),
) {
    Pictures(
        "圖片",
        Icons.Rounded.Image,
        Color(0xFF137C58),
        setOf("jpg", "jpeg", "png", "gif", "webp", "heic", "heif", "bmp", "svg"),
    ),
    Videos(
        "影片",
        Icons.Rounded.Movie,
        Color(0xFFD34660),
        setOf("mp4", "mkv", "mov", "webm", "avi", "3gp"),
    ),
    Audio(
        "音訊",
        Icons.Rounded.MusicNote,
        Color(0xFFB66505),
        setOf("mp3", "m4a", "wav", "flac", "ogg", "aac", "opus"),
    ),
    Documents(
        "文件",
        Icons.Rounded.Description,
        Color(0xFF2260C7),
        setOf(
            "pdf",
            "txt",
            "md",
            "doc",
            "docx",
            "xls",
            "xlsx",
            "ppt",
            "pptx",
            "csv",
            "odt",
            "ods",
            "odp",
        ),
    ),
    Downloads("下載", Icons.Rounded.Download, Color(0xFF00818B)),
    Installers(
        "安裝檔",
        Icons.Rounded.Android,
        Color(0xFF486289),
        setOf("apk", "apks", "apkm", "xapk"),
    );

    fun matches(entry: Entry): Boolean =
        if (this == Downloads) {
            // 位於 Download 資料夾底下的項目，不含該資料夾本身。
            entry.pathText().split('/').dropLast(1).any { it.equals("Download", ignoreCase = true) }
        } else {
            !entry.directory && entry.extension() in extensions
        }
}

/** 識別碼裡代表路徑的部分，去掉前綴與手機儲存空間根目錄。 */
internal fun Entry.pathText(): String =
    when {
        id.startsWith("file:") -> id.removePrefix("file:").removePrefix("/storage/emulated/0/")
        id.startsWith("volume:") -> id.removePrefix("volume:").substringAfter(':')
        else -> ""
    }

private fun Entry.extension(): String =
    if (directory) "" else name.substringAfterLast('.', "").lowercase(Locale.ROOT)

/** 目前資料夾、瀏覽過與已保存的項目，依識別碼去重；個人資料以已保存的內容為準。 */
internal fun knownEntries(state: UiState): List<Entry> {
    val stored = state.saved.associateBy { it.id }
    return (state.items + state.indexed + state.saved)
        .distinctBy { it.id }
        .map { entry ->
            val mine = stored[entry.id]?.takeIf { it.directory == entry.directory }
            entry.copy(
                note = mine?.note.orEmpty(),
                tags = mine?.tags.orEmpty(),
                favorite = mine?.favorite == true,
                ai = mine?.ai.orEmpty(),
            )
        }
}

internal fun sortEntries(entries: List<Entry>, sort: String, foldersFirst: Boolean): List<Entry> {
    val byName = compareBy<Entry, String>(String.CASE_INSENSITIVE_ORDER) { it.name }
    val chosen: Comparator<Entry> =
        when (sort) {
            "extension" -> compareBy<Entry> { it.extension() }.then(byName)
            "noted" -> compareByDescending<Entry> { it.note.isNotBlank() }.then(byName)
            else -> byName
        }
    val order =
        if (foldersFirst) compareByDescending<Entry> { it.directory }.then(chosen) else chosen
    return entries.sortedWith(order)
}

/** 排序與顯示方式，所有列表共用同一組設定。 */
@Composable
internal fun ViewOptions(prefs: UiPrefs) {
    Row(
        Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        FilterChip(prefs.sort == "name", { prefs.sort = "name" }, { Text("名稱") })
        FilterChip(prefs.sort == "extension", { prefs.sort = "extension" }, { Text("副檔名") })
        FilterChip(prefs.sort == "noted", { prefs.sort = "noted" }, { Text("有備註優先") })
        FilterChip(
            prefs.foldersFirst,
            { prefs.foldersFirst = !prefs.foldersFirst },
            { Text("資料夾優先") },
        )
        FilterChip(prefs.grid, { prefs.grid = !prefs.grid }, { Text("網格顯示") })
    }
}

private const val GRID_COLUMNS = 3

/** 依偏好顯示緊湊列表或網格。傳入的項目需已排序且不重複。 */
internal fun LazyListScope.entryList(entries: List<Entry>, prefs: UiPrefs, actions: EntryActions) {
    if (prefs.grid) {
        items(entries.chunked(GRID_COLUMNS), key = { "grid:${it.first().id}" }) { row ->
            Row(
                Modifier.fillMaxWidth().padding(top = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                row.forEach { GridCell(it, prefs, actions, Modifier.weight(1f)) }
                repeat(GRID_COLUMNS - row.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    } else {
        items(entries, key = { it.id }) { CompactRow(it, prefs, actions) }
    }
}

private fun openOrDetails(entry: Entry, actions: EntryActions) =
    if (entry.directory) actions.open(entry) else actions.details(entry)

@Composable
private fun CompactRow(entry: Entry, prefs: UiPrefs, actions: EntryActions) {
    Row(
        Modifier.fillMaxWidth().heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            Modifier.clip(RoundedCornerShape(14.dp))
                .clickable(onClickLabel = "查看詳細資料", role = Role.Button) { actions.details(entry) }
                .padding(3.dp)
        ) {
            EntryIcon(entry)
        }
        Column(
            Modifier.weight(1f)
                .clip(RoundedCornerShape(10.dp))
                .clickable(onClickLabel = if (entry.directory) "進入資料夾" else "查看詳細資料") {
                    openOrDetails(entry, actions)
                }
                .heightIn(min = 48.dp)
                .padding(horizontal = 10.dp, vertical = 4.dp),
            verticalArrangement = Arrangement.Center,
        ) {
            Text(
                entry.name,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val useAi = entry.ai.isNotBlank() && (prefs.aiFirst || entry.description.isBlank())
            val intro = if (useAi) "AI · ${entry.ai}" else entry.description
            val line =
                when {
                    prefs.notes && entry.note.isNotBlank() -> "備註 · ${entry.note}"
                    prefs.intro -> intro
                    else -> ""
                }
            if (line.isNotBlank()) {
                Text(
                    line,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (prefs.showsLight(entry.light)) LightDot(entry.light, Modifier.padding(start = 4.dp))
        FavoriteButton(entry.favorite) { actions.favorite(entry) }
    }
}

@Composable
private fun GridCell(entry: Entry, prefs: UiPrefs, actions: EntryActions, modifier: Modifier) {
    Column(
        modifier
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surfaceVariant),
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            IconButton(onClick = { actions.details(entry) }) {
                Icon(
                    Icons.Rounded.Info,
                    "${entry.name} 詳細資料",
                    tint = MaterialTheme.colorScheme.outline,
                )
            }
            FavoriteButton(entry.favorite) { actions.favorite(entry) }
        }
        Column(
            Modifier.fillMaxWidth()
                .clickable(onClickLabel = if (entry.directory) "進入資料夾" else "查看詳細資料") {
                    openOrDetails(entry, actions)
                }
                .padding(start = 6.dp, end = 6.dp, bottom = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
        ) {
            EntryIcon(entry)
            Text(
                entry.name,
                Modifier.padding(top = 6.dp),
                style = MaterialTheme.typography.bodySmall,
                textAlign = TextAlign.Center,
                minLines = 2,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                Modifier.heightIn(min = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                if (prefs.showsLight(entry.light)) LightDot(entry.light)
                if (prefs.notes && entry.note.isNotBlank()) {
                    Text(
                        "有備註",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}

/** 三欄的分類按鈕。 */
@Composable
internal fun CategoryGrid(onSelect: (Category) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(7.dp)) {
        Category.entries.chunked(3).forEach { row ->
            Row(horizontalArrangement = Arrangement.spacedBy(7.dp)) {
                row.forEach { category ->
                    Row(
                        Modifier.weight(1f)
                            .clip(RoundedCornerShape(14.dp))
                            .clickable(role = Role.Button) { onSelect(category) }
                            .heightIn(min = 56.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        IconBadge(category.icon, category.color, 39.dp)
                        Text(
                            category.label,
                            style = MaterialTheme.typography.bodyMedium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }
}

// 與 prototype/index.html 的山景 SVG 相同，畫布大小 190 x 125。
private val mountains =
    listOf(
        "M0 117L74 45L100 69L119 54L190 100V130H0Z" to Color(0xFFB4D8FF),
        "M30 90L74 45L98 68L75 58L67 70L64 61Z" to Color(0xFFF3FAFF),
        "M0 125L59 75L88 89L144 51L190 83V125Z" to Color(0xFF63A1FF),
        "M15 125L88 87L109 92L190 57V125Z" to Color(0xFF3778ED),
        "M35 125Q90 110 128 88L154 92L190 78V125Z" to Color(0xFF164BD0),
        "M100 125L144 105L190 94V125Z" to Color(0xFF123DA9),
    )
private const val BIRDS = "M75 23l5 2 5-4m9 8 4 2 4-4"

/** 裝飾用的藍色山景，靠右下對齊並裁掉超出範圍的部分。 */
@Composable
internal fun MountainArt(modifier: Modifier) {
    Canvas(modifier) {
        val scale = maxOf(size.width / 190f, size.height / 125f)
        clipRect {
            withTransform({
                translate(size.width - 190f * scale, size.height - 125f * scale)
                scale(scale, scale, pivot = androidx.compose.ui.geometry.Offset.Zero)
            }) {
                drawCircle(
                    Color.White.copy(alpha = 0.86f),
                    radius = 22f,
                    center = androidx.compose.ui.geometry.Offset(138f, 39f),
                )
                mountains.forEach { (data, color) ->
                    drawPath(PathParser().parsePathString(data).toPath(), color)
                }
                drawPath(
                    PathParser().parsePathString(BIRDS).toPath(),
                    Color.White,
                    style = Stroke(width = 1.5f),
                )
            }
        }
    }
}
