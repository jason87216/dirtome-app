package org.dirtome.app

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember

class MainActivity : ComponentActivity() {
    override fun attachBaseContext(base: android.content.Context) {
        val tag = base.getSharedPreferences("ui", MODE_PRIVATE).getString("language", "").orEmpty()
        if (tag.isEmpty()) super.attachBaseContext(base)
        else {
            val config = android.content.res.Configuration(base.resources.configuration)
            config.setLocale(java.util.Locale.forLanguageTag(tag))
            super.attachBaseContext(base.createConfigurationContext(config))
        }
    }

    private val nav by viewModels<UiNav>()

    override fun onResume() {
        super.onResume()
        nav.refreshAccess()
        nav.resumed++
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        sharedAnswer(intent)?.let { nav.shared = it }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) sharedAnswer(intent)?.let { nav.shared = it }
        enableEdgeToEdge()
        setContent {
            val prefs = remember { UiPrefs(applicationContext) }
            val dark =
                when (prefs.theme) {
                    "light" -> false
                    "dark" -> true
                    else -> isSystemInDarkTheme()
                }
            // 手動選深淺色時，狀態列圖示也要跟著換色。
            LaunchedEffect(dark) {
                val style = SystemBarStyle.auto(Color.TRANSPARENT, Color.TRANSPARENT) { dark }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            DirTomeTheme(dark) { DirTomeApp(prefs) }
        }
    }
}
