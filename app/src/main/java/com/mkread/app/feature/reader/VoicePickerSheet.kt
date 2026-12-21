package com.mkread.app.feature.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.ExpandLess
import androidx.compose.material.icons.outlined.ExpandMore
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mkread.app.speech.VoiceCatalog
import com.mkread.app.speech.VoiceGroup
import com.mkread.app.speech.VoiceModel
import com.mkread.app.speech.VoiceOption
import com.mkread.app.speech.VoicePackStatus
import com.mkread.app.ui.theme.MkIcons
import com.mkread.app.ui.theme.MkRadius
import com.mkread.app.ui.theme.MkTheme
import com.mkread.app.ui.theme.MkTonalBadge

@OptIn(ExperimentalMaterial3Api::class)
@Composable
internal fun VoicePickerSheet(
    state: ReaderPlaybackUiState,
    onAction: (ReaderPlaybackAction) -> Unit,
    onDismiss: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val selectedGroup = VoiceCatalog.find(state.voiceId).group
    val voices = remember(state.cloneVoices, state.voicePacks) {
        val usableClones = if (state.voicePacks[VoiceModel.ZIPVOICE.id] is VoicePackStatus.Installed) {
            state.cloneVoices
        } else {
            emptyList()
        }
        (VoiceCatalog.presets + usableClones).filter { option ->
            val status = state.voicePacks[option.model.id]
            option.model == VoiceModel.MATCHA ||
                status == VoicePackStatus.Installed ||
                status is VoicePackStatus.Available ||
                status is VoicePackStatus.Downloading
        }
    }
    val grouped = remember(voices) { voices.groupBy(VoiceOption::group) }
    var expanded by rememberSaveable {
        mutableStateOf(setOf(VoiceGroup.FAST, VoiceGroup.CLONE, selectedGroup).map { it.name }.toSet())
    }
    LaunchedEffect(Unit) { onAction(ReaderPlaybackAction.RefreshVoicePacks) }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = MkRadius.Xl, topEnd = MkRadius.Xl),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(Modifier.navigationBarsPadding()) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(
                    imageVector = MkIcons.ReaderHeadphones,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = "离线朗读音色",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f),
                )
                MkTonalBadge(
                    text = "${voices.size} 个可用",
                    containerColor = MaterialTheme.colorScheme.surfaceContainer,
                    contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                    pill = true,
                )
            }
            Spacer(Modifier.height(10.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            LazyColumn(
                state = rememberLazyListState(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("voice-picker-list"),
            ) {
                VoiceGroup.entries.forEach { group ->
                    val options = grouped[group].orEmpty()
                    if (options.isEmpty()) return@forEach
                    val isExpanded = group.name in expanded
                    item(key = "header-${group.name}") {
                        GroupHeader(
                            group = group,
                            count = options.size,
                            expanded = isExpanded,
                            onToggle = {
                                expanded = if (isExpanded) expanded - group.name else expanded + group.name
                            },
                        )
                    }
                    val packStatus = state.voicePacks[options.first().model.id]
                    if (packStatus != null && packStatus != VoicePackStatus.Installed) {
                        item(key = "pack-${group.name}") {
                            PackStatusRow(
                                status = packStatus,
                                onDownload = {
                                    onAction(ReaderPlaybackAction.DownloadVoicePack(options.first().model.id))
                                },
                            )
                        }
                    }
                    if (isExpanded) {
                        items(options, key = { it.id }) { option ->
                            VoiceRow(
                                option = option,
                                selected = option.id == state.voiceId,
                                onClick = { onAction(ReaderPlaybackAction.SetVoice(option.id)) },
                            )
                        }
                    }
                    if (group == VoiceGroup.CLONE && isExpanded) {
                        item(key = "emotion") {
                            EmotionRow(state = state, onAction = onAction)
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun GroupHeader(group: VoiceGroup, count: Int, expanded: Boolean, onToggle: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onToggle)
            .padding(horizontal = 4.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            text = group.label,
            style = MaterialTheme.typography.labelLarge,
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.weight(1f),
        )
        Text(
            text = "$count",
            style = MaterialTheme.typography.labelMedium.merge(MkTheme.tabularNumbers),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Spacer(Modifier.width(6.dp))
        Icon(
            imageVector = if (expanded) Icons.Outlined.ExpandLess else Icons.Outlined.ExpandMore,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun PackStatusRow(status: VoicePackStatus, onDownload: () -> Unit) {
    Surface(
        shape = RoundedCornerShape(MkRadius.Sm),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            when (status) {
                is VoicePackStatus.Available -> {
                    Text(
                        text = "需要下载音色包（${formatMegabytes(status.sizeBytes)}），下载后可完全离线使用",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.weight(1f),
                    )
                    Button(
                        onClick = onDownload,
                        shape = RoundedCornerShape(MkRadius.Full),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                        modifier = Modifier.testTag("voice-pack-download"),
                    ) {
                        Text("下载", style = MaterialTheme.typography.labelMedium)
                    }
                }
                is VoicePackStatus.Downloading -> {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(
                            text = "正在下载离线音色包 ${(status.progress * 100).toInt()}%",
                            style = MaterialTheme.typography.labelMedium.merge(MkTheme.tabularNumbers),
                            color = MaterialTheme.colorScheme.primary,
                        )
                        LinearProgressIndicator(
                            progress = { status.progress },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(4.dp),
                            strokeCap = StrokeCap.Round,
                            gapSize = 0.dp,
                            drawStopIndicator = {},
                        )
                    }
                }
                is VoicePackStatus.Unavailable -> {
                    Text(
                        text = status.message,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                        modifier = Modifier.weight(1f),
                    )
                    TextButton(onClick = onDownload) { Text("重试") }
                }
                VoicePackStatus.Installed -> Unit
            }
        }
    }
}

private fun formatMegabytes(bytes: Long): String = "${(bytes + 524_288L) / 1_048_576L} MB"

@Composable
private fun VoiceRow(option: VoiceOption, selected: Boolean, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        shape = RoundedCornerShape(MkRadius.Md),
        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(
            1.dp,
            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
        ),
        modifier = Modifier
            .fillMaxWidth()
            .semantics { contentDescription = "voice-${option.id}" },
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Icon(
                imageVector = MkIcons.ReaderVolume,
                contentDescription = null,
                modifier = Modifier.size(18.dp),
                tint = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text(
                    text = option.displayName,
                    style = MaterialTheme.typography.bodyMedium,
                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                    color = if (selected) MaterialTheme.colorScheme.onPrimaryContainer else MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    text = option.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (selected) {
                Icon(
                    imageVector = MkIcons.NavCheck,
                    contentDescription = "已选择",
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        }
    }
}

@Composable
private fun EmotionRow(state: ReaderPlaybackUiState, onAction: (ReaderPlaybackAction) -> Unit) {
    Surface(
        shape = RoundedCornerShape(MkRadius.Md),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 14.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                Text("情绪朗读", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "仅对声音克隆音色生效，按上下文切换情绪参考音",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            Switch(
                checked = state.emotionEnabled,
                onCheckedChange = { onAction(ReaderPlaybackAction.SetEmotionEnabled(it)) },
                modifier = Modifier.semantics { contentDescription = "reader-emotion-toggle" },
            )
        }
    }
}
