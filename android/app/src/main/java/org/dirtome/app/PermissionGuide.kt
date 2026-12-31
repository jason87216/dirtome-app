package org.dirtome.app

import android.content.Intent
import android.net.Uri
import android.os.Environment
import android.provider.Settings as SystemSettings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.findViewTreeLifecycleOwner

internal fun hasAllFilesAccess(): Boolean =
    runCatching { Environment.isExternalStorageManager() }.getOrDefault(false)

internal fun allFilesAccessIntent(packageName: String): Intent =
    Intent(
        SystemSettings.ACTION_MANAGE_APP_ALL_FILES_ACCESS_PERMISSION,
        Uri.fromParts("package", packageName, null),
    )

internal fun allFilesFallbackIntent(): Intent =
    Intent(SystemSettings.ACTION_MANAGE_ALL_FILES_ACCESS_PERMISSION)

internal fun appDetailsIntent(packageName: String): Intent =
    Intent(
        SystemSettings.ACTION_APPLICATION_DETAILS_SETTINGS,
        Uri.fromParts("package", packageName, null),
    )

/**
 * 分步權限設定引導：
 * 1. 前往「管理所有檔案」系統頁開啟 DirTome 開關。
 * 2. 若側載 APK 遭遇系統「受限制的設定」鎖定，提供直達「應用程式資訊」的解鎖指引。
 * 3. 若不想開啟完整存取，可改用「只選一個資料夾」（SAF）。
 */
@Composable
internal fun PermissionGuideDialog(
    granted: Boolean,
    retryAfterReturn: Boolean = false,
    openAfterGrant: StorageTarget? = null,
    onOpenAllFiles: () -> Unit,
    onOpenAppInfo: () -> Unit,
    onPickFolder: (() -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    if (granted) {
        AlertDialog(
            onDismissRequest = onDismiss,
            title = { Text(stringResource(R.string.nav_internal_storage_access_enabled)) },
            text = { Text(stringResource(R.string.nav_you_can_turn_off_all)) },
            confirmButton = {
                TextButton(onClick = onOpenAllFiles) {
                    Text(stringResource(R.string.nav_open_system_settings))
                }
            },
            dismissButton = {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.nav_close)) }
            },
        )
        return
    }

    AlertDialog(
        onDismissRequest = onDismiss,
        title = {
            Text(
                stringResource(
                    if (openAfterGrant == StorageTarget.Downloads) R.string.nav_open_downloads
                    else R.string.perm_guide_title
                )
            )
        },
        text = {
            PermissionGuideSteps(
                retryAfterReturn = retryAfterReturn,
                onOpenAllFiles = onOpenAllFiles,
                onOpenAppInfo = onOpenAppInfo,
            )
        },
        confirmButton = {
            if (onPickFolder != null) {
                TextButton(onClick = onPickFolder) {
                    Text(stringResource(R.string.perm_guide_pick_folder))
                }
            } else {
                TextButton(onClick = onDismiss) { Text(stringResource(R.string.nav_close)) }
            }
        },
        dismissButton =
            if (onPickFolder != null) {
                { TextButton(onClick = onDismiss) { Text(stringResource(R.string.nav_close)) } }
            } else null,
    )
}

@Composable
internal fun PermissionGuideSteps(
    retryAfterReturn: Boolean,
    onOpenAllFiles: () -> Unit,
    onOpenAppInfo: () -> Unit,
) {
    Column(
        Modifier.verticalScroll(rememberScrollState()),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        if (retryAfterReturn) {
            Surface(
                Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                color = MaterialTheme.colorScheme.errorContainer,
            ) {
                Text(
                    stringResource(R.string.perm_guide_not_yet),
                    Modifier.padding(12.dp),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                )
            }
        }
        GuideStepCard(
            title = stringResource(R.string.perm_guide_step1_title),
            text = stringResource(R.string.perm_guide_step1_text),
        ) {
            Button(
                onClick = onOpenAllFiles,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.perm_guide_open_all))
            }
        }
        GuideStepCard(
            title = stringResource(R.string.perm_guide_step2_title),
            text = stringResource(R.string.perm_guide_step2_text),
        ) {
            OutlinedButton(
                onClick = onOpenAppInfo,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.perm_guide_open_app_info))
            }
        }
    }
}

