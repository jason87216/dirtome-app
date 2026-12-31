package org.dirtome.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import android.view.accessibility.AccessibilityManager
import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import java.util.Locale

private class GuideSection(@StringRes val title: Int, @StringRes val text: Int)

private val GuideSections =
    listOf(
        GuideSection(R.string.friendly_guide_find_title, R.string.friendly_guide_find_text),
        GuideSection(R.string.friendly_guide_notes_title, R.string.friendly_guide_notes_text),
        GuideSection(R.string.friendly_guide_safety_title, R.string.friendly_guide_safety_text),
    )

// 朗讀內容直接取自畫面文字，避免看到與聽到的不一致。
@Composable
private fun guideSpeech(): List<String> =
    listOf(speechPair(R.string.friendly_guide_title, R.string.friendly_guide_lead)) +
        GuideSections.map { speechPair(it.title, it.text) } +
        speechPair(R.string.friendly_mode_title, R.string.friendly_mode_text)

@Composable
private fun speechPair(@StringRes title: Int, @StringRes text: Int): String =
    stringResource(R.string.friendly_speech_pair, stringResource(title), stringResource(text))

private enum class SpeechState {
    Loading,
    Idle,
    Speaking,
    Unavailable,
}

/** 使用手機內建的語音引擎，只選 [locale] 語言中不需連網的聲音。公開方法都在主執行緒呼叫。 */
private class GuideSpeaker(context: Context, private val locale: Locale) {
    private val appContext = context.applicationContext
    private val main = Handler(Looper.getMainLooper())
    private var engine: TextToSpeech? = null
    private var run = 0

    var state by mutableStateOf(SpeechState.Loading)
        private set

    fun open() {
        // 沒有語音引擎時，回呼可能在建構完成前就執行，所以延後到下一輪再處理。
        engine = TextToSpeech(appContext) { status -> main.post { prepare(status) } }
    }

