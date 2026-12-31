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

/** 讓系統的資料夾選擇畫面直接停在這個位置。 */
internal fun folderHint(entry: Entry): Uri? {
    val root = Environment.getExternalStorageDirectory().absolutePath
    val path = entry.id.removePrefix(FILE)
    if (!entry.id.startsWith(FILE) || !path.startsWith("$root/")) return null
    return DocumentsContract.buildDocumentUri(LOCAL, "primary:" + path.removePrefix("$root/"))
}

enum class Access {
    /** 完整讀到，包含真的沒有內容的資料夾。 */
    Complete,
    /** 項目過多，只列出一部分。 */
    Truncated,
    /** 系統擋住完整清單，只列出已安裝且資料夾確實存在的 App；不含已移除 App 的殘留。 */
    InstalledOnly,
    /** 沒有權限或服務沒有回應；項目可能是空的或不完整。 */
    Blocked,
}

internal class Listing(val items: List<Entry>, val access: Access = Access.Complete)

/** 只有 Android/data 與 Android/obb 本身，不含更深的資料夾。 */
internal fun isAppContainerDir(path: String, root: String): Boolean =
    isRestrictedAndroidPath(path, root) && path.removePrefix("$root/").count { it == '/' } == 1

private fun realDirectory(path: String): Boolean =
    try {
        val metadata =
            Files.readAttributes(
                File(path).toPath(),
                BasicFileAttributes::class.java,
                NOFOLLOW_LINKS,
            )
        metadata.isDirectory && !metadata.isSymbolicLink
    } catch (_: java.io.IOException) {
        false
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        false
    }

/**
 * 逐一確認資料夾真的存在才列出。
 * 優先從上層以 SecureDirectoryStream 逐層開啟（避免 TOCTOU）；
 * 若系統 FUSE 拒絕 opendir（如 Android 14/15 的 Android/data 只允許穿越不允許列舉），
 * 在確認上層目錄非符號連結後退回逐項 lstat（NOFOLLOW_LINKS），絕不跟隨連結。
 */
internal fun installedAppFolders(dirPath: String, packages: List<String>): List<Entry> {
    val containerFile = File(dirPath)
    val androidFile = containerFile.parentFile ?: return emptyList()
    val containerName = containerFile.name
    if (containerName.isEmpty() || !realDirectory(androidFile.path) || !realDirectory(dirPath))
        return emptyList()
    val distinct = packages.distinct()
    val viaStream =
        try {
            Files.newDirectoryStream(androidFile.toPath()).use { parent ->
                val secureParent =
                    parent as? java.nio.file.SecureDirectoryStream<java.nio.file.Path>
                        ?: return@use null
                secureParent
                    .newDirectoryStream(java.nio.file.Paths.get(containerName), NOFOLLOW_LINKS)
                    .use { container ->
                        val secureContainer =
                            container as? java.nio.file.SecureDirectoryStream<java.nio.file.Path>
                                ?: return@use null
                        distinct.mapNotNull { name ->
                            val full = childPath(dirPath, name) ?: return@mapNotNull null
                            val attrs =
                                try {
                                    secureContainer
                                        .getFileAttributeView(
                                            java.nio.file.Paths.get(name),
                                            java.nio.file.attribute.BasicFileAttributeView::class
                                                .java,
                                            NOFOLLOW_LINKS,
                                        )
                                        ?.readAttributes()
                                } catch (_: java.io.IOException) {
                                    null
                                } catch (_: SecurityException) {
                                    null
                                }
                            if (attrs != null && attrs.isDirectory && !attrs.isSymbolicLink) {
                                Entry(FILE + full, name, true)
                            } else null
                        }
                    }
            }
        } catch (_: java.io.IOException) {
            null
        } catch (_: SecurityException) {
            null
        }
    if (viaStream != null) return viaStream
    return distinct.mapNotNull { name ->
        childPath(dirPath, name)?.takeIf(::realDirectory)?.let { Entry(FILE + it, name, true) }
    }
}

