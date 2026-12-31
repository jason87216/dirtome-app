package org.dirtome.app

import android.content.Intent
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

internal fun sharedAnswer(intent: Intent): String? =
    runCatching {
            if (
                intent.action != Intent.ACTION_SEND ||
                    intent.type != "text/plain" ||
                    intent.hasExtra(Intent.EXTRA_STREAM)
            )
                return null
            intent
                .getStringExtra(Intent.EXTRA_TEXT)
                ?.takeIf { it.length <= 20000 }
                ?.trim()
                ?.takeIf { it.isNotBlank() }
        }
        .getOrNull()

@Composable
internal fun ImportAnswer(text: String, state: UiState, close: () -> Unit, save: (Entry) -> Unit) {
    var target by remember(text) { mutableStateOf<Entry?>(null) }
    var query by remember(text) { mutableStateOf("") }
    BackHandler { if (target == null) close() else target = null }
    val candidates =
        remember(state, query) {
            (state.items + state.saved + state.indexed)
                .distinctBy { it.id }
                .filter {
                    it.name.contains(query, ignoreCase = true) ||
                        it.id.contains(query, ignoreCase = true)
                }
        }
    val current = target
    Column(Modifier.fillMaxSize().padding(16.dp)) {
        Text("匯入 AI 回答", style = MaterialTheme.typography.titleLarge)
        TextButton(onClick = close) { Text("取消匯入") }
        if (current == null) {
            Text("請選擇要保存回答的項目。只會顯示已瀏覽或已記錄的檔案。")
            OutlinedTextField(
                query,
                { query = it },
                label = { Text("搜尋名稱或路徑") },
                modifier = Modifier.fillMaxWidth(),
            )
            LazyColumn {
                items(candidates, key = { it.id }) { item ->
                    TextButton(onClick = { target = item }, modifier = Modifier.fillMaxWidth()) {
                        Text(item.name + "\n" + item.id, Modifier.fillMaxWidth())
                    }
                }
                if (candidates.isEmpty()) item { Text("沒有符合的項目。可以先瀏覽目標資料夾，再分享或貼上回答。") }
            }
        } else {
            Text(current.name, style = MaterialTheme.typography.titleMedium)
            Text(current.id)
            TextButton({ target = null }) { Text("改選其他項目") }
            if (current.ai.isNotBlank()) Text("保存後將取代這筆原有的 AI 介紹。")
            LazyColumn(Modifier.weight(1f)) { item { Text(text) } }
            Button({ save(current) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text("確認保存這則回答")
            }
        }
    }
}
