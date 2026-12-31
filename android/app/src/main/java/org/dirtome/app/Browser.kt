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

internal const val APP_LIST_PERMISSION = "com.android.permission.GET_INSTALLED_APPS"
private const val MIUI_SECURITY_PACKAGE = "com.lbe.security.miui"

// T/TAF 108-2022 §5.2.2 + 小米 MIUI / HyperOS（由 com.lbe.security.miui 提供動態權限）
internal fun needsAppListPermission(context: Context): Boolean =
    try {
        val pm = context.packageManager
        val owner = pm.getPermissionInfo(APP_LIST_PERMISSION, 0).packageName
        val isSystemOwner =
            pm.getApplicationInfo(owner, 0).flags and
                android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
        val enabled =
            owner == MIUI_SECURITY_PACKAGE ||
                android.provider.Settings.Secure.getInt(
                    context.contentResolver,
                    "oem_installed_apps_runtime_permission_enable",
                    0,
                ) == 1
        isSystemOwner &&
            enabled &&
            context.checkSelfPermission(APP_LIST_PERMISSION) !=
                android.content.pm.PackageManager.PERMISSION_GRANTED
    } catch (_: android.content.pm.PackageManager.NameNotFoundException) {
        false
    } catch (_: RuntimeException) {
        false
    }

private const val LOCAL = "com.android.externalstorage.documents"
private const val FILE = "file:"
private const val VOLUME = "volume:"
private const val CHILD_NAME_LIMIT = 100

/** 讓系統的資料夾選擇畫面直接停在這個位置；用「授權樹＋文件」格式，選擇器才能定位到單一 App 的資料夾。 */
internal fun folderHint(entry: Entry): Uri? {
    val root = Environment.getExternalStorageDirectory().absolutePath
    val path = entry.id.removePrefix(FILE)
    if (!entry.id.startsWith(FILE) || !path.startsWith("$root/")) return null
    val id = "primary:" + path.removePrefix("$root/")
    return DocumentsContract.buildDocumentUriUsingTree(
        DocumentsContract.buildTreeDocumentUri(LOCAL, id),
        id,
    )
}

