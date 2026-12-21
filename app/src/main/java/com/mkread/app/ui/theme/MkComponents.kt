package com.mkread.app.ui.theme

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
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
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CheckboxDefaults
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * MKread Pine-Ink open-book emblem with warm chestnut ribbon, used beside the serif wordmark.
 */
@Composable
fun MkBrandMark(
    modifier: Modifier = Modifier,
    size: Dp = 30.dp,
) {
    val ext = MkTheme.extended
    Canvas(modifier = modifier.size(size)) {
        val w = this.size.width
        val h = this.size.height
        drawCircle(color = ext.brandEmblemBg, radius = w / 2f)

        // Open book left & right warm cream pages
        val leftPage = Path().apply {
            moveTo(w * 0.28f, h * 0.34f)
            lineTo(w * 0.48f, h * 0.37f)
            lineTo(w * 0.48f, h * 0.68f)
            lineTo(w * 0.28f, h * 0.65f)
            close()
        }
        val rightPage = Path().apply {
            moveTo(w * 0.72f, h * 0.34f)
            lineTo(w * 0.52f, h * 0.37f)
            lineTo(w * 0.52f, h * 0.68f)
            lineTo(w * 0.72f, h * 0.65f)
            close()
        }
        drawPath(leftPage, color = ext.brandEmblemPage)
        drawPath(rightPage, color = ext.brandEmblemPage)
        // Subtle spine line
        drawLine(
            color = ext.brandEmblemBg.copy(alpha = 0.55f),
            start = Offset(w * 0.50f, h * 0.36f),
            end = Offset(w * 0.50f, h * 0.69f),
            strokeWidth = w * 0.035f,
        )
        // Warm cedar bookmark ribbon on right page
        val ribbon = Path().apply {
            moveTo(w * 0.57f, h * 0.36f)
            lineTo(w * 0.64f, h * 0.35f)
            lineTo(w * 0.64f, h * 0.56f)
            lineTo(w * 0.605f, h * 0.52f)
            lineTo(w * 0.57f, h * 0.56f)
            close()
        }
        drawPath(ribbon, color = ext.brandEmblemRibbon)
        // Outer subtle highlight ring
        drawCircle(
            color = ext.brandEmblemPage.copy(alpha = 0.14f),
            radius = w / 2f - w * 0.03f,
            style = Stroke(width = w * 0.025f),
        )
    }
}

/**
 * Clean warm-paper / pine-night elevated surface card with 1dp outlineVariant hairline border.
 */
@Composable
fun MkPaperCard(
    modifier: Modifier = Modifier,
    shape: RoundedCornerShape = RoundedCornerShape(MkRadius.Md),
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainerLowest,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant,
    onClick: (() -> Unit)? = null,
    contentPadding: PaddingValues = PaddingValues(MkSpacing.Md),
    content: @Composable ColumnScope.() -> Unit,
) {
    if (onClick != null) {
        Surface(
            onClick = onClick,
            modifier = modifier,
            shape = shape,
            color = containerColor,
            border = BorderStroke(1.dp, borderColor),
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    } else {
        Surface(
            modifier = modifier,
            shape = shape,
            color = containerColor,
            border = BorderStroke(1.dp, borderColor),
        ) {
            Column(modifier = Modifier.padding(contentPadding), content = content)
        }
    }
}

/**
 * Compact semantic tonal badge (MKBook / EPUB / TXT / speed tags / status pills).
 */
@Composable
fun MkTonalBadge(
    text: String,
    containerColor: Color,
    contentColor: Color,
    modifier: Modifier = Modifier,
    leadingDotColor: Color? = null,
    leadingIcon: ImageVector? = null,
    pill: Boolean = false,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(if (pill) MkRadius.Full else MkRadius.Xs),
        color = containerColor,
        contentColor = contentColor,
    ) {
        Row(
            modifier = Modifier.padding(
                horizontal = if (pill) 9.dp else 7.dp,
                vertical = if (pill) 3.dp else 2.dp,
            ),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            if (leadingDotColor != null) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(leadingDotColor),
                )
            }
            if (leadingIcon != null) {
                Icon(
                    imageVector = leadingIcon,
                    contentDescription = null,
                    modifier = Modifier.size(12.dp),
                    tint = contentColor,
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                color = contentColor,
                maxLines = 1,
            )
        }
    }
}

/**
 * Figma-spec pill filter chip with crisp 1dp border and optional tabular count suffix.
 */
