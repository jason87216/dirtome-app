package org.dirtome.app

import android.os.Environment
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts.*
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.lifecycle.viewmodel.compose.viewModel
import java.io.ByteArrayOutputStream
import kotlinx.coroutines.*
import org.dirtome.core.childPath
import org.json.JSONArray
import org.json.JSONObject

private const val LIMIT = 8 * 1024 * 1024

internal fun backupText(rows: List<Entry>): String {
    val items = JSONArray()
    rows.forEach {
        items.put(
            JSONObject()
                .put("id", it.id)
                .put("name", it.name)
                .put("directory", it.directory)
                .put("note", it.note)
                .put("tags", it.tags)
                .put("favorite", it.favorite)
                .put("ai", it.ai)
        )
    }
    return JSONObject().put("format", "dirtome-android-1").put("items", items).toString()
}

internal fun readBackup(text: String, root: String): List<Entry> {
    val json = JSONObject(text)
    require(json.getString("format") == "dirtome-android-1")
    val items = json.getJSONArray("items")
    val ids = hashSetOf<String>()
    return List(items.length()) { i ->
        val item = items.getJSONObject(i)
        val id = item.get("id") as String
        val name = item.get("name") as String
        val directory = item.get("directory") as Boolean
        require(ids.add(id))
        val path =
            when {
                id == "file:$root" -> ""
                id.startsWith("file:$root/") -> id.removePrefix("file:$root/")
                id.matches(Regex("volume:[a-zA-Z0-9_-]+:.*")) ->
                    id.substringAfter("volume:").substringAfter(':')
                else -> throw IllegalArgumentException("unknown location")
            }
        if (path.isNotEmpty()) {
            require(path.split('/').all { childPath("/", it) != null })
            require(name == path.substringAfterLast('/'))
        } else require(directory && (id == "file:$root" || id.endsWith(':')))
        Entry(
            id,
            name,
            directory,
            note = item.get("note") as String,
            tags = item.get("tags") as String,
            favorite = item.get("favorite") as Boolean,
            ai = item.get("ai") as String,
        )
    }
}

internal fun missingRecords(rows: List<Entry>, existing: List<Entry>): List<Entry> {
    val ids = existing.mapTo(hashSetOf()) { it.id }
    return rows.filterNot { it.id in ids }
}

@Composable
internal fun BackupSettings() {
    val vm: AppViewModel = viewModel()
    val state by vm.state.collectAsState()
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var pending by remember { mutableStateOf<List<Entry>?>(null) }
    var busy by remember { mutableStateOf(false) }
    var status by remember { mutableStateOf("") }
    val export =
        rememberLauncherForActivityResult(CreateDocument("application/json")) { uri ->
            if (uri != null)
                scope.launch {
                    busy = true
                    val snapshot = state.saved
                    val ok =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                    val bytes = backupText(snapshot).toByteArray()
                                    require(bytes.size <= LIMIT)
                                    requireNotNull(
                                            context.contentResolver.openOutputStream(uri, "wt")
                                        )
                                        .use { it.write(bytes) }
                                }
                                .isSuccess
                        }
                    status =
                        if (ok) context.getString(R.string.nav_backup_complete)
                        else context.getString(R.string.nav_could_not_write_backup)
                    busy = false
                }
        }
    val importer =
        rememberLauncherForActivityResult(OpenDocument()) { uri ->
            if (uri != null)
                scope.launch {
                    busy = true
                    pending =
                        withContext(Dispatchers.IO) {
                            runCatching {
                                    val out = ByteArrayOutputStream()
                                    requireNotNull(context.contentResolver.openInputStream(uri))
                                        .use {
                                            val buffer = ByteArray(8192)
                                            while (true) {
                                                ensureActive()
                                                val n = it.read(buffer)
                                                if (n < 0) break
                                                require(out.size() + n <= LIMIT)
                                                out.write(buffer, 0, n)
                                            }
                                        }
                                    readBackup(
                                        out.toByteArray()
                                            .decodeToString(throwOnInvalidSequence = true),
                                        Environment.getExternalStorageDirectory().path,
                                    )
                                }
                                .getOrNull()
                        }
                    status =
                        if (pending == null)
                            context.getString(R.string.nav_cannot_read_this_backup_or)
                        else ""
                    busy = false
                }
        }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        OutlinedButton(
            onClick = { export.launch("DirTome.json") },
            enabled = !busy && !state.busy && state.saved.isNotEmpty(),
            modifier = Modifier.weight(1f),
        ) {
            Text(context.getString(R.string.nav_export_backup))
        }
        OutlinedButton(
            onClick = { importer.launch(arrayOf("application/json", "text/plain")) },
            enabled = !busy && !state.busy,
            modifier = Modifier.weight(1f),
        ) {
            Text(context.getString(R.string.nav_open_backup))
        }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth().padding(top = 8.dp))
    if (status.isNotEmpty()) Text(status, Modifier.padding(top = 6.dp))
    pending?.let { rows ->
        val fresh = remember(rows, state.saved) { missingRecords(rows, state.saved) }
        AlertDialog(
            onDismissRequest = { pending = null },
            title = { Text(context.getString(R.string.nav_add_missing_records_only)) },
            text = {
                Text(
                    context.getString(
                        R.string.nav_restore_count,
                        fresh.size,
                        rows.size - fresh.size,
                    )
                )
            },
            confirmButton = {
                TextButton(
                    {
                        pending = null
                        vm.restore(fresh) { ok ->
                            status =
                                if (ok) context.getString(R.string.nav_restore_complete)
                                else context.getString(R.string.nav_restore_failed_no_records_added)
                        }
                    },
                    enabled = fresh.isNotEmpty() && !state.busy,
                ) {
                    Text(context.getString(R.string.nav_restore))
                }
            },
            dismissButton = {
                TextButton({ pending = null }) { Text(context.getString(R.string.nav_cancel)) }
            },
        )
    }
}
