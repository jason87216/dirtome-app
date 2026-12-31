package org.dirtome.app

import android.content.Intent
import android.widget.Toast
import androidx.activity.result.contract.ActivityResultContracts
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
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

    // Registered even if Android has reclaimed the process and the batch page is gone.
    private var pendingExport: String? = null
    private val document = registerForActivityResult(ActivityResultContracts.CreateDocument("text/plain")) { uri ->
        val name = pendingExport
        pendingExport = null
        val app = applicationContext
        val file = name?.let { File(app.cacheDir, it) }
        if (uri == null) {
            file?.delete()
        } else {
            nav.viewModelScope.launch {
                val ok = withContext(Dispatchers.IO) {
                    try {
                        copyVerified(requireNotNull(file),
                            { mode -> app.contentResolver.openOutputStream(uri, mode) },
                            { app.contentResolver.openInputStream(uri) })
                        true
                    } catch (_: Exception) {
                        false
                    } finally {
                        file?.delete()
                    }
                }
                val result = if (ok) R.string.batch_file_saved else R.string.batch_verify_failed
                Toast.makeText(app, result, Toast.LENGTH_LONG).show()
            }
        }
    }

    internal fun chooseExport(file: File) {
        pendingExport = file.name
        try {
            document.launch("DirTome-${System.currentTimeMillis()}.txt")
        } catch (e: Exception) {
            pendingExport = null
            file.delete()
            throw e
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("pendingExport", pendingExport)
        super.onSaveInstanceState(outState)
    }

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
        pendingExport = savedInstanceState?.getString("pendingExport")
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
