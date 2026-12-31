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
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.safeDrawingPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.BlendMode
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.CompositingStrategy
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner
import java.util.Locale
import kotlin.math.roundToInt

internal enum class TourTarget {
    Search,
    Storage,
    Categories,
    Assistant,
    Menu,
}

internal data class TourStepInfo(
    val target: TourTarget,
    @StringRes val title: Int,
    @StringRes val text: Int,
)

internal val HomeTourSteps =
    listOf(
        TourStepInfo(
            TourTarget.Search,
            R.string.friendly_tour_search_title,
            R.string.friendly_tour_search_text,
        ),
        TourStepInfo(
            TourTarget.Storage,
            R.string.friendly_tour_storage_title,
            R.string.friendly_tour_storage_text,
        ),
        TourStepInfo(
            TourTarget.Categories,
            R.string.friendly_tour_categories_title,
            R.string.friendly_tour_categories_text,
        ),
        TourStepInfo(
            TourTarget.Assistant,
            R.string.friendly_tour_assistant_title,
            R.string.friendly_tour_assistant_text,
        ),
        TourStepInfo(
            TourTarget.Menu,
            R.string.friendly_tour_menu_title,
            R.string.friendly_tour_menu_text,
        ),
    )

internal fun shouldStartTourAfterWelcome(friendly: Boolean): Boolean = friendly

internal fun nextTourStep(current: Int?, total: Int = HomeTourSteps.size): Int? =
    when {
        current == null -> null
        current + 1 < total -> current + 1
        else -> null
    }

/** 要框出的範圍（以遮罩左上角為原點）；目標不在畫面上時回傳 null，說明卡改放中間。 */
internal fun tourHole(target: Rect?, origin: Offset, size: IntSize, pad: Float): Rect? {
    if (target == null || target.isEmpty || size.width <= 0 || size.height <= 0) return null
    return target
        .translate(-origin)
        .inflate(pad)
        .intersect(Rect(0f, 0f, size.width.toFloat(), size.height.toFloat()))
        .takeUnless { it.isEmpty }
}

/** 說明卡的上緣：優先放在框的下方，其次上方；兩邊都放不下時貼齊底部，確保不超出畫面。 */
internal fun tourCardTop(hole: Rect?, cardHeight: Int, top: Int, bottom: Int, gap: Int): Int {
    val lowest = (bottom - cardHeight).coerceAtLeast(top)
    if (hole == null) return (top + lowest) / 2
    val below = hole.bottom.roundToInt() + gap
    val above = hole.top.roundToInt() - gap - cardHeight
    return when {
        below <= lowest -> below.coerceAtLeast(top)
        above >= top -> above
        else -> lowest
    }
}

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
        main.post { if (utteranceId?.substringBefore(':') == run.toString()) stop() }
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

