package org.dirtome.app

import android.content.Context
import android.net.Uri
import android.os.Environment
import android.provider.DocumentsContract
import android.provider.DocumentsContract.Document
import java.io.File
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.attribute.BasicFileAttributes
import org.dirtome.core.*

private const val LOCAL = "com.android.externalstorage.documents"
private const val FILE = "file:"
private const val VOLUME = "volume:"
private const val CHILD_NAME_LIMIT = 100

/** Lists one level of local metadata. Never opens a document stream. */
internal class Browser(private val context: Context) {
    private val root = Environment.getExternalStorageDirectory().absolutePath
    private var activeTree: Uri? = null
    private val rules by lazy {
        try {
            context.assets.open("android-rules.pack").use { Rules.load(it, root) }
        } catch (_: java.io.IOException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }
    }

    fun internal(): Entry {
        activeTree = null
        return Entry(FILE + root, context.getString(R.string.nav_internal_storage), true)
    }

    fun downloads(): Entry {
        activeTree = null
        return Entry(
            FILE + File(root, Environment.DIRECTORY_DOWNLOADS).absolutePath,
            Environment.DIRECTORY_DOWNLOADS,
            true,
        )
    }

    // Only the platform local storage provider has a known volume + relative path contract.
    private fun identity(id: String): String {
        val volume = id.substringBefore(':')
        require(volume.matches(Regex("[a-zA-Z0-9_-]+")) && ':' in id)
        val relative = id.substringAfter(':')
        if (relative.isNotEmpty()) require(relative.split('/').all { childPath("/", it) != null })
        return documentPath(id, root)?.let { FILE + it } ?: VOLUME + id
    }

    private fun documentId(key: String): String {
        if (key.startsWith(VOLUME)) return key.removePrefix(VOLUME)
        val path = key.removePrefix(FILE)
        require(path == root || path.startsWith("$root/"))
        return "primary:" + path.removePrefix(root).removePrefix("/")
    }

    fun tree(uri: Uri): Entry {
        if (uri.scheme != "content" || uri.authority != LOCAL || !DocumentsContract.isTreeUri(uri))
            throw SecurityException()
        val id = DocumentsContract.getTreeDocumentId(uri)
        require(id.substringBefore(':').isNotBlank() && ':' in id)
        val name =
            id.substringAfter(':').substringAfterLast('/').ifBlank { id.substringBefore(':') }
        val key = identity(id)
        activeTree = uri
        return Entry(key, name, true)
    }

    internal fun mediaVerdict(path: String) =
        rules?.forMutation(path) { dir ->
            if (!dir.startsWith("$root/") && dir != root) null
            else local(dir).mapTo(hashSetOf()) { it.name }
        }

    fun describe(item: Entry): Entry {
        val path =
            when {
                item.id.startsWith(FILE) -> item.id.removePrefix(FILE)
                else -> null
            } ?: return item
        val result = rules?.evaluate(path) ?: return item
        return item.copy(description = result.purpose, light = result.light)
    }

    fun list(folder: Entry): List<Entry> =
        reach(folder, ::local, ::documents)
            .sortedWith(
                compareByDescending<Entry> { it.directory }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            )
            .map(::describe)

    /** 詢問 AI 時使用：只讀少量名稱，不排序也不查規則。資料夾本身或上層是敏感名稱時不列舉。 */
    fun childNames(
        folder: Entry,
        limit: Int = CHILD_NAME_LIMIT,
        check: () -> Unit = {},
    ): List<String> {
        if (!previewPathAllowed(documentId(folder.id).substringAfter(':'))) return emptyList()
        check()
        return reach(
            folder,
            local = { path ->
                Files.newDirectoryStream(localDirectory(path)).use { stream ->
                    stream
                        .asSequence()
                        .onEach { check() }
                        .take(limit)
                        .map { it.fileName.toString() }
                        .filter { childPath(path, it) != null }
                        .toList()
                }
            },
            documents = { uri ->
                val (parent, children) = childrenOf(uri)
                val columns = arrayOf(Document.COLUMN_DOCUMENT_ID, Document.COLUMN_DISPLAY_NAME)
                val cursor =
                    context.contentResolver.query(children, columns, null, null, null)
                        ?: throw SecurityException()
                cursor.use {
                    generateSequence { if (it.moveToNext()) it else null }
                        .onEach { check() }
                        .take(limit)
                        .mapNotNull { row ->
                            val id = row.getString(0)
                            if (id == null || !directChild(parent, id)) null else row.getString(1)
                        }
                        .toList()
                }
            },
        )
    }

