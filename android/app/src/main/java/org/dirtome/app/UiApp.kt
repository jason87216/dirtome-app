package org.dirtome.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.CreateNewFolder
import androidx.compose.material.icons.rounded.EditNote
import androidx.compose.material.icons.rounded.Home
import androidx.compose.material.icons.rounded.Menu
import androidx.compose.material.icons.rounded.PhoneAndroid
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material.icons.rounded.Sell
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material.icons.rounded.Star
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationDrawerItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch

internal enum class Screen(val title: Int) {
    Home(R.string.nav_home_title),
    Browse(R.string.nav_browse),
    Recent(R.string.nav_recently_opened),
    Favorites(R.string.nav_favorites),
    Notes(R.string.nav_notes),
    Tags(R.string.nav_tags),
    Search(R.string.nav_search),
    Settings(R.string.nav_settings),
}

/** 導覽與編輯草稿放在這裡，旋轉螢幕時才不會遺失。 */
internal enum class StorageTarget {
    Internal,
    Downloads,
}

internal class UiNav : ViewModel() {
    var stack by mutableStateOf(listOf(Screen.Home))
        private set

    var opened by mutableStateOf(false)
    var query by mutableStateOf("")
    var tag by mutableStateOf<String?>(null)
    var selected by mutableStateOf<Entry?>(null)
    var note by mutableStateOf("")
    var tags by mutableStateOf("")
    var askingAi by mutableStateOf(false)
    var aiSettings by mutableStateOf(false)
    var permissionDialog by mutableStateOf(false)
    var permissionRetry by mutableStateOf(false)
    var openAfterGrant by mutableStateOf<StorageTarget?>(null)
    var allFiles by mutableStateOf(false)
        private set

    fun refreshAccess() {
        allFiles = hasAllFilesAccess()
        if (allFiles) permissionRetry = false
    }

    val screen
        get() = stack.last()

    fun go(target: Screen) {
        stack =
            if (target == Screen.Home) listOf(Screen.Home)
            else stack.filter { it != target } + target
    }

    fun pop() {
        if (stack.size > 1) stack = stack.dropLast(1)
    }

    var discard by mutableStateOf(false)
    var prompt by mutableStateOf("")

    fun startAsk(item: Entry, question: String = org.dirtome.core.promptFor(item.name)) {
        prompt = question
        askingAi = true
    }

    fun finishAsk() {
        prompt = ""
        askingAi = false
    }

    var shared by mutableStateOf<String?>(null)
    var assistant by mutableStateOf(false)
    var assistantTab by mutableStateOf(0)
    var tourStep by mutableStateOf<Int?>(null)
    var resumed by mutableStateOf(0)

    fun openAssistant(tab: Int) {
        assistantTab = tab.coerceIn(0, 1)
        assistant = true
    }

    fun startTour() {
        go(Screen.Home)
        assistant = false
        batch = false
        aiSettings = false
        selected = null
        tourStep = 0
    }

    fun advanceTour() {
        tourStep = nextTourStep(tourStep)
    }

    fun skipTour() {
        tourStep = null
    }

    private var activeBatch: BatchSession? = null
    private var showingBatch by mutableStateOf(false)
    var batch: Boolean
        get() = showingBatch
        set(value) {
            if (!value) {
                activeBatch?.close()
                activeBatch = null
            }
            showingBatch = value
        }

    override fun onCleared() {
        activeBatch?.close()
    }

    fun batchSession(items: List<Entry>, canAsk: Boolean = true): BatchSession =
        activeBatch ?: BatchSession(items, canAsk = canAsk).also { activeBatch = it }

    fun dismissDraft(): Boolean {
        val item = selected ?: return true
        discard = note != item.note || tags != item.tags
        if (!discard) selected = null
        return !discard
    }

    fun committed(item: Entry, success: Boolean) {
        if (!success || selected?.id != item.id) return
        if (note.trim() == item.note && tags.trim() == item.tags) selected = null
        else selected = item
    }

