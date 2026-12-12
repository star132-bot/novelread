package com.mkread.app.update

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties

/**
 * App-wide update overlay:
 * - Discovery prompt can be dismissed or started in the background with one tap.
 * - Background downloading, download-ready and download-failure states render ONLY a compact
 *   non-blocking floating capsule at the top edge (with a one-tap hide button), so reading is
 *   never blocked or interrupted.
 */
@Composable
fun BoxScope.UpdateDialog(updater: AppUpdater) {
    val state by updater.state.collectAsState()
    when (val current = state) {
        UpdateState.Idle, UpdateState.Checking, is UpdateState.Installing -> Unit
        UpdateState.UpToDate -> MessageDialog("已是最新版本", "当前版本已经是最新的。", updater::dismissMessage)
        is UpdateState.Failed -> {
            if (current.release == null) {
                AlertDialog(
                    onDismissRequest = updater::dismissMessage,
                    title = { Text("检查更新失败") },
                    text = { Text(current.message) },
                    confirmButton = { TextButton(onClick = updater::dismissMessage) { Text("关闭") } },
                )
            } else {
                FloatingUpdateCapsule(
                    modifier = Modifier.align(Alignment.TopCenter),
                    isError = true,
                    testTag = "update-failed-pill",
                ) {
                    Text(
                        text = "更新下载失败",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                    )
                    CompactPillAction(
                        label = "重试",
                        onClick = updater::startUpdate,
                        isError = true,
                    )
                    CompactPillClose(
                        contentDescription = "关闭提示",
                        onClick = updater::dismissMessage,
                        isError = true,
                    )
                }
            }
        }
        is UpdateState.Available -> {
            val release = current.release
            AlertDialog(
                onDismissRequest = { if (!release.mandatory) updater.postpone() },
                properties = DialogProperties(
                    dismissOnBackPress = !release.mandatory,
                    dismissOnClickOutside = !release.mandatory,
                ),
                title = { Text("发现新版本 ${release.versionName}") },
                text = {
                    Column(
                        Modifier
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                    ) {
                        Text(
                            text = "安装包 ${(release.apkSize + 524_288L) / 1_048_576L} MB。点击后将在后台静默下载，不占用屏幕也不影响看小说；下载完成后再由你决定何时安装，书架、阅读进度和音色都会保留。",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        if (release.notes.isNotBlank()) {
                            Text(
                                text = release.notes,
                                style = MaterialTheme.typography.bodyMedium,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                        }
                        if (release.mandatory) {
                            Text(
                                text = "当前版本已停止支持，请更新后继续使用。",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                modifier = Modifier.padding(top = 12.dp),
                            )
                        }
                    }
                },
                confirmButton = {
                    TextButton(onClick = updater::startUpdate, modifier = Modifier.testTag("update-now")) {
                        Text("后台下载")
                    }
                },
                dismissButton = {
                    if (!release.mandatory) TextButton(onClick = updater::postpone) { Text("稍后") }
                },
            )
        }
        is UpdateState.Downloading -> {
            if (!current.bannerHidden) {
                val percent = (current.progress * 100).toInt().coerceIn(0, 100)
                FloatingUpdateCapsule(
                    modifier = Modifier.align(Alignment.TopCenter),
                    isError = false,
                    testTag = "update-downloading-pill",
                ) {
                    CircularProgressIndicator(
                        progress = { current.progress.coerceIn(0.05f, 1f) },
                        modifier = Modifier.size(14.dp),
                        strokeWidth = 2.dp,
                    )
                    Text(
                        text = "后台更新 ${current.release.versionName} | $percent%",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    CompactPillClose(
                        contentDescription = "隐藏进度条，继续后台下载",
                        onClick = updater::hideBanner,
                        isError = false,
                    )
                }
            }
        }
        is UpdateState.ReadyToInstall -> {
            if (!current.bannerHidden) {
                FloatingUpdateCapsule(
                    modifier = Modifier.align(Alignment.TopCenter),
                    isError = false,
                    testTag = "update-ready-pill",
                ) {
                    Text(
                        text = "新版 ${current.release.versionName} 已就绪",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                    )
                    CompactPillAction(
                        label = "安装",
                        onClick = updater::installReady,
                        isError = false,
                    )
                    CompactPillClose(
                        contentDescription = "稍后安装",
                        onClick = updater::hideBanner,
                        isError = false,
                    )
                }
            }
        }
        is UpdateState.NeedsInstallPermission -> AlertDialog(
            onDismissRequest = updater::dismissMessage,
            title = { Text("需要允许安装应用") },
            text = { Text("请在接下来的设置页打开「允许来自此来源的应用」，返回后会自动继续安装。") },
            confirmButton = { TextButton(onClick = updater::openInstallPermissionSettings) { Text("去设置") } },
            dismissButton = { TextButton(onClick = updater::dismissMessage) { Text("稍后") } },
        )
    }
}

@Composable
private fun FloatingUpdateCapsule(
    modifier: Modifier = Modifier,
    isError: Boolean,
    testTag: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier
            .statusBarsPadding()
            .padding(top = 6.dp, start = 16.dp, end = 16.dp)
            .testTag(testTag),
        shape = RoundedCornerShape(999.dp),
        color = if (isError) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.96f)
        } else {
            MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.94f)
        },
        tonalElevation = 6.dp,
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun CompactPillAction(label: String, onClick: () -> Unit, isError: Boolean) {
    TextButton(
        onClick = onClick,
        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 0.dp),
        modifier = Modifier.height(28.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (isError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun CompactPillClose(contentDescription: String, onClick: () -> Unit, isError: Boolean) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(28.dp),
    ) {
        Icon(
            imageVector = Icons.Outlined.Close,
            contentDescription = contentDescription,
            modifier = Modifier.size(15.dp),
            tint = if (isError) {
                MaterialTheme.colorScheme.onErrorContainer
            } else {
                MaterialTheme.colorScheme.onSecondaryContainer
            },
        )
    }
}

@Composable
private fun MessageDialog(title: String, message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = { Text(message) },
        confirmButton = { TextButton(onClick = onDismiss) { Text("好") } },
    )
}
