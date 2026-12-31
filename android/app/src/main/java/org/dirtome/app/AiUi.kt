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
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import java.net.URL
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.dirtome.core.childSummary
import org.dirtome.core.localPreview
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
        stringResource(
            when (editing) {
                null -> R.string.ai_settings
                "" -> R.string.ai_add_service
                else -> R.string.ai_edit_service
            }
        ),
        ::back,
    ) {
        if (editing == null) {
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
                        IconButton({ open(profile) }) {
                            Icon(Icons.Rounded.Edit, stringResource(R.string.ai_edit))
                        }
                        IconButton({ deleting = profile }) {
                            Icon(Icons.Rounded.Delete, stringResource(R.string.ai_remove))
                        }
                    }
                }
            }
            Button({ open(null) }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ai_add_service))
            }
        } else {
            val busy = testing != null
            OutlinedTextField(
                name,
                { name = it },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ai_name)) },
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
                label = { Text(stringResource(R.string.ai_url)) },
                placeholder = { Text("https://…/v1") },
                supportingText = { Text(stringResource(R.string.ai_url_hint)) },
                singleLine = true,
                keyboardOptions =
                    KeyboardOptions(keyboardType = KeyboardType.Uri, autoCorrectEnabled = false),
            )
            OutlinedTextField(
                key,
                { key = it },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ai_key)) },
                supportingText = {
                    if (hasSavedKey && !removeKey) {
                        Text(
                            if (sameUrl) stringResource(R.string.ai_key_saved)
                            else stringResource(R.string.ai_key_url_changed)
                        )
                    }
                },
                singleLine = true,
                visualTransformation =
                    if (reveal) androidx.compose.ui.text.input.VisualTransformation.None
                    else PasswordVisualTransformation(),
                trailingIcon = {
                    TextButton({ reveal = !reveal }) {
                        Text(
                            if (reveal) stringResource(R.string.ai_hide)
                            else stringResource(R.string.ai_show)
                        )
                    }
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
                    Text(stringResource(R.string.ai_remove_key))
                }
            }
            OutlinedTextField(
                model,
                { model = it },
                Modifier.fillMaxWidth(),
                label = { Text(stringResource(R.string.ai_model)) },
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
                                message = context.getString(R.string.ai_connected)
                            } catch (e: AiError) {
                                message = e.message.orEmpty()
                            }
                            testing = null
                        }
                },
                Modifier.fillMaxWidth(),
                enabled = !busy && url.isNotBlank(),
            ) {
                Text(stringResource(R.string.ai_test))
            }
            if (busy) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    TextButton(::stopTest) { Text(stringResource(R.string.ai_cancel_test)) }
                }
            }
            if (message.isNotEmpty()) Text(message)
            models.take(100).forEach { item ->
                Text(
                    if (item == model) "✓ $item" else item,
                    Modifier.fillMaxWidth().clickable { model = item }.padding(vertical = 10.dp),
                )
            }
            if (models.size > 100) Text(stringResource(R.string.ai_models_limited))

            Button(
                {
                    val address = baseUrl(url)
                    val id = saved?.id ?: newProfileId()
                    try {
                        if (!safeEndpoint(address)) {
                            throw AiError(context.getString(R.string.ai_url_invalid))
                        }
                        val typed = key.trim()
                        val sealed =
                            when {
                                typed.isNotEmpty() -> AiKeys.seal(typed, id, address)
                                removeKey || !hasSavedKey -> ""
                                sameUrl -> saved!!.sealedKey
                                else -> throw AiError(context.getString(R.string.ai_key_reenter))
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
                Text(stringResource(R.string.ai_save))
            }
        }
    }

    deleting?.let { profile ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text(stringResource(R.string.ai_remove_title, profile.name)) },
            text = { Text(stringResource(R.string.ai_remove_text)) },
            confirmButton = {
                TextButton({
                    store.remove(profile.id)
                    profiles = store.profiles()
                    activeId = store.active()?.id
                    deleting = null
                }) {
                    Text(stringResource(R.string.ai_remove))
                }
            },
            dismissButton = {
                TextButton({ deleting = null }) { Text(stringResource(R.string.ai_cancel)) }
            },
        )
    }
}