/** 只看位置：敏感名稱底下與 Android/ 內的資料夾不為 AI 展開。 */
internal fun mayExpand(folder: Entry): Boolean {
    val root = Environment.getExternalStorageDirectory().absolutePath
    val path = folder.id.removePrefix(FILE)
    val relative =
        when {
            folder.id.startsWith(VOLUME) -> folder.id.removePrefix(VOLUME).substringAfter(':')
            folder.id.startsWith(FILE) && (path == root || path.startsWith("$root/")) ->
                path.removePrefix(root)
            else -> return false
        }
    return previewPathAllowed(relative)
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

private fun symlinkOrNonDirectory(path: String): Boolean =
    try {
        val metadata =
            Files.readAttributes(
                File(path).toPath(),
                BasicFileAttributes::class.java,
                NOFOLLOW_LINKS,
            )
        metadata.isSymbolicLink || !metadata.isDirectory
    } catch (_: java.io.IOException) {
        false
    } catch (_: SecurityException) {
        false
    } catch (_: IllegalArgumentException) {
        true
    }

/**
 * 結合實際可確認的資料夾與已安裝使用者／桌面 App（比照 ZArchiver 在 Android 14/15 被系統隱藏
 * 第三方 App 資料夾時的顯示方式）：
 * - 容器本身與上層 Android 必須是非符號連結的實體目錄。
 * - 先保留所有可確認真實存在的資料夾（含系統放行的內建程式）。
 * - 再補上使用者安裝或有桌面入口的 App；若該路徑實際上是符號連結或一般檔案，一律拒列。
 */
internal fun appContainerEntries(
    dirPath: String,
    allPackages: List<String>,
    userPackages: Set<String>,
): List<Entry> {
    val containerFile = File(dirPath)
    val androidFile = containerFile.parentFile ?: return emptyList()
    val containerName = containerFile.name
    if (containerName.isEmpty() || !realDirectory(androidFile.path) || !realDirectory(dirPath))
        return emptyList()
    val confirmed = installedAppFolders(dirPath, allPackages)
    val seen = confirmed.mapTo(hashSetOf()) { it.name }
    val extras =
        userPackages.mapNotNull { name ->
            if (name in seen) return@mapNotNull null
            val full = childPath(dirPath, name) ?: return@mapNotNull null
            if (symlinkOrNonDirectory(full)) return@mapNotNull null
            seen += name
            Entry(FILE + full, name, true)
        }
    return confirmed + extras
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
        val grantInfo = try {
            coveringGrant(folder)
        } catch (_: SecurityException) {
            null
        }
        grantInfo?.let { (grant, id) ->
            val docs = attempt { documents(DocumentsContract.buildDocumentUriUsingTree(grant, id)) }
            if (docs != null && (docs.isNotEmpty() || !isAppContainerDir(path, root))) {
                return Listing(docs, Access.Complete)
            }
        }
        val serviceRows = try {
            privileged(path)
        } catch (_: SecurityException) {
            null
        }
        serviceRows?.let { rows ->
            val items =
                rows.mapNotNull { row ->
                    val directory = row.startsWith("D:")
                    if (!directory && !row.startsWith("F:")) return@mapNotNull null
                    val name = row.drop(2)
                    childPath(path, name)?.let { Entry(FILE + it, name, directory) }
                }
            return Listing(items, if (TRUNCATED_ROW in rows) Access.Truncated else Access.Complete)
        }
        val rows = attempt { local(path) }.orEmpty()
        // 單一 App 的資料夾實際讀得到內容時，就不是被鎖住；容器本身可能只讀到一部分，仍維持受阻。
        val readable = rows.isNotEmpty() && !isAppContainerDir(path, root)
        return Listing(rows, if (readable) Access.Complete else Access.Blocked)
    }

    /** 受阻或讀不到任何項目時，補上可確認的資料夾與已安裝使用者 App；一個都沒有就維持原本結果。 */
    private fun withInstalledApps(folder: Entry, found: Listing): Listing {
        val path = folder.id.removePrefix(FILE)
        if (found.access != Access.Blocked && found.items.isNotEmpty()) return found
        if (!isAppContainerDir(path, root)) return found
        val (labels, userPackages) = installedAppInventory()
        val apps =
            appContainerEntries(path, labels.keys.toList(), userPackages).map { entry ->
                val label = labels[entry.name].orEmpty()
                if (label.isNotBlank() && label != entry.name) entry.copy(description = label)
                else entry
            }
        if (apps.isEmpty()) return found
        return Listing((apps + found.items).distinctBy { it.id }, Access.InstalledOnly)
    }

    private fun installedAppInventory(): Pair<Map<String, String>, Set<String>> {
        val pm = context.packageManager
        val labels = linkedMapOf<String, String>()
        val userPackages = linkedSetOf<String>()
        val self = context.packageName
        // 系統服務中斷或回應過大時，個別來源失敗仍保留另一來源。
        runCatching {
            for (info in pm.getInstalledApplications(0)) {
                val label =
                    runCatching { pm.getApplicationLabel(info).toString().trim() }.getOrDefault("")
                labels[info.packageName] = label
                val isSystem =
                    info.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0
                if (!isSystem && info.packageName != self) {
                    userPackages += info.packageName
                }
            }
        }
        runCatching {
            val launcher =
                android.content.Intent(android.content.Intent.ACTION_MAIN)
                    .addCategory(android.content.Intent.CATEGORY_LAUNCHER)
            for (resolved in pm.queryIntentActivities(launcher, 0)) {
                val info = resolved.activityInfo?.applicationInfo ?: continue
                if (info.packageName !in labels) {
                    val label =
                        runCatching { pm.getApplicationLabel(info).toString().trim() }
                            .getOrDefault("")
                    labels[info.packageName] = label
                }
                if (info.packageName != self) {
                    userPackages += info.packageName
                }
            }
        }
        return labels to userPackages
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

    /**
     * 多層匯出使用：把一層內容逐列交給 [visit]，回傳 false 就停止。
     * 只看名稱與類型，不讀內容、不跟隨連結；敏感或受保護的位置不列舉。
     */
    fun walk(folder: Entry, check: () -> Unit, visit: (TreeRow) -> Boolean) {
        if (!mayExpand(folder)) return
        check()
        reach<Unit>(
            folder,
            local = { path ->
                Files.newDirectoryStream(localDirectory(path)).use { stream ->
                    for (child in stream) {
                        check()
                        if (!visit(treeRow(path, child))) break
                    }
                }
                emptyList()
            },
            documents = { uri ->
                if (isLink(folder.id)) throw SecurityException()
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
                cursor.use {
                    while (it.moveToNext()) {
                        check()
                        if (!visit(treeRow(parent, it))) break
                    }
                }
                emptyList()
            },
        )
    }

    private fun treeRow(parent: String, child: java.nio.file.Path): TreeRow {
        val name = child.fileName.toString()
        val key = childPath(parent, name) ?: return TreeRow(null)
        val metadata =
            try {
                Files.readAttributes(child, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
            } catch (_: java.io.IOException) {
                return TreeRow(null)
            } catch (_: SecurityException) {
                return TreeRow(null)
            }
        return when {
            metadata.isSymbolicLink -> TreeRow(Entry(FILE + key, name, false), link = true)
            metadata.isOther -> TreeRow(null)
            else -> TreeRow(Entry(FILE + key, name, metadata.isDirectory))
        }
    }

    private fun treeRow(parent: String, row: android.database.Cursor): TreeRow {
        val id = row.getString(0)
        val name = row.getString(1)
        if (
            id == null ||
                name == null ||
                !directChild(parent, id) ||
                row.getInt(3) and Document.FLAG_VIRTUAL_DOCUMENT != 0
        )
            return TreeRow(null)
        val key =
            try {
                identity(id)
            } catch (_: IllegalArgumentException) {
                return TreeRow(null)
            }
        val entry = Entry(key, name, row.getString(2) == Document.MIME_TYPE_DIR)
        return TreeRow(entry, link = isLink(key))
    }

    private fun isLink(id: String): Boolean =
        id.startsWith(FILE) && Files.isSymbolicLink(File(id.removePrefix(FILE)).toPath())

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
            val rows = stream.mapNotNull { child ->
                val name = child.fileName.toString()
                val key = childPath(path, name) ?: return@mapNotNull null
                val metadata =
                    try {
                        Files.readAttributes(child, BasicFileAttributes::class.java, NOFOLLOW_LINKS)
                    } catch (_: java.io.IOException) {
                        return@mapNotNull null
                    } catch (_: SecurityException) {
                        return@mapNotNull null
                    }
                if (metadata.isSymbolicLink || metadata.isOther) null
                else Entry(FILE + key, name, metadata.isDirectory)
            }
            if (path != "$root/Android") return@use rows
            rows + listOf("data", "obb").mapNotNull { name ->
                val key = "$path/$name"
                if (rows.any { it.name == name } || !realDirectory(key)) null
                else Entry(FILE + key, name, true)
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