    private fun <T> reach(
        folder: Entry,
        local: (String) -> List<T>,
        documents: (Uri) -> List<T>,
    ): List<T> {
        val id = documentId(folder.id)
        val grants =
            context.contentResolver.persistedUriPermissions
                .filter { it.isReadPermission }
                .map { it.uri }
        fun covers(uri: Uri): Boolean {
            if (uri.authority != LOCAL || !DocumentsContract.isTreeUri(uri)) return false
            val base = DocumentsContract.getTreeDocumentId(uri)
            return id == base || id.startsWith(if (base.endsWith(':')) base else "$base/")
        }
        val preferred =
            activeTree?.takeIf {
                covers(it) &&
                    context.checkUriPermission(
                        it,
                        android.os.Process.myPid(),
                        android.os.Process.myUid(),
                        android.content.Intent.FLAG_GRANT_READ_URI_PERMISSION,
                    ) == android.content.pm.PackageManager.PERMISSION_GRANTED
            }
        val grant = preferred ?: grants.firstOrNull(::covers)
        return when {
            preferred != null ->
                documents(DocumentsContract.buildDocumentUriUsingTree(preferred, id))
            folder.id.startsWith(FILE) && Environment.isExternalStorageManager() ->
                local(folder.id.removePrefix(FILE))
            grant != null -> documents(DocumentsContract.buildDocumentUriUsingTree(grant, id))
            else -> throw SecurityException()
        }
    }

    private fun localDirectory(path: String): java.nio.file.Path {
        if (!Environment.isExternalStorageManager()) throw SecurityException()
        val dir = File(path)
        require(path == root || path.startsWith("$root/"))
        require(dir.canonicalPath == path && Files.isDirectory(dir.toPath(), NOFOLLOW_LINKS))
        return dir.toPath()
    }

    private fun local(path: String): List<Entry> =
        Files.newDirectoryStream(localDirectory(path)).use { stream ->
            stream.mapNotNull { child ->
                val name = child.fileName.toString()
                val key = childPath(path, name) ?: return@mapNotNull null
                val metadata =
                    try {
                        Files.readAttributes(child, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                    } catch (_: java.io.IOException) {
                        return@mapNotNull null
                    }
                if (metadata.isSymbolicLink || metadata.isOther) null
                else Entry(FILE + key, name, metadata.isDirectory)
            }
        }

    private fun childrenOf(uri: Uri): Pair<String, Uri> {
        if (uri.authority != LOCAL || uri.scheme != "content") throw SecurityException()
        val parent = DocumentsContract.getDocumentId(uri)
        val tree = DocumentsContract.getTreeDocumentId(uri)
        val prefix = if (tree.endsWith(':')) tree else "$tree/"
        require(parent == tree || parent.startsWith(prefix))
        return parent to DocumentsContract.buildChildDocumentsUriUsingTree(uri, parent)
    }

    private fun documents(uri: Uri): List<Entry> {
        val (parent, children) = childrenOf(uri)
        val columns =
            arrayOf(
                Document.COLUMN_DOCUMENT_ID,
                Document.COLUMN_DISPLAY_NAME,
                Document.COLUMN_MIME_TYPE,
                Document.COLUMN_FLAGS,
            )
        val cursor =
            context.contentResolver.query(children, columns, null, null, null)
                ?: throw SecurityException()
        return cursor.use {
            buildList {
                    while (it.moveToNext()) {
                        val id = it.getString(0) ?: continue
                        if (
                            !directChild(parent, id) ||
                                it.getInt(3) and Document.FLAG_VIRTUAL_DOCUMENT != 0
                        )
                            continue
                        add(
                            Entry(
                                identity(id),
                                it.getString(1) ?: continue,
                                it.getString(2) == Document.MIME_TYPE_DIR,
                            )
                        )
                    }
                }
                .distinctBy { it.id }
        }
    }
}
