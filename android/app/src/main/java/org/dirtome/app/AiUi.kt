package org.dirtome.app

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.content.Intent
import android.os.Environment
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Edit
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
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.dirtome.core.childSummary
import org.dirtome.core.localPreview
import org.dirtome.core.promptFor
import org.dirtome.core.safeEndpoint

private const val MAX_ANSWER = 20_000

@Composable
fun AiSettings(onClose: () -> Unit) {
    val context = LocalContext.current
    val store = remember { AiStore(context) }
    val scope = rememberCoroutineScope()

    var profiles by remember { mutableStateOf(store.profiles()) }
    var activeId by remember { mutableStateOf(store.active()?.id) }
    var deleting by remember { mutableStateOf<AiProfile?>(null) }

    // null 代表清單畫面，空字串代表新增。
    var editing by rememberSaveable { mutableStateOf<String?>(null) }
    var name by rememberSaveable { mutableStateOf("") }
    var url by rememberSaveable { mutableStateOf("") }
    var model by rememberSaveable { mutableStateOf("") }
    // 金鑰刻意不存進畫面狀態快照。
    var key by remember { mutableStateOf("") }
    var reveal by remember { mutableStateOf(false) }
    var removeKey by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var models by remember { mutableStateOf(emptyList<String>()) }
    var testing by remember { mutableStateOf<Job?>(null) }

    fun stopTest() {
        testing?.cancel()
        testing = null
    }

    fun open(profile: AiProfile?) {
        reveal = false
        editing = profile?.id ?: ""
        name = profile?.name ?: ""
        url = profile?.url ?: ""
        model = profile?.model ?: ""
        key = ""
        removeKey = false
        message = ""
        models = emptyList()
    }

    fun back() {
        if (editing == null) {
            onClose()
        } else {
            stopTest()
            key = ""
            editing = null
        }
    }

    BackHandler { back() }

    val saved = profiles.firstOrNull { it.id == editing }
    val sameUrl = saved != null && saved.url == baseUrl(url)
    val hasSavedKey = saved != null && saved.sealedKey.isNotEmpty()

    AiPage(
        if (editing == null) "AI 設定" else if (editing == "") "新增 AI 服務" else "修改 AI 服務",
        ::back,
    ) {
        if (editing == null) {
            Text("不設定也能使用：在提問頁複製或分享問題，再把回答貼回來即可。")
            profiles.forEach { profile ->
                Card(Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(4.dp), verticalAlignment = Alignment.CenterVertically) {
                        Row(
                            Modifier.weight(1f).heightIn(min = 56.dp).selectable(
                                profile.id == activeId
                            ) {
                                store.select(profile.id)
                                activeId = profile.id
                            },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                profile.id == activeId,
                                onClick = null,
                                Modifier.padding(horizontal = 8.dp),
                            )
                            Column {
                                Text(profile.name, style = MaterialTheme.typography.titleMedium)
                                Text(profile.model, style = MaterialTheme.typography.bodySmall)
                            }
                        }
                        IconButton({ open(profile) }) { Icon(Icons.Rounded.Edit, "修改") }
                        IconButton({ deleting = profile }) { Icon(Icons.Rounded.Delete, "移除") }
                    }
                }
            }
            Button({ open(null) }, Modifier.fillMaxWidth()) { Text("新增 AI 服務") }
        } else {
            val busy = testing != null
            OutlinedTextField(
                name,
                { name = it },
                Modifier.fillMaxWidth(),
                label = { Text("名稱（自己看得懂就好）") },
                singleLine = true,
            )
            OutlinedTextField(
                url,
                {
                    url = it
                    models = emptyList()
                    message = ""
                },
                Modifier.fillMaxWidth(),
                label = { Text("服務網址") },
                placeholder = { Text("https://…/v1") },
                supportingText = { Text("支援 OpenAI 相容服務（含 Ollama），只接受 https。") },
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            )
            OutlinedTextField(
                key,
                { key = it },
                Modifier.fillMaxWidth(),
                label = { Text("金鑰（服務不需要可留空）") },
                supportingText = {
                    if (hasSavedKey && !removeKey) {
                        Text(if (sameUrl) "已保存金鑰；留空代表沿用。" else "網址已變更，請重新輸入金鑰。")
                    }
                },
                singleLine = true,
                visualTransformation =
                    if (reveal) androidx.compose.ui.text.input.VisualTransformation.None
                    else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton({ reveal = !reveal }) { Text(if (reveal) "隱藏" else "顯示") }
                },
                keyboardOptions =
                    KeyboardOptions(
                        keyboardType = KeyboardType.Password,
                        autoCorrectEnabled = false,
                    ),
            )
            if (hasSavedKey && !removeKey) {
                TextButton({
                    removeKey = true
                    key = ""
                }) {
                    Text("移除已保存的金鑰")
                }
            }
            OutlinedTextField(
                model,
                { model = it },
                Modifier.fillMaxWidth(),
                label = { Text("模型名稱") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(autoCorrectEnabled = false),
            )

            OutlinedButton(
                {
                    message = ""
                    models = emptyList()
                    testing =
                        scope.launch {
                            try {
                                val useKey =
                                    when {
                                        key.isNotBlank() -> key.trim()
                                        saved != null && sameUrl && !removeKey ->
                                            AiKeys.open(saved.sealedKey, saved.id, saved.url)
                                        else -> ""
                                    }
                                models = AiClient.models(url, useKey)
                                message = "連線成功，點一下即可選用模型。"
                            } catch (e: AiError) {
                                message = e.message.orEmpty()
                            }
                            testing = null
                        }
                },
                Modifier.fillMaxWidth(),
                enabled = !busy && url.isNotBlank(),
            ) {
                Text("測試連線並列出模型")
            }
            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    TextButton(::stopTest) { Text("取消測試") }
                }
            }
            if (message.isNotEmpty()) Text(message)
            models.take(100).forEach { item ->
                Text(
                    if (item == model) "✓ $item" else item,
                    Modifier.fillMaxWidth().clickable { model = item }.padding(vertical = 10.dp),
                )
            }
            if (models.size > 100) Text("只顯示前 100 個，其他可自行輸入名稱。")

            Button(
                {
                    val address = baseUrl(url)
                    val id = saved?.id ?: newProfileId()
                    try {
                        if (!safeEndpoint(address)) {
                            throw AiError("服務網址必須以 https:// 開頭，且不能包含帳號、? 或 #。")
                        }
                        val typed = key.trim()
                        val sealed =
                            when {
                                typed.isNotEmpty() -> AiKeys.seal(typed, id, address)
                                removeKey || !hasSavedKey -> ""
                                sameUrl -> saved!!.sealedKey
                                else -> throw AiError("網址已變更，請重新輸入金鑰，或先移除已保存的金鑰。")
                            }
                        store.put(AiProfile(id, name.trim(), address, model.trim(), sealed))
                        if (saved == null) store.select(id)
                        profiles = store.profiles()
                        activeId = store.active()?.id
                        back()
                    } catch (e: AiError) {
                        message = e.message.orEmpty()
                    }
                },
                Modifier.fillMaxWidth(),
                enabled = !busy && name.isNotBlank() && url.isNotBlank() && model.isNotBlank(),
            ) {
                Text("保存")
            }
        }
    }

    deleting?.let { profile ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("移除「${profile.name}」？") },
            text = { Text("這組設定和保存的金鑰會從本機移除。") },
            confirmButton = {
                TextButton({
                    store.remove(profile.id)
                    profiles = store.profiles()
                    activeId = store.active()?.id
                    deleting = null
                }) {
                    Text("移除")
                }
            },
            dismissButton = { TextButton({ deleting = null }) { Text("取消") } },
        )
    }
}