@Composable
private fun GuideStepCard(title: String, text: String, action: @Composable () -> Unit) {
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(
                title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = FontWeight.SemiBold,
            )
            Text(
                text,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            action()
        }
    }
}

/** 首次啟動頁內的檔案存取權限引導卡片，授權返回時自動更新狀態。 */
@Composable
internal fun WelcomePermissionCard() {
    val context = LocalContext.current
    val view = LocalView.current
    var granted by remember { mutableStateOf(hasAllFilesAccess()) }
    var showGuide by remember { mutableStateOf(false) }
    var retry by remember { mutableStateOf(false) }

    DisposableEffect(view) {
        val lifecycle = view.findViewTreeLifecycleOwner()?.lifecycle
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                granted = hasAllFilesAccess()
                if (granted) {
                    showGuide = false
                    retry = false
                }
            }
        }
        lifecycle?.addObserver(observer)
        onDispose { lifecycle?.removeObserver(observer) }
    }

    val allFilesLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            granted = hasAllFilesAccess()
            if (granted) {
                showGuide = false
                retry = false
            } else {
                retry = true
                showGuide = true
            }
        }

    val appInfoLauncher =
        rememberLauncherForActivityResult(ActivityResultContracts.StartActivityForResult()) {
            granted = hasAllFilesAccess()
            if (!granted) showGuide = true
        }

    fun launchAllFiles() {
        runCatching { allFilesLauncher.launch(allFilesAccessIntent(context.packageName)) }
            .recoverCatching { allFilesLauncher.launch(allFilesFallbackIntent()) }
            .onFailure {
                Toast.makeText(
                        context,
                        context.getString(R.string.nav_cannot_open_permissions_try_selecting),
                        Toast.LENGTH_LONG,
                    )
                    .show()
            }
    }

    fun launchAppInfo() {
        runCatching { appInfoLauncher.launch(appDetailsIntent(context.packageName)) }
            .onFailure {
                Toast.makeText(
                        context,
                        context.getString(R.string.perm_guide_app_info_failed),
                        Toast.LENGTH_LONG,
                    )
                    .show()
            }
    }

    val colors = MaterialTheme.colorScheme
    Surface(
        Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
        color = if (granted) colors.primaryContainer else colors.surfaceVariant,
        border = BorderStroke(1.dp, if (granted) colors.primary else colors.outlineVariant),
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    stringResource(R.string.perm_guide_welcome_title),
                    style = MaterialTheme.typography.titleMedium,
                    fontWeight = FontWeight.SemiBold,
                )
                Surface(
                    shape = RoundedCornerShape(10.dp),
                    color = if (granted) colors.primary else colors.surface,
                ) {
                    Text(
                        stringResource(
                            if (granted) R.string.perm_guide_granted_badge
                            else R.string.perm_guide_needed_badge
                        ),
                        Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                        style = MaterialTheme.typography.labelMedium,
                        color = if (granted) colors.onPrimary else colors.onSurfaceVariant,
                    )
                }
            }
            Text(
                stringResource(
                    if (granted) R.string.perm_guide_welcome_done
                    else R.string.perm_guide_welcome_pending
                ),
                style = MaterialTheme.typography.bodyMedium,
                color = if (granted) colors.onPrimaryContainer else colors.onSurfaceVariant,
            )
            if (!granted) {
                OutlinedButton(
                    onClick = {
                        retry = false
                        showGuide = true
                    },
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(stringResource(R.string.perm_guide_open_guide))
                }
            }
        }
    }

    if (showGuide) {
        PermissionGuideDialog(
            granted = granted,
            retryAfterReturn = retry,
            onOpenAllFiles = {
                showGuide = false
                launchAllFiles()
            },
            onOpenAppInfo = {
                showGuide = false
                launchAppInfo()
            },
            onDismiss = { showGuide = false },
        )
    }
}
