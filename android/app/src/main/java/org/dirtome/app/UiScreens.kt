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
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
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
    onAssistant: () -> Unit,
    hasService: Boolean,
    onInternal: () -> Unit,
    onDownloads: () -> Unit,
    allFiles: Boolean,
    onPickFolder: () -> Unit,
    onFolder: (Uri) -> Unit,
) {
    val selected = Category.entries.firstOrNull { it.name == prefs.homeCategory }
    val homeScroll = rememberLazyListState()
    if (selected != null) {
        CategoryList(selected, state, prefs, actions, allFiles, onInternal) {
            prefs.homeCategory = null
        }
        return
    }
    val favorites = state.saved.filter { it.favorite }.distinctBy { it.id }
    val noted = state.saved.filter { it.note.isNotBlank() }.distinctBy { it.id }
    LazyColumn(Modifier.fillMaxSize(), state = homeScroll, contentPadding = pagePadding) {
        if (prefs.friendly && hasService)
            item {
                Button(onAssistant, Modifier.fillMaxWidth().heightIn(min = 64.dp)) {
                    Icon(Icons.Rounded.AutoAwesome, null)
                    Text(
                        "  " + stringResource(R.string.assistant_title),
                        style = MaterialTheme.typography.titleLarge,
                    )
                }
            }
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
                Text(stringResource(R.string.browse_search_home), color = color)
            }
        }
        if (!prefs.friendly) item { StorageCard(onInternal) }
        item {
            PlaceRow(
                stringResource(R.string.browse_find_received),
                Icons.Rounded.Search,
                prefs.friendly,
                onAssistant,
            )
            if (prefs.recentEnabled)
                PlaceRow(
                    stringResource(R.string.browse_recent_places),
                    Icons.Rounded.FolderOpen,
                    prefs.friendly,
                ) {
                    onGo(Screen.Recent)
                }
            if (prefs.friendly) {
                PlaceRow(
                    stringResource(R.string.browse_downloaded_items),
                    Icons.Rounded.Folder,
                    onDownloads,
                )
                PlaceRow(
                    stringResource(R.string.browse_browse_phone),
                    Icons.Rounded.FolderOpen,
                    onInternal,
                )
            }
        }
        if (!allFiles) {
            item {
                ListCaption(stringResource(R.string.browse_permission_hint))
                PlaceRow(
                    stringResource(R.string.browse_set_file_access),
                    Icons.Rounded.FolderOpen,
                    onInternal,
                )
            }
        }
        item {
            SectionHeading(stringResource(R.string.browse_categories))
            CategoryGrid(prefs.friendly) {
                if (it == Category.Downloads) onDownloads() else prefs.homeCategory = it.name
            }
            ListCaption(stringResource(R.string.browse_categories_hint))
        }
        if (favorites.isNotEmpty()) {
            item {
                SectionHeading(
                    stringResource(R.string.browse_my_favorites),
                    stringResource(R.string.browse_view_all),
                ) {
                    onGo(Screen.Favorites)
                }
            }
            items(favorites.take(3), key = { "fav:${it.id}" }) { ActionRow(it, prefs, actions) }
        }
        if (noted.isNotEmpty()) {
            item {
                SectionHeading(
                    stringResource(R.string.browse_my_notes),
                    stringResource(R.string.browse_view_all),
                ) {
                    onGo(Screen.Notes)
                }
            }
            items(noted.take(3), key = { "note:${it.id}" }) { ActionRow(it, prefs, actions) }
        }
        if (canContinue) {
            item {
                SectionHeading(stringResource(R.string.browse_continue_browsing))
                PlaceRow(
                    state.title.ifBlank { stringResource(R.string.browse_last_folder) },
                    Icons.Rounded.FolderOpen,
                ) {
                    onGo(Screen.Browse)
                }
            }
        }
        item {
            SectionHeading(
                stringResource(R.string.browse_chosen_folders),
                stringResource(R.string.browse_add),
                onPickFolder,
            )
        }
        if (folders.isEmpty()) {
            item {
                PlaceRow(
                    stringResource(R.string.browse_choose_first_folder),
                    Icons.Rounded.CreateNewFolder,
                    onPickFolder,
                )
            }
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
                Text(category.localizedLabel(), style = MaterialTheme.typography.titleLarge)
            }
            if (!allFiles) {
                ListCaption(stringResource(R.string.browse_known_only))
                TextButton(onInternal) { Text(stringResource(R.string.browse_set_permission)) }
            } else if (state.loadingCatalog) LinearProgressIndicator(Modifier.fillMaxWidth())
            else if (state.catalogError) ListCaption(stringResource(R.string.browse_index_error))
            else ListCaption(stringResource(R.string.browse_index_scope))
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
                Text(
                    stringResource(R.string.browse_internal_storage),
                    color = Color.White,
                    style = MaterialTheme.typography.titleMedium,
                )
                Icon(Icons.Rounded.ChevronRight, null, tint = Color.White)
            }
            if (usage == null) {
                Text(
                    stringResource(R.string.browse_browse_storage),
                    color = Color.White,
                    modifier = Modifier.padding(top = 8.dp),
                )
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
private fun PlaceRow(name: String, icon: ImageVector, onClick: () -> Unit) =
    PlaceRow(name, icon, false, onClick)

@Composable
private fun PlaceRow(name: String, icon: ImageVector, large: Boolean, onClick: () -> Unit) {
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
            style =
                if (large) MaterialTheme.typography.titleLarge
                else MaterialTheme.typography.bodyLarge,
            fontWeight = FontWeight.Medium,
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(Icons.Rounded.ChevronRight, null, tint = MaterialTheme.colorScheme.outline)
    }
}

