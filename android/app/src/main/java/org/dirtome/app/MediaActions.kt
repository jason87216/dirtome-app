package org.dirtome.app

import android.app.Activity
import android.content.ContentUris
import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns
import android.system.Os
import android.system.OsConstants
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.IntentSenderRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.platform.LocalContext
import java.io.File
import kotlinx.coroutines.*
import org.dirtome.core.Match
import org.dirtome.core.MediaSnapshot
import org.dirtome.core.Mutation
import org.dirtome.core.Permissions
import org.dirtome.core.canOfferMedia
import org.dirtome.core.canRequestMedia

private data class MediaItem(val uri: Uri, val snapshot: MediaSnapshot)

// Do not accept a URI supplied by an Intent, the UI or the AI. Resolve the exact
// local path and require agreement between MediaStore and the filesystem.
private fun inspect(context: Context, path: String): MediaItem? {
    if (!Environment.isExternalStorageManager()) return null
    val root = Environment.getExternalStorageDirectory()
    val file = File(path)
    if (!path.startsWith(root.path + "/") || file.canonicalPath != path) return null
    val stat = Os.lstat(path)
    if (!OsConstants.S_ISREG(stat.st_mode) || stat.st_ino == 0L || stat.st_nlink != 1L) return null
    val volume = MediaStore.VOLUME_EXTERNAL_PRIMARY
    val columns =
        arrayOf(
            MediaColumns._ID,
            MediaColumns.DATA,
            MediaColumns.GENERATION_MODIFIED,
            MediaColumns.SIZE,
            MediaColumns.DATE_MODIFIED,
            MediaStore.Files.FileColumns.MEDIA_TYPE,
        )
    val cursor =
        context.contentResolver.query(
            MediaStore.Files.getContentUri(volume),
            columns,
            "${MediaColumns.DATA} = ? AND is_pending = 0 AND is_trashed = 0",
            arrayOf(path),
            null,
        ) ?: return null
    return cursor.use {
        if (it.count != 1 || !it.moveToFirst() || columns.indices.any(it::isNull)) return null
        if (
            it.getString(1) != path ||
                it.getLong(3) != stat.st_size ||
                it.getLong(4) != stat.st_mtime
        )
            return null
        val collection =
            when (it.getInt(5)) {
                MediaStore.Files.FileColumns.MEDIA_TYPE_IMAGE ->
                    MediaStore.Images.Media.getContentUri(volume)
                MediaStore.Files.FileColumns.MEDIA_TYPE_VIDEO ->
                    MediaStore.Video.Media.getContentUri(volume)
                MediaStore.Files.FileColumns.MEDIA_TYPE_AUDIO ->
                    MediaStore.Audio.Media.getContentUri(volume)
                else -> return null
            }
        val id = it.getLong(0)
        MediaItem(
            ContentUris.withAppendedId(collection, id),
            MediaSnapshot(
                path,
                id,
                it.getLong(2),
                "${stat.st_dev}:${stat.st_ino}",
                stat.st_size,
                stat.st_mtime,
            ),
        )
    }
}

@Composable
internal fun MediaActions(
    entry: Entry,
    prefs: UiPrefs,
    verdict: (String) -> Match?,
    refresh: () -> Unit,
) {
    if (
        entry.directory ||
            !prefs.allowTrash ||
            !entry.id.startsWith("file:") ||
            entry.light == "red"
    )
        return
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val path = entry.id.removePrefix("file:")
    var pending by remember(entry.id) { mutableStateOf<MediaItem?>(null) }
    var step by remember(entry.id) { mutableIntStateOf(0) }
    var action by remember(entry.id) { mutableStateOf<Mutation?>(null) }
    var waiting by remember { mutableStateOf(false) }
    var feedback by remember { mutableStateOf("") }
    val launcher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartIntentSenderForResult()) {
            result ->
            waiting = false
            if (result.resultCode == Activity.RESULT_OK) refresh() else feedback = "已取消系統操作。"
        }

    fun request(op: Mutation, confirmations: Int = 0) {
        if (waiting) return
        waiting = true
        feedback = ""
        action = null
        scope.launch {
            try {
                val enabled = Permissions(delete = prefs.allowTrash, permanent = prefs.allowErase)
                val checked =
                    withContext(Dispatchers.IO) {
                        val current = checkNotNull(inspect(context, path))
                        val rule = checkNotNull(verdict(path))
                        val root = Environment.getExternalStorageDirectory().path
                        if (confirmations == 0) {
                            check(canOfferMedia(root, current.snapshot, rule, op, enabled))
                        } else {
                            val initial = checkNotNull(pending)
                            check(current.uri == initial.uri)
                            check(
                                canRequestMedia(
                                    root,
                                    current.snapshot,
                                    initial.snapshot,
                                    rule,
                                    op,
                                    enabled,
                                    confirmations,
                                )
                            )
                        }
                        current
                    }
                if (confirmations == 0) {
                    pending = checked
                    step = 1
                    action = op
                    waiting = false
                } else {
                    val request =
                        withContext(Dispatchers.IO) {
                            val resolver = context.contentResolver
                            when (op) {
                                Mutation.TRASH ->
                                    MediaStore.createTrashRequest(
                                        resolver,
                                        listOf(checked.uri),
                                        true,
                                    )
                                Mutation.ERASE ->
                                    MediaStore.createDeleteRequest(resolver, listOf(checked.uri))
                                else -> error("Unsupported action")
                            }
                        }
                    check(prefs.allowTrash && (op != Mutation.ERASE || prefs.allowErase))
                    launcher.launch(IntentSenderRequest.Builder(request).build())
                }
            } catch (cancel: CancellationException) {
                throw cancel
            } catch (_: Exception) {
                feedback = "無法確認檔案或系統不支援這項操作，已停止。"
                waiting = false
            }
        }
    }
    TextButton({ request(Mutation.TRASH) }, enabled = !waiting) { Text("移到系統回收筒") }
    if (prefs.allowErase)
        TextButton({ request(Mutation.ERASE) }, enabled = !waiting) {
            Text("永久刪除…", color = MaterialTheme.colorScheme.error)
        }
    if (feedback.isNotBlank()) Text(feedback)
    action?.let { op ->
        val permanent = op == Mutation.ERASE
        AlertDialog(
            onDismissRequest = { action = null },
            title = {
                Text(if (!permanent) "移到系統回收筒？" else if (step == 1) "要永久刪除？" else "最後確認，無法復原")
            },
            text = {
                Text(
                    path +
                        "\n\n" +
                        when (entry.light) {
                            "white" -> "用途尚未確認。"
                            "yellow" -> "可能需要手動重建，請確認已備份。"
                            else -> ""
                        } +
                        if (permanent) "這個操作會略過回收筒。" else "可在系統相簿的保留期限內復原。"
                )
            },
            dismissButton = { TextButton({ action = null }) { Text("取消") } },
            confirmButton = {
                TextButton({ if (permanent && step == 1) step = 2 else request(op, step) }) {
                    Text(if (!permanent) "交由系統確認" else if (step == 1) "繼續確認" else "確認永久刪除")
                }
            },
        )
    }
}
