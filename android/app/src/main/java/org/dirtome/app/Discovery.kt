package org.dirtome.app

import android.content.*
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.MediaStore
import android.provider.MediaStore.MediaColumns as M
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.util.zip.GZIPInputStream
import kotlinx.coroutines.*
import org.json.JSONArray
import org.json.JSONObject

internal fun localEntry(root: File, path: String): Entry? {
    if (!path.startsWith(root.path + "/")) return null
    val f = File(path)
    return runCatching {
            if (f.canonicalPath == path && Files.isRegularFile(f.toPath(), NOFOLLOW_LINKS))
                Entry("file:$path", f.name, false)
            else null
        }
        .getOrNull()
}

internal class Recent(context: Context) {
    private val prefs = context.getSharedPreferences("recent", Context.MODE_PRIVATE)

    fun read(): List<Entry> =
        runCatching {
                val rows = JSONArray(prefs.getString("rows", "[]"))
                List(rows.length()) { i ->
                    val row = rows.getJSONArray(i)
                    Entry(row.getString(0), row.getString(1), row.getBoolean(2))
                }
            }
            .getOrDefault(emptyList())

    fun record(entry: Entry) {
        val rows = JSONArray()
        for (item in (listOf(entry) + read()).distinctBy { it.id }.take(30)) rows.put(
            JSONArray().put(item.id).put(item.name).put(item.directory)
        )
        prefs.edit().putString("rows", rows.toString()).apply()
    }

    fun clear() = prefs.edit().clear().apply()
}

internal class Aliases(private val data: JSONObject = JSONObject()) {
    fun alias(entry: Entry): String? =
        data
            .optJSONObject(if (entry.directory) "folders" else "files")
            ?.optString(entry.name)
            ?.takeIf { it.isNotBlank() && it != entry.name }
}

internal fun readAliases(context: Context, simplified: Boolean = false): Aliases =
    runCatching {
            val json =
                GZIPInputStream(
                        context.assets.open(if (simplified) "aliases-cn.pack" else "aliases.pack")
                    )
                    .bufferedReader()
                    .use { JSONObject(it.readText()) }
            require(json.getInt("schema") == 1 && json.getString("kind") == "aliases")
            Aliases(json)
        }
        .getOrElse { Aliases() }

internal data class Catalog(val entries: List<Entry>, val apps: Map<String, String>)

private val collection
    get() = MediaStore.Files.getContentUri(MediaStore.VOLUME_EXTERNAL_PRIMARY)

// A folder is a hint, never proof of ownership or permission to modify a file.
internal fun sourceFolder(relative: String): String? {
    val parents = relative.split('/').dropLast(1)
    if (parents.take(2) == listOf("Android", "media"))
        return parents.getOrNull(2)?.takeIf {
            it.matches(Regex("[a-zA-Z0-9_]+(\\.[a-zA-Z0-9_]+)+"))
        }
    return parents.firstNotNullOfOrNull {
        when (it.lowercase()) {
            "wechat",
            "weixin",
            "微信" -> "WeChat"
            "telegram" -> "Telegram"
            "whatsapp" -> "WhatsApp"
            "line" -> "LINE"
            "instagram" -> "Instagram"
            "qq" -> "QQ"
            else -> null
        }
    }
}

internal suspend fun queryCatalog(context: Context): Catalog =
    withContext(Dispatchers.IO) {
        check(Environment.isExternalStorageManager())
        val root = Environment.getExternalStorageDirectory()
        val entries = linkedMapOf<String, Entry>()
        val apps = mutableMapOf<String, String>()
        val labels = mutableMapOf<String, String>()
        val pm = context.packageManager
        val browser = Browser(context)
        val cursor =
            context.contentResolver.query(
                collection,
                arrayOf(M.DATA, M.OWNER_PACKAGE_NAME),
                "is_pending=0 AND is_trashed=0",
                null,
                "date_modified DESC",
            ) ?: error("index unavailable")
        cursor.use {
            while (it.moveToNext()) {
                ensureActive()
                val path = it.getString(0) ?: continue
                if (
                    path.contains("/.") ||
                        path.contains("/Android/data/") ||
                        path.contains("/Android/obb/")
                )
                    continue
                val entry = localEntry(root, path) ?: continue
                entries[entry.id] = browser.describe(entry)
                val owner =
                    it.getString(1)?.takeIf { pkg -> pkg.isNotBlank() }
                        ?: sourceFolder(path.removePrefix(root.path + "/"))
                        ?: continue
                apps[entry.id] =
                    labels.getOrPut(owner) {
                        runCatching {
                                pm.getApplicationLabel(pm.getApplicationInfo(owner, 0)).toString()
                            }
                            .getOrDefault(owner)
                    }
            }
        }
        Catalog(entries.values.toList(), apps)
    }

// Resolve again when opened. Never grant a whole folder or accept third-party URIs.
internal fun readUri(context: Context, entry: Entry): Uri? {
    if (entry.directory) return null
    val root = Environment.getExternalStorageDirectory()
    val cr = context.contentResolver
    val docId =
        when {
            entry.id.startsWith("file:${root.path}/") -> {
                val path = entry.id.removePrefix("file:")
                if (Environment.isExternalStorageManager()) {
                    if (localEntry(root, path) == null) return null
                    cr.query(
                            collection,
                            arrayOf(M._ID, M.DATA),
                            "_data=? AND is_pending=0 AND is_trashed=0",
                            arrayOf(path),
                            null,
                        )
                        ?.use {
                            if (it.count == 1 && it.moveToFirst() && it.getString(1) == path)
                                return ContentUris.withAppendedId(collection, it.getLong(0))
                        }
                }
                "primary:" + path.removePrefix(root.path + "/")
            }
            entry.id.startsWith("volume:") -> entry.id.removePrefix("volume:")
            else -> return null
        }
    if (docId.substringAfter(':').split('/').any { it.isEmpty() || it == "." || it == ".." })
        return null
    for (grant in cr.persistedUriPermissions) {
        if (
            !grant.isReadPermission ||
                grant.uri.authority != "com.android.externalstorage.documents" ||
                !DocumentsContract.isTreeUri(grant.uri)
        )
            continue
        val parent = DocumentsContract.getTreeDocumentId(grant.uri)
        if (docId.startsWith(if (parent.endsWith(':')) parent else "$parent/"))
            return DocumentsContract.buildDocumentUriUsingTree(grant.uri, docId)
    }
    return null
}
