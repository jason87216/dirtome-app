package org.dirtome.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.ArrowDropDown
import androidx.compose.material.icons.rounded.Settings
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.Saver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import java.net.URL
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.dirtome.core.Entry

internal const val QUESTION_LIMIT = 8_000
private const val ANSWER_LIMIT = 20_000
private const val FIRST_RESULTS = 20

/** 條件找檔的篩選條件；只有按下「確定篩選」後才會套用。 */
internal data class LocalFilter(
    val app: String? = null,
    val type: Category? = null,
    val keyword: String = "",
)

internal class FilterSession {
    var draft by mutableStateOf(LocalFilter())
    var applied by mutableStateOf<LocalFilter?>(null)
        private set

    val hasAny: Boolean
        get() = draft != LocalFilter() || applied != null

    val isDirty: Boolean
        get() = applied == null || applied != draft

    fun confirm() {
        applied = draft
    }

    fun reset() {
        draft = LocalFilter()
        applied = null
    }

    companion object {
        private fun pack(filter: LocalFilter) =
            listOf(filter.app.orEmpty(), filter.type?.name.orEmpty(), filter.keyword)

        private fun unpack(values: List<String>) =
            LocalFilter(
                app = values[0].ifEmpty { null },
                type = Category.entries.firstOrNull { it.name == values[1] },
                keyword = values[2],
            )

        val Saver: Saver<FilterSession, List<String>> =
            Saver(
                save = { pack(it.draft) + it.applied?.let(::pack).orEmpty() },
                restore = { row ->
                    FilterSession().apply {
                        draft = unpack(row)
                        if (row.size > 3) applied = unpack(row.drop(3))
                    }
                },
            )
    }
}

/** 按下預覽當下的服務與文字；確認後送出的就是這一份。 */
private class PendingQuestion(val profile: AiProfile, val text: String)

/** 回答永遠跟著實際送出的問題，問題改了就不再顯示。 */
private class AnsweredQuestion(val question: String, val text: String)

/** 找不到檔案時改問 AI 的預填問題：只帶 App 與類型，自行輸入的關鍵字留在本機。 */
internal fun missingQuestion(context: Context, app: String?, typeLabel: String?): String =
    context
        .getString(R.string.assistant_question_missing, buildTargetLabel(context, app, typeLabel))
        .take(QUESTION_LIMIT)
        .dropLastWhile { it.isHighSurrogate() }

internal fun buildTargetLabel(context: Context, app: String?, typeLabel: String?): String {
    val files = typeLabel ?: context.getString(R.string.assistant_files)
    return if (app == null) files else context.getString(R.string.assistant_target, app, files)
}

/**
 * 篩選與 AI 提問頁：
 * - 頂部提供「AI 提問」開關：
 *     - 關閉時：純本機條件篩選，選好條件後按「確定篩選」才執行；找不到可一鍵切開 AI 詢問。
 *     - 開啟時：自由提問（不綁死下載頁或特定 App），也可點選快捷起手句或直接複製貼到其他 AI。
 */
