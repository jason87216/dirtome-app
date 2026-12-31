package org.dirtome.app

import android.net.Uri
import android.os.Environment
import android.os.StatFs
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.ChevronRight
import androidx.compose.material.icons.rounded.Close
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.DeleteSweep
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.util.Locale

private val pagePadding = PaddingValues(start = 16.dp, end = 12.dp, bottom = 28.dp)

/** 清單列共用的動作。 */
internal class EntryActions(
    val details: (Entry) -> Unit,
    val open: (Entry) -> Unit,
    val favorite: (Entry) -> Unit,
)

@Composable
private fun ActionRow(entry: Entry, prefs: UiPrefs, actions: EntryActions) =
    EntryRow(
        entry = entry,
        prefs = prefs,
        onDetails = { actions.details(entry) },
        onOpen = { actions.open(entry) },
        onFavorite = { actions.favorite(entry) },
    )

/** 已使用與總容量（位元組）；讀不到時不顯示數字。 */
private fun storageUsage(): Pair<Long, Long>? =
    runCatching {
            val stat = StatFs(Environment.getExternalStorageDirectory().path)
            (stat.totalBytes - stat.availableBytes) to stat.totalBytes
        }
        .getOrNull()
        ?.takeIf { it.second > 0 }

private fun gb(bytes: Long) = String.format(Locale.ROOT, "%.1f", bytes / 1_000_000_000.0)

@Composable
internal fun HomeScreen(
    state: UiState,
    prefs: UiPrefs,
    actions: EntryActions,
    folders: List<Pair<Uri, String>>,
    canContinue: Boolean,
    onGo: (Screen) -> Unit,
    onInternal: () -> Unit,
    onPickFolder: () -> Unit,
    onFolder: (Uri) -> Unit,
) {
    val selected = Category.entries.firstOrNull { it.name == prefs.homeCategory }
    val homeScroll = rememberLazyListState()
    if (selected != null) {
        CategoryList(selected, state, prefs, actions) { prefs.homeCategory = null }
        return
    }
    val favorites = state.saved.filter { it.favorite }.distinctBy { it.id }
    val noted = state.saved.filter { it.note.isNotBlank() }.distinctBy { it.id }
    LazyColumn(Modifier.fillMaxSize(), state = homeScroll, contentPadding = pagePadding) {
        item {
            Row(
                Modifier.fillMaxWidth()
                    .clip(RoundedCornerShape(26.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(role = Role.Button) { onGo(Screen.Search) }
                    .heightIn(min = 52.dp)
                    .padding(horizontal = 18.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val color = MaterialTheme.colorScheme.onSurfaceVariant
                Icon(Icons.Rounded.Search, null, tint = color)
                Text("搜尋檔案、備註或標籤", color = color)
            }
        }
        item { StorageCard(onInternal) }
        item {
            SectionHeading("常用分類")
            CategoryGrid { prefs.homeCategory = it.name }
            ListCaption("只整理在 DirTome 瀏覽過或保存過的項目")
        }
        if (favorites.isNotEmpty()) {
            item { SectionHeading("我的收藏", "查看全部") { onGo(Screen.Favorites) } }
            items(favorites.take(3), key = { "fav:${it.id}" }) { ActionRow(it, prefs, actions) }
        }
        if (noted.isNotEmpty()) {
            item { SectionHeading("我的備註", "查看全部") { onGo(Screen.Notes) } }
            items(noted.take(3), key = { "note:${it.id}" }) { ActionRow(it, prefs, actions) }
        }
        if (canContinue) {
            item {
                SectionHeading("繼續瀏覽")
                PlaceRow(state.title.ifBlank { "上次的資料夾" }, Icons.Rounded.FolderOpen) {
                    onGo(Screen.Browse)
                }
            }
        }
        item { SectionHeading("我選擇的資料夾", "新增", onPickFolder) }
        if (folders.isEmpty()) {
            item { PlaceRow("選擇一個資料夾開始", Icons.Rounded.CreateNewFolder, onPickFolder) }
        }
        items(folders, key = { "folder:${it.first}" }) { (uri, name) ->
            PlaceRow(name, Icons.Rounded.Folder) { onFolder(uri) }
        }
    }
}

@Composable
private fun CategoryList(
    category: Category,
    state: UiState,
    prefs: UiPrefs,
    actions: EntryActions,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val entries =
        remember(
            state.items,
            state.indexed,
            state.saved,
            category,
            prefs.sort,
            prefs.foldersFirst,
        ) {
            sortEntries(
                knownEntries(state).filter(category::matches),
                prefs.sort,
                prefs.foldersFirst,
            )
        }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回首頁") }
                Text(category.label, style = MaterialTheme.typography.titleLarge)
            }
            ListCaption("只列出在 DirTome 瀏覽過或保存過的項目，不會另外讀取手機裡的檔案。")
            ViewOptions(prefs)
        }
        if (entries.isEmpty()) {
            item { EmptyHint(category.icon, "還沒有這類項目", "先瀏覽放著這些檔案的資料夾，就會出現在這裡。") }
        } else {
            item { ListCaption("${entries.size} 個項目") }
            entryList(entries, prefs, actions)
        }
    }
}