@Composable
internal fun AskAi(
    draft: UiNav,
    entry: Entry,
    previewLines: Int,
    onSave: (String) -> Unit,
    onClose: () -> Unit,
) {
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

    val base = remember(entry.name, context) { itemQuestion(context, entry.name) }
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
            title = {
                Text(
                    if (plain) stringResource(R.string.ai_read_title)
                    else stringResource(R.string.ai_names_title)
                )
            },
            text = {
                Text(
                    if (plain) stringResource(R.string.ai_read_text, previewLines)
                    else stringResource(R.string.ai_names_text)
                )
            },
            dismissButton = {
                TextButton({ confirmRead = false }) { Text(stringResource(R.string.ai_cancel)) }
            },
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
                                            previewLines,
                                        )
                                    } else {
                                        childSummary(
                                            Browser(context.applicationContext).childNames(entry) {
                                                ensureActive()
                                            }
                                        ) {
                                            context.getString(R.string.ai_more_items, it)
                                        }
                                    }
                                }
                            if (extra.isNullOrBlank())
                                message = context.getString(R.string.ai_preview_empty)
                            else {
                                draft.prompt =
                                    (prompt +
                                            "\n" +
                                            context.getString(
                                                if (plain) R.string.ai_text_start
                                                else R.string.ai_some_items
                                            ) +
                                            "\n" +
                                            extra)
                                        .take(8000)
                                message = ""
                            }
                        } catch (cancelled: kotlinx.coroutines.CancellationException) {
                            throw cancelled
                        } catch (_: Exception) {
                            message = context.getString(R.string.ai_preview_failed)
                        } finally {
                            previewing = false
                        }
                    }
                }) {
                    Text(stringResource(R.string.ai_add_preview))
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
        stringResource(R.string.ai_ask_title),
        ::leave,
        action = {
            IconButton({
                stop()
                showSettings = true
            }) {
                Icon(Icons.Rounded.Settings, stringResource(R.string.ai_settings))
            }
        },
    ) {
        Text(entry.name, style = MaterialTheme.typography.titleMedium)
        OutlinedTextField(
            prompt,
            { if (it.length <= 8000) draft.prompt = it },
            modifier = Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.ai_prompt)) },
            minLines = 3,
            maxLines = 9,
            enabled = !previewing && asking == null,
        )
        Row {
            if (entry.directory || plain) {
                TextButton({ confirmRead = true }, enabled = !previewing && asking == null) {
                    Text(
                        if (plain) stringResource(R.string.ai_add_lines, previewLines)
                        else stringResource(R.string.ai_add_names)
                    )
                }
            }
            if (prompt != base)
                TextButton({ draft.prompt = base }, enabled = !previewing && asking == null) {
                    Text(stringResource(R.string.ai_reset))
                }
        }
        if (previewing) {
            Text(stringResource(R.string.ai_previewing))
            return@AiPage
        }
        if (prompt.isBlank()) {
            Text(stringResource(R.string.ai_enter_question))
            return@AiPage
        }

        Text(stringResource(R.string.ai_other_app), style = MaterialTheme.typography.titleSmall)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            OutlinedButton(
                {
                    val clipboard =
                        context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                    clipboard.setPrimaryClip(ClipData.newPlainText("DirTome", prompt))
                    message = context.getString(R.string.ai_copied)
                },
                Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.ai_copy))
            }
            OutlinedButton(
                {
                    val send =
                        Intent(Intent.ACTION_SEND)
                            .setType("text/plain")
                            .putExtra(Intent.EXTRA_TEXT, prompt)
                    runCatching {
                            context.startActivity(
                                Intent.createChooser(
                                    send,
                                    context.getString(R.string.ai_share_title),
                                )
                            )
                        }
                        .onFailure { message = context.getString(R.string.ai_share_failed) }
                },
                Modifier.weight(1f),
            ) {
                Text(stringResource(R.string.ai_share))
            }
        }

        if (prompt.length > 4000) Text(stringResource(R.string.question_long, prompt.length))
        Text(stringResource(R.string.ai_direct), style = MaterialTheme.typography.titleSmall)
        if (profile == null) {
            OutlinedButton({ showSettings = true }, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.ai_setup))
            }
        } else {
            val host = runCatching { URL(profile.url).authority }.getOrNull() ?: profile.url
            Text(stringResource(R.string.ai_send_to, profile.name, host, profile.model))
            if (asking == null) {
                Button(
                    {
                        message = ""
                        asking =
                            scope.launch {
                                try {
                                    val result = AiClient.submitPreview(profile, prompt)
                                    if (result.length > MAX_ANSWER)
                                        throw AiError(
                                            context.getString(R.string.ai_answer_too_long)
                                        )
                                    answer = result
                                    message = context.getString(R.string.ai_received)
                                } catch (e: AiError) {
                                    message = e.message.orEmpty()
                                }
                                asking = null
                            }
                    },
                    Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.ai_send))
                }
            } else {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    CircularProgressIndicator(Modifier.size(24.dp))
                    Text(
                        stringResource(R.string.ai_waiting),
                        Modifier.weight(1f).padding(start = 12.dp),
                    )
                    TextButton(::stop) { Text(stringResource(R.string.ai_cancel)) }
                }
            }
        }
        if (message.isNotEmpty()) Text(message)

        OutlinedTextField(
            answer,
            {
                if (it.length <= MAX_ANSWER) answer = it
                else message = context.getString(R.string.ai_content_too_long)
            },
            Modifier.fillMaxWidth(),
            label = { Text(stringResource(R.string.ai_answer)) },
            minLines = 5,
        )
        TextButton({
            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
            // 只取純文字，不讀剪貼簿裡的檔案連結。
            val text =
                clipboard.primaryClip?.takeIf { it.itemCount > 0 }?.getItemAt(0)?.text?.toString()
            when {
                text.isNullOrBlank() -> message = context.getString(R.string.ai_clipboard_empty)
                text.length > MAX_ANSWER ->
                    message = context.getString(R.string.ai_content_too_long)
                else -> answer = text
            }
        }) {
            Text(stringResource(R.string.ai_paste))
        }
        if (entry.ai.isNotBlank()) Text(stringResource(R.string.ai_replace_hint))
        Button(
            {
                stop()
                onSave(answer.trim())
            },
            Modifier.fillMaxWidth(),
            enabled = answer.isNotBlank() && asking == null,
        ) {
            Text(stringResource(R.string.ai_save_item))
        }
    }

    if (confirmLeave) {
        AlertDialog(
            onDismissRequest = { confirmLeave = false },
            title = { Text(stringResource(R.string.ai_leave_title)) },
            text = { Text(stringResource(R.string.ai_leave_text)) },
            confirmButton = {
                TextButton({
                    confirmLeave = false
                    stop()
                    onClose()
                }) {
                    Text(stringResource(R.string.ai_leave))
                }
            },
            dismissButton = {
                TextButton({ confirmLeave = false }) {
                    Text(stringResource(R.string.ai_keep_editing))
                }
            },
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
                IconButton(onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, stringResource(R.string.ai_back))
                }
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
