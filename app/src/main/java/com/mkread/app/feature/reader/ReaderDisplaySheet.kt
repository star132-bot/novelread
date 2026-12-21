package com.mkread.app.feature.reader

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.mkread.app.ui.theme.MkIcons
import com.mkread.app.ui.theme.MkRadius
import com.mkread.app.ui.theme.MkTheme
import com.mkread.app.ui.theme.ThemeMode
import java.util.Locale
import kotlin.math.roundToInt

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderDisplaySheet(
    settings: ReaderDisplaySettings,
    onSettingsChange: (ReaderDisplaySettings) -> Unit,
    themeMode: ThemeMode?,
    onThemeModeChange: ((ThemeMode) -> Unit)?,
    onDismiss: () -> Unit,
) {
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true),
        shape = RoundedCornerShape(topStart = MkRadius.Xl, topEnd = MkRadius.Xl),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        modifier = Modifier.testTag("reader-display-sheet"),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 20.dp)
                .navigationBarsPadding()
                .padding(bottom = 18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "排版与外观设置",
                    style = MaterialTheme.typography.titleLarge,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                TextButton(
                    onClick = { onSettingsChange(ReaderDisplaySettings()) },
                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                ) {
                    Text(
                        text = "重置默认",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.primary,
                    )
                }
            }

            // Font size control
            SettingSliderHeader(
                icon = MkIcons.ReaderTypography,
                title = "正文字号",
                valueText = "${settings.fontSizeSp.roundToInt()} sp",
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                FilledTonalButton(
                    onClick = {
                        onSettingsChange(
                            settings.copy(fontSizeSp = settings.fontSizeSp - ReaderDisplaySettings.FONT_SIZE_STEP_SP),
                        )
                    },
                    enabled = settings.fontSizeSp > ReaderDisplaySettings.MIN_FONT_SIZE_SP,
                    shape = RoundedCornerShape(MkRadius.Full),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("reader-font-smaller"),
                ) { Text("A-") }
                Slider(
                    value = settings.fontSizeSp,
                    onValueChange = { onSettingsChange(settings.copy(fontSizeSp = it.roundToInt().toFloat())) },
                    valueRange = ReaderDisplaySettings.MIN_FONT_SIZE_SP..ReaderDisplaySettings.MAX_FONT_SIZE_SP,
                    colors = mkSliderColors(),
                    modifier = Modifier.weight(1f),
                )
                FilledTonalButton(
                    onClick = {
                        onSettingsChange(
                            settings.copy(fontSizeSp = settings.fontSizeSp + ReaderDisplaySettings.FONT_SIZE_STEP_SP),
                        )
                    },
                    enabled = settings.fontSizeSp < ReaderDisplaySettings.MAX_FONT_SIZE_SP,
                    shape = RoundedCornerShape(MkRadius.Full),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp),
                    modifier = Modifier.testTag("reader-font-larger"),
                ) { Text("A+") }
            }

            // Line spacing control
            SettingSliderHeader(
                icon = MkIcons.ThemeLineHeight,
                title = "行间距",
                valueText = "${String.format(Locale.US, "%.1f", settings.lineSpacingMultiplier)} x",
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "${ReaderDisplaySettings.MIN_LINE_SPACING}x",
                    style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                    color = MkTheme.extended.onSurfaceMuted,
                )
                Slider(
                    value = settings.lineSpacingMultiplier,
                    onValueChange = {
                        onSettingsChange(settings.copy(lineSpacingMultiplier = (it * 10).roundToInt() / 10f))
                    },
                    valueRange = ReaderDisplaySettings.MIN_LINE_SPACING..ReaderDisplaySettings.MAX_LINE_SPACING,
                    colors = mkSliderColors(),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${ReaderDisplaySettings.MAX_LINE_SPACING}x",
                    style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                    color = MkTheme.extended.onSurfaceMuted,
                )
            }

            // Horizontal margin control
            SettingSliderHeader(
                icon = MkIcons.ThemeMargin,
                title = "左右边距",
                valueText = "${settings.horizontalMarginDp.roundToInt()} dp",
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    text = "${ReaderDisplaySettings.MIN_MARGIN_DP.roundToInt()}dp",
                    style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                    color = MkTheme.extended.onSurfaceMuted,
                )
                Slider(
                    value = settings.horizontalMarginDp,
                    onValueChange = { onSettingsChange(settings.copy(horizontalMarginDp = it.roundToInt().toFloat())) },
                    valueRange = ReaderDisplaySettings.MIN_MARGIN_DP..ReaderDisplaySettings.MAX_MARGIN_DP,
                    colors = mkSliderColors(),
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = "${ReaderDisplaySettings.MAX_MARGIN_DP.roundToInt()}dp",
                    style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                    color = MkTheme.extended.onSurfaceMuted,
                )
            }

            if (themeMode != null && onThemeModeChange != null) {
                Spacer(Modifier.height(2.dp))
                Text(
                    text = "阅读外观主题（实时切换浅色宣纸 / 深色夜读）",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                val options = listOf(
                    ThemeMode.SYSTEM to "跟随系统",
                    ThemeMode.LIGHT to "浅色宣纸",
                    ThemeMode.DARK to "深色夜读",
                )
                Surface(
                    shape = RoundedCornerShape(MkRadius.Full),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(4.dp),
                        horizontalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        options.forEach { (mode, label) ->
                            val selected = themeMode == mode
                            Box(
                                modifier = Modifier
                                    .weight(1f)
                                    .clip(RoundedCornerShape(MkRadius.Full))
                                    .background(
                                        if (selected) MaterialTheme.colorScheme.surfaceContainerLowest
                                        else MaterialTheme.colorScheme.surfaceContainer,
                                    )
                                    .clickable(role = Role.RadioButton) { onThemeModeChange(mode) }
                                    .padding(vertical = 10.dp),
                                contentAlignment = Alignment.Center,
                            ) {
                                Text(
                                    text = label,
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                                    color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SettingSliderHeader(
    icon: ImageVector,
    title: String,
    valueText: String,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(7.dp),
        ) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(16.dp),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = title,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
        Text(
            text = valueText,
            style = MaterialTheme.typography.labelLarge.merge(MkTheme.tabularNumbers),
            fontWeight = FontWeight.SemiBold,
            color = MaterialTheme.colorScheme.primary,
        )
    }
}

@Composable
private fun mkSliderColors() = SliderDefaults.colors(
    thumbColor = MaterialTheme.colorScheme.primary,
    activeTrackColor = MaterialTheme.colorScheme.primary,
    inactiveTrackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
)
