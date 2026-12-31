package org.dirtome.app

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 目前狀態，還沒查到時是 null；[resumed] 每次回到 App 時改變，服務連線與授權結果則由監聽觸發重查。 */
@Composable
internal fun rememberShizukuStatus(resumed: Int): ShizukuStatus? {
    val context = LocalContext.current.applicationContext
    var status by rememberSaveable { mutableStateOf<ShizukuStatus?>(null) }
    var changes by remember { mutableIntStateOf(0) }
    LaunchedEffect(resumed, changes) {
        status = withContext(Dispatchers.IO) { ShizukuBridge.status(context) }
    }
    DisposableEffect(context) {
        val stop = ShizukuBridge.observe { changes++ }
        onDispose { stop() }
    }
    return status
}

@StringRes
internal fun shizukuAction(status: ShizukuStatus): Int? =
    when (status) {
        ShizukuStatus.NotInstalled -> R.string.shizuku_download
        ShizukuStatus.NotRunning -> R.string.shizuku_open
        ShizukuStatus.NeedsPermission -> R.string.shizuku_grant
        ShizukuStatus.Ready -> null
    }

@StringRes
internal fun shizukuLabel(status: ShizukuStatus): Int =
    when (status) {
        ShizukuStatus.NotInstalled -> R.string.shizuku_status_not_installed
        ShizukuStatus.NotRunning -> R.string.shizuku_status_not_running
        ShizukuStatus.NeedsPermission -> R.string.shizuku_status_needs_permission
        ShizukuStatus.Ready -> R.string.shizuku_status_ready
    }

@StringRes
private fun shizukuHint(status: ShizukuStatus): Int =
    when (status) {
        ShizukuStatus.NotInstalled -> R.string.shizuku_hint_not_installed
        ShizukuStatus.NotRunning -> R.string.shizuku_hint_not_running
        ShizukuStatus.NeedsPermission -> R.string.shizuku_hint_needs_permission
        ShizukuStatus.Ready -> R.string.shizuku_hint_ready
    }

/** 設定頁的說明與下一步按鈕。 */
@Composable
internal fun ShizukuStep(status: ShizukuStatus, onAction: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(
            stringResource(shizukuHint(status)),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        shizukuAction(status)?.let { label ->
            Button(onAction, Modifier.fillMaxWidth()) { Text(stringResource(label)) }
        }
    }
}

/** 先提供系統的資料夾授權，Shizuku 是備選。 */
@Composable
internal fun ShizukuGuideCard(
    status: ShizukuStatus,
    onAction: () -> Unit,
    onPickFolder: () -> Unit,
) =
    LockedCard(R.string.shizuku_guide_title, R.string.shizuku_pick_hint, onPickFolder) {
        shizukuAction(status)?.let { label ->
            CardText(R.string.shizuku_optional_hint)
            OutlinedButton(onAction, Modifier.fillMaxWidth()) { Text(stringResource(label)) }
        }
    }

/** Shizuku 已就緒但這次沒有讀到；不能說成空資料夾。 */
@Composable
internal fun ShizukuRetryCard(onRetry: () -> Unit, onPickFolder: () -> Unit) =
    LockedCard(R.string.shizuku_failed_title, R.string.shizuku_failed_hint, onPickFolder) {
        OutlinedButton(onRetry, Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.shizuku_retry))
        }
    }

@Composable
private fun CardText(@StringRes text: Int) =
    Text(
        stringResource(text),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )

@Composable
private fun LockedCard(
    @StringRes title: Int,
    @StringRes hint: Int,
    onPickFolder: () -> Unit,
    alternative: @Composable () -> Unit,
) {
    Surface(
        Modifier.fillMaxWidth().padding(vertical = 16.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                stringResource(title),
                Modifier.semantics { heading() },
                style = MaterialTheme.typography.titleMedium,
                fontWeight = FontWeight.SemiBold,
            )
            CardText(hint)
            Button(onPickFolder, Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.shizuku_pick_folder))
            }
            alternative()
        }
    }
}
