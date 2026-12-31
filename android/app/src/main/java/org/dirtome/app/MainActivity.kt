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
    private val nav by viewModels<UiNav>()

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