@Composable
private fun StorageCard(onClick: () -> Unit) {
    val usage = remember { storageUsage() }
    Box(
        Modifier.padding(top = 18.dp)
            .fillMaxWidth()
            .clip(RoundedCornerShape(21.dp))
            .background(
                Brush.linearGradient(
                    0f to Color(0xFF1F55E5),
                    0.7f to Color(0xFF4083FA),
                    1f to Color(0xFF71ABFF),
                )
            )
            .clickable(role = Role.Button, onClick = onClick)
    ) {
        Box(Modifier.matchParentSize(), contentAlignment = Alignment.CenterEnd) {
            MountainArt(Modifier.fillMaxWidth(0.54f).fillMaxHeight())
        }
        Column(Modifier.padding(horizontal = 19.dp, vertical = 18.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text("內部儲存空間", color = Color.White, style = MaterialTheme.typography.titleMedium)
                Icon(Icons.Rounded.ChevronRight, null, tint = Color.White)
            }
            if (usage == null) {
                Text("瀏覽手機裡的資料夾", color = Color.White, modifier = Modifier.padding(top = 8.dp))
            } else {
                val (used, total) = usage
                Text(
                    gb(used),
                    Modifier.padding(top = 8.dp),
                    color = Color.White,
                    style = MaterialTheme.typography.headlineMedium,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    "GB / ${gb(total)} GB",
                    color = Color(0xFFE8EFFF),
                    style = MaterialTheme.typography.bodySmall,
                )
                LinearProgressIndicator(
                    progress = { (used.toFloat() / total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(0.49f).padding(top = 10.dp),
                    color = Color.White,
                    trackColor = Color.White.copy(alpha = 0.28f),
                )
            }
        }
    }
}

@Composable
private fun PlaceRow(name: String, icon: ImageVector, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .clickable(role = Role.Button, onClick = onClick)
            .heightIn(min = 60.dp)
            .padding(horizontal = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(13.dp),
    ) {
        IconBadge(icon, MaterialTheme.colorScheme.primary)
        Text(
            name,
            Modifier.weight(1f),
            fontWeight = FontWeight.Medium,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.outline)
    }
}

@Composable
internal fun BrowseScreen(state: UiState, prefs: UiPrefs, actions: EntryActions) {
    val entries =
        remember(state.items, prefs.sort, prefs.foldersFirst) {
            sortEntries(state.items.distinctBy { it.id }, prefs.sort, prefs.foldersFirst)
        }
    Column(Modifier.fillMaxSize()) {
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
            if (entries.isNotEmpty()) {
                item {
                    ViewOptions(prefs)
                    ListCaption("${entries.size} 個項目 · 點圖示看詳細資料")
                }
            }
            entryList(entries, prefs, actions)
            if (entries.isEmpty() && !state.busy) {
                item { EmptyHint(Icons.Rounded.FolderOpen, "這裡沒有項目", "資料夾是空的，或目前無法讀取內容。") }
            }
        }
    }
}

@Composable
private fun ListCaption(text: String) =
    Text(
        text,
        Modifier.padding(vertical = 8.dp),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

@Composable
internal fun SavedScreen(
    entries: List<Entry>,
    prefs: UiPrefs,
    actions: EntryActions,
    icon: ImageVector,
    emptyTitle: String,
    emptyText: String,
) {
    val unique = sortEntries(entries.distinctBy { it.id }, prefs.sort, prefs.foldersFirst)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
        if (unique.isEmpty()) item { EmptyHint(icon, emptyTitle, emptyText) }
        else
            item {
                ViewOptions(prefs)
                ListCaption("${unique.size} 個項目")
            }
        entryList(unique, prefs, actions)
    }
}

@Composable
internal fun TagsScreen(
    saved: List<Entry>,
    selected: String?,
    onSelect: (String?) -> Unit,
    prefs: UiPrefs,
    actions: EntryActions,
) {
    val tagged = saved.filter { it.tagList().isNotEmpty() }
    val tags = tagged.flatMap { it.tagList() }.distinct().sorted()
    // 選取的標籤可能剛被移除，這時回到全部。
    val active = selected?.takeIf { it in tags }
    Column(Modifier.fillMaxSize()) {
        if (tags.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(active == null, { onSelect(null) }, { Text("全部") })
                tags.forEach { tag -> FilterChip(active == tag, { onSelect(tag) }, { Text(tag) }) }
            }
        }
        SavedScreen(
            tagged.filter { active == null || active in it.tagList() },
            prefs,
            actions,
            Icons.Rounded.Sell,
            "還沒有標籤",
            "點檔案或資料夾的圖示，就能加上標籤。",
        )
    }
}

