package org.dirtome.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.net.URL
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.dirtome.core.Entry

private const val QUESTION_LIMIT = 8_000
private const val ANSWER_LIMIT = 20_000
private const val FIRST_RESULTS = 5

/** 預設問題。只會帶入使用者選的 App 名稱與檔案類型，不含任何檔案資料。 */
private enum class Preset(@StringRes val label: Int, @StringRes val template: Int) {
    Where(R.string.assistant_preset_where, R.string.assistant_question_where),
    Missing(R.string.assistant_preset_missing, R.string.assistant_question_missing),
    Organize(R.string.assistant_preset_organize, R.string.assistant_question_organize);

    @Composable
    fun question(app: String?, type: String): String =
        stringResource(
            template,
            if (app == null) type else stringResource(R.string.assistant_target, app, type),
        )
}

/** 按下預覽當下的服務與文字；確認後送出的就是這一份。 */
private class PendingQuestion(val profile: AiProfile, val text: String)

/**
 * 獨立 AI 助理頁。開啟、輸入和搜尋都只在本機進行，只有在送出預覽按下確認才會連線。
 *
 * @param apps 項目識別碼對應的 App 顯示名稱，沒有來源的項目不需列入。
 * @param loading 系統索引仍在載入，此時結果可能不完整，不會顯示找不到。
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun AssistantPage(
    entries: List<Entry>,
    apps: Map<String, String>,
    actions: EntryActions,
    onSettings: () -> Unit,
    onClose: () -> Unit,
    loading: Boolean = false,
) {
    val context = LocalContext.current
    val store = remember { AiStore(context) }
    val scope = rememberCoroutineScope()

    var app by rememberSaveable { mutableStateOf<String?>(null) }
    var type by rememberSaveable { mutableStateOf<Category?>(null) }
    var keyword by rememberSaveable { mutableStateOf("") }
    var preset by rememberSaveable { mutableStateOf(Preset.Where) }
    // null 代表沿用預設問題，會跟著 App 和類型更新；改過的文字不會被覆蓋。
    var custom by remember { mutableStateOf<String?>(null) }
    var answer by remember { mutableStateOf("") }
    var showAll by rememberSaveable { mutableStateOf(false) }

    var pickingApp by remember { mutableStateOf(false) }
    var pickingType by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PendingQuestion?>(null) }
    var needsService by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf("") }

    val typeLabel = type?.localizedLabel()
    val question =
        custom ?: preset.question(app, typeLabel ?: stringResource(R.string.assistant_files))
    val results =
        remember(entries, apps, app, type, keyword) {
            findLocally(entries, apps, app, type, keyword)
        }
    // 有些項目查不到來源，選了 App 卻沒有任何對應時，不能當成檔案不存在。
    val appConfirmed =
        remember(entries, apps, app) {
            app == null || entries.any { apps[it.id].equals(app, ignoreCase = true) }
        }

    fun stop() {
        asking?.cancel()
        asking = null
    }

    fun preview() {
        message = ""
        // 每次重新讀取，從設定頁回來後才會使用最新的服務。
        val profile = store.active()
        needsService = profile == null
        if (profile != null) pending = PendingQuestion(profile, question)
    }

    fun send(request: PendingQuestion) {
        stop()
        answer = ""
        message = ""
        lateinit var job: Job
        job =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val result = AiClient.submitPreview(request.profile, request.text)
                    if (result.length > ANSWER_LIMIT)
                        throw AiError(context.getString(R.string.ai_answer_too_long))
                    answer = result
                } catch (e: AiError) {
                    message = e.message.orEmpty()
                } finally {
                    if (asking === job) asking = null
                }
            }
        asking = job
        job.start()
    }

    BackHandler {
        stop()
        onClose()
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton({
                    stop()
                    onClose()
                }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.ai_back))
                }
                Text(
                    stringResource(R.string.assistant_title),
                    Modifier.weight(1f).padding(start = 4.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
                IconButton(onSettings) {
                    Icon(Icons.Rounded.Settings, stringResource(R.string.ai_settings))
                }
            }
            LazyColumn(
                Modifier.fillMaxWidth().weight(1f),
                contentPadding = PaddingValues(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                item(key = "filters") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.assistant_find_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            val any = stringResource(R.string.assistant_any)
                            PickChip(
                                stringResource(R.string.assistant_app_filter, app ?: any),
                                stringResource(R.string.assistant_change_app),
                            ) {
                                pickingApp = true
                            }
                            PickChip(
                                stringResource(R.string.assistant_type_filter, typeLabel ?: any),
                                stringResource(R.string.assistant_change_type),
                            ) {
                                pickingType = true
                            }
                        }
                        OutlinedTextField(
                            keyword,
                            {
                                keyword = it
                                showAll = false
                            },
                            Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.assistant_keyword)) },
                            singleLine = true,
                        )
                    }
                }
                item(key = "local") {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            stringResource(R.string.assistant_local_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        Text(
                            stringResource(R.string.assistant_local_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        val selectedApp = app
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            if (loading) {
                                CircularProgressIndicator(Modifier.padding(end = 12.dp).size(20.dp))
                            }
                            Text(
                                when {
                                    loading && results.isEmpty() ->
                                        stringResource(R.string.assistant_loading)
                                    loading ->
                                        stringResource(
                                            R.string.assistant_loading_found,
                                            results.size,
                                        )
                                    results.isNotEmpty() ->
                                        stringResource(R.string.assistant_found, results.size)
                                    selectedApp != null && !appConfirmed ->
                                        stringResource(
                                            R.string.assistant_app_unconfirmed,
                                            selectedApp,
                                        )
                                    entries.isEmpty() -> stringResource(R.string.assistant_empty)
                                    else -> stringResource(R.string.assistant_no_match)
                                },
                                Modifier.weight(1f).semantics { liveRegion = LiveRegionMode.Polite },
                            )
                        }
                        if (!loading && selectedApp != null && results.isEmpty()) {
                            TextButton({
                                app = null
                                showAll = false
                            }) {
                                Text(stringResource(R.string.assistant_clear_app))
                            }
                        }
                    }
                }
                items(
                    if (showAll) results else results.take(FIRST_RESULTS),
                    key = { "entry:${it.id}" },
                ) { entry ->
                    ResultRow(entry, apps[entry.id]) {
                        if (entry.directory) actions.open(entry) else actions.details(entry)
                    }
                }
                if (results.size > FIRST_RESULTS) {
                    item(key = "more") {
                        TextButton({ showAll = !showAll }) {
                            Text(
                                if (showAll) stringResource(R.string.assistant_collapse)
                                else stringResource(R.string.assistant_show_all, results.size)
                            )
                        }
                    }
                }
                item(key = "question") {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text(
                            stringResource(R.string.assistant_ask_title),
                            style = MaterialTheme.typography.titleMedium,
                        )
                        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Preset.entries.forEach { choice ->
                                FilterChip(
                                    custom == null && preset == choice,
                                    {
                                        preset = choice
                                        custom = null
                                    },
                                    { Text(stringResource(choice.label)) },
                                    // 改過的文字要先按「恢復預設問題」，避免誤觸後遺失。
                                    enabled = custom == null,
                                )
                            }
                        }
                        OutlinedTextField(
                            question,
                            {
                                if (it.length <= QUESTION_LIMIT) custom = it
                                else
                                    message =
                                        context.getString(
                                            R.string.assistant_question_too_long,
                                            QUESTION_LIMIT,
                                        )
                            },
                            Modifier.fillMaxWidth(),
                            label = { Text(stringResource(R.string.assistant_question_label)) },
                            minLines = 3,
                            maxLines = 9,
                        )
                        if (custom != null) {
                            TextButton({ custom = null }) {
                                Text(stringResource(R.string.assistant_restore))
                            }
                        }
                        Text(
                            stringResource(R.string.assistant_question_hint),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(
                            {
                                val clipboard =
                                    context.getSystemService(Context.CLIPBOARD_SERVICE)
                                        as ClipboardManager
                                clipboard.setPrimaryClip(ClipData.newPlainText("DirTome", question))
                                message = context.getString(R.string.assistant_copied)
                            },
                            Modifier.fillMaxWidth(),
                            enabled = question.isNotBlank(),
                        ) {
                            Text(stringResource(R.string.assistant_copy))
                        }
                        if (asking == null) {
                            Button(
                                ::preview,
                                Modifier.fillMaxWidth(),
                                enabled = question.isNotBlank(),
                            ) {
                                Text(stringResource(R.string.assistant_ask))
                            }
                            Text(
                                stringResource(R.string.assistant_ask_hint),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                CircularProgressIndicator(Modifier.size(24.dp))
                                Text(
                                    stringResource(R.string.ai_waiting),
                                    Modifier.weight(1f).padding(start = 12.dp),
                                )
                                TextButton({
                                    stop()
                                    message = context.getString(R.string.assistant_stopped)
                                }) {
                                    Text(stringResource(R.string.ai_cancel))
                                }
                            }
                        }
                        if (message.isNotEmpty()) {
                            Text(message, Modifier.semantics { liveRegion = LiveRegionMode.Polite })
                        }
                    }
                }
                if (answer.isNotEmpty()) {
                    item(key = "answer") {
                        Card(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text(
                                    stringResource(R.string.assistant_answer_title),
                                    style = MaterialTheme.typography.titleMedium,
                                )
                                Text(
                                    stringResource(R.string.assistant_answer_hint),
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                SelectionContainer { Text(answer) }
                            }
                        }
                    }
                }
            }
        }
    }

    if (pickingApp) {
        val known =
            remember(entries, apps) {
                entries
                    .mapNotNull { apps[it.id] }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .sortedWith(String.CASE_INSENSITIVE_ORDER)
            }
        AppPicker(known, app, loading, { pickingApp = false }) {
            app = it
            showAll = false
            pickingApp = false
        }
    }
    if (pickingType) {
        AlertDialog(
            onDismissRequest = { pickingType = false },
            title = { Text(stringResource(R.string.assistant_pick_type)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    // 「下載」是位置而不是檔案類型，無法用來篩選。
                    (listOf<Category?>(null) + Category.entries.filter { it != Category.Downloads })
                        .forEach { choice ->
                            PickRow(
                                choice?.localizedLabel() ?: stringResource(R.string.assistant_any),
                                choice == type,
                            ) {
                                type = choice
                                showAll = false
                                pickingType = false
                            }
                        }
                }
            },
            confirmButton = {
                TextButton({ pickingType = false }) { Text(stringResource(R.string.ai_cancel)) }
            },
        )
    }
    if (needsService) {
        AlertDialog(
            onDismissRequest = { needsService = false },
            title = { Text(stringResource(R.string.assistant_no_service_title)) },
            text = { Text(stringResource(R.string.assistant_no_service_text)) },
            confirmButton = {
                TextButton({
                    needsService = false
                    onSettings()
                }) {
                    Text(stringResource(R.string.assistant_go_settings))
                }
            },
            dismissButton = {
                TextButton({ needsService = false }) {
                    Text(stringResource(R.string.assistant_not_now))
                }
            },
        )
    }
    pending?.let { request ->
        SendPreview(request, { pending = null }) {
            pending = null
            send(request)
        }
    }
}

/** 只比對已載入的項目，不讀取檔案，也不連網。 */
private fun findLocally(
    entries: List<Entry>,
    apps: Map<String, String>,
    app: String?,
    type: Category?,
    keyword: String,
): List<Entry> {
    val words = keyword.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
    val found =
        entries.filter { entry ->
            (app == null || apps[entry.id].equals(app, ignoreCase = true)) &&
                (type == null || type.matches(entry)) &&
                (words.isEmpty() ||
                    listOf(
                            entry.name,
                            entry.note,
                            entry.tags,
                            entry.description,
                            entry.ai,
                            entry.pathText(),
                        )
                        .joinToString("\n")
                        .let { text -> words.all { text.contains(it, ignoreCase = true) } })
        }
    return sortEntries(found.distinctBy { it.id }, "name", false)
}

