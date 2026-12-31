package org.dirtome.app

import android.graphics.Bitmap
import android.graphics.Canvas
import android.os.Looper
import android.view.View
import java.io.File
import java.util.concurrent.TimeUnit
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@Config(sdk=[34],qualifiers="zh-rTW-w390dp-h844dp-xhdpi")
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class RenderSmokeTest {
    @Test fun renderHome() {
        val activity=Robolectric.buildActivity(MainActivity::class.java).setup()
        try {
            val root=activity.get().window.decorView
            Shadows.shadowOf(Looper.getMainLooper()).idleFor(300,TimeUnit.MILLISECONDS)
            root.measure(View.MeasureSpec.makeMeasureSpec(780,View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(1688,View.MeasureSpec.EXACTLY))
            root.layout(0,0,780,1688)
            val bitmap=Bitmap.createBitmap(780,1688,Bitmap.Config.ARGB_8888)
            root.draw(Canvas(bitmap))
            val output=File("build/reports/home.png")
            requireNotNull(output.parentFile).mkdirs()
            output.outputStream().use { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG,100,it)) }
        } finally { activity.pause().stop().destroy() }
    }
}
