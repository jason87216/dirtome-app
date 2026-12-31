package org.dirtome.app

import android.content.Context
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color

private val LightColors =
    lightColorScheme(
        primary = Color(0xFF275FED),
        onPrimary = Color.White,
        primaryContainer = Color(0xFFE3EDFF),
        onPrimaryContainer = Color(0xFF143C9E),
        secondary = Color(0xFF486289),
        onSecondary = Color.White,
        secondaryContainer = Color(0xFFE6EEFB),
        onSecondaryContainer = Color(0xFF1C3F86),
        tertiary = Color(0xFF00818B),
        onTertiary = Color.White,
        tertiaryContainer = Color(0xFFDCF6F8),
        onTertiaryContainer = Color(0xFF00464C),
        background = Color.White,
        onBackground = Color(0xFF152443),
        surface = Color.White,
        onSurface = Color(0xFF152443),
        surfaceVariant = Color(0xFFF2F6FC),
        onSurfaceVariant = Color(0xFF5A6982),
        surfaceTint = Color(0xFF275FED),
        surfaceContainerLowest = Color.White,
        surfaceContainerLow = Color.White,
        surfaceContainer = Color(0xFFF5F8FD),
        surfaceContainerHigh = Color(0xFFF2F6FC),
        surfaceContainerHighest = Color(0xFFE8EEF7),
        outline = Color(0xFF8593AA),
        outlineVariant = Color(0xFFE1E8F2),
    )

private val DarkColors =
    darkColorScheme(
        primary = Color(0xFF84AFFF),
        onPrimary = Color(0xFF0B2A6B),
        primaryContainer = Color(0xFF23406F),
        onPrimaryContainer = Color(0xFFDCE8FF),
        secondary = Color(0xFFB1BFD5),
        onSecondary = Color(0xFF1D2A3D),
        secondaryContainer = Color(0xFF2A3B56),
        onSecondaryContainer = Color(0xFFDCE8FF),
        tertiary = Color(0xFF74D3DB),
        onTertiary = Color(0xFF00363B),
        tertiaryContainer = Color(0xFF134A50),
        onTertiaryContainer = Color(0xFFC9F5F9),
        background = Color(0xFF14171C),
        onBackground = Color(0xFFECF2FF),
        surface = Color(0xFF14171C),
        onSurface = Color(0xFFECF2FF),
        surfaceVariant = Color(0xFF232830),
        onSurfaceVariant = Color(0xFFB3BDCC),
        surfaceTint = Color(0xFF84AFFF),
        surfaceContainerLowest = Color(0xFF0F1115),
        surfaceContainerLow = Color(0xFF1A1E24),
        surfaceContainer = Color(0xFF1E2229),
        surfaceContainerHigh = Color(0xFF232830),
        surfaceContainerHighest = Color(0xFF2E343E),
        outline = Color(0xFF7F8B9D),
        outlineVariant = Color(0xFF323A46),
    )

@Composable
internal fun DirTomeTheme(dark: Boolean, content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = if (dark) DarkColors else LightColors, content = content)
}

/** 只影響畫面呈現的偏好，存在 App 私有空間。 */
internal class UiPrefs(context: Context) {
    private val store = context.getSharedPreferences("ui", Context.MODE_PRIVATE)

    private var themeState by mutableStateOf(store.getString("theme", "system") ?: "system")
    private var lightsState by mutableStateOf(store.getString("lights", "colored") ?: "colored")
    private var introState by mutableStateOf(store.getBoolean("intro", true))
    private var aiState by mutableStateOf(store.getBoolean("ai_first", true))
    private var notesState by mutableStateOf(store.getBoolean("notes", false))
    private var friendlyState by mutableStateOf(store.getBoolean("friendly", false))
    private var onboardingState by mutableStateOf(store.getBoolean("onboarding", true))
    private var tourPendingState by mutableStateOf(store.getBoolean("tour_pending", false))
    private var simplifiedState by mutableStateOf(store.getBoolean("alias_cn", false))
    private var aliasesState by mutableStateOf(store.getBoolean("aliases", friendlyState))
    private var thumbnailsState by mutableStateOf(store.getBoolean("thumbnails", true))
    private var recentState by mutableStateOf(store.getBoolean("recent_enabled", true))
    private var aiLevelState by mutableStateOf(store.getInt("ai_level", 1).coerceIn(1, 3))
    private var previewLinesState by mutableStateOf(store.getInt("preview_lines", 3).coerceIn(1, 50))

    var allowTrash by mutableStateOf(store.getBoolean("allow_trash", false))
        private set

    var allowErase by mutableStateOf(store.getBoolean("allow_erase", false))
        private set

