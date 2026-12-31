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
    val context = androidx.compose.ui.platform.LocalContext.current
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
    TextButton({ visible = true }) {
        Text(context.getString(R.string.nav_move_notes_here_from_another))
    }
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
        title = {
            Text(
                if (old == null) context.getString(R.string.nav_select_previous_location)
                else context.getString(R.string.nav_confirm_record_transfer)
            )
        },
        text = {
            LazyColumn(Modifier.heightIn(max = 380.dp)) {
                if (old == null) {
                    item { Text(context.getString(R.string.nav_if_you_moved_or_renamed)) }
                    items(possible, key = { it.id }) { item ->
                        TextButton({ from = item }) { Text(item.id, Modifier.fillMaxWidth()) }
                    }
                } else {
                    item { Text(context.getString(R.string.nav_move_count, changes.size)) }
                    if (conflict)
                        item {
                            Text(
                                context.getString(R.string.nav_records_already_exist_here_and),
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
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
                    Text(context.getString(R.string.nav_update_records))
                }
        },
        dismissButton = {
            TextButton({
                visible = false
                from = null
            }) {
                Text(context.getString(R.string.nav_cancel))
            }
        },
    )
}
