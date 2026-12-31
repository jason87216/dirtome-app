package org.dirtome.app

import android.content.Context
import androidx.lifecycle.ViewModelProvider
import java.util.concurrent.TimeUnit
import org.junit.Assert.*
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [34])
class NavigationTest {
    @Test
    fun threeLocalesAndReturningUserScreens() {
        val app = RuntimeEnvironment.getApplication()
        UiPrefs(app).onboarding = false
        for (lang in listOf("zh-TW", "zh-CN", "en")) {
            app.getSharedPreferences("ui", Context.MODE_PRIVATE)
                .edit()
                .putString("language", lang)
                .apply()
            val controller = Robolectric.buildActivity(MainActivity::class.java).setup()
            try {
                val activity = controller.get()
                assertEquals(lang, activity.resources.configuration.locales[0].toLanguageTag())
                val nav = ViewModelProvider(activity)[UiNav::class.java]
                val main = Shadows.shadowOf(android.os.Looper.getMainLooper())
                main.idleFor(100, TimeUnit.MILLISECONDS)
                nav.assistant = true
                main.idleFor(100, TimeUnit.MILLISECONDS)
                nav.aiSettings = true
                main.idleFor(100, TimeUnit.MILLISECONDS)
                nav.aiSettings = false
                nav.assistant = false
                nav.go(Screen.Settings)
                main.idleFor(100, TimeUnit.MILLISECONDS)
                assertFalse(activity.isFinishing)
            } finally {
                controller.pause().stop().destroy()
            }
        }
    }
}
