package org.dirtome.app

import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.util.Size
import androidx.compose.foundation.Image
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.*

internal val LocalAliases = compositionLocalOf { Aliases() }

@Composable
internal fun AliasLine(entry: Entry, prefs: UiPrefs) {
    if (prefs.aliases)
        LocalAliases.current.alias(entry)?.let {
            Text(
                it,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
        }
}

@Composable
internal fun PreviewIcon(entry: Entry, prefs: UiPrefs) {
    val context = LocalContext.current
    if (prefs.thumbnails && (Category.Pictures.matches(entry) || Category.Videos.matches(entry))) {
        val thumb by
            produceState<Bitmap?>(null, entry.id) {
                value =
                    withContext(Dispatchers.IO) {
                        runCatching {
                                readUri(context, entry)?.let { uri ->
                                    context.contentResolver.loadThumbnail(uri, Size(128, 128), null)
                                }
                            }
                            .getOrNull()
                    }
            }
        thumb?.let {
            Image(it.asImageBitmap(), null, Modifier.size(42.dp))
            return
        }
    }
    EntryIcon(entry)
}

internal suspend fun viewFile(context: Context, entry: Entry) {
    val intent =
        withContext(Dispatchers.IO) {
            val uri = requireNotNull(readUri(context, entry))
            val type = context.contentResolver.getType(uri) ?: "*/*"
            Intent(Intent.ACTION_VIEW)
                .setDataAndType(uri, type)
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
    context.startActivity(intent)
}

@Composable
internal fun Trail(entries: List<Entry>, jump: (Int) -> Unit) {
    val scroll = rememberScrollState()
    LaunchedEffect(entries) { scroll.scrollTo(scroll.maxValue) }
    Row(
        Modifier.fillMaxWidth().horizontalScroll(scroll),
        verticalAlignment = androidx.compose.ui.Alignment.CenterVertically,
    ) {
        entries.forEachIndexed { i, entry ->
            if (i > 0) Text("›")
            if (i == entries.lastIndex) Text(entry.name, Modifier.padding(10.dp))
            else TextButton({ jump(i) }) { Text(entry.name) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
internal fun LanguageSettings() {
    val context = LocalContext.current
    val activity = androidx.activity.compose.LocalActivity.current
    val prefs = remember { context.getSharedPreferences("ui", Context.MODE_PRIVATE) }
    val selected = prefs.getString("language", "")
    val choices =
        listOf("" to "跟隨系統 · System", "zh-TW" to "繁體中文", "zh-CN" to "简体中文", "en" to "English")
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        choices.forEach { (tag, label) ->
            FilterChip(
                selected = tag == selected,
                onClick = {
                    if (tag != selected && activity != null) {
                        prefs.edit().putString("language", tag).apply()
                        activity.recreate()
                    }
                },
                label = { Text(label) },
            )
        }
    }
}