    fun select(entry: Entry) {
        selected = entry
        note = entry.note
        tags = entry.tags
    }
}

/** 列出仍有讀取授權的資料夾，名稱取自系統提供的識別碼。 */
private fun grantedFolders(context: Context): List<Pair<Uri, String>> =
    context.contentResolver.persistedUriPermissions
        .filter { it.isReadPermission && DocumentsContract.isTreeUri(it.uri) }
        .sortedByDescending { it.persistedTime }
        .map { permission ->
            val id =
                runCatching { DocumentsContract.getTreeDocumentId(permission.uri) }.getOrDefault("")
            val name = id.substringAfter(':', "").trimEnd('/').substringAfterLast('/')
            permission.uri to name.ifBlank { context.getString(R.string.nav_selected_storage) }
        }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DirTomeApp(prefs: UiPrefs) {
    if (prefs.onboarding) {
        WelcomePage(prefs) { startTour ->
            prefs.tourPending = startTour
            prefs.onboarding = false
        }
        return
    }
    val context = LocalContext.current
    var aliases by remember { mutableStateOf(Aliases()) }
    LaunchedEffect(prefs.aliases, prefs.simplifiedAliases) {
        if (prefs.aliases)
            aliases =
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                    readAliases(context, prefs.simplifiedAliases)
                }
    }
    androidx.compose.runtime.CompositionLocalProvider(LocalAliases provides aliases) {
        MainPages(prefs)
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun MainPages(prefs: UiPrefs) {
    val context = LocalContext.current
    val vm: AppViewModel = viewModel()
    val nav: UiNav = viewModel()
    val state by vm.state.collectAsState()
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val snackbar = remember { SnackbarHostState() }
    var folders by remember { mutableStateOf(grantedFolders(context)) }
    val tourTargets = remember { mutableStateMapOf<TourTarget, Rect>() }

    LaunchedEffect(prefs.tourPending, prefs.friendly) {
        if (prefs.tourPending) {
            prefs.tourPending = false
            if (prefs.friendly) nav.startTour()
        }
    }

    val needIndex = nav.assistant || nav.screen == Screen.Search || prefs.homeCategory != null
    LaunchedEffect(nav.allFiles, nav.resumed, needIndex) {
        folders = grantedFolders(context)
        vm.refreshCatalog(nav.allFiles && needIndex)
    }
    val container = state.trail.lastOrNull()?.takeIf {
        nav.screen == Screen.Browse && it.restrictedFolder() &&
            isAppContainerDir(it.id.removePrefix("file:"), android.os.Environment.getExternalStorageDirectory().absolutePath) &&
            (state.access == Access.Blocked || state.access == Access.InstalledOnly || state.items.isEmpty())
    }
    var denied by remember(container) { mutableStateOf(false) }
    var refreshPermission by remember { mutableStateOf(0) }
    val needsPermission = remember(container, nav.resumed, refreshPermission) {
        container != null && needsAppListPermission(context)
    }
    var awaitedAppList by remember(container) { mutableStateOf(false) }
    LaunchedEffect(container, needsPermission, state.busy) {
        if (container != null && needsPermission) awaitedAppList = true
        else if (container != null && awaitedAppList && !state.busy) {
            awaitedAppList = false
            vm.reload()
        }
    }
    val appSettings = rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
        refreshPermission++
        if (container != null) vm.reload()
    }
    val appPermission = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
        denied = !it
        refreshPermission++
        if (container != null && it) vm.reload()
    }

    val checkedShizuku = rememberShizukuStatus(nav.resumed)
    val shizuku = checkedShizuku ?: ShizukuStatus.NotInstalled
    LaunchedEffect(checkedShizuku, nav.screen, state.busy, state.awaitsShizuku) {
        if (checkedShizuku != null) vm.shizukuChanged(checkedShizuku, nav.screen == Screen.Browse)
    }
    LaunchedEffect(prefs.recentEnabled) { vm.trackRecent = prefs.recentEnabled }

    fun showMessage(text: String) {
        scope.launch { snackbar.showSnackbar(text) }
    }

    fun openFolder(uri: Uri) {
        vm.openTree(uri)
        nav.assistant = false
        nav.opened = true
        nav.go(Screen.Browse)
    }

    fun openInternal(target: StorageTarget = StorageTarget.Internal) {
        if (nav.allFiles) {
            vm.openInternal(target == StorageTarget.Downloads)
            nav.opened = true
            nav.go(Screen.Browse)
        } else {
            nav.openAfterGrant = target
            nav.permissionRetry = false
            nav.permissionDialog = true
        }
    }

    val folderPicker =
        rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
            if (uri != null) {
                // 只保留讀取權，不保存系統一併提供的寫入權。
                val kept =
                    runCatching {
                            context.contentResolver.takePersistableUriPermission(
                                uri,
                                Intent.FLAG_GRANT_READ_URI_PERMISSION,
                            )
                        }
                        .isSuccess
                folders = grantedFolders(context)
                openFolder(uri)
                if (!kept)
                    showMessage(context.getString(R.string.nav_select_this_folder_again_next))
            }
        }

    /** 從任一個系統設定頁返回：已授權就接續原本要開的位置，否則回到引導。 */
    fun afterPermissionReturn() {
        nav.refreshAccess()
        val target = nav.openAfterGrant
        if (nav.allFiles) {
            nav.openAfterGrant = null
            nav.permissionRetry = false
            nav.permissionDialog = false
            if (target != null) openInternal(target)
        } else {
            nav.permissionRetry = true
            nav.permissionDialog = true
        }
    }

    val permissionPage =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            afterPermissionReturn()
        }

    val appInfoPage =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            afterPermissionReturn()
        }

    fun pickFolder(start: Uri? = null) {
        runCatching { folderPicker.launch(start) }
            .onFailure { showMessage(context.getString(R.string.nav_this_device_cannot_open_the)) }
    }

    fun advanceShizuku() {
        scope.launch {
            if (!ShizukuBridge.advance(context))
                showMessage(context.getString(R.string.shizuku_open_failed))
        }
    }

    fun openPermissionPage() {
        runCatching { permissionPage.launch(allFilesAccessIntent(context.packageName)) }
            .recoverCatching { permissionPage.launch(allFilesFallbackIntent()) }
            .onFailure {
                nav.openAfterGrant = null
                showMessage(context.getString(R.string.nav_cannot_open_permissions_try_selecting))
            }
    }

    fun openAppInfoPage() {
        runCatching { appInfoPage.launch(appDetailsIntent(context.packageName)) }
            .onFailure {
                nav.openAfterGrant = null
                showMessage(context.getString(R.string.perm_guide_app_info_failed))
            }
    }

    fun enter(entry: Entry) {
        if (state.busy) return
        nav.selected = null
        if (!entry.directory) {
            scope.launch {
                try {
                    viewFile(context, entry)
                    vm.opened(entry)
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (_: Exception) {
                    android.widget.Toast.makeText(
                            context,
                            context.getString(R.string.nav_cannot_open_this_file_check),
                            android.widget.Toast.LENGTH_LONG,
                        )
                        .show()
                }
            }
            return
        }
        nav.assistant = false
        vm.enter(entry)
        nav.opened = true
        nav.go(Screen.Browse)
    }

    fun goBack() {
        if (nav.screen == Screen.Browse && !state.atRoot) {
            if (!state.busy) vm.back()
        } else {
            nav.pop()
        }
    }

    val actions =
        EntryActions(
            details = { entry ->
                if (state.saved.any { it.id == entry.id && it.directory != entry.directory }) {
                    showMessage(context.getString(R.string.nav_the_item_type_changed_move))
                } else nav.select(entry)
            },
            open = ::enter,
            favorite = { vm.save(it, it.copy(favorite = !it.favorite)) },
        )

    LaunchedEffect(state.error) {
        state.error?.let {
            snackbar.showSnackbar(it)
            vm.clearError()
        }
    }

    BackHandler(enabled = nav.screen != Screen.Home) { goBack() }
    BackHandler(enabled = drawer.isOpen) { scope.launch { drawer.close() } }

    val tourStep =
        nav.tourStep?.takeIf {
            nav.screen == Screen.Home &&
                prefs.homeCategory == null &&
                !nav.assistant &&
                !nav.batch &&
                !nav.aiSettings &&
                !nav.permissionDialog &&
                nav.shared == null &&
                nav.selected == null
        }

    ModalNavigationDrawer(
        // 導覽時底下的首頁只供觀看，螢幕報讀只會讀到導覽內容。
        modifier = if (tourStep != null) Modifier.clearAndSetSemantics {} else Modifier,
        drawerState = drawer,
        gesturesEnabled = drawer.isOpen || nav.screen == Screen.Home,
        drawerContent = {
            AppDrawer(nav.screen) { action ->
                scope.launch { drawer.close() }
                when (action) {
                    is DrawerAction.Go -> nav.go(action.screen)
                    DrawerAction.Internal -> openInternal()
                    DrawerAction.Pick -> pickFolder()
                    DrawerAction.Ai -> nav.aiSettings = true
                }
            }
        },
    ) {
        Scaffold(
            topBar = {
                TopAppBar(
                    title = {
                        Text(
                            if (nav.screen == Screen.Browse)
                                state.title.ifBlank { context.getString(nav.screen.title) }
                            else context.getString(nav.screen.title),
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        if (nav.screen == Screen.Home) {
                            IconButton(
                                onClick = { scope.launch { drawer.open() } },
                                modifier =
                                    Modifier.onGloballyPositioned {
                                        tourTargets[TourTarget.Menu] = it.boundsInRoot()
                                    },
                            ) {
                                Icon(Icons.Rounded.Menu, context.getString(R.string.nav_menu))
                            }
                        } else {
                            IconButton(onClick = ::goBack) {
                                Icon(
                                    Icons.AutoMirrored.Rounded.ArrowBack,
                                    context.getString(R.string.nav_back),
                                )
                            }
                        }
                    },
                    actions = {
                        if (nav.screen == Screen.Browse && state.items.isNotEmpty()) {
                            TextButton(enabled = !state.busy, onClick = { nav.batch = true }) {
                                Text(context.getString(R.string.nav_batch))
                            }
                        }
                        if (nav.screen == Screen.Home) {
                            TextButton(
                                onClick = { nav.openAssistant(1) },
                                modifier =
                                    Modifier.onGloballyPositioned {
                                        tourTargets[TourTarget.Assistant] = it.boundsInRoot()
                                    },
                            ) {
                                Icon(
                                    Icons.Rounded.AutoAwesome,
                                    if (prefs.friendly) null
                                    else context.getString(R.string.nav_ai_assistant),
                                )
                                if (prefs.friendly)
                                    Text(" AI", style = MaterialTheme.typography.titleMedium)
                            }
                        }
                        if (nav.screen != Screen.Search && nav.screen != Screen.Home) {
                            IconButton(onClick = { nav.go(Screen.Search) }) {
                                Icon(Icons.Rounded.Search, context.getString(R.string.nav_search))
                            }
                        }
                        if (nav.screen != Screen.Settings) {
                            IconButton(onClick = { nav.go(Screen.Settings) }) {
                                Icon(
                                    Icons.Rounded.Settings,
                                    context.getString(R.string.nav_settings),
                                )
                            }
                        }
                    },
                )
            },
            snackbarHost = { SnackbarHost(snackbar) },
        ) { padding ->
            Box(Modifier.fillMaxSize().padding(padding)) {
                when (nav.screen) {
                    Screen.Home ->
                        HomeScreen(
                            state = state,
                            prefs = prefs,
                            actions = actions,
                            folders = folders,
                            canContinue = nav.opened,
                            onGo = nav::go,
                            onFindByApp = { nav.openAssistant(0) },
                            onInternal = { openInternal() },
                            onDownloads = { openInternal(StorageTarget.Downloads) },
                            allFiles = nav.allFiles,
                            onPickFolder = { pickFolder() },
                            onFolder = ::openFolder,
                            onTourTarget = { target, rect -> tourTargets[target] = rect },
                        )
                    Screen.Browse ->
                        BrowseScreen(
                            state,
                            prefs,
                            actions,
                            vm::jump,
                            shizuku,
                            ::advanceShizuku,
                            { pickFolder(folderHint(it)) },
                            { vm.reload() },
                            appListDenied = denied,
                            requestAppList = if (!needsPermission) null else ({
                                if (!denied) appPermission.launch(APP_LIST_PERMISSION)
                                else appSettings.launch(
                                    Intent(android.provider.Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
                                        Uri.parse("package:${context.packageName}"))
                                )
                            }),
                        )
                    Screen.Recent -> RecentList(state, prefs, actions)
                    Screen.Favorites ->
                        SavedScreen(
                            state.saved.filter { it.favorite },
                            prefs,
                            actions,
                            Icons.Rounded.Star,
                            context.getString(R.string.nav_no_favorites_yet),
                            context.getString(R.string.nav_tap_the_star_next_to),
                        )
                    Screen.Notes ->
                        SavedScreen(
                            state.saved.filter { it.note.isNotBlank() },
                            prefs,
                            actions,
                            Icons.Rounded.EditNote,
                            context.getString(R.string.nav_no_notes_yet),
                            context.getString(R.string.nav_tap_a_file_or_folder),
                        )
                    Screen.Tags ->
                        TagsScreen(state.saved, nav.tag, { nav.tag = it }, prefs, actions)
                    Screen.Search ->
                        SearchScreen(
                            state = state,
                            query = nav.query,
                            onQuery = { nav.query = it },
                            prefs = prefs,
                            actions = actions,
                            allFiles = nav.allFiles,
                            onPermission = {
                                nav.openAfterGrant = null
                                nav.permissionRetry = false
                                nav.permissionDialog = true
                            },
                        )
                    Screen.Settings ->
                        SettingsScreen(
                            prefs = prefs,
                            allFiles = nav.allFiles,
                            aiSettingsOpen = nav.aiSettings,
                            onAi = { nav.aiSettings = true },
                            onPermission = {
                                nav.openAfterGrant = null
                                nav.permissionRetry = false
                                nav.permissionDialog = true
                            },
                            shizuku = shizuku,
                            onShizuku = ::advanceShizuku,
                            onClearIndex = vm::clearIndex,
                            onReplayTour = {
                                prefs.homeCategory = null
                                nav.startTour()
                            },
                        )
                }
            }
        }
    }

    if (tourStep != null) {
        HomeTourOverlay(
            step = tourStep,
            targets = tourTargets,
            speak = prefs.friendly,
            onAdvance = nav::advanceTour,
            onSkip = nav::skipTour,
        )
    }

    if (nav.assistant) {
        FullPage(onBack = { nav.assistant = false }) {
            AssistantPage(
                entries =
                    remember(state.items, state.saved, state.indexed, state.catalog) {
                        knownEntries(state)
                    },
                apps =
                    remember(state.apps, state.items, state.indexed, state.saved) {
                        knownSources(state)
                    },
                actions = actions,
                initialTab = nav.assistantTab,
                allFiles = nav.allFiles,
                onPermission = {
                    nav.openAfterGrant = null
                    nav.permissionRetry = false
                    nav.permissionDialog = true
                },
                onSettings = { nav.aiSettings = true },
                onClose = { nav.assistant = false },
                loading = state.loadingCatalog,
            )
        }
    }
    if (nav.batch) {
        FullPage(onBack = { nav.batch = false }) {
            val ordered =
                remember(state.items, prefs.sort, prefs.foldersFirst, prefs.descending) {
                    sortEntries(state.items, prefs.sort, prefs.foldersFirst, prefs.descending)
                }
            BatchPage(
                nav.batchSession(ordered, canAsk = state.access != Access.InstalledOnly),
                ordered,
                vm::saveAll,
                prefs,
                // 這份清單等於手機裝了哪些 App，不提供整批詢問或匯出。
                canAsk = state.access != Access.InstalledOnly,
            ) {
                nav.batch = false
            }
        }
    }
    val selected = nav.selected
    if (selected != null && !nav.askingAi) {
        DetailSheet(
            entry = selected,
            note = nav.note,
            tags = nav.tags,
            onNote = { nav.note = it },
            onTags = { nav.tags = it },
            onFavorite = {
                val updated = selected.copy(favorite = !selected.favorite)
                vm.save(selected, updated) { ok ->
                    if (ok && nav.selected == selected) nav.selected = updated
                }
            },
            onOpen = { if (nav.dismissDraft()) enter(selected) },
            onAskAi = { nav.startAsk(selected, itemQuestion(context, selected.name)) },
            media = {
                if (nav.screen == Screen.Browse && selected in state.items) {
                    Rebind(selected, state) { old ->
                        vm.rebind(old, selected) { ok ->
                            if (ok) nav.selected = null
                            else
                                android.widget.Toast.makeText(
                                        context,
                                        context.getString(
                                            R.string.nav_could_not_move_records_check
                                        ),
                                        android.widget.Toast.LENGTH_LONG,
                                    )
                                    .show()
                        }
                    }
                    MediaActions(selected, prefs, vm::mediaVerdict) {
                        nav.selected = null
                        vm.reload()
                    }
                }
            },
            onSave = {
                val updated = selected.copy(note = nav.note.trim(), tags = nav.tags.trim())
                vm.save(selected, updated) { ok ->
                    nav.committed(updated, ok)
                    if (!ok)
                        android.widget.Toast.makeText(
                                context,
                                context.getString(R.string.nav_save_failed_your_draft_is),
                                android.widget.Toast.LENGTH_LONG,
                            )
                            .show()
                }
            },
            onClose = { nav.dismissDraft() },
        )
    }

    if (selected != null && nav.askingAi) {
        FullPage(onBack = { nav.finishAsk() }) {
            AskAi(
                // 個人備註與標籤不得混入用途詢問，只留在本機的 selected。
                draft = nav,
                entry = selected.copy(note = "", tags = ""),
                previewLines = prefs.previewLines,
                onSave = { answer ->
                    val updated = (nav.selected ?: selected).copy(ai = answer)
                    vm.save(selected, updated) { ok ->
                        if (ok && nav.selected == selected) {
                            nav.selected = updated
                            nav.finishAsk()
                        } else if (!ok)
                            android.widget.Toast.makeText(
                                    context,
                                    context.getString(R.string.nav_cannot_save_the_answer_try),
                                    android.widget.Toast.LENGTH_LONG,
                                )
                                .show()
                    }
                },
                onClose = { nav.finishAsk() },
            )
        }
    }

    if (nav.aiSettings) {
        FullPage(onBack = { nav.aiSettings = false }) {
            AiSettings(onClose = { nav.aiSettings = false })
        }
    }

    if (nav.discard) {
        AlertDialog(
            onDismissRequest = { nav.discard = false },
            title = { Text(context.getString(R.string.nav_discard_unsaved_changes)) },
            confirmButton = {
                TextButton({
                    nav.discard = false
                    nav.selected = null
                }) {
                    Text(context.getString(R.string.nav_discard))
                }
            },
            dismissButton = {
                TextButton({ nav.discard = false }) {
                    Text(context.getString(R.string.nav_keep_editing))
                }
            },
        )
    }
    nav.shared?.let { answer ->
        FullPage(onBack = { nav.shared = null }) {
            ImportAnswer(answer, state, { nav.shared = null }) { target ->
                val updated = target.copy(ai = answer)
                vm.save(target, updated) { ok ->
                    if (ok) {
                        if (nav.selected?.id == target.id) {
                            nav.selected = nav.selected?.copy(ai = answer)
                            nav.finishAsk()
                        }
                        nav.shared = null
                    } else
                        android.widget.Toast.makeText(
                                context,
                                context.getString(R.string.nav_answer_not_saved_try_again),
                                android.widget.Toast.LENGTH_LONG,
                            )
                            .show()
                }
            }
        }
    }
    if (nav.permissionDialog) {
        PermissionGuideDialog(
            granted = nav.allFiles,
            retryAfterReturn = nav.permissionRetry,
            openAfterGrant = nav.openAfterGrant,
            onOpenAllFiles = {
                nav.permissionDialog = false
                openPermissionPage()
            },
            onOpenAppInfo = {
                nav.permissionDialog = false
                openAppInfoPage()
            },
            onPickFolder = {
                nav.permissionDialog = false
                nav.openAfterGrant = null
                nav.permissionRetry = false
                pickFolder()
            },
            onDismiss = {
                nav.permissionDialog = false
                nav.openAfterGrant = null
                nav.permissionRetry = false
            },
        )
    }
}

@Composable
private fun FullPage(onBack: () -> Unit, content: @Composable () -> Unit) {
    BackHandler(onBack = onBack)
    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.safeDrawing)) { content() }
    }
}

