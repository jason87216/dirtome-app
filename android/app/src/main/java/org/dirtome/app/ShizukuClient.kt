package org.dirtome.app

import android.content.ComponentName
import android.content.ServiceConnection
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.RemoteException
import java.util.concurrent.Callable
import java.util.concurrent.CountDownLatch
import java.util.concurrent.ExecutionException
import java.util.concurrent.FutureTask
import java.util.concurrent.TimeUnit.MILLISECONDS
import java.util.concurrent.TimeoutException
import kotlin.concurrent.thread

/** 跨程序呼叫無法中斷，所以放到另一條執行緒，時間到就不再等。 */
internal fun <T> bounded(millis: Long, work: () -> T): T {
    val task = FutureTask(Callable { work() })
    thread(isDaemon = true, name = "shizuku-call") { task.run() }
    return task.get(millis, MILLISECONDS)
}

/**
 * 管理與遠端列舉服務的唯一連線。
 *
 * Shizuku 會在主執行緒走訪沒有加鎖的連線集合，因此 [bind]、[unbind] 與 [current] 都只在主執行緒使用。
 */
internal class ShizukuClient(
    private val bind: (ServiceConnection) -> Unit,
    private val unbind: (ServiceConnection) -> Unit,
    private val connectMillis: Long = 10_000,
    private val listMillis: Long = 10_000,
) {
    private inner class Link : ServiceConnection {
        val answered = CountDownLatch(1)
        @Volatile var service: IShizukuDirService? = null
        var closed = false

        override fun onServiceConnected(name: ComponentName?, binder: IBinder?) {
            if (closed) return
            service = binder?.let(IShizukuDirService.Stub::asInterface)
            answered.countDown()
        }

        override fun onServiceDisconnected(name: ComponentName?) {
            if (closed) return
            service = null
            answered.countDown()
            // 此時 Shizuku 正在走訪連線集合，等它走完再解除。
            main.post { close(this) }
        }
    }

    private val main = Handler(Looper.getMainLooper())
    private var current: Link? = null

    /** 會等待連線與回應，只能在背景執行緒呼叫；任何失敗都回傳 null。 */
    @Synchronized
    fun list(path: String): List<String>? =
        try {
            val service = connect()
            if (service == null) {
                release()
                null
            } else bounded(listMillis) { service.listDirectory(path) }
        } catch (_: TimeoutException) {
            release()
            null
        } catch (e: ExecutionException) {
            // 其他例外是服務正常回覆「讀不到」，連線仍可繼續使用。
            if (e.cause is RemoteException) release()
            null
        }

    fun release() {
        main.post { current?.let(::close) }
    }

    private fun connect(): IShizukuDirService? {
        val task =
            FutureTask(
                Callable {
                    current?.takeIf { it.service?.asBinder()?.isBinderAlive == true } ?: open()
                }
            )
        main.post(task)
        val link =
            try {
                task.get(connectMillis, MILLISECONDS)
            } catch (e: TimeoutException) {
                task.cancel(false)
                throw e
            }
        return if (link.answered.await(connectMillis, MILLISECONDS)) link.service else null
    }

    private fun open(): Link {
        current?.let(::close)
        val next = Link()
        current = next
        try {
            bind(next)
        } catch (_: RuntimeException) {
            close(next)
        }
        return next
    }

    private fun close(link: Link) {
        if (link.closed) return
        link.closed = true
        link.service = null
        link.answered.countDown()
        if (current === link) current = null
        runCatching { unbind(link) }
    }
}