@Composable
internal fun SearchScreen(
    state: UiState,
    query: String,
    onQuery: (String) -> Unit,
    prefs: UiPrefs,
    actions: EntryActions,
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val results =
        remember(state.items, state.indexed, state.saved, query, prefs.sort, prefs.foldersFirst) {
            val words = query.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) emptyList()
            else
                sortEntries(
                    knownEntries(state).filter { entry ->
                        val text =
                            listOf(
                                    entry.name,
                                    entry.note,
                                    entry.tags,
                                    entry.description,
                                    entry.ai,
                                    entry.pathText(),
                                )
                                .joinToString("\n")
                        words.all { text.contains(it, ignoreCase = true) }
                    },
                    prefs.sort,
                    prefs.foldersFirst,
                )
        }
    Column(Modifier.fillMaxSize().imePadding()) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
            placeholder = { Text("搜尋名稱、路徑、備註或標籤") },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQuery("") }) { Icon(Icons.Rounded.Close, "清除搜尋") }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(26.dp),
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
            item {
                ViewOptions(prefs)
                ListCaption("搜尋範圍：在 DirTome 瀏覽過或保存過的項目")
            }
            if (query.isNotBlank() && results.isEmpty()) {
                item { EmptyHint(Icons.Rounded.Search, "找不到符合的項目", "換個關鍵字，或先開啟檔案所在的資料夾。") }
            }
            entryList(results, prefs, actions)
        }
    }
}