    fun play(texts: List<String>) {
        val tts = engine ?: return
        if (state != SpeechState.Idle && state != SpeechState.Speaking) return
        val current = ++run
        state = SpeechState.Speaking
        texts.forEachIndexed { index, text ->
            val mode = if (index == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD
            val id = if (index == texts.lastIndex) "$current:end" else "$current:$index"
            if (tts.speak(text, mode, null, id) != TextToSpeech.SUCCESS) {
                tts.stop()
                state = SpeechState.Unavailable
                return
            }
        }
    }

    fun stop() {
        run++
        engine?.stop()
        if (state == SpeechState.Speaking) state = SpeechState.Idle
    }

    fun close() {
        run++
        engine?.stop()
        engine?.shutdown()
        engine = null
        main.removeCallbacksAndMessages(null)
    }

    private fun prepare(status: Int) {
        val tts = engine ?: return
        val ready =
            status == TextToSpeech.SUCCESS &&
                runCatching { useOfflineVoice(tts) }.getOrDefault(false)
        if (!ready) {
            state = SpeechState.Unavailable
            return
        }
        tts.setOnUtteranceProgressListener(
            object : UtteranceProgressListener() {
                override fun onStart(utteranceId: String?) = Unit

                override fun onDone(utteranceId: String?) {
                    if (utteranceId?.endsWith(":end") == true) finished(utteranceId)
                }

                @Deprecated("Deprecated in Java")
                override fun onError(utteranceId: String?) = finished(utteranceId)
            }
        )
        state = SpeechState.Idle
    }

    private fun finished(utteranceId: String?) {
        main.post {
            // 忽略已停止或已重播的舊回呼。
            if (utteranceId?.substringBefore(':') == run.toString()) stop()
        }
    }

    private fun useOfflineVoice(tts: TextToSpeech): Boolean {
        if (tts.setLanguage(locale) < TextToSpeech.LANG_AVAILABLE) return false
        if (tts.voice?.isOffline() == true) return true
        val voice =
            tts.voices
                .orEmpty()
                .filter { it.locale.language == locale.language && it.isOffline() }
                .maxByOrNull { if (it.locale.country == locale.country) 1 else 0 }
        return voice != null && tts.setVoice(voice) == TextToSpeech.SUCCESS
    }

    private fun Voice.isOffline() =
        !isNetworkConnectionRequired &&
            TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED !in features.orEmpty()
}

/** 觸控瀏覽開啟代表正在使用 TalkBack 這類螢幕報讀；中途開關也會更新。 */
@Composable
private fun rememberScreenReader(): Boolean {
    val context = LocalContext.current
    val manager = remember(context) { context.getSystemService(AccessibilityManager::class.java) }
    var enabled by remember(manager) { mutableStateOf(manager.isTouchExplorationEnabled) }
    DisposableEffect(manager) {
        val listener = AccessibilityManager.TouchExplorationStateChangeListener { enabled = it }
        manager.addTouchExplorationStateChangeListener(listener)
        enabled = manager.isTouchExplorationEnabled
        onDispose { manager.removeTouchExplorationStateChangeListener(listener) }
    }
    return enabled
}

/** 首次導覽。跳過、完成與返回鍵都只呼叫 [onFinish]，由呼叫端關閉頁面並記錄已看過。 */
@Composable
internal fun WelcomePage(prefs: UiPrefs, onFinish: () -> Unit) {
    val screenReader = rememberScreenReader()
    var autoPlayed by rememberSaveable { mutableStateOf(false) }
    BackHandler(onBack = onFinish)

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(Modifier.fillMaxSize().safeDrawingPadding().padding(horizontal = 20.dp)) {
            Column(
                Modifier.weight(1f).verticalScroll(rememberScrollState()).padding(vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                TextButton(
                    onClick = onFinish,
                    modifier = Modifier.align(Alignment.End).heightIn(min = 48.dp),
                ) {
                    Text(stringResource(R.string.friendly_guide_skip))
                }
                Text(
                    stringResource(R.string.friendly_guide_title),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.headlineMedium,
                )
                Text(
                    stringResource(R.string.friendly_guide_lead),
                    style = MaterialTheme.typography.titleMedium,
                )

                // 使用 TalkBack 時不建立 App 語音；中途開啟也會離開組合並立即停止朗讀。
                if (screenReader) {
                    Text(stringResource(R.string.friendly_guide_screen_reader))
                } else {
                    SpeechControls(autoPlay = !autoPlayed, onAutoPlayed = { autoPlayed = true })
                }

                Text(
                    stringResource(R.string.friendly_mode_title),
                    Modifier.semantics { heading() },
                    style = MaterialTheme.typography.titleLarge,
                )
                Text(stringResource(R.string.friendly_mode_text))
                Column(
                    Modifier.selectableGroup(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    ModeCard(
                        stringResource(R.string.friendly_mode_friendly),
                        stringResource(R.string.friendly_mode_friendly_text),
                        prefs.friendly,
                    ) {
                        prefs.friendly = true
                    }
                    ModeCard(
                        stringResource(R.string.friendly_mode_standard),
                        stringResource(R.string.friendly_mode_standard_text),
                        !prefs.friendly,
                    ) {
                        prefs.friendly = false
                    }
                }
                GuideSections.forEach { GuideCard(it) }
            }
            Button(
                onClick = onFinish,
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp).heightIn(min = 56.dp),
            ) {
                Text(
                    stringResource(R.string.friendly_guide_start),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

@Composable
private fun SpeechControls(autoPlay: Boolean, onAutoPlayed: () -> Unit) {
    val context = LocalContext.current
    val view = LocalView.current
    val speech = guideSpeech()
    // 語言標記和文字放在同一份資源；切換語言時會換成對應的語音引擎。
    val language = stringResource(R.string.friendly_speech_locale)
    val speaker =
        remember(context, language) { GuideSpeaker(context, Locale.forLanguageTag(language)) }

    DisposableEffect(speaker) {
        speaker.open()
        onDispose { speaker.close() }
    }
    // 切到其他 App 或關閉螢幕時不繼續朗讀。
    DisposableEffect(speaker, view) {
        val lifecycle = view.findViewTreeLifecycleOwner()?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) speaker.stop()
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }
    LaunchedEffect(speaker, speaker.state) {
        if (autoPlay && speaker.state == SpeechState.Idle) {
            onAutoPlayed()
            speaker.play(speech)
        }
    }

    if (speaker.state == SpeechState.Unavailable) {
        Text(stringResource(R.string.friendly_speech_unavailable))
        return
    }
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        OutlinedButton(
            onClick = { speaker.play(speech) },
            enabled = speaker.state != SpeechState.Loading,
            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
        ) {
            Text(stringResource(R.string.friendly_speech_replay))
        }
        OutlinedButton(
            onClick = speaker::stop,
            enabled = speaker.state == SpeechState.Speaking,
            modifier = Modifier.weight(1f).heightIn(min = 56.dp),
        ) {
            Text(stringResource(R.string.friendly_speech_stop))
        }
    }
}

@Composable
private fun GuideCard(section: GuideSection) {
    Surface(
        // 標題與內文合成一個焦點，螢幕報讀一次念完。
        Modifier.fillMaxWidth().semantics(mergeDescendants = true) {},
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(stringResource(section.title), style = MaterialTheme.typography.titleMedium)
            Text(stringResource(section.text), style = MaterialTheme.typography.bodyLarge)
        }
    }
}

@Composable
private fun ModeCard(title: String, text: String, selected: Boolean, onClick: () -> Unit) {
    val colors = MaterialTheme.colorScheme
    Surface(
        shape = RoundedCornerShape(16.dp),
        color = if (selected) colors.primaryContainer else colors.surface,
        border =
            BorderStroke(
                if (selected) 2.dp else 1.dp,
                if (selected) colors.primary else colors.outline,
            ),
    ) {
        Row(
            Modifier.fillMaxWidth()
                .selectable(selected, role = Role.RadioButton, onClick = onClick)
                .padding(16.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            RadioButton(selected, onClick = null)
            Column(Modifier.weight(1f)) {
                Text(title, style = MaterialTheme.typography.titleMedium)
                Text(text)
            }
        }
    }
}

/** 設定頁區塊；捲動與外距由呼叫端提供，[replay] 負責重新打開導覽。 */
@Composable
internal fun FriendlySettings(prefs: UiPrefs, replay: () -> Unit) {
    Column(Modifier.fillMaxWidth()) {
        PreferenceSwitch(
            stringResource(R.string.friendly_mode_friendly),
            stringResource(R.string.friendly_setting_mode_detail),
            prefs.friendly,
        ) {
            prefs.friendly = it
        }
        PreferenceSwitch(
            stringResource(R.string.friendly_setting_aliases),
            stringResource(R.string.friendly_setting_aliases_detail),
            prefs.aliases,
        ) {
            prefs.aliases = it
        }
        if (prefs.aliases) {
            Row {
                TextButton({ prefs.simplifiedAliases = false }) {
                    Text(if (!prefs.simplifiedAliases) "✓ 繁體中文" else "繁體中文")
                }
                TextButton({ prefs.simplifiedAliases = true }) {
                    Text(if (prefs.simplifiedAliases) "✓ 简体中文" else "简体中文")
                }
            }
        }
        PreferenceSwitch(
            stringResource(R.string.friendly_setting_thumbnails),
            stringResource(R.string.friendly_setting_thumbnails_detail),
            prefs.thumbnails,
        ) {
            prefs.thumbnails = it
        }
        PreferenceSwitch(
            stringResource(R.string.friendly_setting_recent),
            stringResource(R.string.friendly_setting_recent_detail),
            prefs.recentEnabled,
        ) {
            prefs.recentEnabled = it
        }
        OutlinedButton(
            onClick = replay,
            modifier = Modifier.fillMaxWidth().padding(top = 8.dp).heightIn(min = 56.dp),
        ) {
            Text(stringResource(R.string.friendly_setting_replay_guide))
        }
    }
}

@Composable
private fun PreferenceSwitch(
    label: String,
    detail: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        Modifier.fillMaxWidth()
            .toggleable(checked, role = Role.Switch, onValueChange = onChange)
            .heightIn(min = 56.dp)
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Text(label)
            Text(
                detail,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                style = MaterialTheme.typography.bodySmall,
            )
        }
        Switch(checked, onCheckedChange = null)
    }
}
