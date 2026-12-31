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
    val context = androidx.compose.ui.platform.LocalContext.current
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
        Text(
            context.getString(R.string.nav_import_ai_answer),
            style = MaterialTheme.typography.titleLarge,
        )
        TextButton(onClick = close) { Text(context.getString(R.string.nav_cancel_import)) }
        if (current == null) {
            Text(context.getString(R.string.nav_select_a_previously_browsed_or))
            OutlinedTextField(
                query,
                { query = it },
                label = { Text(context.getString(R.string.nav_search_name_or_path)) },
                modifier = Modifier.fillMaxWidth(),
            )
            LazyColumn {
                items(candidates, key = { it.id }) { item ->
                    TextButton(onClick = { target = item }, modifier = Modifier.fillMaxWidth()) {
                        Text(item.name + "\n" + item.id, Modifier.fillMaxWidth())
                    }
                }
                if (candidates.isEmpty())
                    item { Text(context.getString(R.string.nav_no_match_browse_the_folder)) }
            }
        } else {
            Text(current.name, style = MaterialTheme.typography.titleMedium)
            Text(current.id)
            TextButton({ target = null }) {
                Text(context.getString(R.string.nav_choose_another_item))
            }
            if (current.ai.isNotBlank())
                Text(context.getString(R.string.nav_saving_replaces_the_previous_ai))
            LazyColumn(Modifier.weight(1f)) { item { Text(text) } }
            Button({ save(current) }, enabled = !state.busy, modifier = Modifier.fillMaxWidth()) {
                Text(context.getString(R.string.nav_save_this_answer))
            }
        }
    }
}
