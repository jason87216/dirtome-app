package org.dirtome.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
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
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.listSaver
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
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

private const val QUESTION_LIMIT = 8_000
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

    /** 有東西可以重設時才為 true。 */
    val hasAny: Boolean
        get() = draft != LocalFilter() || applied != null

    val isDirty: Boolean
        get() = applied != draft

    fun confirm() {
        applied = draft
    }

    fun reset() {
        draft = LocalFilter()
        applied = null
    }

    companion object {
        private fun LocalFilter.pack() = listOf(app, type?.name, keyword)

        private fun unpack(row: List<String?>) =
            LocalFilter(row[0], row[1]?.let(Category::valueOf), row[2].orEmpty())

        /** 旋轉螢幕後保留條件與結果。 */
        val Saver =
            listSaver<FilterSession, String?>(
                save = { it.draft.pack() + it.applied?.pack().orEmpty() },
                restore = { row ->
                    FilterSession().apply {
                        draft = unpack(row)
                        if (row.size > 3) applied = unpack(row.drop(3))
                    }
                },
            )
    }
}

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

private enum class PickerOwner {
    Filter,
    Ai,
}

/**
 * 條件找檔與 AI 助理分頁頁：
 * - 分頁 0「條件找檔」：純本機篩選，選好 App / 類型 / 關鍵字後按「確定篩選」才執行。
 * - 分頁 1「問 AI」：整理問題並複製或送出給已設定的 AI 服務。
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun AssistantPage(
    entries: List<Entry>,
    apps: Map<String, String>,
    actions: EntryActions,
    initialTab: Int = 0,
    onSettings: () -> Unit,
    onClose: () -> Unit,
    loading: Boolean = false,
) {
    val context = LocalContext.current
    val store = remember { AiStore(context) }
    val scope = rememberCoroutineScope()

    var tab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab.coerceIn(0, 1)) }
    val filter = rememberSaveable(saver = FilterSession.Saver) { FilterSession() }
    val focus = LocalFocusManager.current
    var showAll by rememberSaveable { mutableStateOf(false) }

    var aiApp by rememberSaveable { mutableStateOf<String?>(null) }
    var aiType by rememberSaveable { mutableStateOf<Category?>(null) }
    var preset by rememberSaveable { mutableStateOf(Preset.Where) }
    var custom by remember { mutableStateOf<String?>(null) }
    var answer by remember { mutableStateOf("") }

    var pickingAppFor by remember { mutableStateOf<PickerOwner?>(null) }
    var pickingTypeFor by remember { mutableStateOf<PickerOwner?>(null) }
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

    val aiTypeLabel = aiType?.localizedLabel()
    val question =
        custom ?: preset.question(aiApp, aiTypeLabel ?: stringResource(R.string.assistant_files))

    fun stop() {
        asking?.cancel()
        asking = null
    }

    fun preview() {
        message = ""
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
                    stringResource(
                        if (tab == 0) R.string.assistant_tab_filter else R.string.assistant_title
                    ),
                    Modifier.weight(1f).padding(start = 4.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
                // 條件找檔不需要 AI；留住同樣高度，切換分頁時版面不會跳動。
                if (tab == 1) {
                    IconButton(onSettings) {
                        Icon(Icons.Rounded.Settings, stringResource(R.string.ai_settings))
                    }
                } else Spacer(Modifier.size(48.dp))
            }

            PrimaryTabRow(selectedTabIndex = tab) {
                Tab(
                    selected = tab == 0,
                    onClick = { tab = 0 },
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    text = { Text(stringResource(R.string.assistant_tab_filter)) },
                )
                Tab(
                    selected = tab == 1,
                    onClick = { tab = 1 },
                    unselectedContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    text = { Text(stringResource(R.string.assistant_tab_ai)) },
                )
            }

            if (tab == 0) {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f),
                    contentPadding = PaddingValues(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    item(key = "filter_controls") {
                        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                            FixedFilterPair(
                                app = filter.draft.app,
                                typeLabel = filter.draft.type?.localizedLabel(),
                                onPickApp = { pickingAppFor = PickerOwner.Filter },
                                onPickType = { pickingTypeFor = PickerOwner.Filter },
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
                                    modifier = Modifier.weight(1f).heightIn(min = 48.dp),
                                    enabled = filter.isDirty,
                                ) {
                                    Text(stringResource(R.string.assistant_confirm_filter))
                                }
                                OutlinedButton(
                                    onClick = {
                                        filter.reset()
                                        showAll = false
                                    },
                                    modifier = Modifier.heightIn(min = 48.dp),
                                    enabled = filter.hasAny,
                                ) {
                                    Text(stringResource(R.string.assistant_reset_filter))
                                }
                            }
                        }
                    }

                    if (applied != null) {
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
                                    OutlinedButton(
                                        onClick = {
                                            aiApp = applied.app
                                            aiType = applied.type
                                            custom = null
                                            tab = 1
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
                    FixedFilterPair(
                        app = aiApp,
                        typeLabel = aiTypeLabel,
                        onPickApp = { pickingAppFor = PickerOwner.Ai },
                        onPickType = { pickingTypeFor = PickerOwner.Ai },
                    )
                    Row(
                        Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Preset.entries.forEach { choice ->
                            val active = custom == null && preset == choice
                            val enabled = custom == null
                            Surface(
                                modifier =
                                    Modifier.weight(1f)
                                        .height(48.dp)
                                        .clip(RoundedCornerShape(12.dp))
                                        .alpha(if (enabled) 1f else 0.5f)
                                        .selectable(
                                            selected = active,
                                            enabled = enabled,
                                            role = Role.RadioButton,
                                        ) {
                                            preset = choice
                                        },
                                shape = RoundedCornerShape(12.dp),
                                color =
                                    if (active) MaterialTheme.colorScheme.primaryContainer
                                    else MaterialTheme.colorScheme.surfaceVariant,
                                border =
                                    if (active)
                                        BorderStroke(1.5.dp, MaterialTheme.colorScheme.primary)
                                    else null,
                            ) {
                                Row(
                                    Modifier.fillMaxSize().padding(horizontal = 8.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.Center,
                                ) {
                                    Text(
                                        stringResource(choice.label),
                                        style = MaterialTheme.typography.labelLarge,
                                        color =
                                            if (active) MaterialTheme.colorScheme.onPrimaryContainer
                                            else MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                    OutlinedTextField(
                        value = question,
                        onValueChange = {
                            if (it.length <= QUESTION_LIMIT) custom = it
                            else
                                message =
                                    context.getString(
                                        R.string.assistant_question_too_long,
                                        QUESTION_LIMIT,
                                    )
                        },
                        modifier = Modifier.fillMaxWidth(),
                        label = { Text(stringResource(R.string.assistant_question_label)) },
                        minLines = 3,
                        maxLines = 8,
                    )
                    if (custom != null) {
                        TextButton({ custom = null }) {
                            Text(stringResource(R.string.assistant_restore))
                        }
                    }
                    if (asking == null) {
                        Row(
                            Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            Button(
                                onClick = ::preview,
                                modifier = Modifier.weight(1f).heightIn(min = 48.dp),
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
                                modifier = Modifier.heightIn(min = 48.dp),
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
                    if (answer.isNotEmpty()) {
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
                                SelectionContainer { Text(answer) }
                            }
                        }
                    }
                }
            }
        }
    }

    pickingAppFor?.let { owner ->
        val known =
            remember(entries, apps) {
                entries
                    .mapNotNull { apps[it.id] }
                    .filter { it.isNotBlank() }
                    .distinct()
                    .sortedWith(String.CASE_INSENSITIVE_ORDER)
            }
        val currentApp = if (owner == PickerOwner.Filter) filter.draft.app else aiApp
        AppPicker(known, currentApp, loading, { pickingAppFor = null }) { picked ->
            if (owner == PickerOwner.Filter) {
                filter.draft = filter.draft.copy(app = picked)
            } else {
                aiApp = picked
            }
            pickingAppFor = null
        }
    }

    pickingTypeFor?.let { owner ->
        val currentType = if (owner == PickerOwner.Filter) filter.draft.type else aiType
        AlertDialog(
            onDismissRequest = { pickingTypeFor = null },
            title = { Text(stringResource(R.string.assistant_pick_type)) },
            text = {
                Column(Modifier.verticalScroll(rememberScrollState())) {
                    (listOf<Category?>(null) + Category.entries.filter { it != Category.Downloads })
                        .forEach { choice ->
                            PickRow(
                                choice?.localizedLabel() ?: stringResource(R.string.assistant_any),
                                choice == currentType,
                            ) {
                                if (owner == PickerOwner.Filter) {
                                    filter.draft = filter.draft.copy(type = choice)
                                } else {
                                    aiType = choice
                                }
                                pickingTypeFor = null
                            }
                        }
                }
            },
            confirmButton = {
                TextButton({ pickingTypeFor = null }) { Text(stringResource(R.string.ai_cancel)) }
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
                .height(48.dp)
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