@Composable
fun MkFilterPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    count: Int? = null,
) {
    val bg = if (selected) {
        MaterialTheme.colorScheme.primaryContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLowest
    }
    val border = if (selected) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val fg = if (selected) {
        MaterialTheme.colorScheme.onPrimaryContainer
    } else {
        MaterialTheme.colorScheme.onSurfaceVariant
    }
    Surface(
        onClick = onClick,
        modifier = modifier.heightIn(min = 34.dp),
        shape = RoundedCornerShape(MkRadius.Full),
        color = bg,
        border = BorderStroke(1.dp, border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Medium,
                color = fg,
                maxLines = 1,
            )
            if (count != null) {
                Text(
                    text = count.toString(),
                    style = MaterialTheme.typography.labelMedium.merge(MkTheme.tabularNumbers),
                    color = if (selected) MaterialTheme.colorScheme.primary else MkTheme.extended.onSurfaceMuted,
                    maxLines = 1,
                )
            }
        }
    }
}

/**
 * Clean pill search field with focus-aware primary border and zero noisy underline.
 */
@Composable
fun MkPillSearchField(
    value: String,
    onValueChange: (String) -> Unit,
    placeholder: String,
    modifier: Modifier = Modifier,
    fieldModifier: Modifier = Modifier,
    onSearch: (() -> Unit)? = null,
    onClear: (() -> Unit)? = { onValueChange("") },
) {
    var focused by remember { mutableStateOf(false) }
    val borderColor = if (focused) {
        MaterialTheme.colorScheme.primary
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val containerColor = MaterialTheme.colorScheme.surfaceContainerLowest

    Row(
        modifier = modifier
            .heightIn(min = 42.dp)
            .clip(RoundedCornerShape(MkRadius.Full))
            .background(containerColor)
            .border(if (focused) 1.4.dp else 1.dp, borderColor, RoundedCornerShape(MkRadius.Full))
            .padding(start = 13.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = MkIcons.NavSearch,
            contentDescription = null,
            modifier = Modifier.size(18.dp),
            tint = if (focused) MaterialTheme.colorScheme.primary else MkTheme.extended.onSurfaceMuted,
        )
        Box(
            modifier = Modifier.weight(1f),
            contentAlignment = Alignment.CenterStart,
        ) {
            if (value.isEmpty()) {
                Text(
                    text = placeholder,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MkTheme.extended.onSurfaceMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = value,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.merge(
                    TextStyle(color = MaterialTheme.colorScheme.onSurface),
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                keyboardOptions = KeyboardOptions(
                    imeAction = if (onSearch != null) ImeAction.Search else ImeAction.Done,
                ),
                keyboardActions = KeyboardActions(
                    onSearch = { onSearch?.invoke() },
                    onDone = { onSearch?.invoke() },
                ),
                modifier = fieldModifier
                    .fillMaxWidth()
                    .onFocusChanged { focused = it.isFocused },
            )
        }
        if (value.isNotEmpty() && onClear != null) {
            IconButton(
                onClick = onClear,
                modifier = Modifier.size(32.dp),
            ) {
                Icon(
                    imageVector = MkIcons.NavClose,
                    contentDescription = "清空",
                    modifier = Modifier.size(16.dp),
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            Spacer(Modifier.width(6.dp))
        }
    }
}

/**
 * Soft error-tinted circular icon header for destructive confirmation dialogs.
 */
@Composable
fun MkDangerDialogHeader(
    title: String,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Box(
            modifier = Modifier
                .size(40.dp)
                .clip(RoundedCornerShape(12.dp))
                .background(MaterialTheme.colorScheme.errorContainer),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = MkIcons.SearchTrash,
                contentDescription = null,
                modifier = Modifier.size(20.dp),
                tint = MaterialTheme.colorScheme.error,
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface,
            modifier = Modifier.weight(1f),
        )
    }
}

/**
 * Highlighted danger-checkbox strip matching Figma A3 / D3 destructive dialogs.
 */
@Composable
fun MkDangerCheckRow(
    label: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
) {
    val bg = if (checked) {
        MaterialTheme.colorScheme.errorContainer
    } else {
        MaterialTheme.colorScheme.surfaceContainerLow
    }
    val borderColor = if (checked) {
        MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
    } else {
        MaterialTheme.colorScheme.outlineVariant
    }
    val textColor = if (checked) {
        MaterialTheme.colorScheme.onErrorContainer
    } else {
        MaterialTheme.colorScheme.onSurface
    }
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .clickable(enabled = enabled, role = Role.Checkbox) { onCheckedChange(!checked) },
        shape = RoundedCornerShape(12.dp),
        color = bg,
        border = BorderStroke(1.dp, borderColor),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Checkbox(
                checked = checked,
                onCheckedChange = onCheckedChange,
                enabled = enabled,
                colors = CheckboxDefaults.colors(
                    checkedColor = MaterialTheme.colorScheme.error,
                    checkmarkColor = MaterialTheme.colorScheme.onError,
                    uncheckedColor = MaterialTheme.colorScheme.outline,
                ),
            )
            Text(
                text = label,
                style = MaterialTheme.typography.bodyMedium,
                fontWeight = if (checked) FontWeight.Medium else FontWeight.Normal,
                color = textColor,
                modifier = Modifier.padding(end = 8.dp),
            )
        }
    }
}

/**
 * Serene paper-and-ink empty bookshelf illustration drawn natively in Compose Canvas
 * so it harmonizes seamlessly with both Light Xuan Paper and Dark Pine Ink Night.
 */
@Composable
fun MkEmptyShelfArt(
    modifier: Modifier = Modifier,
) {
    val primary = MaterialTheme.colorScheme.primary
    val primaryContainer = MaterialTheme.colorScheme.primaryContainer
    val surfaceCard = MaterialTheme.colorScheme.surfaceContainerLowest
    val outline = MaterialTheme.colorScheme.outlineVariant
    val secondary = MaterialTheme.colorScheme.secondary

    Canvas(modifier = modifier.size(width = 148.dp, height = 108.dp)) {
        val w = size.width
        val h = size.height
        // Soft sage backdrop halo
        drawCircle(
            color = primaryContainer.copy(alpha = 0.65f),
            radius = h * 0.42f,
            center = Offset(w * 0.50f, h * 0.48f),
        )
        // Subtle shelf ground line
        drawLine(
            color = outline,
            start = Offset(w * 0.14f, h * 0.80f),
            end = Offset(w * 0.86f, h * 0.80f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round,
        )
        // Stacked soft paper book card
        val bookLeft = w * 0.24f
        val bookTop = h * 0.30f
        val bookW = w * 0.52f
        val bookH = h * 0.46f
        drawRoundRect(
            color = surfaceCard,
            topLeft = Offset(bookLeft, bookTop),
            size = Size(bookW, bookH),
            cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
        )
        drawRoundRect(
            color = outline,
            topLeft = Offset(bookLeft, bookTop),
            size = Size(bookW, bookH),
            cornerRadius = CornerRadius(10.dp.toPx(), 10.dp.toPx()),
            style = Stroke(width = 1.4.dp.toPx()),
        )
        // Center spine
        drawLine(
            color = outline,
            start = Offset(w * 0.50f, bookTop + 6.dp.toPx()),
            end = Offset(w * 0.50f, bookTop + bookH - 6.dp.toPx()),
            strokeWidth = 1.3.dp.toPx(),
        )
        // Delicate ink text lines on left page
        val lineStroke = 1.6.dp.toPx()
        for (i in 0..2) {
            val y = bookTop + 14.dp.toPx() + i * 9.dp.toPx()
            val endX = if (i == 2) w * 0.42f else w * 0.45f
            drawLine(
                color = primary.copy(alpha = 0.45f),
                start = Offset(bookLeft + 10.dp.toPx(), y),
                end = Offset(endX, y),
                strokeWidth = lineStroke,
                cap = StrokeCap.Round,
            )
        }
        // Bookmark ribbon on right page
        val ribbon = Path().apply {
            moveTo(w * 0.62f, bookTop)
            lineTo(w * 0.69f, bookTop)
            lineTo(w * 0.69f, bookTop + 26.dp.toPx())
            lineTo(w * 0.655f, bookTop + 21.dp.toPx())
            lineTo(w * 0.62f, bookTop + 26.dp.toPx())
            close()
        }
        drawPath(ribbon, color = secondary)
        // Delicate lines on right page
        for (i in 0..1) {
            val y = bookTop + 31.dp.toPx() + i * 8.dp.toPx()
            drawLine(
                color = primary.copy(alpha = 0.30f),
                start = Offset(w * 0.55f, y),
                end = Offset(w * 0.70f, y),
                strokeWidth = lineStroke,
                cap = StrokeCap.Round,
            )
        }
    }
}
