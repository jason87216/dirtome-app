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
            if (result.resultCode == Activity.RESULT_OK) refresh()
            else feedback = context.getString(R.string.nav_system_action_canceled)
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
                feedback = context.getString(R.string.nav_stopped_could_not_verify_this)
                waiting = false
            }
        }
    }
    TextButton({ request(Mutation.TRASH) }, enabled = !waiting) {
        Text(context.getString(R.string.nav_move_to_system_trash))
    }
    if (prefs.allowErase)
        TextButton({ request(Mutation.ERASE) }, enabled = !waiting) {
            Text(
                context.getString(R.string.nav_delete_permanently),
                color = MaterialTheme.colorScheme.error,
            )
        }
    if (feedback.isNotBlank()) Text(feedback)
    action?.let { op ->
        val permanent = op == Mutation.ERASE
        AlertDialog(
            onDismissRequest = { action = null },
            title = {
                Text(
                    if (!permanent) context.getString(R.string.nav_trash_question)
                    else if (step == 1) context.getString(R.string.nav_erase_question)
                    else context.getString(R.string.nav_final_confirmation_this_cannot_be)
                )
            },
            text = {
                Text(
                    path +
                        "\n\n" +
                        when (entry.light) {
                            "white" -> context.getString(R.string.nav_purpose_unknown)
                            "yellow" ->
                                context.getString(R.string.nav_manual_recovery_may_be_required)
                            else -> ""
                        } +
                        if (permanent) context.getString(R.string.nav_this_bypasses_the_trash)
                        else context.getString(R.string.nav_restore_in_the_gallery_before)
                )
            },
            dismissButton = {
                TextButton({ action = null }) { Text(context.getString(R.string.nav_cancel)) }
            },
            confirmButton = {
                TextButton({ if (permanent && step == 1) step = 2 else request(op, step) }) {
                    Text(
                        if (!permanent) context.getString(R.string.nav_confirm_with_system)
                        else if (step == 1) context.getString(R.string.nav_continue)
                        else context.getString(R.string.nav_erase_confirm)
                    )
                }
            },
        )
    }
}
