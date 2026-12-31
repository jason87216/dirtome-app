package org.dirtome.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.os.SystemClock
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import androidx.annotation.StringRes
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.node.RootForTest
import androidx.compose.ui.platform.AndroidUiDispatcher
import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsNode
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.semantics.getAllSemanticsNodes
import androidx.compose.ui.semantics.getOrNull
import androidx.compose.ui.text.AnnotatedString
import java.util.concurrent.TimeUnit
import kotlin.coroutines.ContinuationInterceptor
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.robolectric.Robolectric
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.shadows.ShadowDialog

/** 透過 Compose 語意樹（與螢幕報讀相同的來源）操作畫面，不需額外的測試函式庫。 */
internal class ComposeProbe(val activity: MainActivity) {
    /** 同一程序跑多個測試時，全域快照的通知只會註冊一次，所以每次都主動送出再等待畫面更新。 */
    fun idle(millis: Long = 100) =
        repeat(4) {
            Snapshot.sendApplyNotifications()
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(millis, TimeUnit.MILLISECONDS)
            // Robolectric 不會自己重畫；手動畫一次才會完成排版與位置回報。
            val view = activity.window.decorView
            if (view.width > 0) {
                val bitmap = Bitmap.createBitmap(view.width, view.height, Bitmap.Config.ARGB_8888)
                view.draw(Canvas(bitmap))
                bitmap.recycle()
            }
        }

    fun text(@StringRes id: Int, vararg args: Any): String = activity.getString(id, *args)

    fun nodes(): List<SemanticsNode> =
        roots(activity.window.decorView).flatMap { it.semanticsOwner.getAllSemanticsNodes(true) }

    private fun roots(view: View): List<RootForTest> =
        (if (view is RootForTest) listOf(view) else emptyList()) +
            if (view is ViewGroup) (0 until view.childCount).flatMap { roots(view.getChildAt(it)) }
            else emptyList()

    fun find(label: String): SemanticsNode? = nodes().firstOrNull { label in labels(it) }

    fun labels(node: SemanticsNode): List<String> =
        node.config.getOrNull(SemanticsProperties.Text).orEmpty().map { it.text } +
            node.config.getOrNull(SemanticsProperties.ContentDescription).orEmpty()

    fun click(label: String) {
        val node =
            nodes().firstOrNull { label in labels(it) && SemanticsActions.OnClick in it.config }
        assertNotNull(label, node)
        assertTrue(label, node!!.config[SemanticsActions.OnClick].action!!.invoke())
        idle()
    }

    /** 對話框有自己的視窗，不在主畫面的語意樹裡。 */
    fun dialogNodes(): List<SemanticsNode> =
        ShadowDialog.getShownDialogs()
            .filter { it.isShowing }
            .mapNotNull { it.window?.decorView }
            .flatMap { roots(it) }
            .flatMap { it.semanticsOwner.getAllSemanticsNodes(true) }

    fun inDialog(label: String) = dialogNodes().any { label in labels(it) }

    fun clickDialog(label: String) {
        val node =
            dialogNodes().firstOrNull {
                label in labels(it) && SemanticsActions.OnClick in it.config
            }
        assertNotNull(label, node)
        assertTrue(label, node!!.config[SemanticsActions.OnClick].action!!.invoke())
        idle()
    }

    /** 背景工作完成的時間不固定，等到條件成立為止。 */
    fun waitUntil(what: String, done: () -> Boolean) {
        repeat(200) {
            if (done()) return
            Thread.sleep(10)
            idle(10)
        }
        assertTrue(what, done())
    }

    fun type(text: String) {
        val node = nodes().first { SemanticsActions.SetText in it.config }
        node.config[SemanticsActions.SetText].action!!.invoke(AnnotatedString(text))
        idle()
    }

    fun tap(x: Float, y: Float) {
        val now = SystemClock.uptimeMillis()
        val view = activity.window.decorView
        for (action in listOf(MotionEvent.ACTION_DOWN, MotionEvent.ACTION_UP)) {
            val event = MotionEvent.obtain(now, now + 20, action, x, y, 0)
            view.dispatchTouchEvent(event)
            event.recycle()
        }
        idle()
    }
}

/** Compose 的畫面排程器是整個程序共用的；前一個測試結束時若還有未執行的畫面更新， Robolectric 會清掉佇列但排程器仍以為已排程，之後就不再更新。每次開始前重設這兩個旗標。 */
private fun resetFrameDispatcher() {
    val dispatcher = requireNotNull(AndroidUiDispatcher.Main[ContinuationInterceptor])
    for (name in listOf("scheduledTrampolineDispatch", "scheduledFrameDispatch")) {
        AndroidUiDispatcher::class
            .java
            .getDeclaredField(name)
            .apply { isAccessible = true }
            .setBoolean(dispatcher, false)
    }
}

internal fun withApp(
    language: String = "zh-TW",
    setup: (UiPrefs) -> Unit = { it.onboarding = false },
    block: ComposeProbe.() -> Unit,
) {
    resetFrameDispatcher()
    val app = RuntimeEnvironment.getApplication()
    app.getSharedPreferences("ui", Context.MODE_PRIVATE)
        .edit()
        .clear()
        .putString("language", language)
        .commit()
    setup(UiPrefs(app))
    val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
    try {
        ComposeProbe(controller.get()).apply { idle() }.block()
    } finally {
        controller.pause().stop().destroy()
    }
}