@Composable
internal fun AskAi(draft: UiNav, entry: Entry, onSave: (String) -> Unit, onClose: () -> Unit) {
    val context = LocalContext.current
    val store = remember { AiStore(context) }
    val scope = rememberCoroutineScope()

    var answer by rememberSaveable(entry.id) { mutableStateOf("") }
    var message by remember(entry.id) { mutableStateOf("") }
    var asking by remember(entry.id) { mutableStateOf<Job?>(null) }
    var confirmLeave by remember { mutableStateOf(false) }
    var showSettings by rememberSaveable { mutableStateOf(false) }

    if (showSettings) {
        AiSettings { showSettings = false }
        return
    }

    val base = remember(entry.name) { promptFor(entry.name) }
    val prompt = draft.prompt
    var previewing by remember { mutableStateOf(false) }
    var confirmRead by remember { mutableStateOf(false) }
    val plain =
        !entry.directory &&
            entry.id.startsWith("file:") &&
            entry.name.substringAfterLast('.').lowercase() in setOf("txt", "md") &&
            Environment.isExternalStorageManager()
    if (confirmRead) {
        AlertDialog(
            onDismissRequest = { confirmRead = false },
            title = { Text(if (plain) "讀取文字開頭？" else "加入部分名稱？") },
            text = {
                Text(
                    if (plain) "只在這次提問預覽前三行，請檢查是否有私人資訊。按送出前不會連線。"
                    else "只列出此資料夾內最多 20 個名稱，不讀取檔案內容。你可以在送出前移除。"
                )
            },
            dismissButton = { TextButton({ confirmRead = false }) { Text("取消") } },
            confirmButton = {
                TextButton({
                    confirmRead = false
                    previewing = true
                    scope.launch {
                        try {
                            val extra =
                                withContext(Dispatchers.IO) {
                                    if (plain) {
                                        localPreview(
                                            Environment.getExternalStorageDirectory().toPath(),
                                            java.io.File(entry.id.removePrefix("file:")).toPath(),
                                        )
                                    } else {
                                        childSummary(
                                            Browser(context.applicationContext).list(entry).map {
                                                it.name
                                            }
                                        )
                                    }
                                }
                            if (extra.isNullOrBlank()) message = "這個項目無法安全預覽或沒有可加入的內容。"
                            else {
                                draft.prompt =
                                    (prompt + (if (plain) "\n文字開頭：\n" else "\n部分項目：\n") + extra)
                                        .take(8000)
                                message = ""
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            message = "無法預覽，請檢查授權。"
                        } finally {
                            previewing = false
                        }
                    }
                }) {
                    Text("加入預覽")
                }
            },
        )
    }
    val profile = remember { store.active() }

    fun stop() {
        asking?.cancel()
        asking = null
    }

    fun leave() {
        if (answer.isBlank()) {
            stop()
            onClose()
        } else {
            confirmLeave = true
        }
    }

    BackHandler { leave() }

    AiPage(
        "詢問 AI",
        ::leave,
        action = {
            IconButton({
                stop()
                showSettings = true
            }) {
                Icon(Icons.Rounded.Settings, "AI 設定")
            }
        },
    ) {
        Text(entry.name, style = MaterialTheme.typography.titleMedium)
        Text("預設只提供名稱，不會自動加入備註或標籤。請確認下方內容沒有個人資料，再決定是否送出。")
        OutlinedTextField(
            prompt,
            { if (it.length <= 8000) draft.prompt = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text("提問預覽") },
            minLines = 3,
            maxLines = 9,
            enabled = !previewing && asking == null,
        )
        Row {
            if (entry.directory || plain) {
                TextButton({ confirmRead = true }, enabled = !previewing && asking == null) {
                    Text(if (plain) "加入前三行" else "加入子項名稱")
                }
            }
            if (prompt != base)
                TextButton({ draft.prompt = base }, enabled = !previewing && asking == null) {
                    Text("重設為名稱")
                }
        }
        if (previewing) {
            Text("正在整理預覽…")
            return@AiPage
        }
        if (prompt.isBlank()) {
            Text("請輸入問題。")
            return@AiPage
        }

        Text("用其他 AI App", style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                {
                    val clipboard =
                        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("DirTome", prompt))
                    message = "已複製問題。"
                },
                Modifier.weight(1f),
            ) {
                Text("複製問題")
            }
            OutlinedButton(
                {
                    val send =
                        Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, prompt)
                    runCatching { context.startActivity(Intent.createChooser(send, "分享問題")) }
                        .onFailure { message = "找不到可以分享的 App，請改用複製。" }
                },
                Modifier.weight(1f),
            ) {
                Text("分享")
            }
        }

        Text("直接詢問", style = MaterialTheme.typography.titleSmall)
        if (profile == null) {
            OutlinedButton({ showSettings = true }, Modifier.fillMaxWidth()) { Text("設定 AI 服務") }
        } else {
            val host = runCatching { URL(profile.url).authority }.getOrNull() ?: profile.url
            Text("會送到：${profile.name}（$host），模型 ${profile.model}")
            if (asking == null) {
                Button(
                    {
                        message = ""
                        asking =
                            scope.launch {
                                try {
                                    val result = AiClient.submitPreview(profile, prompt)
                                    if (result.length > MAX_ANSWER) throw AiError("回答太長，沒有採用。")
                                    answer = result
                                    message = "已取得回答，確認後再保存。"
                                } catch (e: AiError) {
                                    message = e.message.orEmpty()
                                }
                                asking = null
                            }
                    },
                    Modifier.fillMaxWidth(),
                ) {
                    Text("送出詢問")
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text("  等待回答…", Modifier.weight(1f))
                    TextButton(::stop) { Text("取消") }
                }
            }
        }
        if (message.isNotEmpty()) Text(message)

        OutlinedTextField(
            answer,
            { if (it.length <= MAX_ANSWER) answer = it else message = "內容太長，請縮短後再貼上。" },
            Modifier.fillMaxWidth(),
            label = { Text("回答（可貼上或修改）") },
            minLines = 5,
        )
        TextButton({
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            // 只取純文字，不讀剪貼簿裡的檔案連結。
            val text =
                clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
            when {
                text.isNullOrBlank() -> message = "剪貼簿裡沒有文字。"
                text.length > MAX_ANSWER -> message = "內容太長，請縮短後再貼上。"
                else -> answer = text
            }
        }) {
            Text("貼上回答")
        }
        if (entry.ai.isNotBlank()) Text("保存後會取代先前的 AI 回答，不影響你的備註。")
        Button(
            {
                stop()
                onSave(answer.trim())
            },
            Modifier.fillMaxWidth(),
            enabled = answer.isNotBlank() && asking == null,
        ) {
            Text("保存到這個項目")
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text("不保存就離開？") },
            text = { Text("這次的回答不會留下。") },
            confirmButton = {
                TextButton({
                    confirmLeave = false
                    stop()
                    onClose()
                }) {
                    Text("離開")
                }
            },
            dismissButton = { TextButton({ confirmLeave = false }) { Text("繼續編輯") } },
        )
    }
}

/** 全螢幕頁面：固定標題列、可捲動內容，避開系統列與鍵盤。 */
@Composable
private fun AiPage(
    title: String,
    onBack: () -> Unit,
    action: @Composable () -> Unit = {},
    content: @Composable ColumnScope.() -> Unit,
) {
    Surface(Modifier.fillMaxSize()) {
        Column(Modifier.fillMaxSize().safeDrawingPadding()) {
            Row(
                Modifier.fillMaxWidth().padding(4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onBack) { Icon(Icons.AutoMirrored.Rounded.ArrowBack, "返回") }
                Text(
                    title,
                    Modifier.weight(1f).padding(start = 4.dp),
                    style = MaterialTheme.typography.titleLarge,
                )
                action()
            }
            Column(
                Modifier.fillMaxWidth()
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
                content = content,
            )
        }
    }
}