@Composable
internal fun SettingsScreen(
    prefs: UiPrefs,
    onAi: () -> Unit,
    onPermission: () -> Unit,
    onClearIndex: () -> Unit,
) {
    var confirmClear by remember { mutableStateOf(false) }
    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text("清除瀏覽紀錄？") },
            text = { Text("分類和搜尋會暫時找不到只瀏覽過的項目。你的備註、標籤、收藏和手機裡的檔案都不會刪除。") },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClearIndex()
                    }
                ) {
                    Text("清除")
                }
            },
            dismissButton = { TextButton(onClick = { confirmClear = false }) { Text("取消") } },
        )
    }
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp)
    ) {
        SectionHeading("外觀")
        ChoiceRow("跟隨系統", prefs.theme == "system") { prefs.theme = "system" }
        ChoiceRow("淺色", prefs.theme == "light") { prefs.theme = "light" }
        ChoiceRow("深色", prefs.theme == "dark") { prefs.theme = "dark" }

        SectionHeading("列表內容")
        SwitchRow("顯示用途介紹", prefs.intro) { prefs.intro = it }
        SwitchRow("優先顯示 AI 介紹", prefs.aiFirst) { prefs.aiFirst = it }
        SwitchRow("顯示我的備註", prefs.notes) { prefs.notes = it }

        SectionHeading("安全燈號")
        ChoiceRow("顯示紅、黃、綠燈", prefs.lights == "colored") { prefs.lights = "colored" }
        ChoiceRow("只顯示紅燈與黃燈", prefs.lights == "warning") { prefs.lights = "warning" }
        ChoiceRow("全部顯示，包含尚無資訊", prefs.lights == "all") { prefs.lights = "all" }
        ChoiceRow("不顯示", prefs.lights == "none") { prefs.lights = "none" }

        SectionHeading("功能與權限")
        PlaceRow("AI 設定", Icons.Rounded.AutoAwesome, onAi)
        PlaceRow("檔案存取權限", Icons.Rounded.FolderOpen, onPermission)

        SectionHeading("瀏覽紀錄")
        PlaceRow("清除瀏覽紀錄", Icons.Rounded.DeleteSweep) { confirmClear = true }
        ListCaption("用於分類和搜尋。清除不會刪除備註、標籤、收藏或任何檔案。")

        SectionHeading("檔案操作")
        SwitchRow("允許移到系統回收筒", prefs.allowTrash, prefs::setTrash)
        if (prefs.allowTrash) SwitchRow("另外允許永久刪除", prefs.allowErase, prefs::setErase)
        InfoCard("只適用於內部儲存空間中能由系統確認的單一照片、影片或音訊。不能回收時會停止。永久刪除無法復原，需另行確認。備註與收藏會保留。")
        InfoCard(
            "離線知識庫 © 2026 DirTome Contributors，原包未修改。\nhttps://github.com/jason87216/dirtome\nCC BY 4.0 · https://creativecommons.org/licenses/by/4.0/"
        )
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
private fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        RadioButton(selected, onClick = null)
        Text(label)
    }
}

@Composable
private fun InfoCard(text: String) {
    Surface(
        Modifier.fillMaxWidth().padding(top = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Text(text, Modifier.padding(16.dp), style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DetailSheet(
    entry: Entry,
    note: String,
    tags: String,
    onNote: (String) -> Unit,
    onTags: (String) -> Unit,
    onFavorite: () -> Unit,
    onOpen: () -> Unit,
    onAskAi: () -> Unit,
    media: @Composable () -> Unit,
    onSave: () -> Unit,
    onClose: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onClose,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
    ) {
        Column(
            Modifier.fillMaxWidth()
                .imePadding()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp)
                .padding(bottom = 24.dp)
        ) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                EntryIcon(entry)
                Text(
                    entry.name,
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
                FavoriteButton(entry.favorite, onFavorite)
                IconButton(onClick = onClose) { Icon(Icons.Rounded.Close, "關閉") }
            }

            Text(entry.pathText(), style = MaterialTheme.typography.bodySmall)
            SectionHeading("備註與標籤")
            OutlinedTextField(
                value = note,
                onValueChange = onNote,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("我的備註") },
                placeholder = { Text("寫下你想記住的事") },
                minLines = 3,
                shape = RoundedCornerShape(14.dp),
            )
            Spacer(Modifier.size(10.dp))
            OutlinedTextField(
                value = tags,
                onValueChange = onTags,
                modifier = Modifier.fillMaxWidth(),
                label = { Text("標籤") },
                placeholder = { Text("用空格分隔，例如：工作 旅行") },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
            Button(
                onClick = onSave,
                enabled = note != entry.note || tags != entry.tags,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 50.dp),
            ) {
                Text("儲存")
            }

            SectionHeading("用途介紹")
            Text(entry.description.ifBlank { "目前沒有介紹" })
            if (entry.ai.isNotBlank()) {
                SectionHeading("AI 介紹")
                Text(entry.ai)
                Text(
                    "由 AI 產生，內容可能有誤。",
                    Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }

            SectionHeading("安全資訊")
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LightDot(entry.light)
                Text(
                    when (entry.light) {
                        "red" -> "高風險，請不要任意更動"
                        "yellow" -> "更動前請先確認內容"
                        "green" -> "風險較低，更動前仍請確認"
                        else -> "尚無安全資訊，不代表安全"
                    }
                )
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(onAskAi, Modifier.weight(1f)) {
                    Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(18.dp))
                    Text("  詢問 AI")
                }
                if (entry.directory) {
                    OutlinedButton(onOpen, Modifier.weight(1f)) { Text("進入資料夾") }
                }
            }
            if (note == entry.note && tags == entry.tags) media()
        }
    }
}