/** 首次啟動模式選擇頁。不在此頁自動朗讀；只有選擇友善模式並開始使用後， 才會在首頁啟動逐項框選的離線語音導覽。 */
@Composable
internal fun WelcomePage(prefs: UiPrefs, onFinish: (startTour: Boolean) -> Unit) {
    BackHandler { onFinish(false) }

    Surface(Modifier.fillMaxSize(), color = MaterialTheme.colorScheme.background) {
        Column(
            Modifier.fillMaxSize()
                .safeDrawingPadding()
                .padding(horizontal = 20.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            Text(
                stringResource(R.string.friendly_guide_title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.headlineMedium,
                fontWeight = FontWeight.Bold,
            )
            Text(
                stringResource(R.string.friendly_mode_title),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(
                Modifier.weight(1f)
                    .verticalScroll(rememberScrollState())
                    .selectableGroup()
                    .padding(top = 8.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                ModeCard(
                    stringResource(R.string.friendly_mode_standard),
                    stringResource(R.string.friendly_mode_standard_text),
                    !prefs.friendly,
                ) {
                    prefs.friendly = false
                }
                ModeCard(
                    stringResource(R.string.friendly_mode_friendly),
                    stringResource(R.string.friendly_mode_friendly_text),
                    prefs.friendly,
                ) {
                    prefs.friendly = true
                }
                WelcomePermissionCard()
            }
            Button(
                onClick = { onFinish(shouldStartTourAfterWelcome(prefs.friendly)) },
                modifier = Modifier.fillMaxWidth().padding(bottom = 8.dp).heightIn(min = 56.dp),
            ) {
                Text(
                    stringResource(R.string.friendly_guide_start),
                    style = MaterialTheme.typography.titleMedium,
                )
            }
        }
    }
}

/** 友善模式專屬實景框選導覽：在真實首頁上挖空框出功能位置， 以離線語音朗讀當前項目；點擊螢幕任意處進入下一項。 */
@Composable
internal fun HomeTourOverlay(
    step: Int,
    targets: Map<TourTarget, Rect>,
    speak: Boolean,
    onAdvance: () -> Unit,
    onSkip: () -> Unit,
) {
    val info = HomeTourSteps.getOrNull(step) ?: return
    val isLast = step == HomeTourSteps.lastIndex
    val screenReader = rememberScreenReader()
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val language = stringResource(R.string.friendly_speech_locale)
    val speechText = speechPair(info.title, info.text)

    if (speak && !screenReader) {
        val speaker =
            remember(context, language) { GuideSpeaker(context, Locale.forLanguageTag(language)) }
        var spokenStep by remember(speaker) { mutableStateOf(-1) }

        DisposableEffect(speaker) {
            speaker.open()
            onDispose { speaker.close() }
        }
        DisposableEffect(speaker, view) {
            val lifecycle = view.findViewTreeLifecycleOwner()?.lifecycle
            val observer = LifecycleEventObserver { _, event ->
                if (event == Lifecycle.Event.ON_STOP) speaker.stop()
            }
            lifecycle?.addObserver(observer)
            onDispose { lifecycle?.removeObserver(observer) }
        }
        LaunchedEffect(speaker, speaker.state, step, speechText) {
            if (
                (speaker.state == SpeechState.Idle || speaker.state == SpeechState.Speaking) &&
                    spokenStep != step
            ) {
                spokenStep = step
                speaker.play(listOf(speechText))
            }
        }
    }

    BackHandler(onBack = onSkip)

    var origin by remember { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(IntSize.Zero) }
    val ringColor = MaterialTheme.colorScheme.primary
    val hole = tourHole(targets[info.target], origin, canvasSize, with(density) { 6.dp.toPx() })
    val tourName = stringResource(R.string.friendly_tour_name)
    val nextLabel =
        stringResource(if (isLast) R.string.friendly_tour_finish else R.string.friendly_tour_next)
    val insets = WindowInsets.safeDrawing
    val currentAdvance by rememberUpdatedState(onAdvance)

    Box(
        Modifier.fillMaxSize()
            .onGloballyPositioned { coords ->
                origin = coords.positionInRoot()
                canvasSize = coords.size
            }
            .pointerInput(Unit) { detectTapGestures { currentAdvance() } }
            .semantics { paneTitle = tourName }
    ) {
        Canvas(
            Modifier.fillMaxSize()
                .graphicsLayer(compositingStrategy = CompositingStrategy.Offscreen)
        ) {
            drawRect(Color.Black.copy(alpha = 0.66f))
            if (hole != null) {
                val r = 16.dp.toPx()
                drawRoundRect(
                    color = Color.Transparent,
                    topLeft = hole.topLeft,
                    size = hole.size,
                    cornerRadius = CornerRadius(r, r),
                    blendMode = BlendMode.Clear,
                )
                drawRoundRect(
                    color = ringColor,
                    topLeft = hole.topLeft,
                    size = hole.size,
                    cornerRadius = CornerRadius(r, r),
                    style = Stroke(width = 3.dp.toPx()),
                )
            }
        }

        Surface(
            modifier =
                Modifier.layout { measurable, constraints ->
                        val gap = 16.dp.roundToPx()
                        val top = insets.getTop(this) + gap
                        val bottom = constraints.maxHeight - insets.getBottom(this) - gap
                        val card =
                            measurable.measure(
                                constraints.copy(
                                    minHeight = 0,
                                    maxHeight = (bottom - top).coerceAtLeast(0),
                                )
                            )
                        layout(constraints.maxWidth, constraints.maxHeight) {
                            card.place(0, tourCardTop(hole, card.height, top, bottom, gap))
                        }
                    }
                    .padding(horizontal = 20.dp)
                    .fillMaxWidth(),
            shape = RoundedCornerShape(18.dp),
            color = MaterialTheme.colorScheme.surface,
            tonalElevation = 6.dp,
            shadowElevation = 8.dp,
        ) {
            Column(
                // 螢幕報讀把整段說明當成一個按鈕：換步時自動讀出，點兩下就繼續。
                Modifier.semantics(mergeDescendants = true) {
                        liveRegion = LiveRegionMode.Polite
                        onClick(nextLabel) {
                            currentAdvance()
                            true
                        }
                    }
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                Row(
                    Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        stringResource(R.string.friendly_tour_step, step + 1, HomeTourSteps.size),
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                        fontWeight = FontWeight.Bold,
                    )
                    TextButton(onClick = onSkip) {
                        Text(stringResource(R.string.friendly_guide_skip))
                    }
                }
                Text(
                    stringResource(info.title),
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(stringResource(info.text), style = MaterialTheme.typography.bodyLarge)
                Text(
                    stringResource(
                        if (isLast) R.string.friendly_tour_tap_done
                        else R.string.friendly_tour_tap_next
                    ),
                    Modifier.padding(top = 4.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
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
                Text(text, style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}