private sealed interface DrawerAction {
    data class Go(val screen: Screen) : DrawerAction

    data object Internal : DrawerAction

    data object Pick : DrawerAction

    data object Ai : DrawerAction
}

@Composable
private fun AppDrawer(current: Screen, onAction: (DrawerAction) -> Unit) {
    @Composable
    fun Item(label: String, icon: ImageVector, action: DrawerAction) =
        NavigationDrawerItem(
            label = { Text(label) },
            icon = { Icon(icon, null) },
            selected = action is DrawerAction.Go && action.screen == current,
            onClick = { onAction(action) },
            modifier = Modifier.padding(horizontal = 12.dp),
        )

    val context = LocalContext.current
    ModalDrawerSheet(Modifier.fillMaxHeight()) {
        Column(Modifier.verticalScroll(rememberScrollState())) {
            Text(
                "DirTome",
                Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
                style = MaterialTheme.typography.headlineSmall,
                fontWeight = FontWeight.Bold,
                color = MaterialTheme.colorScheme.primary,
            )
            Item(
                context.getString(R.string.nav_home),
                Icons.Rounded.Home,
                DrawerAction.Go(Screen.Home),
            )
            Item(
                context.getString(R.string.nav_internal_storage),
                Icons.Rounded.PhoneAndroid,
                DrawerAction.Internal,
            )
            Item(
                context.getString(R.string.nav_select_folder),
                Icons.Rounded.CreateNewFolder,
                DrawerAction.Pick,
            )
            HorizontalDivider(Modifier.padding(horizontal = 28.dp, vertical = 10.dp))
            Item(
                context.getString(R.string.nav_favorites),
                Icons.Rounded.Star,
                DrawerAction.Go(Screen.Favorites),
            )
            Item(
                context.getString(R.string.nav_notes),
                Icons.Rounded.EditNote,
                DrawerAction.Go(Screen.Notes),
            )
            Item(
                context.getString(R.string.nav_tags),
                Icons.Rounded.Sell,
                DrawerAction.Go(Screen.Tags),
            )
            HorizontalDivider(Modifier.padding(horizontal = 28.dp, vertical = 10.dp))
            Item(
                context.getString(R.string.nav_ai_settings),
                Icons.Rounded.AutoAwesome,
                DrawerAction.Ai,
            )
            Item(
                context.getString(R.string.nav_settings),
                Icons.Rounded.Settings,
                DrawerAction.Go(Screen.Settings),
            )
        }
    }
}