    fun setTrash(value: Boolean) {
        allowTrash = value
        if (!value) allowErase = false
        store.edit().putBoolean("allow_trash", value).putBoolean("allow_erase", allowErase).apply()
    }

    fun setErase(value: Boolean) {
        allowErase = allowTrash && value
        store.edit().putBoolean("allow_erase", allowErase).apply()
    }

    private var reverseState by mutableStateOf(store.getBoolean("descending", false))
    var descending: Boolean
        get() = reverseState
        set(value) {
            reverseState = value
            store.edit().putBoolean("descending", value).apply()
        }

    private var sortState by mutableStateOf(store.getString("sort", "name") ?: "name")
    private var foldersState by mutableStateOf(store.getBoolean("folders_first", true))
    private var gridState by mutableStateOf(store.getBoolean("grid", false))

    /** 首頁目前打開的分類；只保留到 App 結束，不寫入儲存空間。 */
    var homeCategory by mutableStateOf<String?>(null)

    /** name / extension / noted */
    var sort: String
        get() = sortState
        set(value) {
            sortState = value
            store.edit().putString("sort", value).apply()
        }

    var foldersFirst: Boolean
        get() = foldersState
        set(value) {
            foldersState = value
            store.edit().putBoolean("folders_first", value).apply()
        }

    var grid: Boolean
        get() = gridState
        set(value) {
            gridState = value
            store.edit().putBoolean("grid", value).apply()
        }

    /** system / light / dark */
    var theme: String
        get() = themeState
        set(value) {
            themeState = value
            store.edit().putString("theme", value).apply()
        }

    /** all / colored / warning / none */
    var lights: String
        get() = lightsState
        set(value) {
            lightsState = value
            store.edit().putString("lights", value).apply()
        }

    var intro: Boolean
        get() = introState
        set(value) {
            introState = value
            store.edit().putBoolean("intro", value).apply()
        }

    var aiFirst: Boolean
        get() = aiState
        set(value) {
            aiState = value
            store.edit().putBoolean("ai_first", value).apply()
        }

    var notes: Boolean
        get() = notesState
        set(value) {
            notesState = value
            store.edit().putBoolean("notes", value).apply()
        }

    /** 友善模式，只改變呈現方式，不影響資料與防護。 */
    var friendly: Boolean
        get() = friendlyState
        set(value) {
            if (!store.contains("aliases")) aliasesState = value
            friendlyState = value
            store.edit().putBoolean("friendly", value).apply()
        }

    /** 是否還要顯示首次導覽；關閉導覽時由呼叫端設為 false。 */
    var onboarding: Boolean
        get() = onboardingState
        set(value) {
            onboardingState = value
            store.edit().putBoolean("onboarding", value).apply()
        }

    /** 友善模式首次進入首頁時，是否自動展開實景語音導覽。 */
    var tourPending: Boolean
        get() = tourPendingState
        set(value) {
            tourPendingState = value
            store.edit().putBoolean("tour_pending", value).apply()
        }

    /** 趣味別名，只影響顯示。 */
    var simplifiedAliases: Boolean
        get() = simplifiedState
        set(value) {
            simplifiedState = value
            store.edit().putBoolean("alias_cn", value).apply()
        }

    var aliases: Boolean
        get() = aliasesState
        set(value) {
            aliasesState = value
            store.edit().putBoolean("aliases", value).apply()
        }

    /** 是否載入本機圖片與影片縮圖。 */
    var thumbnails: Boolean
        get() = thumbnailsState
        set(value) {
            thumbnailsState = value
            store.edit().putBoolean("thumbnails", value).apply()
        }

    /** 是否記錄並顯示最近瀏覽。 */
    var recentEnabled: Boolean
        get() = recentState
        set(value) {
            recentState = value
            store.edit().putBoolean("recent_enabled", value).apply()
        }

    /** 匯出與 AI 說明分層：1 = 只含名稱、2 = 含下屬分支名稱、3 = 連純文字文件開頭也包含。 */
    var aiLevel: Int
        get() = aiLevelState
        set(value) {
            val clamped = value.coerceIn(1, 3)
            aiLevelState = clamped
            store.edit().putInt("ai_level", clamped).apply()
        }

    /** 層級 3 讀取純文字開頭的行數（1–50，預設 3 行）。 */
    var previewLines: Int
        get() = previewLinesState
        set(value) {
            val clamped = value.coerceIn(1, 50)
            previewLinesState = clamped
            store.edit().putInt("preview_lines", clamped).apply()
        }

    fun showsLight(light: String) =
        when (lights) {
            "all" -> true
            "warning" -> light == "red" || light == "yellow"
            "none" -> false
            else -> light == "red" || light == "yellow" || light == "green"
        }
}