/** Lists one level of local metadata. Never opens a document stream. */
internal class Browser(
    private val context: Context,
    /** 一般方式列不出的位置才會用到；只供瀏覽，回傳 null 代表目前不能用。 */
    private val privileged: (String) -> List<String>? = { ShizukuBridge.list(context, it) },
) {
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

    fun list(folder: Entry): List<Entry> = read(folder).items

    fun read(folder: Entry): Listing {
        val found =
            if (folder.restrictedFolder()) withInstalledApps(folder, restricted(folder))
            else Listing(reach(folder, ::local, ::documents))
        val sorted =
            found.items.sortedWith(
                compareByDescending<Entry> { it.directory }
                    .thenBy(String.CASE_INSENSITIVE_ORDER) { it.name }
            )
        return Listing(
            sorted.map { item ->
                val described = describe(item)
                if (described.description.isBlank() && item.description.isNotBlank()) {
                    described.copy(description = item.description)
                } else described
            },
            found.access,
        )
    }

    /** 先用已授權的資料夾，再用 Shizuku；最後的一般方式不保證完整，所以仍標示為沒有權限。 */
    private fun restricted(folder: Entry): Listing {
        val path = folder.id.removePrefix(FILE)
        coveringGrant(folder)?.let { (grant, id) ->
            val docs = attempt { documents(DocumentsContract.buildDocumentUriUsingTree(grant, id)) }
            if (docs != null && (docs.isNotEmpty() || !isAppContainerDir(path, root))) {
                return Listing(docs, Access.Complete)
            }
        }
        privileged(path)?.let { rows ->
            val items =
                rows.mapNotNull { row ->
                    val directory = row.startsWith("D:")
                    if (!directory && !row.startsWith("F:")) return@mapNotNull null
                    val name = row.drop(2)
                    childPath(path, name)?.let { Entry(FILE + it, name, directory) }
                }
            return Listing(items, if (TRUNCATED_ROW in rows) Access.Truncated else Access.Complete)
        }
        return Listing(attempt { local(path) }.orEmpty(), Access.Blocked)
    }

    /** 受阻或讀不到任何項目時，補上已安裝 App 的真實資料夾；一個都找不到就維持原本的結果。 */
    private fun withInstalledApps(folder: Entry, found: Listing): Listing {
        val path = folder.id.removePrefix(FILE)
        if (found.access != Access.Blocked && found.items.isNotEmpty()) return found
        if (!isAppContainerDir(path, root)) return found
        val labels = installedAppLabels()
        val apps =
            installedAppFolders(path, labels.keys.toList()).map { entry ->
                val label = labels[entry.name].orEmpty()
                if (label.isNotBlank() && label != entry.name) entry.copy(description = label)
                else entry
            }
        if (apps.isEmpty()) return found
        return Listing((found.items + apps).distinctBy { it.id }, Access.InstalledOnly)
    }

    private fun installedAppLabels(): Map<String, String> =
        try {
            val pm = context.packageManager
            pm.getInstalledApplications(0).associate { info ->
                val label = runCatching { pm.getApplicationLabel(info).toString().trim() }.getOrDefault("")
                info.packageName to label
            }
        } catch (_: RuntimeException) {
            // 系統服務中斷或回應過大時，當作沒有這份清單。
            emptyMap()
        }

    private fun <T> attempt(read: () -> List<T>): List<T>? =
        try {
            read()
        } catch (_: java.io.IOException) {
            null
        } catch (_: java.nio.file.DirectoryIteratorException) {
            null
        } catch (_: SecurityException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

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

    private fun coveringGrant(folder: Entry): Pair<Uri, String>? {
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
        val grant = preferred ?: grants.firstOrNull(::covers) ?: return null
        return grant to id
    }

    private fun <T> reach(
        folder: Entry,
        local: (String) -> List<T>,
        documents: (Uri) -> List<T>,
        treeFirst: Boolean = false,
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
            treeFirst && grant != null ->
                documents(DocumentsContract.buildDocumentUriUsingTree(grant, id))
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
