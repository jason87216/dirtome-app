package org.dirtome.app

import android.net.Uri
import android.os.Environment
import android.os.StatFs
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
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
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Folder
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Star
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
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import java.util.Locale

private val pagePadding = PaddingValues(start = 16.dp, end = 12.dp, bottom = 28.dp)

/** 清單列共用的動作。 */
internal class EntryActions(
    val details: (Entry) -> Unit,
    val open: (Entry) -> Unit,
    val favorite: (Entry) -> Unit,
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

/** 首頁各區塊的高度，依可用高度分三級，讓內容留在同一頁。 */
internal class HomeSizes(
    val compact: Boolean,
    val gap: Dp,
    val storage: Dp,
    val category: Dp,
    val tile: Dp,
)

internal fun homeSizes(available: Dp): HomeSizes =
    when {
        available < 580.dp -> HomeSizes(true, 8.dp, 76.dp, 54.dp, 48.dp)
        available < 690.dp -> HomeSizes(false, 12.dp, 108.dp, 64.dp, 56.dp)
        else -> HomeSizes(false, 14.dp, 124.dp, 78.dp, 64.dp)
    }

/** 單頁首頁：搜尋列、手機儲存空間、常用分類、2×2 快速入口與底部資料夾捷徑。 */
@Composable
internal fun HomeScreen(
    state: UiState,
    prefs: UiPrefs,
    actions: EntryActions,
    folders: List<Pair<Uri, String>>,
    canContinue: Boolean,
    onGo: (Screen) -> Unit,
    onFindByApp: () -> Unit,
    onInternal: () -> Unit,
    onDownloads: () -> Unit,
    allFiles: Boolean,
    onPickFolder: () -> Unit,
    onFolder: (Uri) -> Unit,
    onTourTarget: (TourTarget, Rect) -> Unit = { _, _ -> },
) {
    val selected = Category.entries.firstOrNull { it.name == prefs.homeCategory }
    if (selected != null) {
        CategoryList(selected, state, prefs, actions, allFiles, onInternal) {
            prefs.homeCategory = null
        }
        return
    }
    var showFolders by remember { mutableStateOf(false) }
    val favoriteCount =
        remember(state.saved) { state.saved.distinctBy { it.id }.count { it.favorite } }
    val noteCount =
        remember(state.saved) { state.saved.distinctBy { it.id }.count { it.note.isNotBlank() } }

    BoxWithConstraints(Modifier.fillMaxSize()) {
        val sizes = homeSizes(maxHeight)
        Column(
            // 一般手機高度都放得下、不會捲動；只有橫放或特大字級時才能捲，避免功能被切掉。
            Modifier.fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 16.dp, vertical = 6.dp),
            verticalArrangement = Arrangement.spacedBy(sizes.gap),
        ) {
            Row(
                Modifier.fillMaxWidth()
                    .onGloballyPositioned { onTourTarget(TourTarget.Search, it.boundsInRoot()) }
                    .clip(RoundedCornerShape(24.dp))
                    .background(MaterialTheme.colorScheme.surfaceVariant)
                    .clickable(role = Role.Button) { onGo(Screen.Search) }
                    .heightIn(min = 48.dp)
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                val color = MaterialTheme.colorScheme.onSurfaceVariant
                Icon(Icons.Rounded.Search, null, tint = color)
                Text(
                    stringResource(R.string.browse_search_home),
                    color = color,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            StorageCard(
                friendly = prefs.friendly,
                allFiles = allFiles,
                compact = sizes.compact,
                modifier =
                    Modifier.fillMaxWidth().heightIn(min = sizes.storage).onGloballyPositioned {
                        onTourTarget(TourTarget.Storage, it.boundsInRoot())
                    },
                onClick = onInternal,
            )

            Column(
                Modifier.fillMaxWidth().onGloballyPositioned {
                    onTourTarget(TourTarget.Categories, it.boundsInRoot())
                },
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(
                    stringResource(R.string.browse_categories),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.Bold,
                    modifier = Modifier.semantics { heading() },
                )
                CategoryGrid(prefs.friendly, sizes.category) {
                    if (it == Category.Downloads) onDownloads() else prefs.homeCategory = it.name
                }
            }

            Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HomeQuickTile(
                        title = stringResource(R.string.browse_home_favorites_short),
                        count =
                            if (favoriteCount > 0)
                                stringResource(R.string.browse_home_count, favoriteCount)
                            else null,
                        icon = Icons.Rounded.Star,
                        tint = Color(0xFFE29A0C),
                        friendly = prefs.friendly,
                        minHeight = sizes.tile,
                        modifier = Modifier.weight(1f),
                    ) {
                        onGo(Screen.Favorites)
                    }
                    HomeQuickTile(
                        title = stringResource(R.string.browse_home_notes_short),
                        count =
                            if (noteCount > 0) stringResource(R.string.browse_home_count, noteCount)
                            else null,
                        icon = Icons.Rounded.EditNote,
                        tint = MaterialTheme.colorScheme.primary,
                        friendly = prefs.friendly,
                        minHeight = sizes.tile,
                        modifier = Modifier.weight(1f),
                    ) {
                        onGo(Screen.Notes)
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    HomeQuickTile(
                        title = stringResource(R.string.browse_home_app_files),
                        count = null,
                        icon = Icons.Rounded.Search,
                        tint = MaterialTheme.colorScheme.tertiary,
                        friendly = prefs.friendly,
                        minHeight = sizes.tile,
                        modifier = Modifier.weight(1f),
                        onClick = onFindByApp,
                    )
                    if (prefs.recentEnabled) {
                        HomeQuickTile(
                            title = stringResource(R.string.browse_home_recent_short),
                            count = null,
                            icon = Icons.Rounded.FolderOpen,
                            tint = MaterialTheme.colorScheme.secondary,
                            friendly = prefs.friendly,
                            minHeight = sizes.tile,
                            modifier = Modifier.weight(1f),
                        ) {
                            onGo(Screen.Recent)
                        }
                    } else {
                        HomeQuickTile(
                            title = stringResource(R.string.browse_home_tags_short),
                            count = null,
                            icon = Icons.Rounded.Sell,
                            tint = MaterialTheme.colorScheme.secondary,
                            friendly = prefs.friendly,
                            minHeight = sizes.tile,
                            modifier = Modifier.weight(1f),
                        ) {
                            onGo(Screen.Tags)
                        }
                    }
                }
            }

            Row(
                Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (canContinue) {
                    OutlinedButton(
                        onClick = { onGo(Screen.Browse) },
                        modifier = Modifier.weight(1f).height(44.dp),
                        contentPadding = PaddingValues(horizontal = 12.dp),
                    ) {
                        Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp))
                        Spacer(Modifier.size(6.dp))
                        Text(
                            state.title.ifBlank {
                                stringResource(R.string.browse_continue_browsing)
                            },
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                OutlinedButton(
                    onClick = { if (folders.isEmpty()) onPickFolder() else showFolders = true },
                    modifier = Modifier.weight(1f).height(44.dp),
                    contentPadding = PaddingValues(horizontal = 12.dp),
                ) {
                    Icon(Icons.Rounded.CreateNewFolder, null, Modifier.size(18.dp))
                    Spacer(Modifier.size(6.dp))
                    Text(
                        if (folders.isEmpty()) stringResource(R.string.browse_home_folders)
                        else "${stringResource(R.string.browse_home_folders)} (${folders.size})",
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }

    if (showFolders) {
        AlertDialog(
            onDismissRequest = { showFolders = false },
            title = { Text(stringResource(R.string.browse_chosen_folders)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    folders.forEach { (uri, name) ->
                        PlaceRow(name, Icons.Rounded.Folder) {
                            showFolders = false
                            onFolder(uri)
                        }
                    }
                }
            },
            confirmButton = {
                TextButton({
                    showFolders = false
                    onPickFolder()
                }) {
                    Text(stringResource(R.string.browse_add))
                }
            },
            dismissButton = {
                TextButton({ showFolders = false }) { Text(stringResource(R.string.browse_close)) }
            },
        )
    }
}

@Composable
private fun HomeQuickTile(
    title: String,
    count: String?,
    icon: ImageVector,
    tint: Color,
    friendly: Boolean,
    minHeight: Dp,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    Surface(
        modifier =
            modifier
                .heightIn(min = minHeight)
                .clip(RoundedCornerShape(16.dp))
                .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            Modifier.heightIn(min = minHeight).padding(horizontal = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            IconBadge(icon, tint, 32.dp)
            Text(
                title,
                Modifier.weight(1f),
                style =
                    if (friendly) MaterialTheme.typography.titleMedium
                    else MaterialTheme.typography.bodyLarge,
                fontWeight = FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (count != null) {
                Text(
                    count,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun CategoryList(
    category: Category,
    state: UiState,
    prefs: UiPrefs,
    actions: EntryActions,
    allFiles: Boolean,
    onInternal: () -> Unit,
    onBack: () -> Unit,
) {
    BackHandler(onBack = onBack)
    val entries =
        remember(
            state.items,
            state.indexed,
            state.catalog,
            state.saved,
            category,
            prefs.sort,
            prefs.foldersFirst,
            prefs.descending,
        ) {
            sortEntries(
                knownEntries(state).filter(category::matches),
                prefs.sort,
                prefs.foldersFirst,
                prefs.descending,
            )
        }
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
        item {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(onClick = onBack) {
                    Icon(
                        Icons.AutoMirrored.Rounded.ArrowBack,
                        stringResource(R.string.browse_back_home),
                    )
                }
                Text(
                    category.localizedLabel(),
                    Modifier.weight(1f),
                    style = MaterialTheme.typography.titleLarge,
                )
                if (!allFiles) {
                    TextButton(onInternal) { Text(stringResource(R.string.browse_set_permission)) }
                }
            }
            if (state.loadingCatalog) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (state.catalogError) ListCaption(stringResource(R.string.browse_index_error))
            ViewOptions(prefs)
        }
        if (entries.isEmpty() && !state.loadingCatalog) {
            item {
                EmptyHint(
                    category.icon,
                    stringResource(R.string.browse_category_empty),
                    stringResource(R.string.browse_category_empty_hint),
                )
            }
        } else {
            item {
                ListCaption(
                    pluralStringResource(R.plurals.browse_item_count, entries.size, entries.size)
                )
            }
            entryList(entries, prefs, actions)
        }
    }
}

@Composable
private fun StorageCard(
    friendly: Boolean,
    allFiles: Boolean,
    compact: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val usage = remember { storageUsage() }
    Box(
        modifier
            .clip(RoundedCornerShape(20.dp))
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
            MountainArt(Modifier.fillMaxWidth(0.52f).fillMaxHeight())
        }
        Column(
            Modifier.fillMaxWidth()
                .align(Alignment.Center)
                .padding(horizontal = 18.dp, vertical = if (compact) 8.dp else 12.dp),
            verticalArrangement = Arrangement.spacedBy(if (compact) 4.dp else 8.dp),
        ) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(
                            if (friendly) R.string.browse_browse_phone
                            else R.string.browse_internal_storage
                        ),
                        Modifier.weight(1f, fill = false),
                        color = Color.White,
                        style =
                            if (friendly) MaterialTheme.typography.titleLarge
                            else MaterialTheme.typography.titleMedium,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Icon(Icons.Rounded.ChevronRight, null, tint = Color.White)
                }
                if (!allFiles) {
                    Surface(
                        shape = RoundedCornerShape(12.dp),
                        color = Color.Black.copy(alpha = 0.28f),
                    ) {
                        Text(
                            stringResource(R.string.browse_home_permission_badge),
                            Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                            color = Color.White,
                            style = MaterialTheme.typography.labelMedium,
                            maxLines = 1,
                        )
                    }
                }
            }
            if (usage != null) {
                val (used, total) = usage
                Row(
                    verticalAlignment = Alignment.Bottom,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        gb(used),
                        color = Color.White,
                        style =
                            if (compact) MaterialTheme.typography.bodyMedium
                            else MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        "GB / ${gb(total)} GB",
                        Modifier.padding(bottom = if (compact) 1.dp else 3.dp),
                        color = Color(0xFFE8EFFF),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                LinearProgressIndicator(
                    progress = { (used.toFloat() / total).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(0.50f),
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
            .heightIn(min = 56.dp)
            .padding(horizontal = 3.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        IconBadge(icon, MaterialTheme.colorScheme.primary)
        Text(
            name,
            Modifier.weight(1f),
            style = MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.outline)
    }
}

@Composable
internal fun RecentList(state: UiState, prefs: UiPrefs, actions: EntryActions) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
        if (state.recent.isEmpty()) {
            item {
                EmptyHint(
                    Icons.Rounded.FolderOpen,
                    stringResource(R.string.browse_recent_empty),
                    "",
                )
            }
        }
        entryList(state.recent, prefs, actions)
    }
}

@Composable
internal fun BrowseScreen(
    state: UiState,
    prefs: UiPrefs,
    actions: EntryActions,
    jump: (Int) -> Unit,
    shizuku: ShizukuStatus,
    onShizuku: () -> Unit,
    onGrantFolder: (Entry) -> Unit,
    onRetry: () -> Unit = {},
    appListDenied: Boolean = false,
    requestAppList: (() -> Unit)? = null,
) {
    val entries =
        remember(state.items, prefs.sort, prefs.foldersFirst, prefs.descending) {
            sortEntries(
                state.items.distinctBy { it.id },
                prefs.sort,
                prefs.foldersFirst,
                prefs.descending,
            )
        }
    val blocked =
        state.trail.lastOrNull()?.takeIf {
            !state.busy &&
                (state.access == Access.Blocked ||
                    entries.isEmpty() && shizuku != ShizukuStatus.Ready && it.restrictedFolder())
        }
    Column(Modifier.fillMaxSize()) {
        if (state.trail.size > 1) Trail(state.trail, jump)
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
            if (!state.busy && requestAppList != null) {
                item {
                    Button(
                        onClick = requestAppList,
                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                    ) {
                        Text(stringResource(if (appListDenied) R.string.app_list_settings else R.string.allow_app_list))
                    }
                }
            }
            if (blocked != null) {
                item {
                    if (shizuku == ShizukuStatus.Ready)
                        ShizukuRetryCard(onRetry) { onGrantFolder(blocked) }
                    else ShizukuGuideCard(shizuku, onShizuku) { onGrantFolder(blocked) }
                }
            }
            if (entries.isNotEmpty()) {
                item {
                    if (state.access == Access.Truncated)
                        ListCaption(stringResource(R.string.shizuku_truncated, entries.size))
                    if (state.access == Access.InstalledOnly)
                        ListCaption(stringResource(R.string.shizuku_installed_only))
                    ViewOptions(prefs)
                    ListCaption(
                        pluralStringResource(
                            R.plurals.browse_item_count,
                            entries.size,
                            entries.size,
                        )
                    )
                }
            }
            entryList(entries, prefs, actions)
            if (entries.isEmpty() && !state.busy && blocked == null) {
                item {
                    EmptyHint(
                        Icons.Rounded.FolderOpen,
                        stringResource(R.string.browse_folder_empty),
                        stringResource(R.string.browse_folder_empty_hint),
                    )
                }
            }
        }
    }
}

@Composable
private fun ListCaption(text: String) =
    Text(
        text,
        Modifier.padding(vertical = 6.dp),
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
    val unique =
        sortEntries(entries.distinctBy { it.id }, prefs.sort, prefs.foldersFirst, prefs.descending)
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
        if (unique.isEmpty()) item { EmptyHint(icon, emptyTitle, emptyText) }
        else
            item {
                ViewOptions(prefs)
                ListCaption(
                    pluralStringResource(R.plurals.browse_item_count, unique.size, unique.size)
                )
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
    val active = selected?.takeIf { it in tags }
    Column(Modifier.fillMaxSize()) {
        if (tags.isNotEmpty()) {
            Row(
                Modifier.fillMaxWidth()
                    .horizontalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                FilterChip(
                    active == null,
                    { onSelect(null) },
                    { Text(stringResource(R.string.browse_all)) },
                )
                tags.forEach { tag -> FilterChip(active == tag, { onSelect(tag) }, { Text(tag) }) }
            }
        }
        SavedScreen(
            tagged.filter { active == null || active in it.tagList() },
            prefs,
            actions,
            Icons.Rounded.Sell,
            stringResource(R.string.browse_tags_empty),
            stringResource(R.string.browse_tags_empty_hint),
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
    allFiles: Boolean = true,
    onPermission: () -> Unit = {},
) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    val results =
        remember(
            state.items,
            state.catalog,
            state.indexed,
            state.saved,
            query,
            prefs.sort,
            prefs.foldersFirst,
            prefs.descending,
        ) {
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
                    prefs.descending,
                )
        }
    Column(Modifier.fillMaxSize().imePadding()) {
        OutlinedTextField(
            value = query,
            onValueChange = onQuery,
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp).focusRequester(focus),
            placeholder = { Text(stringResource(R.string.browse_search_placeholder)) },
            leadingIcon = { Icon(Icons.Rounded.Search, null) },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQuery("") }) {
                        Icon(Icons.Rounded.Close, stringResource(R.string.browse_search_clear))
                    }
                }
            },
            singleLine = true,
            shape = RoundedCornerShape(26.dp),
        )
        LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
            item {
                ViewOptions(prefs)
                if (!allFiles) {
                    OutlinedButton(
                        onClick = onPermission,
                        modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    ) {
                        Text(stringResource(R.string.perm_guide_open_guide))
                    }
                }
                if (state.loadingCatalog) LinearProgressIndicator(Modifier.fillMaxWidth())
            }
            if (query.isNotBlank() && results.isEmpty()) {
                item {
                    EmptyHint(
                        Icons.Rounded.Search,
                        stringResource(R.string.browse_search_empty),
                        stringResource(R.string.browse_search_empty_hint),
                    )
                }
            }
            entryList(results, prefs, actions)
        }
    }
}

/** 參照桌面版 4 分頁分層設定：一般 / AI / 資料 / 進階；主介面的長提醒統一收折在「進階」。 */
@OptIn(ExperimentalLayoutApi::class, ExperimentalMaterial3Api::class)
@Composable
internal fun SettingsScreen(
    prefs: UiPrefs,
    allFiles: Boolean,
    aiSettingsOpen: Boolean,
    onAi: () -> Unit,
    onPermission: () -> Unit,
    shizuku: ShizukuStatus,
    onShizuku: () -> Unit,
    onClearIndex: () -> Unit,
    onReplayTour: () -> Unit,
) {
    var tab by rememberSaveable { mutableIntStateOf(0) }
    var confirmClear by remember { mutableStateOf(false) }
    var showNotices by rememberSaveable { mutableStateOf(false) }
    val context = LocalContext.current

    if (confirmClear) {
        AlertDialog(
            onDismissRequest = { confirmClear = false },
            title = { Text(stringResource(R.string.browse_clear_history_title)) },
            text = { Text(stringResource(R.string.browse_clear_history_text)) },
            confirmButton = {
                TextButton(
                    onClick = {
                        confirmClear = false
                        onClearIndex()
                    }
                ) {
                    Text(stringResource(R.string.browse_clear))
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmClear = false }) {
                    Text(stringResource(R.string.browse_cancel))
                }
            },
        )
    }

    val tabs =
        listOf(
            R.string.settings_tab_general,
            R.string.settings_tab_ai,
            R.string.settings_tab_data,
            R.string.settings_tab_advanced,
        )

    Column(Modifier.fillMaxSize()) {
        PrimaryTabRow(selectedTabIndex = tab) {
            tabs.forEachIndexed { index, titleRes ->
                Tab(
                    selected = tab == index,
                    onClick = { tab = index },
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                ) {
                    Text(
                        stringResource(titleRes),
                        Modifier.padding(vertical = 14.dp),
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
        Column(
            Modifier.fillMaxWidth()
                .weight(1f)
                .verticalScroll(key(tab) { rememberScrollState() })
                .padding(horizontal = 16.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (tab) {
                0 -> {
                    SettingsCard("語言 · Language") { LanguageSettings() }
                    SettingsCard(stringResource(R.string.browse_appearance)) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            listOf(
                                    "system" to R.string.browse_theme_system,
                                    "light" to R.string.browse_theme_light,
                                    "dark" to R.string.browse_theme_dark,
                                )
                                .forEach { (value, labelRes) ->
                                    FilterChip(
                                        selected = prefs.theme == value,
                                        onClick = { prefs.theme = value },
                                        label = {
                                            Text(
                                                stringResource(labelRes),
                                                maxLines = 1,
                                                overflow = TextOverflow.Ellipsis,
                                            )
                                        },
                                    )
                                }
                        }
                    }
                    SettingsCard(stringResource(R.string.settings_mode)) {
                        SwitchRow(stringResource(R.string.friendly_mode_friendly), prefs.friendly) {
                            prefs.friendly = it
                        }
                        if (prefs.friendly) {
                            OutlinedButton(
                                onClick = onReplayTour,
                                modifier = Modifier.fillMaxWidth().padding(bottom = 4.dp),
                            ) {
                                Text(stringResource(R.string.friendly_setting_replay_guide))
                            }
                        }
                        SwitchRow(
                            stringResource(R.string.friendly_setting_aliases),
                            prefs.aliases,
                        ) {
                            prefs.aliases = it
                        }
                        if (prefs.aliases) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                FilterChip(
                                    selected = !prefs.simplifiedAliases,
                                    onClick = { prefs.simplifiedAliases = false },
                                    label = { Text("繁體中文") },
                                )
                                FilterChip(
                                    selected = prefs.simplifiedAliases,
                                    onClick = { prefs.simplifiedAliases = true },
                                    label = { Text("简体中文") },
                                )
                            }
                        }
                    }
                    SettingsCard(stringResource(R.string.browse_list_content)) {
                        SwitchRow(stringResource(R.string.browse_show_intro), prefs.intro) {
                            prefs.intro = it
                        }
                        SwitchRow(stringResource(R.string.browse_show_notes), prefs.notes) {
                            prefs.notes = it
                        }
                        SwitchRow(
                            stringResource(R.string.friendly_setting_thumbnails),
                            prefs.thumbnails,
                        ) {
                            prefs.thumbnails = it
                        }
                    }
                }
                1 -> {
                    val active = remember(aiSettingsOpen) { AiStore(context).active() }
                    SettingsCard(stringResource(R.string.settings_ai_service)) {
                        Text(
                            if (active != null)
                                stringResource(
                                    R.string.settings_ai_active,
                                    active.name,
                                    active.model,
                                )
                            else stringResource(R.string.settings_ai_none),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        Button(
                            onClick = onAi,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        ) {
                            Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.settings_ai_manage))
                        }
                    }
                    SettingsCard(stringResource(R.string.batch_level_title)) {
                        ChoiceRow(stringResource(R.string.batch_level_1), prefs.aiLevel == 1) {
                            prefs.aiLevel = 1
                        }
                        ChoiceRow(stringResource(R.string.batch_level_2), prefs.aiLevel == 2) {
                            prefs.aiLevel = 2
                        }
                        ChoiceRow(stringResource(R.string.batch_level_3), prefs.aiLevel == 3) {
                            prefs.aiLevel = 3
                        }
                        if (prefs.aiLevel == 3) {
                            Text(
                                stringResource(R.string.batch_level_lines),
                                Modifier.padding(top = 6.dp, bottom = 4.dp),
                                style = MaterialTheme.typography.labelLarge,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                listOf(3, 5, 10).forEach { count ->
                                    FilterChip(
                                        selected = prefs.previewLines == count,
                                        onClick = { prefs.previewLines = count },
                                        label = {
                                            Text(
                                                stringResource(
                                                    R.string.batch_level_lines_choice,
                                                    count,
                                                )
                                            )
                                        },
                                    )
                                }
                            }
                        }
                    }
                    SettingsCard(stringResource(R.string.browse_list_content)) {
                        SwitchRow(stringResource(R.string.browse_ai_first), prefs.aiFirst) {
                            prefs.aiFirst = it
                        }
                    }
                }
                2 -> {
                    SettingsCard(stringResource(R.string.nav_backup_and_restore)) {
                        BackupSettings()
                    }
                    SettingsCard(stringResource(R.string.browse_history)) {
                        SwitchRow(
                            stringResource(R.string.friendly_setting_recent),
                            prefs.recentEnabled,
                        ) {
                            prefs.recentEnabled = it
                        }
                        OutlinedButton(
                            onClick = { confirmClear = true },
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Icon(Icons.Rounded.DeleteSweep, null, Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.browse_clear_history))
                        }
                    }
                    SettingsCard(stringResource(R.string.settings_rules_title)) {
                        Text(
                            stringResource(R.string.browse_knowledge_credit) +
                                "\nhttps://github.com/jason87216/dirtome\nCC BY 4.0",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                3 -> {
                    SettingsCard(stringResource(R.string.browse_safety_lights)) {
                        ChoiceRow(
                            stringResource(R.string.browse_lights_colored),
                            prefs.lights == "colored",
                        ) {
                            prefs.lights = "colored"
                        }
                        ChoiceRow(
                            stringResource(R.string.browse_lights_warning),
                            prefs.lights == "warning",
                        ) {
                            prefs.lights = "warning"
                        }
                        ChoiceRow(
                            stringResource(R.string.browse_lights_all),
                            prefs.lights == "all",
                        ) {
                            prefs.lights = "all"
                        }
                        ChoiceRow(
                            stringResource(R.string.browse_lights_none),
                            prefs.lights == "none",
                        ) {
                            prefs.lights = "none"
                        }
                    }
                    SettingsCard(stringResource(R.string.browse_file_access)) {
                        Text(
                            stringResource(
                                if (allFiles) R.string.settings_permission_granted
                                else R.string.settings_permission_limited
                            ),
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            onClick = onPermission,
                            modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                        ) {
                            Icon(Icons.Rounded.FolderOpen, null, Modifier.size(18.dp))
                            Spacer(Modifier.size(8.dp))
                            Text(stringResource(R.string.browse_set_file_access))
                        }
                    }
                    SettingsCard(stringResource(R.string.shizuku_settings_title)) {
                        Text(
                            stringResource(shizukuLabel(shizuku)),
                            style = MaterialTheme.typography.titleSmall,
                        )
                        Spacer(Modifier.size(4.dp))
                        ShizukuStep(shizuku, onShizuku)
                    }
                    SettingsCard(stringResource(R.string.browse_file_actions)) {
                        SwitchRow(
                            stringResource(R.string.browse_allow_trash),
                            prefs.allowTrash,
                            prefs::setTrash,
                        )
                        if (prefs.allowTrash) {
                            SwitchRow(
                                stringResource(R.string.browse_allow_erase),
                                prefs.allowErase,
                                prefs::setErase,
                            )
                        }
                    }
                    SettingsCard(
                        title = stringResource(R.string.settings_notices_title),
                        action =
                            stringResource(
                                if (showNotices) R.string.settings_notices_collapse
                                else R.string.settings_notices_expand
                            ),
                        onAction = { showNotices = !showNotices },
                    ) {
                        if (showNotices) {
                            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Notice(R.string.settings_ai_service, R.string.settings_notice_ai)
                                Notice(
                                    R.string.nav_backup_and_restore,
                                    R.string.nav_plain_json_includes_paths_notes,
                                )
                                Notice(R.string.browse_history, R.string.browse_history_hint)
                                Notice(R.string.assistant_tab_filter, R.string.assistant_local_hint)
                                Notice(R.string.browse_file_actions, R.string.browse_delete_scope)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun Notice(@StringRes title: Int, @StringRes text: Int) = Column {
    Text(stringResource(title), style = MaterialTheme.typography.labelLarge)
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

@Composable
private fun SettingsCard(
    title: String,
    action: String? = null,
    onAction: () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(horizontal = 16.dp, vertical = 12.dp)) {
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text(
                    title,
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f).semantics { heading() },
                )
                if (action != null) {
                    TextButton(onClick = onAction) { Text(action) }
                }
            }
            Spacer(Modifier.size(4.dp))
            content()
        }
    }
}

@Composable
private fun SwitchRow(label: String, checked: Boolean, onChange: (Boolean) -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(label, Modifier.weight(1f))
        Switch(checked, onCheckedChange = null)
    }
}

@Composable
internal fun ChoiceRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 44.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        RadioButton(selected, onClick = null)
        Text(label)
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
                IconButton(onClick = onClose) {
                    Icon(Icons.Rounded.Close, stringResource(R.string.browse_close))
                }
            }

            Text(entry.pathText(), style = MaterialTheme.typography.bodySmall)
            SectionHeading(stringResource(R.string.browse_notes_and_tags))
            OutlinedTextField(
                value = note,
                onValueChange = onNote,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.browse_note_field)) },
                placeholder = { Text(stringResource(R.string.browse_note_placeholder)) },
                minLines = 3,
                shape = RoundedCornerShape(14.dp),
            )
            Spacer(Modifier.size(10.dp))
            OutlinedTextField(
                value = tags,
                onValueChange = onTags,
                modifier = Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.browse_tags_field)) },
                placeholder = { Text(stringResource(R.string.browse_tags_placeholder)) },
                singleLine = true,
                shape = RoundedCornerShape(14.dp),
            )
            Button(
                onClick = onSave,
                enabled = note != entry.note || tags != entry.tags,
                modifier = Modifier.fillMaxWidth().padding(top = 12.dp).heightIn(min = 50.dp),
            ) {
                Text(stringResource(R.string.browse_save))
            }

            SectionHeading(stringResource(R.string.browse_intro))
            Text(entry.description.ifBlank { stringResource(R.string.browse_intro_empty) })
            if (entry.ai.isNotBlank()) {
                SectionHeading(
                    stringResource(R.string.browse_ai_intro) +
                        " · " +
                        stringResource(R.string.assistant_ai_badge)
                )
                Text(entry.ai)
            }

            SectionHeading(stringResource(R.string.browse_safety_info))
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                LightDot(entry.light)
                Text(
                    when (entry.light) {
                        "red" -> stringResource(R.string.browse_safety_red)
                        "yellow" -> stringResource(R.string.browse_safety_yellow)
                        "green" -> stringResource(R.string.browse_safety_green)
                        else -> stringResource(R.string.browse_safety_unknown)
                    }
                )
            }

            Row(
                Modifier.fillMaxWidth().padding(top = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                OutlinedButton(onAskAi, Modifier.weight(1f)) {
                    Icon(Icons.Rounded.AutoAwesome, null, Modifier.size(18.dp))
                    Text("  " + stringResource(R.string.browse_ask_ai))
                }
                OutlinedButton(onOpen, Modifier.weight(1f)) { Text(entry.openLabel()) }
            }
            if (note == entry.note && tags == entry.tags) media()
        }
    }
}
