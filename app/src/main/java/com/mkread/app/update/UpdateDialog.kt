package com.mkread.app.update

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.DialogProperties
import com.mkread.app.ui.theme.MkIcons
import com.mkread.app.ui.theme.MkRadius
import com.mkread.app.ui.theme.MkTheme
import com.mkread.app.ui.theme.MkTonalBadge

/**
 * App-wide non-blocking update overlay:
 * - Discovery prompt lets the user start a background download or postpone.
 * - Downloading / ready-to-install / failed states render a compact floating pill capsule
 *   matching Figma MK/UpdateCapsule, keeping reading completely unobstructed.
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
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    shape = RoundedCornerShape(MkRadius.Xl),
                    title = { Text("检查更新失败", style = MaterialTheme.typography.titleMedium) },
                    text = {
                        Text(
                            text = current.message,
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    },
                    confirmButton = {
                        TextButton(onClick = updater::dismissMessage) { Text("关闭") }
                    },
                )
            } else {
                FloatingUpdateCapsule(
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.97f),
                    borderColor = MaterialTheme.colorScheme.error.copy(alpha = 0.45f),
                    testTag = "update-failed-pill",
                ) {
                    Icon(
                        imageVector = MkIcons.SearchInfoCircle,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.error,
                    )
                    Text(
                        text = "更新下载失败",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onErrorContainer,
                        maxLines = 1,
                    )
                    CompactPillAction(
                        label = "重试",
                        onClick = updater::startUpdate,
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    )
                    CompactPillClose(
                        contentDescription = "关闭提示",
                        onClick = updater::dismissMessage,
                        tint = MaterialTheme.colorScheme.onErrorContainer,
                    )
                }
            }
        }
        is UpdateState.Available -> {
            val release = current.release
            val sizeMb = (release.apkSize + 524_288L) / 1_048_576L
            AlertDialog(
                onDismissRequest = { if (!release.mandatory) updater.postpone() },
                properties = DialogProperties(
                    dismissOnBackPress = !release.mandatory,
                    dismissOnClickOutside = !release.mandatory,
                ),
                containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                shape = RoundedCornerShape(MkRadius.Xl),
                title = {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = MkIcons.CloudUpdateArrow,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = "发现新版本 ${release.versionName}",
                                style = MaterialTheme.typography.titleMedium,
                            )
                            MkTonalBadge(
                                text = "安装包 $sizeMb MB | 后台静默更新",
                                containerColor = MaterialTheme.colorScheme.surfaceContainer,
                                contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(top = 4.dp),
                            )
                        }
                    }
                },
                text = {
                    Column(
                        Modifier
                            .heightIn(max = 320.dp)
                            .verticalScroll(rememberScrollState()),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Text(
                            text = "点击后将在后台静默下载，不占用屏幕也不影响看小说；下载完成后再由你决定何时安装，书架、阅读进度和音色都会保留。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (release.notes.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(MkRadius.Sm),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Text(
                                    text = release.notes,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface,
                                    modifier = Modifier.padding(12.dp),
                                )
                            }
                        }
                        if (release.mandatory) {
                            Text(
                                text = "当前版本已停止支持，请更新后继续使用。",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                                fontWeight = FontWeight.Medium,
                            )
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = updater::startUpdate,
                        shape = RoundedCornerShape(MkRadius.Full),
                        modifier = Modifier.testTag("update-now"),
                    ) {
                        Text("后台下载")
                    }
                },
                dismissButton = {
                    if (!release.mandatory) {
                        TextButton(onClick = updater::postpone) { Text("稍后") }
                    }
                },
            )
        }
        is UpdateState.Downloading -> {
            if (!current.bannerHidden) {
                val percent = (current.progress * 100).toInt().coerceIn(0, 100)
                FloatingUpdateCapsule(
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.97f),
                    borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.55f),
                    testTag = "update-downloading-pill",
                ) {
                    Icon(
                        imageVector = MkIcons.CloudUpdateArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "后台下载 ${current.release.versionName}",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    LinearProgressIndicator(
                        progress = { current.progress.coerceIn(0.05f, 1f) },
                        modifier = Modifier
                            .width(42.dp)
                            .height(4.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                    Text(
                        text = "$percent%",
                        style = MaterialTheme.typography.labelMedium.merge(MkTheme.tabularNumbers),
                        color = MaterialTheme.colorScheme.primary,
                    )
                    CompactPillClose(
                        contentDescription = "隐藏进度条，继续后台下载",
                        onClick = updater::hideBanner,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }
        is UpdateState.ReadyToInstall -> {
            if (!current.bannerHidden) {
                FloatingUpdateCapsule(
                    modifier = Modifier.align(Alignment.TopCenter),
                    containerColor = MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.97f),
                    borderColor = MaterialTheme.colorScheme.primary.copy(alpha = 0.65f),
                    testTag = "update-ready-pill",
                ) {
                    Icon(
                        imageVector = MkIcons.CloudUpdateArrow,
                        contentDescription = null,
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "新版 ${current.release.versionName} 已就绪",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        maxLines = 1,
                    )
                    CompactPillAction(
                        label = "安装",
                        onClick = updater::installReady,
                        containerColor = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                    )
                    CompactPillClose(
                        contentDescription = "稍后安装",
                        onClick = updater::hideBanner,
                        tint = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                }
            }
        }
        is UpdateState.NeedsInstallPermission -> AlertDialog(
            onDismissRequest = updater::dismissMessage,
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(MkRadius.Xl),
            title = { Text("需要允许安装应用", style = MaterialTheme.typography.titleMedium) },
            text = {
                Text(
                    "请在接下来的设置页打开「允许来自此来源的应用」，返回后会自动继续安装。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                Button(
                    onClick = updater::openInstallPermissionSettings,
                    shape = RoundedCornerShape(MkRadius.Full),
                ) { Text("去设置") }
            },
            dismissButton = {
                TextButton(onClick = updater::dismissMessage) { Text("稍后") }
            },
        )
    }
}

@Composable
private fun FloatingUpdateCapsule(
    modifier: Modifier = Modifier,
    containerColor: Color,
    borderColor: Color,
    testTag: String,
    content: @Composable () -> Unit,
) {
    Surface(
        modifier = modifier
            .statusBarsPadding()
            .padding(top = 6.dp, start = 16.dp, end = 16.dp)
            .testTag(testTag),
        shape = RoundedCornerShape(MkRadius.Full),
        color = containerColor,
        border = BorderStroke(1.dp, borderColor),
        shadowElevation = 3.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun CompactPillAction(
    label: String,
    onClick: () -> Unit,
    containerColor: Color,
    contentColor: Color,
) {
    Button(
        onClick = onClick,
        shape = RoundedCornerShape(MkRadius.Full),
        colors = ButtonDefaults.buttonColors(
            containerColor = containerColor,
            contentColor = contentColor,
        ),
        contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
        modifier = Modifier.height(26.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.SemiBold,
        )
    }
}

@Composable
private fun CompactPillClose(
    contentDescription: String,
    onClick: () -> Unit,
    tint: Color,
) {
    IconButton(
        onClick = onClick,
        modifier = Modifier.size(26.dp),
    ) {
        Icon(
            imageVector = MkIcons.NavClose,
            contentDescription = contentDescription,
            modifier = Modifier.size(14.dp),
            tint = tint,
        )
    }
}

@Composable
private fun MessageDialog(title: String, message: String, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(MkRadius.Xl),
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            Text(
                text = message,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        },
        confirmButton = {
            Button(
                onClick = onDismiss,
                shape = RoundedCornerShape(MkRadius.Full),
            ) { Text("好") }
        },
    )
}
