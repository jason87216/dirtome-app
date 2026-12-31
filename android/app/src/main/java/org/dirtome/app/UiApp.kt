package org.dirtome.app

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.Settings as SystemSettings
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewmodel.compose.viewModel
import kotlinx.coroutines.launch

internal enum class Screen(val title: String) {
    Home("DirTome"),
    Browse("瀏覽"),
    Favorites("我的收藏"),
    Notes("我的備註"),
    Tags("標籤"),
    Search("搜尋"),
    Settings("設定"),
}

/** 導覽與編輯草稿放在這裡，旋轉螢幕時才不會遺失。 */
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
    var openAfterGrant by mutableStateOf(false)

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

    fun startAsk(item: Entry) {
        prompt = org.dirtome.core.promptFor(item.name)
        askingAi = true
    }

    fun finishAsk() {
        prompt = ""
        askingAi = false
    }

    var shared by mutableStateOf<String?>(null)
    var batch by mutableStateOf(false)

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
            permission.uri to name.ifBlank { "已選擇的儲存空間" }
        }

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun DirTomeApp(prefs: UiPrefs) {
    val context = LocalContext.current
    val vm: AppViewModel = viewModel()
    val nav: UiNav = viewModel()
    val state by vm.state.collectAsState()
    val scope = rememberCoroutineScope()
    val drawer = rememberDrawerState(DrawerValue.Closed)
    val snackbar = remember { SnackbarHostState() }
    var folders by remember { mutableStateOf(grantedFolders(context)) }

    fun showMessage(text: String) {
        scope.launch { snackbar.showSnackbar(text) }
    }

    fun openFolder(uri: Uri) {
        vm.openTree(uri)
        nav.opened = true
        nav.go(Screen.Browse)
    }

    fun openInternal() {
        if (Environment.isExternalStorageManager()) {
            vm.openInternal()
            nav.opened = true
            nav.go(Screen.Browse)
        } else {
            nav.openAfterGrant = true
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
                if (!kept) showMessage("這個資料夾下次需要重新選擇")
            }
        }

    val permissionPage =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            if (nav.openAfterGrant) {
                nav.openAfterGrant = false
                if (Environment.isExternalStorageManager()) openInternal()
                else showMessage("尚未開啟權限，你仍可改為選擇單一資料夾")
            }
        }

    fun pickFolder() {
        runCatching { folderPicker.launch(null) }.onFailure { showMessage("這台裝置無法開啟資料夾選擇畫面") }
    }

    fun openPermissionPage() {
        val appPage =
            Intent(
                SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
                Uri.fromParts("package", context.packageName, null),
            )
        runCatching { permissionPage.launch(appPage) }
            .recoverCatching {
                permissionPage.launch(
                    Intent(SystemSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)
                )
            }
            .onFailure {
                nav.openAfterGrant = false
                showMessage("無法開啟權限設定，請改為選擇單一資料夾")
            }
    }

    fun enter(entry: Entry) {
        if (state.busy) return
        nav.selected = null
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
                    showMessage("這個位置的項目類型已變更，請先把原本的備註移到新位置。")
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

    ModalNavigationDrawer(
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
                                state.title.ifBlank { nav.screen.title }
                            else nav.screen.title,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    },
                    navigationIcon = {
                        if (nav.screen == Screen.Home) {
                            IconButton(onClick = { scope.launch { drawer.open() } }) {
                                Icon(Icons.Rounded.Menu, "選單")
                            }
                        } else {
                            IconButton(onClick = ::goBack) {
                                Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回")
                            }
                        }
                    },
                    actions = {
                        if (nav.screen == Screen.Browse && state.items.isNotEmpty()) {
                            TextButton(enabled = !state.busy, onClick = { nav.batch = true }) {
                                Text("批次")
                            }
                        }
                        if (nav.screen == Screen.Home) {
                            IconButton(onClick = { nav.aiSettings = true }) {
                                Icon(Icons.Rounded.AutoAwesome, "AI 設定")
                            }
                        }
                        if (nav.screen != Screen.Search && nav.screen != Screen.Home) {
                            IconButton(onClick = { nav.go(Screen.Search) }) {
                                Icon(Icons.Rounded.Search, "搜尋")
                            }
                        }
                        if (nav.screen != Screen.Settings) {
                            IconButton(onClick = { nav.go(Screen.Settings) }) {
                                Icon(Icons.Rounded.Settings, "設定")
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
                            onInternal = ::openInternal,
                            onPickFolder = ::pickFolder,
                            onFolder = ::openFolder,
                        )
                    Screen.Browse -> BrowseScreen(state, prefs, actions)
                    Screen.Favorites ->
                        SavedScreen(
                            state.saved.filter { it.favorite },
                            prefs,
                            actions,
                            Icons.Rounded.Star,
                            "還沒有收藏",
                            "點項目右側的星星，就會出現在這裡。",
                        )
                    Screen.Notes ->
                        SavedScreen(
                            state.saved.filter { it.note.isNotBlank() },
                            prefs,
                            actions,
                            Icons.Rounded.EditNote,
                            "還沒有備註",
                            "點檔案或資料夾的圖示，就能寫下備註。",
                        )
                    Screen.Tags ->
                        TagsScreen(state.saved, nav.tag, { nav.tag = it }, prefs, actions)
                    Screen.Search ->
                        SearchScreen(state, nav.query, { nav.query = it }, prefs, actions)
                    Screen.Settings ->
                        SettingsScreen(
                            onClearIndex = vm::clearIndex,
                            prefs = prefs,
                            onAi = { nav.aiSettings = true },
                            onPermission = {
                                nav.openAfterGrant = false
                                nav.permissionDialog = true
                            },
                        )
                }
            }
        }
    }

    if (nav.batch) {
        FullPage(onBack = { nav.batch = false }) {
            BatchPage(state.items, vm::saveAll) { nav.batch = false }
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
            onAskAi = { nav.startAsk(selected) },
            media = {
                if (nav.screen == Screen.Browse && selected in state.items) {
                    Rebind(selected, state) { old ->
                        vm.rebind(old, selected) { ok ->
                            if (ok) nav.selected = null
                            else
                                android.widget.Toast.makeText(
                                        context,
                                        "紀錄未移動，請確認是否已有同名紀錄",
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
                                "儲存失敗，已保留草稿",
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
                onSave = { answer ->
                    val updated = (nav.selected ?: selected).copy(ai = answer)
                    vm.save(selected, updated) { ok ->
                        if (ok && nav.selected == selected) {
                            nav.selected = updated
                            nav.finishAsk()
                        } else if (!ok)
                            android.widget.Toast.makeText(
                                    context,
                                    "無法保存回答，請重試",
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
            title = { Text("放棄還沒儲存的修改？") },
            confirmButton = {
                TextButton({
                    nav.discard = false
                    nav.selected = null
                }) {
                    Text("放棄修改")
                }
            },
            dismissButton = { TextButton({ nav.discard = false }) { Text("繼續編輯") } },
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
                                "回答尚未儲存，請重試",
                                android.widget.Toast.LENGTH_LONG,
                            )
                            .show()
                }
            }
        }
    }
    if (nav.permissionDialog) {
        val granted = Environment.isExternalStorageManager()
        AlertDialog(
            onDismissRequest = {
                nav.permissionDialog = false
                nav.openAfterGrant = false
            },
            title = { Text(if (granted) "已可瀏覽內部儲存空間" else "要瀏覽整個內部儲存空間嗎？") },
            text = {
                Text(
                    if (granted) "你可以隨時到系統設定關閉「所有檔案」權限。"
                    else "這需要在系統設定開啟「所有檔案」權限。預設只用來瀏覽。刪除功能需要另外開啟。\n\n" + "不想開啟的話，也可以只選擇一個資料夾。"
                )
            },
            confirmButton = {
                TextButton(
                    onClick = {
                        nav.permissionDialog = false
                        openPermissionPage()
                    }
                ) {
                    Text("前往系統設定")
                }
            },
            dismissButton = {
                TextButton(
                    onClick = {
                        nav.permissionDialog = false
                        nav.openAfterGrant = false
                        if (!granted) pickFolder()
                    }
                ) {
                    Text(if (granted) "關閉" else "選擇資料夾")
                }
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

    ModalDrawerSheet(Modifier.verticalScroll(rememberScrollState())) {
        Text(
            "DirTome",
            Modifier.padding(horizontal = 28.dp, vertical = 22.dp),
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.Bold,
            color = MaterialTheme.colorScheme.primary,
        )
        Item("首頁", Icons.Rounded.Home, DrawerAction.Go(Screen.Home))
        Item("內部儲存空間", Icons.Rounded.PhoneAndroid, DrawerAction.Internal)
        Item("選擇資料夾", Icons.Rounded.CreateNewFolder, DrawerAction.Pick)
        HorizontalDivider(Modifier.padding(horizontal = 28.dp, vertical = 10.dp))
        Item("我的收藏", Icons.Rounded.Star, DrawerAction.Go(Screen.Favorites))
        Item("我的備註", Icons.Rounded.EditNote, DrawerAction.Go(Screen.Notes))
        Item("標籤", Icons.Rounded.Sell, DrawerAction.Go(Screen.Tags))
        HorizontalDivider(Modifier.padding(horizontal = 28.dp, vertical = 10.dp))
        Item("AI 設定", Icons.Rounded.AutoAwesome, DrawerAction.Ai)
        Item("設定", Icons.Rounded.Settings, DrawerAction.Go(Screen.Settings))
    }
}
