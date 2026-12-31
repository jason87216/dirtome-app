package org.dirtome.app

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp

/** The user chooses a new location before any annotation changes. No disk edits. */
@Composable
internal fun Rebind(target: Entry, state: UiState, onConfirm: (Entry) -> Unit) {
    var visible by remember(target.id) { mutableStateOf(false) }
    var from by remember(target.id) { mutableStateOf<Entry?>(null) }
    val possible =
        remember(state.saved, target) {
            state.saved.filter {
                it.directory == target.directory &&
                    it.id != target.id &&
                    !it.id.startsWith(target.id + "/") &&
                    !target.id.startsWith(it.id + "/")
            }
        }
    if (possible.isEmpty() || state.saved.any { it.id == target.id }) return
    TextButton({ visible = true }) { Text("把舊位置的備註移到這裡") }
    if (!visible) return
    val old = from
    val changes =
        if (old == null) emptyList()
        else
            state.saved.filter {
                it.id == old.id || old.directory && it.id.startsWith(old.id + "/")
            }
    val keys = state.saved.mapTo(hashSetOf()) { it.id }
    val conflict = old != null && changes.any { target.id + it.id.removePrefix(old.id) in keys }
    AlertDialog(
        onDismissRequest = {
            visible = false
            from = null
        },
        title = { Text(if (old == null) "選擇原本的位置" else "確認移動紀錄") },
        text = {
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                if (old == null) {
                    item { Text("若你已在其他 App 搬移或改名，可在這裡更新紀錄。只會移動備註、標籤、收藏和 AI 介紹，不會更動檔案。") }
                    items(possible, key = { it.id }) { item ->
                        TextButton({ from = item }) { Text(item.id, Modifier.fillMaxWidth()) }
                    }
                } else {
                    item { Text("共 ${changes.size} 筆。請先確認新位置與所有子項正確。") }
                    if (conflict)
                        item { Text("新位置已有紀錄，無法覆蓋。", color = MaterialTheme.colorScheme.error) }
                    items(changes, key = { it.id }) { item ->
                        Text(item.id + "\n→ " + target.id + item.id.removePrefix(old.id))
                        HorizontalDivider()
                    }
                }
            }
        },
        confirmButton = {
            if (old != null)
                TextButton(
                    {
                        visible = false
                        onConfirm(old)
                    },
                    enabled = !state.busy && !conflict,
                ) {
                    Text("更新紀錄")
                }
        },
        dismissButton = {
            TextButton({
                visible = false
                from = null
            }) {
                Text("取消")
            }
        },
    )
}