@Composable
internal fun RecentList(state: UiState, prefs: UiPrefs, actions: EntryActions) {
    LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
        item { ListCaption(stringResource(R.string.browse_recent_hint)) }
        if (state.recent.isEmpty()) item { Text(stringResource(R.string.browse_recent_empty)) }
        entryList(state.recent, prefs, actions)
    }
}

@Composable
internal fun BrowseScreen(
    state: UiState,
    prefs: UiPrefs,
    actions: EntryActions,
    jump: (Int) -> Unit,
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
    Column(Modifier.fillMaxSize()) {
        if (state.trail.size > 1) Trail(state.trail, jump)
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        LazyColumn(Modifier.fillMaxSize(), contentPadding = pagePadding) {
            if (entries.isNotEmpty()) {
                item {
                    ViewOptions(prefs)
                    ListCaption(
                        pluralStringResource(
                            R.plurals.browse_item_count_hint,
                            entries.size,
                            entries.size,
                        )
                    )
                }
            }
            entryList(entries, prefs, actions)
            if (entries.isEmpty() && !state.busy) {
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
                if (state.loadingCatalog) LinearProgressIndicator(Modifier.fillMaxWidth())
                ListCaption(stringResource(R.string.browse_search_scope))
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
    Column(
        Modifier.fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 16.dp)
            .padding(bottom = 28.dp)
    ) {
        LanguageSettings()
        FriendlySettings(prefs) { prefs.onboarding = true }
        BackupSettings()
        SectionHeading(stringResource(R.string.browse_appearance))
        ChoiceRow(stringResource(R.string.browse_theme_system), prefs.theme == "system") {
            prefs.theme = "system"
        }
        ChoiceRow(stringResource(R.string.browse_theme_light), prefs.theme == "light") {
            prefs.theme = "light"
        }
        ChoiceRow(stringResource(R.string.browse_theme_dark), prefs.theme == "dark") {
            prefs.theme = "dark"
        }

        SectionHeading(stringResource(R.string.browse_list_content))
        SwitchRow(stringResource(R.string.browse_show_intro), prefs.intro) { prefs.intro = it }
        SwitchRow(stringResource(R.string.browse_ai_first), prefs.aiFirst) { prefs.aiFirst = it }
        SwitchRow(stringResource(R.string.browse_show_notes), prefs.notes) { prefs.notes = it }

        SectionHeading(stringResource(R.string.browse_safety_lights))
        ChoiceRow(stringResource(R.string.browse_lights_colored), prefs.lights == "colored") {
            prefs.lights = "colored"
        }
        ChoiceRow(stringResource(R.string.browse_lights_warning), prefs.lights == "warning") {
            prefs.lights = "warning"
        }
        ChoiceRow(stringResource(R.string.browse_lights_all), prefs.lights == "all") {
            prefs.lights = "all"
        }
        ChoiceRow(stringResource(R.string.browse_lights_none), prefs.lights == "none") {
            prefs.lights = "none"
        }

        SectionHeading(stringResource(R.string.browse_features_permissions))
        PlaceRow(stringResource(R.string.browse_ai_settings), Icons.Rounded.AutoAwesome, onAi)
        PlaceRow(
            stringResource(R.string.browse_file_access),
            Icons.Rounded.FolderOpen,
            onPermission,
        )

        SectionHeading(stringResource(R.string.browse_history))
        PlaceRow(stringResource(R.string.browse_clear_history), Icons.Rounded.DeleteSweep) {
            confirmClear = true
        }
        ListCaption(stringResource(R.string.browse_history_hint))

        SectionHeading(stringResource(R.string.browse_file_actions))
        SwitchRow(stringResource(R.string.browse_allow_trash), prefs.allowTrash, prefs::setTrash)
        if (prefs.allowTrash)
            SwitchRow(
                stringResource(R.string.browse_allow_erase),
                prefs.allowErase,
                prefs::setErase,
            )
        InfoCard(stringResource(R.string.browse_delete_scope))
        InfoCard(
            stringResource(R.string.browse_knowledge_credit) +
                "\nhttps://github.com/jason87216/dirtome\nCC BY 4.0 · https://creativecommons.org/licenses/by/4.0/"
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
                SectionHeading(stringResource(R.string.browse_ai_intro))
                Text(entry.ai)
                Text(
                    stringResource(R.string.browse_ai_notice),
                    Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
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
