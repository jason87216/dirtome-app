package org.dirtome.app

import android.content.ClipData
import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.os.Environment
import android.provider.MediaStore
import androidx.core.content.FileProvider
import java.io.File

internal fun stagedAttachment(context: Context, pages: List<String>): File {
    val dir = File(context.cacheDir, "batch-exports")
    dir.mkdirs()
    dir.listFiles()?.filter { it.lastModified() < System.currentTimeMillis() - 86400000L }
        ?.forEach { it.delete() }
    val file = File.createTempFile("DirTome-", ".txt", dir)
    try {
        stageExport(file, pages)
        return file
    } catch (e: Exception) {
        file.delete()
        throw e
    }
}

internal fun shareAttachment(context: Context, file: File): Intent {
    require(file.length() > 0)
    val uri = FileProvider.getUriForFile(context, context.packageName + ".exports", file)
    return Intent(Intent.ACTION_SEND).apply {
        type = "text/plain"
        putExtra(Intent.EXTRA_STREAM, uri)
        clipData = ClipData.newRawUri(file.name, uri)
        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
    }
}

internal fun publishDownload(context: Context, file: File) {
    val resolver = context.contentResolver
    val values = ContentValues().apply {
        put(MediaStore.MediaColumns.DISPLAY_NAME, file.name)
        put(MediaStore.MediaColumns.MIME_TYPE, "text/plain")
        put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
        put(MediaStore.MediaColumns.IS_PENDING, 1)
    }
    val uri = requireNotNull(resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values))
    var pending = true
    try {
        copyVerified(file, { resolver.openOutputStream(uri, it) }, { resolver.openInputStream(uri) })
        values.clear()
        values.put(MediaStore.MediaColumns.IS_PENDING, 0)
        check(resolver.update(uri, values, null, null) == 1)
        pending = false
        resolver.openFileDescriptor(uri, "r")!!.use { check(it.statSize == file.length()) }
    } finally {
        if (pending) runCatching { resolver.delete(uri, null, null) }
    }
}
