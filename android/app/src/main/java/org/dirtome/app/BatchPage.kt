package org.dirtome.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import org.dirtome.core.promptFor

private const val MAX_BATCH_ANSWER = 20_000

private enum class BatchStep {
    Select,
    Preview,
    Results,
}

/** 一次詢問的固定內容：確認畫面上看到的服務與項目，就是實際送出的對象。 */
private data class AskPlan(val profile: AiProfile, val targets: List<Entry>)

private data class AskResult(val answer: String = "", val error: String = "")

/** 回傳套用後的項目；沒有任何變化時與原本相同。個人備註只追加、不覆寫。 */
private fun Entry.withBatchText(addedTags: List<String>, addedNote: String): Entry {
    val current = tagList()
    val merged = (current + addedTags).distinct()
    return copy(
        tags = if (merged == current) tags else merged.joinToString(" "),
        note =
            when {
                addedNote.isEmpty() -> note
                note.isBlank() -> addedNote
                else -> note.trimEnd() + "\n" + addedNote
            },
    )
}

@Composable
internal fun BatchPage(
    items: List<Entry>,
    onChange: (List<Pair<Entry, Entry>>, (Boolean) -> Unit) -> Unit,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val store = remember { AiStore(context) }
    val scope = rememberCoroutineScope()

    // 開啟頁面時的清單；之後以自己送出的變更為準，下一次變更才會接在最新內容上。
    var entries by remember { mutableStateOf(items.distinctBy { it.id }) }
    var picked by remember { mutableStateOf(emptySet<String>()) }
    var tagText by rememberSaveable { mutableStateOf("") }
    var noteText by rememberSaveable { mutableStateOf("") }
    var message by remember { mutableStateOf("") }

    var step by remember { mutableStateOf(BatchStep.Select) }
    var plan by remember { mutableStateOf<AskPlan?>(null) }
    var results by remember { mutableStateOf(emptyMap<String, AskResult>()) }
    var keep by remember { mutableStateOf(emptySet<String>()) }
    var saved by remember { mutableStateOf(emptySet<String>()) }
    var asking by remember { mutableStateOf<Job?>(null) }

    var confirmText by remember { mutableStateOf(false) }
    var confirmDiscard by remember { mutableStateOf(false) }
    var showSettings by remember { mutableStateOf(false) }

    if (showSettings) {
        AiSettings { showSettings = false }
        return
    }

    val profile = remember { store.active() } // 從 AI 設定返回時會重新讀取。
    val selected = entries.filter { it.id in picked }
    val addedTags = Entry("", "", false, tags = tagText).tagList()
    val addedNote = noteText.trim()
    val changes =
        selected.mapNotNull { before ->
            val after = before.withBatchText(addedTags, addedNote)
            if (after == before) null else before to after
        }

    /** 每個項目只呼叫外層一次，並記住寫入後的內容。 */
    var saving by remember { mutableStateOf(false) }
    fun commit(list: List<Pair<Entry, Entry>>, done: () -> Unit) {
        if (saving) return
        saving = true
        onChange(list) { ok ->
            saving = false
            if (ok) {
                val updated = list.associate { it.second.id to it.second }
                entries = entries.map { updated[it.id] ?: it }
                done()
            } else
                android.widget.Toast.makeText(
                        context,
                        "沒有寫入，請重新嘗試",
                        android.widget.Toast.LENGTH_LONG,
                    )
                    .show()
        }
    }

    fun stopAsking() {
        asking?.cancel()
        asking = null
    }

    fun leaveResults() {
        stopAsking()
        confirmDiscard = false
        plan = null
        results = emptyMap()
        keep = emptySet()
        saved = emptySet()
        message = ""
        step = BatchStep.Select
    }

    fun back() {
        when (step) {
            BatchStep.Select -> onClose()
            BatchStep.Preview -> {
                plan = null
                step = BatchStep.Select
            }
            BatchStep.Results -> {
                val unsaved =
                    results.any { (id, result) -> result.answer.isNotEmpty() && id !in saved }
                if (asking != null || unsaved) confirmDiscard = true else leaveResults()
            }
        }
    }

    fun send(current: AskPlan) {
        if (asking != null) return
        results = emptyMap()
        keep = emptySet()
        saved = emptySet()
        message = ""
        step = BatchStep.Results
        asking =
            scope.launch {
                for (item in current.targets) {
                    val result =
                        try {
                            val answer = AiClient.ask(current.profile, item.name)
                            if (answer.length > MAX_BATCH_ANSWER) AskResult(error = "回答太長，沒有採用。")
                            else AskResult(answer = answer)
                        } catch (e: AiError) {
                            AskResult(error = e.message.orEmpty())
                        }
                    results = results + (item.id to result)
                }
                asking = null
            }
    }

    BackHandler { back() }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(::back) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") }
                Text(
                    when (step) {
                        BatchStep.Select -> "批次整理"
                        BatchStep.Preview -> "確認要送出的內容"
                        BatchStep.Results -> "詢問結果"
                    },
                    Modifier.weight(1f).padding(start = 4.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
            }

            // 每個步驟各自從頂端開始捲動。
            key(step) {
                LazyColumn(
                    Modifier.fillMaxWidth().weight(1f).padding(horizontal = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    when (step) {
                        BatchStep.Select -> {
                            item {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        "已選 ${selected.size} / ${entries.size} 個項目",
                                        Modifier.weight(1f),
                                    )
                                    TextButton({
                                        picked = entries.map { it.id }.toSet()
                                        message = ""
                                    }) {
                                        Text("全選")
                                    }
                                    TextButton({ picked = emptySet() }) { Text("全不選") }
                                }
                            }
                            items(entries, key = { "pick:${it.id}" }) { entry ->
                                CheckRow(
                                    entry.id in picked,
                                    { on ->
                                        picked = if (on) picked + entry.id else picked - entry.id
                                        message = ""
                                    },
                                ) {
                                    EntryIcon(entry)
                                    Text(entry.name, Modifier.weight(1f).padding(start = 12.dp))
                                }
                            }
                            item { Text("加標籤或備註", style = MaterialTheme.typography.titleMedium) }
                            item {
                                OutlinedTextField(
                                    tagText,
                                    {
                                        tagText = it
                                        message = ""
                                    },
                                    Modifier.fillMaxWidth(),
                                    label = { Text("要加上的標籤") },
                                    supportingText = { Text("用空格或逗號分開，原有標籤會保留。") },
                                    singleLine = true,
                                )
                            }
                            item {
                                OutlinedTextField(
                                    noteText,
                                    {
                                        noteText = it
                                        message = ""
                                    },
                                    Modifier.fillMaxWidth(),
                                    label = { Text("要追加的備註") },
                                    supportingText = { Text("接在原有備註後面，不會蓋掉。") },
                                    minLines = 3,
                                )
                            }
                            item {
                                Button(
                                    { confirmText = true },
                                    Modifier.fillMaxWidth(),
                                    enabled = changes.isNotEmpty(),
                                ) {
                                    Text("套用到 ${changes.size} 個項目")
                                }
                            }
                            if (message.isNotEmpty()) item { Text(message) }
                            item { Text("詢問 AI 用途", style = MaterialTheme.typography.titleMedium) }
                            item {
                                if (profile == null) {
                                    OutlinedButton(
                                        { showSettings = true },
                                        Modifier.fillMaxWidth(),
                                    ) {
                                        Text("設定 AI 服務")
                                    }
                                } else {
                                    OutlinedButton(
                                        {
                                            plan = AskPlan(profile, selected)
                                            message = ""
                                            step = BatchStep.Preview
                                        },
                                        Modifier.fillMaxWidth(),
                                        enabled = selected.isNotEmpty(),
                                    ) {
                                        Text("預覽 ${selected.size} 個問題")
                                    }
                                }
                            }
                        }

                        BatchStep.Preview ->
                            plan?.let { current ->
                                item {
                                    Text("送出的內容只有下面這些文字，不含你的備註、標籤和檔案內容。名稱中的個人資料會盡量遮住，但無法保證完全，請先看過。")
                                }
                                item {
                                    SelectionContainer {
                                        Text(
                                            "會送到：${current.profile.name}\n" +
                                                "${baseUrl(current.profile.url)}/chat/completions\n" +
                                                "模型 ${current.profile.model}"
                                        )
                                    }
                                }
                                items(current.targets, key = { "preview:${it.id}" }) { entry ->
                                    Card(Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(12.dp)) {
                                            Text(
                                                entry.name,
                                                style = MaterialTheme.typography.titleSmall,
                                            )
                                            SelectionContainer { Text(promptFor(entry.name)) }
                                        }
                                    }
                                }
                                item {
                                    Button({ send(current) }, Modifier.fillMaxWidth()) {
                                        Text("確認送出 ${current.targets.size} 個問題")
                                    }
                                }
                                item {
                                    TextButton(::back, Modifier.fillMaxWidth()) { Text("返回修改") }
                                }
                            }

                        BatchStep.Results ->
                            plan?.let { current ->
                                val total = current.targets.size
                                item {
                                    Text(
                                        when {
                                            asking != null -> "詢問中：已完成 ${results.size} / $total"
                                            results.size < total ->
                                                "已停止：完成 ${results.size} / $total"
                                            else -> "詢問結束：$total / $total"
                                        }
                                    )
                                    LinearProgressIndicator(
                                        progress = { results.size.toFloat() / total },
                                        modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                                    )
                                    if (asking != null) TextButton(::stopAsking) { Text("停止詢問") }
                                }
                                item { Text("勾選想保存的回答。保存會取代該項目先前的 AI 回答，不影響你的備註。") }
                                items(current.targets, key = { "result:${it.id}" }) { entry ->
                                    val result = results[entry.id]
                                    Card(Modifier.fillMaxWidth()) {
                                        Column(Modifier.padding(12.dp)) {
                                            Text(
                                                entry.name,
                                                style = MaterialTheme.typography.titleSmall,
                                            )
                                            when {
                                                result == null ->
                                                    Text(if (asking != null) "等待中…" else "沒有詢問完成")
                                                result.error.isNotEmpty() ->
                                                    Text(
                                                        result.error,
                                                        color = MaterialTheme.colorScheme.error,
                                                    )
                                                else -> {
                                                    SelectionContainer { Text(result.answer) }
                                                    if (entry.id in saved) {
                                                        Text(
                                                            "已保存",
                                                            color =
                                                                MaterialTheme.colorScheme.primary,
                                                        )
                                                    } else {
                                                        CheckRow(
                                                            entry.id in keep,
                                                            { on ->
                                                                keep =
                                                                    if (on) keep + entry.id
                                                                    else keep - entry.id
                                                            },
                                                        ) {
                                                            Text("保存這則回答")
                                                        }
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                                item {
                                    Button(
                                        {
                                            val ids = keep - saved
                                            commit(
                                                entries
                                                    .filter { it.id in ids }
                                                    .mapNotNull { before ->
                                                        val answer =
                                                            results[before.id]?.answer.orEmpty()
                                                        if (answer.isEmpty() || answer == before.ai)
                                                            null
                                                        else before to before.copy(ai = answer)
                                                    }
                                            ) {
                                                saved = saved + ids
                                                keep = emptySet()
                                            }
                                        },
                                        Modifier.fillMaxWidth(),
                                        enabled = !saving && keep.isNotEmpty() && asking == null,
                                    ) {
                                        Text("保存所選的 ${keep.size} 則回答")
                                    }
                                }
                            }
                    }
                }
            }
        }
    }

    if (confirmText) {
        AlertDialog(
            onDismissRequest = { confirmText = false },
            title = { Text("套用到 ${changes.size} 個項目？") },
            text = {
                Text(
                    listOfNotNull(
                            addedTags
                                .takeIf { it.isNotEmpty() }
                                ?.let { "加上標籤：${it.joinToString("、")}" },
                            addedNote.takeIf { it.isNotEmpty() }?.let { "追加備註：${it.take(200)}" },
                        )
                        .joinToString("\n")
                )
            },
            confirmButton = {
                TextButton({
                    // 對話框關閉前的連點只算一次，避免備註重複追加。
                    if (confirmText) {
                        confirmText = false
                        val count = changes.size
                        commit(changes) {
                            tagText = ""
                            noteText = ""
                            message = "已套用到 $count 個項目。"
                        }
                    }
                }) {
                    Text("套用")
                }
            },
            dismissButton = { TextButton({ confirmText = false }) { Text("取消") } },
        )
    }

    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text("離開詢問結果？") },
            text = { Text("尚未完成的詢問會停止，沒有保存的回答不會留下。") },
            confirmButton = { TextButton(::leaveResults) { Text("離開") } },
            dismissButton = { TextButton({ confirmDiscard = false }) { Text("繼續查看") } },
        )
    }
}

@Composable
private fun CheckRow(
    checked: Boolean,
    onChange: (Boolean) -> Unit,
    content: @Composable RowScope.() -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .heightIn(min = 48.dp)
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Checkbox(checked, onCheckedChange = null, Modifier.padding(end = 12.dp))
        content()
    }
}
