package org.dirtome.app

import android.os.Binder
import java.io.IOException
import java.nio.file.DirectoryIteratorException
import java.nio.file.DirectoryStream
import java.nio.file.Files
import java.nio.file.LinkOption.NOFOLLOW_LINKS
import java.nio.file.Path
import java.nio.file.Paths
import java.nio.file.SecureDirectoryStream
import java.nio.file.attribute.BasicFileAttributeView
import kotlin.system.exitProcess
import org.dirtome.core.childPath

private const val ENTRY_LIMIT = 4_000

/** 跨程序一次最多約 1 MB 且由多個呼叫共用；整批先限制在 256 KB 內才不會傳送失敗。 */
private const val PARCEL_LIMIT = 256 * 1024
private const val USER_RANGE = 100_000

/** 清單因數量或大小上限而不完整時，附在最後的標記；其他筆都以 "D:" 或 "F:" 開頭，不會混淆。 */
internal const val TRUNCATED_ROW = "T:"

/** 呼叫者所屬使用者的儲存空間；系統用 uid 的十萬位數區分使用者與工作設定檔。 */
internal fun storageRoot(uid: Int): String? =
    if (uid < 0) null else "/storage/emulated/${uid / USER_RANGE}"

/** 由 Shizuku 在另一個程序啟動，需要無參數建構子。只列名稱，不開啟檔案內容。 */
class ShizukuDirService internal constructor(private val root: () -> String?) :
    IShizukuDirService.Stub() {
    constructor() : this({ storageRoot(Binder.getCallingUid()) })

    /** 這裡的權限比 App 高，所以不信任呼叫端，自己再確認一次位置。 */
    override fun listDirectory(path: String?): List<String> {
        val top = requireNotNull(root())
        require(path != null && isRestrictedAndroidPath(path, top))
        var truncated = false
        val rows = listOneLevel(path, top) { truncated = true }
        return if (truncated) rows + TRUNCATED_ROW else rows
    }

    override fun destroy() {
        exitProcess(0)
    }
}

/** 系統不支援以已開啟的目錄為基準操作時，一律拒絕。 */
internal fun requireSecure(stream: DirectoryStream<Path>): SecureDirectoryStream<Path> {
    if (stream is SecureDirectoryStream<Path>) return stream
    stream.close()
    throw IllegalStateException()
}

/** 從根目錄逐層開啟；每一層都以上一層已開啟的目錄為基準且不跟隨連結，途中被換掉也走不出去。 */
private fun openDirectory(root: String, segments: List<String>): SecureDirectoryStream<Path> {
    var dir = requireSecure(Files.newDirectoryStream(Paths.get(root)))
    for (segment in segments) {
        dir = dir.use { it.newDirectoryStream(Paths.get(segment), NOFOLLOW_LINKS) }
    }
    return dir
}

/** 位置不合格時丟出 IllegalArgumentException，讀不到時丟出 IllegalStateException；兩者都能跨程序傳回。 */
internal fun listOneLevel(
    path: String,
    root: String,
    limit: Int = ENTRY_LIMIT,
    onTruncated: () -> Unit = {},
): List<String> {
    require(path == root || path.startsWith("$root/"))
    require(path.drop(1).split('/').all { childPath("/", it) != null })
    val segments = if (path == root) emptyList() else path.removePrefix("$root/").split('/')
    val opened =
        try {
            openDirectory(root, segments)
        } catch (_: IOException) {
            throw IllegalArgumentException()
        }
    try {
        val rows = mutableListOf<String>()
        var size = 0
        opened.use { dir ->
            for (child in dir) {
                val name = child.fileName.toString()
                if (childPath(path, name) == null) continue
                val metadata =
                    try {
                        dir.getFileAttributeView(
                                child.fileName,
                                BasicFileAttributeView::class.java,
                                NOFOLLOW_LINKS,
                            )
                            .readAttributes()
                    } catch (_: IOException) {
                        continue
                    }
                val kind =
                    when {
                        metadata.isSymbolicLink || metadata.isOther -> continue
                        metadata.isDirectory -> "D:"
                        else -> "F:"
                    }
                // 每字 2 位元組，另計前綴、長度欄位與補齊。
                size += name.length * 2 + 16
                if (rows.size >= limit || size > PARCEL_LIMIT) {
                    onTruncated()
                    break
                }
                rows += kind + name
            }
        }
        return rows
    } catch (_: IOException) {
        throw IllegalStateException()
    } catch (_: DirectoryIteratorException) {
        throw IllegalStateException()
    }
}
