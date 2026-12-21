package com.mkread.app.feature.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mkread.app.R
import com.mkread.app.ui.theme.MkIcons
import com.mkread.app.ui.theme.MkRadius
import com.mkread.app.ui.theme.MkTheme

@Composable
fun ReaderBottomBar(
    chapterIndex: Int,
    chapterCount: Int,
    currentPage: Int,
    pageCount: Int,
    paginationComplete: Boolean,
    onPreviousChapter: () -> Unit,
    onPreviousPage: () -> Unit,
    onNextPage: () -> Unit,
    onNextChapter: () -> Unit,
    playbackState: ReaderPlaybackUiState,
    onPlaybackAction: (ReaderPlaybackAction) -> Unit,
    modifier: Modifier = Modifier,
) {
    val hasPreviousChapter = chapterIndex > 0
    val hasNextChapter = chapterIndex + 1 < chapterCount
    val hasPreviousPage = currentPage > 0 || hasPreviousChapter
    val hasNextPage = currentPage + 1 < pageCount || (paginationComplete && hasNextChapter)

    Surface(
        modifier = modifier
            .fillMaxWidth()
            .testTag("reader-bottom-bar"),
        color = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(modifier = Modifier.fillMaxWidth()) {
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            PlaybackControlCard(
                state = playbackState,
                onAction = onPlaybackAction,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp, vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                ReaderNavTextButton(
                    label = stringResource(R.string.reader_previous_chapter),
                    enabled = hasPreviousChapter,
                    onClick = onPreviousChapter,
                    modifier = Modifier.weight(1f),
                )
                ReaderNavTextButton(
                    label = stringResource(R.string.reader_previous_page),
                    enabled = hasPreviousPage,
                    onClick = onPreviousPage,
                    modifier = Modifier.weight(1f),
                )
                Surface(
                    modifier = Modifier
                        .width(92.dp)
                        .height(30.dp)
                        .testTag("reader-page-count"),
                    shape = RoundedCornerShape(MkRadius.Full),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = if (pageCount > 0) {
                                stringResource(R.string.reader_page_count, currentPage + 1, pageCount)
                            } else {
                                stringResource(R.string.reader_page_count_empty)
                            },
                            style = MaterialTheme.typography.labelMedium.merge(MkTheme.tabularNumbers),
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
                ReaderNavTextButton(
                    label = stringResource(R.string.reader_next_page),
                    enabled = hasNextPage,
                    onClick = onNextPage,
                    modifier = Modifier.weight(1f),
                )
                ReaderNavTextButton(
                    label = stringResource(R.string.reader_next_chapter),
                    enabled = hasNextChapter,
                    onClick = onNextChapter,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }
}

@Composable
private fun PlaybackControlCard(
    state: ReaderPlaybackUiState,
    onAction: (ReaderPlaybackAction) -> Unit,
) {
    var speedMenuExpanded by remember { mutableStateOf(false) }
    var voicePickerVisible by remember { mutableStateOf(false) }
    if (voicePickerVisible) {
        VoicePickerSheet(state = state, onAction = onAction, onDismiss = { voicePickerVisible = false })
    }

    val statusDotColor = when {
        state.isPlaying -> MkTheme.extended.success
        state.isPreparing -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.primary
    }
    val statusText = when {
        state.isPreparing -> "正在离线合成语音"
        state.isPlaying -> "离线朗读中"
        state.status == ReaderPlaybackStatus.PAUSED -> "朗读已暂停"
        else -> "离线听书就绪"
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 12.dp, end = 12.dp, top = 10.dp, bottom = 4.dp)
            .testTag("reader-playback-controls"),
        shape = RoundedCornerShape(MkRadius.Md),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 9.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(statusDotColor),
                    )
                    Text(
                        text = "$statusText | ${state.voiceName}",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Icon(
                        imageVector = MkIcons.ReaderAutoPage,
                        contentDescription = null,
                        modifier = Modifier.size(13.dp),
                        tint = MaterialTheme.colorScheme.primary,
                    )
                    Text(
                        text = "自动翻页",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Box {
                    Surface(
                        onClick = { speedMenuExpanded = true },
                        modifier = Modifier.testTag("reader-speed-button"),
                        shape = RoundedCornerShape(MkRadius.Full),
                        color = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Text(
                            text = "${formatSpeed(state.speed)}x",
                            style = MaterialTheme.typography.labelMedium.merge(MkTheme.tabularNumbers),
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                        )
                    }
                    DropdownMenu(
                        expanded = speedMenuExpanded,
                        onDismissRequest = { speedMenuExpanded = false },
                        shape = RoundedCornerShape(MkRadius.Md),
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        PLAYBACK_SPEEDS.forEach { speed ->
                            val selected = speed == state.speed
                            DropdownMenuItem(
                                text = {
                                    Text(
                                        text = "${formatSpeed(speed)}x",
                                        style = MaterialTheme.typography.bodyMedium.merge(MkTheme.tabularNumbers),
                                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                        color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                                    )
                                },
                                trailingIcon = {
                                    if (selected) {
                                        Icon(
                                            imageVector = MkIcons.NavCheck,
                                            contentDescription = null,
                                            modifier = Modifier.size(16.dp),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    }
                                },
                                onClick = {
                                    speedMenuExpanded = false
                                    onAction(ReaderPlaybackAction.SetSpeed(speed))
                                },
                            )
                        }
                    }
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    PlaybackIconButton(
                        label = stringResource(R.string.reader_replay_sentence),
                        onClick = { onAction(ReaderPlaybackAction.Replay) },
                    ) {
                        Icon(
                            imageVector = MkIcons.ReaderRotateCcw,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    PlaybackIconButton(
                        label = stringResource(R.string.reader_previous_sentence),
                        onClick = { onAction(ReaderPlaybackAction.Previous) },
                    ) {
                        Icon(
                            imageVector = MkIcons.ReaderSkipBack,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                    val playLabel = if (state.isPlaying) {
                        stringResource(R.string.reader_pause)
                    } else {
                        stringResource(R.string.reader_play)
                    }
                    Surface(
                        onClick = { onAction(ReaderPlaybackAction.Toggle) },
                        enabled = !state.isPreparing,
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.primary,
                        contentColor = MaterialTheme.colorScheme.onPrimary,
                        modifier = Modifier
                            .size(40.dp)
                            .semantics { contentDescription = playLabel },
                    ) {
                        Box(contentAlignment = Alignment.Center) {
                            if (state.isPreparing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Icon(
                                    imageVector = if (state.isPlaying) MkIcons.ReaderPause else MkIcons.ReaderPlay,
                                    contentDescription = null,
                                    modifier = Modifier.size(19.dp),
                                )
                            }
                        }
                    }
                    PlaybackIconButton(
                        label = stringResource(R.string.reader_next_sentence),
                        onClick = { onAction(ReaderPlaybackAction.Next) },
                    ) {
                        Icon(
                            imageVector = MkIcons.ReaderSkipForward,
                            contentDescription = null,
                            modifier = Modifier.size(19.dp),
                            tint = MaterialTheme.colorScheme.onSurface,
                        )
                    }
                }

                Surface(
                    onClick = { voicePickerVisible = true },
                    modifier = Modifier.testTag("reader-voice-button"),
                    shape = RoundedCornerShape(MkRadius.Full),
                    color = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(5.dp),
                    ) {
                        Icon(
                            imageVector = MkIcons.ReaderVolume,
                            contentDescription = null,
                            modifier = Modifier.size(15.dp),
                            tint = MaterialTheme.colorScheme.primary,
                        )
                        Text(
                            text = "音色",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.Medium,
                            color = MaterialTheme.colorScheme.onSurface,
                            maxLines = 1,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaybackIconButton(
    label: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
    icon: @Composable () -> Unit,
) {
    IconButton(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier
            .size(38.dp)
            .semantics { contentDescription = label },
    ) {
        icon()
    }
}

@Composable
private fun ReaderNavTextButton(
    label: String,
    enabled: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Box(
        modifier = modifier
            .heightIn(min = 38.dp)
            .clip(RoundedCornerShape(MkRadius.Sm))
            .clickable(enabled = enabled, role = Role.Button, onClick = onClick)
            .semantics { contentDescription = label }
            .alpha(if (enabled) 1f else 0.36f),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatSpeed(value: Float): String = if (value % 1f == 0f) {
    value.toInt().toString()
} else {
    value.toString()
}

private val PLAYBACK_SPEEDS = listOf(0.75f, 1f, 1.25f, 1.5f, 2f)