@Composable
private fun PickChip(label: String, action: String, onClick: () -> Unit) =
    AssistChip(
        onClick = onClick,
        label = { Text(label, maxLines = 1, overflow = TextOverflow.Ellipsis) },
        trailingIcon = { Icon(Icons.Rounded.ArrowDropDown, action) },
    )

@Composable
private fun ResultRow(entry: Entry, app: String?, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .clickable(
                onClickLabel =
                    if (entry.directory) stringResource(R.string.assistant_open_folder)
                    else stringResource(R.string.assistant_view_details),
                role = Role.Button,
                onClick = onClick,
            )
            .heightIn(min = 52.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        EntryIcon(entry)
        Column(Modifier.weight(1f)) {
            Text(entry.name, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val place = entry.pathText().substringBeforeLast('/', "")
            val detail =
                listOfNotNull(
                        app?.let { stringResource(R.string.assistant_maybe_from, it) },
                        place.ifBlank { null },
                    )
                    .joinToString(" · ")
            if (detail.isNotEmpty()) {
                Text(
                    detail,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun PickRow(label: String, selected: Boolean, onClick: () -> Unit) {
    Row(
        Modifier.fillMaxWidth()
            .selectable(selected, role = Role.RadioButton, onClick = onClick)
            .heightIn(min = 48.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        RadioButton(selected, null)
        Text(label, Modifier.padding(start = 12.dp))
    }
}

@Composable
private fun AppPicker(
    known: List<String>,
    selected: String?,
    loading: Boolean,
    onDismiss: () -> Unit,
    onPick: (String?) -> Unit,
) {
    var search by remember { mutableStateOf("") }
    val typed = search.trim()
    val shown = known.filter { it.contains(typed, ignoreCase = true) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.assistant_pick_app)) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    search,
                    { if (it.length <= 60) search = it },
                    Modifier.fillMaxWidth(),
                    label = { Text(stringResource(R.string.assistant_search_app)) },
                    singleLine = true,
                )
                if (loading) Text(stringResource(R.string.assistant_loading))
                else if (known.isEmpty()) Text(stringResource(R.string.assistant_no_known_apps))
                LazyColumn(Modifier.heightIn(max = 320.dp)) {
                    if (typed.isEmpty()) {
                        item {
                            PickRow(stringResource(R.string.assistant_any), selected == null) {
                                onPick(null)
                            }
                        }
                    } else if (known.none { it.equals(typed, ignoreCase = true) }) {
                        item {
                            PickRow(stringResource(R.string.assistant_use_name, typed), false) {
                                onPick(typed)
                            }
                        }
                    }
                    items(shown) { name -> PickRow(name, name == selected) { onPick(name) } }
                }
            }
        },
        confirmButton = { TextButton(onDismiss) { Text(stringResource(R.string.ai_cancel)) } },
    )
}

@Composable
private fun SendPreview(request: PendingQuestion, onDismiss: () -> Unit, onSend: () -> Unit) {
    val profile = request.profile
    val host = runCatching { URL(profile.url).authority }.getOrNull() ?: profile.url
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.assistant_confirm_title)) },
        text = {
            Column(
                Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Text(stringResource(R.string.assistant_send_to, profile.name, host, profile.model))
                Text(stringResource(R.string.assistant_usage, request.text.length))
                Text(
                    stringResource(R.string.assistant_content),
                    style = MaterialTheme.typography.titleSmall,
                )
                SelectionContainer { Text(request.text) }
            }
        },
        confirmButton = { TextButton(onSend) { Text(stringResource(R.string.assistant_send)) } },
        dismissButton = { TextButton(onDismiss) { Text(stringResource(R.string.assistant_edit)) } },
    )
}