@Composable
internal fun AssistantPage(
    entries: List<Entry>,
    apps: Map<String, String>,
    actions: EntryActions,
    initialTab: Int = 0,
    allFiles: Boolean = true,
    onPermission: () -> Unit = {},
    onSettings: () -> Unit,
    onClose: () -> Unit,
    loading: Boolean = false,
    ask: suspend (AiProfile, String) -> String = { profile, text ->
        AiClient.submitPreview(profile, text)
    },
) {
    val context = LocalContext.current
    val store = remember { AiStore(context) }
    val scope = rememberCoroutineScope()

    var aiOn by rememberSaveable(initialTab) { mutableStateOf(initialTab == 1) }
    val filter = rememberSaveable(saver = FilterSession.Saver) { FilterSession() }
    val focus = LocalFocusManager.current
    var showAll by rememberSaveable { mutableStateOf(false) }

    // 自由提問文字：直接開啟 AI 時保持空白可問任何事，不綁定下載或特定資料夾。
    var question by rememberSaveable { mutableStateOf("") }
    var answer by remember { mutableStateOf<AnsweredQuestion?>(null) }

    var pickingApp by remember { mutableStateOf(false) }
    var pickingType by remember { mutableStateOf(false) }
    var pending by remember { mutableStateOf<PendingQuestion?>(null) }
    var needsService by remember { mutableStateOf(false) }
    var asking by remember { mutableStateOf<Job?>(null) }
    var message by remember { mutableStateOf("") }

    val applied = filter.applied
    val results =
        remember(entries, apps, applied) {
            if (applied == null) emptyList()
            else findLocally(entries, apps, applied.app, applied.type, applied.keyword)
        }
    val appConfirmed =
        remember(entries, apps, applied?.app) {
            val selectedApp = applied?.app
            selectedApp == null ||
                entries.any { apps[it.id].equals(selectedApp, ignoreCase = true) }
        }

    val draftTypeLabel = filter.draft.type?.localizedLabel()

    fun stop() {
        asking?.cancel()
        asking = null
    }

    /** 問題或模式改變時，舊回答與還沒回來的詢問都不再適用。 */
    fun dropAnswer() {
        val waiting = asking != null
        stop()
        answer = null
        pending = null
        message = if (waiting) context.getString(R.string.assistant_stopped) else ""
    }

    fun changeQuestion(text: String) {
        if (text == question) return
        dropAnswer()
        question = text
    }

    fun preview() {
        message = ""
        val trimmed = question.trim()
        if (trimmed.isEmpty()) return
        val profile = store.active()
        needsService = profile == null
        if (profile != null) pending = PendingQuestion(profile, trimmed)
    }

    fun send(request: PendingQuestion) {
        stop()
        answer = null
        message = ""
        lateinit var job: Job
        job =
            scope.launch(start = CoroutineStart.LAZY) {
                try {
                    val result = ask(request.profile, request.text)
                    if (result.length > ANSWER_LIMIT)
                        throw AiError(context.getString(R.string.ai_answer_too_long))
                    if (asking === job) answer = AnsweredQuestion(request.text, result)
                } catch (e: AiError) {
                    if (asking === job) message = e.message.orEmpty()
                } finally {
                    if (asking === job) asking = null
                }
            }
        asking = job
        job.start()
    }

    fun runFilter() {
        focus.clearFocus()
        showAll = false
        filter.confirm()
    }

    BackHandler {
        stop()
        onClose()
    }

    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton({
                    stop()
                    onClose()
                }) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.ai_back))
                }
                Text(
                    stringResource(
                        if (aiOn) R.string.assistant_title else R.string.assistant_tab_filter
                    ),
                    Modifier.weight(1f).padding(start = 4.dp),
                    style = MaterialTheme.typography.titleLarge,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Row(
                    Modifier.clip(RoundedCornerShape(20.dp))
                        .toggleable(value = aiOn, role = Role.Switch) {
                            dropAnswer()
                            aiOn = it
                        }
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        stringResource(R.string.assistant_ai_toggle),
                        style = MaterialTheme.typography.labelLarge,
                    )
                    Switch(checked = aiOn, onCheckedChange = null)
                }
                if (aiOn) {
                    IconButton(onSettings) {
                        Icon(Icons.Rounded.Settings, stringResource(R.string.ai_settings))
                    }
                }
            }

            if (!aiOn) {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "filter_controls") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            if (!allFiles) {
                                OutlinedButton(
                                    onClick = onPermission,
                                    modifier = Modifier.fillMaxWidth(),
                                ) {
                                    Text(stringResource(R.string.perm_guide_open_guide))
                                }
                            }
                            FixedFilterPair(
                                app = filter.draft.app,
                                typeLabel = draftTypeLabel,
                                onPickApp = { pickingApp = true },
                                onPickType = { pickingType = true },
                            )
                            OutlinedTextField(
                                value = filter.draft.keyword,
                                onValueChange = { filter.draft = filter.draft.copy(keyword = it) },
                                modifier = Modifier.fillMaxWidth(),
                                label = { Text(stringResource(R.string.assistant_keyword)) },
                                singleLine = true,
                                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                                keyboardActions = KeyboardActions(onSearch = { runFilter() }),
                            )
                            Row(
                                Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Button(
                                    onClick = ::runFilter,
                                    modifier = Modifier.weight(1f).height(46.dp),
                                ) {
                                    Text(stringResource(R.string.assistant_confirm_filter))
                                }
                                if (filter.hasAny) {
                                    OutlinedButton(
                                        onClick = {
                                            filter.reset()
                                            showAll = false
                                        },
                                        modifier = Modifier.height(46.dp),
                                    ) {
                                        Text(stringResource(R.string.assistant_reset_filter))
                                    }
                                }
                            }
                        }
                    }

                    if (applied == null) {
                        if (loading) {
                            item(key = "ready") {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    CircularProgressIndicator(
                                        Modifier.padding(end = 10.dp).size(18.dp)
                                    )
                                    Text(
                                        stringResource(R.string.assistant_loading),
                                        style = MaterialTheme.typography.bodyMedium,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }
                    } else {
                        item(key = "status") {
                            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    if (loading) {
                                        CircularProgressIndicator(
                                            Modifier.padding(end = 10.dp).size(18.dp)
                                        )
                                    }
                                    val selectedApp = applied.app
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
                                                stringResource(
                                                    R.string.assistant_found,
                                                    results.size,
                                                )
                                            selectedApp != null && !appConfirmed ->
                                                stringResource(
                                                    R.string.assistant_app_unconfirmed,
                                                    selectedApp,
                                                )
                                            entries.isEmpty() ->
                                                stringResource(R.string.assistant_empty)
                                            else -> stringResource(R.string.assistant_no_match)
                                        },
                                        Modifier.weight(1f).semantics {
                                            liveRegion = LiveRegionMode.Polite
                                        },
                                    )
                                }
                                if (!loading && results.isEmpty()) {
                                    val appliedTypeLabel = applied.type?.localizedLabel()
                                    OutlinedButton(
                                        onClick = {
                                            dropAnswer()
                                            question =
                                                missingQuestion(
                                                    context,
                                                    applied.app,
                                                    appliedTypeLabel,
                                                )
                                            aiOn = true
                                        },
                                        modifier = Modifier.fillMaxWidth(),
                                    ) {
                                        Text(stringResource(R.string.assistant_ask_ai_instead))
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
                                        else
                                            stringResource(
                                                R.string.assistant_show_all,
                                                results.size,
                                            )
                                    )
                                }
                            }
                        }
                    }
                }
            } else {
                Column(
                    Modifier.fillMaxWidth()
                        .weight(1f)
                        .verticalScroll(rememberScrollState())
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    OutlinedTextField(
                        value = question,
                        onValueChange = {
                            if (it.length <= QUESTION_LIMIT) changeQuestion(it)
                            else
                                message =
                                    context.getString(
                                        R.string.assistant_question_too_long,
                                        QUESTION_LIMIT,
                                    )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.assistant_question_label)) },
                        placeholder = { Text(stringResource(R.string.assistant_free_placeholder)) },
                        minLines = 4,
                        maxLines = 9,
                    )

                    val target = buildTargetLabel(context, filter.draft.app, draftTypeLabel)
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        QuickPromptChip(
                            label = stringResource(R.string.assistant_quick_folder),
                            modifier = Modifier.weight(1f),
                        ) {
                            changeQuestion(context.getString(R.string.assistant_template_folder))
                        }
                        QuickPromptChip(
                            label = stringResource(R.string.assistant_quick_find),
                            modifier = Modifier.weight(1f),
                        ) {
                            changeQuestion(
                                context.getString(R.string.assistant_question_where, target)
                            )
                        }
                        QuickPromptChip(
                            label = stringResource(R.string.assistant_quick_organize),
                            modifier = Modifier.weight(1f),
                        ) {
                            changeQuestion(
                                context.getString(R.string.assistant_question_organize, target)
                            )
                        }
                    }

                    if (asking == null) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = ::preview,
                                modifier = Modifier.weight(1f).height(46.dp),
                                enabled = question.isNotBlank(),
                            ) {
                                Text(
                                    stringResource(R.string.assistant_ask),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            OutlinedButton(
                                onClick = {
                                    val clipboard =
                                        context.getSystemService(Context.CLIPBOARD_SERVICE)
                                            as ClipboardManager
                                    clipboard.setPrimaryClip(
                                        ClipData.newPlainText("DirTome", question)
                                    )
                                    message = context.getString(R.string.assistant_copied)
                                },
                                modifier = Modifier.height(46.dp),
                                enabled = question.isNotBlank(),
                            ) {
                                Text(stringResource(R.string.ai_copy))
                            }
                        }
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
                    val shown = answer?.takeIf { it.question == question.trim() }
                    if (shown != null) {
                        Card(Modifier.fillMaxWidth()) {
                            Column(
                                Modifier.padding(16.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Row(
                                    Modifier.fillMaxWidth(),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                ) {
                                    Text(
                                        stringResource(R.string.assistant_answer_title),
                                        style = MaterialTheme.typography.titleMedium,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                    Surface(
                                        shape = RoundedCornerShape(8.dp),
                                        color = MaterialTheme.colorScheme.secondaryContainer,
                                    ) {
                                        Text(
                                            stringResource(R.string.assistant_ai_badge),
                                            Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MaterialTheme.colorScheme.onSecondaryContainer,
                                        )
                                    }
                                }
                                SelectionContainer { Text(shown.text) }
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
        AppPicker(known, filter.draft.app, loading, { pickingApp = false }) { picked ->
            filter.draft = filter.draft.copy(app = picked)
            pickingApp = false
        }
    }

    if (pickingType) {
        AlertDialog(
            onDismissRequest = { pickingType = false },
            title = { Text(stringResource(R.string.assistant_pick_type)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    (listOf<Category?>(null) + Category.entries.filter { it != Category.Downloads })
                        .forEach { choice ->
                            PickRow(
                                choice?.localizedLabel() ?: stringResource(R.string.assistant_any),
                                choice == filter.draft.type,
                            ) {
                                filter.draft = filter.draft.copy(type = choice)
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

@Composable
private fun QuickPromptChip(label: String, modifier: Modifier = Modifier, onClick: () -> Unit) {
    Surface(
        modifier =
            modifier
                .height(38.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Row(
            Modifier.fillMaxSize().padding(horizontal = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.Center,
        ) {
            Text(
                label,
                style = MaterialTheme.typography.labelLarge,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

/** 固定等寬兩欄選擇器：無論選到的 App 名稱或類型長短，版面高度與對齊皆不變動。 */
@Composable
internal fun FixedFilterPair(
    app: String?,
    typeLabel: String?,
    onPickApp: () -> Unit,
    onPickType: () -> Unit,
) {
    val any = stringResource(R.string.assistant_any)
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterSelectBox(
            label = stringResource(R.string.assistant_app_filter, app ?: any),
            action = stringResource(R.string.assistant_change_app),
            selected = app != null,
            modifier = Modifier.weight(1f),
            onClick = onPickApp,
        )
        FilterSelectBox(
            label = stringResource(R.string.assistant_type_filter, typeLabel ?: any),
            action = stringResource(R.string.assistant_change_type),
            selected = typeLabel != null,
            modifier = Modifier.weight(1f),
            onClick = onPickType,
        )
    }
}

@Composable
private fun FilterSelectBox(
    label: String,
    action: String,
    selected: Boolean,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Surface(
        modifier =
            modifier
                .height(44.dp)
                .clip(RoundedCornerShape(12.dp))
                .clickable(onClickLabel = action, role = Role.Button, onClick = onClick),
        shape = RoundedCornerShape(12.dp),
        color = if (selected) colors.primaryContainer else colors.surface,
        border = BorderStroke(1.dp, if (selected) colors.primary else colors.outline),
    ) {
        Row(
            Modifier.fillMaxSize().padding(start = 12.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                label,
                Modifier.weight(1f),
                style = MaterialTheme.typography.bodyMedium,
                color = if (selected) colors.onPrimaryContainer else colors.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Icon(
                Icons.Rounded.ArrowDropDown,
                contentDescription = null,
                tint = if (selected) colors.onPrimaryContainer else colors.onSurfaceVariant,
            )
        }
    }
}

/** 只比對已載入的項目，不讀取檔案，也不連網。 */
internal fun findLocally(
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
