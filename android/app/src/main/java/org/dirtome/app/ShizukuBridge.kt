package org.dirtome.app

import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Environment
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.dirtome.core.childPath
import rikka.shizuku.Shizuku

internal enum class ShizukuStatus {
    /** 未安裝，或版本太舊而不支援目前的授權方式。 */
    NotInstalled,
    NotRunning,
    NeedsPermission,
    Ready,
}

internal fun shizukuStatus(
    installed: Boolean,
    binderAlive: Boolean,
    preV11: Boolean,
    granted: Boolean,
): ShizukuStatus =
    when {
        !installed -> ShizukuStatus.NotInstalled
        !binderAlive -> ShizukuStatus.NotRunning
        preV11 -> ShizukuStatus.NotInstalled
        !granted -> ShizukuStatus.NeedsPermission
        else -> ShizukuStatus.Ready
    }

/** Android/data、Android/obb 與其下層；系統不讓一般 App 直接列出這些位置。 */
internal fun isRestrictedAndroidPath(path: String, root: String): Boolean {
    if (!path.startsWith("$root/")) return false
    val parts = path.removePrefix("$root/").split('/')
    return parts.size >= 2 &&
        parts.all { childPath("/", it) != null } &&
        parts[0].equals("Android", ignoreCase = true) &&
        (parts[1].equals("data", ignoreCase = true) || parts[1].equals("obb", ignoreCase = true))
}

internal fun Entry.restrictedFolder(): Boolean =
    id.startsWith("file:") &&
        isRestrictedAndroidPath(
            id.removePrefix("file:"),
            Environment.getExternalStorageDirectory().absolutePath,
        )

/** 選配的唯讀瀏覽管道。任何一步失敗都回傳 null，由呼叫端走原本的方式。 */
internal object ShizukuBridge {
    private const val PACKAGE = "moe.shizuku.privileged.api"
    private const val DOWNLOAD = "https://shizuku.rikka.app/"
    private const val REQUEST = 1101
    private const val STATUS_MILLIS = 5_000L

    private var client: ShizukuClient? = null

    /** 會跨程序查詢，不要在主執行緒呼叫。 */
    fun status(context: Context): ShizukuStatus {
        val installed = runCatching { context.packageManager.getPackageInfo(PACKAGE, 0) }.isSuccess
        val alive = runCatching { Shizuku.pingBinder() }.getOrDefault(false)
        val old = alive && runCatching { Shizuku.isPreV11() }.getOrDefault(true)
        val granted =
            alive &&
                !old &&
                runCatching { Shizuku.checkSelfPermission() == PackageManager.PERMISSION_GRANTED }
                    .getOrDefault(false)
        return shizukuStatus(installed, alive, old, granted)
    }

    /** 依目前狀態進行下一步；打不開對應畫面時回傳 false。 */
    suspend fun advance(context: Context): Boolean =
        try {
            withContext(Dispatchers.IO) {
                    when (status(context)) {
                        ShizukuStatus.NotInstalled ->
                            Intent(Intent.ACTION_VIEW, Uri.parse(DOWNLOAD))
                        ShizukuStatus.NotRunning -> launcher(context)
                        ShizukuStatus.NeedsPermission ->
                            // 選過「不再詢問」後系統不會再跳視窗，只能到 Shizuku 裡開啟。
                            if (Shizuku.shouldShowRequestPermissionRationale()) launcher(context)
                            else {
                                Shizuku.requestPermission(REQUEST)
                                null
                            }
                        ShizukuStatus.Ready -> null
                    }
                }
                ?.let(context::startActivity)
            true
        } catch (cancelled: CancellationException) {
            throw cancelled
        } catch (_: Exception) {
            false
        }

    private fun launcher(context: Context): Intent =
        requireNotNull(context.packageManager.getLaunchIntentForPackage(PACKAGE))

    /** 服務連上、中斷或授權有結果時通知；回傳取消監聽的函式。通知都在主執行緒。 */
    fun observe(changed: () -> Unit): () -> Unit {
        val received = Shizuku.OnBinderReceivedListener { changed() }
        val dead = Shizuku.OnBinderDeadListener { changed() }
        val answered = Shizuku.OnRequestPermissionResultListener { _, _ -> changed() }
        Shizuku.addBinderReceivedListenerSticky(received)
        Shizuku.addBinderDeadListener(dead)
        Shizuku.addRequestPermissionResultListener(answered)
        return {
            Shizuku.removeBinderReceivedListener(received)
            Shizuku.removeBinderDeadListener(dead)
            Shizuku.removeRequestPermissionResultListener(answered)
        }
    }

    /** 會等待連線與回應，只能在背景執行緒呼叫。 */
    fun list(context: Context, path: String): List<String>? {
        val now = runCatching { bounded(STATUS_MILLIS) { status(context) } }.getOrNull()
        return if (now == ShizukuStatus.Ready) client(context).list(path) else null
    }

    @Synchronized
    fun release() {
        client?.release()
    }

    @Synchronized
    private fun client(context: Context): ShizukuClient {
        client?.let {
            return it
        }
        val args =
            Shizuku.UserServiceArgs(ComponentName(context, ShizukuDirService::class.java))
                .daemon(false)
                .processNameSuffix("folders")
                .version(1)
        val made =
            ShizukuClient(
                bind = { Shizuku.bindUserService(args, it) },
                unbind = {
                    // 第一步停止遠端服務；第二步才會清掉 Shizuku 留在本機的連線紀錄。
                    runCatching { Shizuku.unbindUserService(args, it, true) }
                    Shizuku.unbindUserService(args, it, false)
                },
            )
        client = made
        return made
    }
}
