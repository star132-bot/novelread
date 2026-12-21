package com.mkread.app.feature.library

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mkread.app.core.model.BookSummary
import com.mkread.app.core.model.SourceType
import com.mkread.app.ui.theme.MkIcons
import com.mkread.app.ui.theme.MkPaperCard
import com.mkread.app.ui.theme.MkRadius
import com.mkread.app.ui.theme.MkSpacing
import com.mkread.app.ui.theme.MkTheme
import com.mkread.app.ui.theme.MkTonalBadge
import java.text.DateFormat
import java.util.Date
import kotlin.math.roundToInt
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

@Composable
fun BookRow(
    book: BookSummary,
    onOpenBook: ((String) -> Unit)?,
    onRename: (BookSummary) -> Unit,
    onEditMetadata: (BookSummary) -> Unit,
    onMoveToFolder: (BookSummary) -> Unit,
    onRemove: (BookSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }
    val clampedProgress = book.progressFraction.coerceIn(0f, 1f)
    val percent = (clampedProgress * 100).roundToInt()

    MkPaperCard(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = MkSpacing.Md),
        shape = RoundedCornerShape(MkRadius.Md),
        onClick = onOpenBook?.let { open -> { open(book.id) } },
        contentPadding = PaddingValues(start = 12.dp, end = 6.dp, top = 12.dp, bottom = 12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BookCover(book)
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleMedium.merge(MkTheme.literaryTitle),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    BookFormatBadge(book.sourceType)
                }

                val authorAndTime = buildList {
                    book.author?.takeIf(String::isNotBlank)?.let(::add)
                    add(formatLastOpenedCompact(book.lastOpenedAt))
                }.joinToString(" | ")
                Text(
                    text = authorAndTime,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Text(
                    text = book.chapterTitle?.takeIf(String::isNotBlank)?.let { "读至 $it" } ?: "尚未开始阅读",
                    style = MaterialTheme.typography.bodySmall,
                    color = MkTheme.extended.onSurfaceMuted,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )

                Spacer(Modifier.height(2.dp))
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    LinearProgressIndicator(
                        progress = { clampedProgress },
                        modifier = Modifier
                            .weight(1f)
                            .height(4.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                    Text(
                        text = "$percent%",
                        style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Box(modifier = Modifier.align(Alignment.Top)) {
                LibraryTooltipIconButton(
                    label = "《${book.title}》更多操作",
                    onClick = { menuExpanded = true },
                ) {
                    Icon(
                        imageVector = MkIcons.NavMoreVertical,
                        contentDescription = null,
                        modifier = Modifier.size(20.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                DropdownMenu(
                    expanded = menuExpanded,
                    onDismissRequest = { menuExpanded = false },
                    shape = RoundedCornerShape(MkRadius.Md),
                    containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                imageVector = MkIcons.ReaderEditPen,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        text = { Text("重命名") },
                        onClick = {
                            menuExpanded = false
                            onRename(book)
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                imageVector = MkIcons.SearchInfoCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        text = { Text("编辑信息") },
                        onClick = {
                            menuExpanded = false
                            onEditMetadata(book)
                        },
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                imageVector = MkIcons.LibraryFolder,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        },
                        text = { Text("移动到文件夹") },
                        onClick = {
                            menuExpanded = false
                            onMoveToFolder(book)
                        },
                    )
                    HorizontalDivider(
                        modifier = Modifier.padding(vertical = 4.dp),
                        color = MaterialTheme.colorScheme.outlineVariant,
                    )
                    DropdownMenuItem(
                        leadingIcon = {
                            Icon(
                                imageVector = MkIcons.SearchTrash,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                        },
                        text = {
                            Text(
                                text = "移出书架",
                                color = MaterialTheme.colorScheme.error,
                            )
                        },
                        onClick = {
                            menuExpanded = false
                            onRemove(book)
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun BookFormatBadge(sourceType: SourceType) {
    when (sourceType) {
        SourceType.MKBOOK -> MkTonalBadge(
            text = "MKBook",
            containerColor = MaterialTheme.colorScheme.secondaryContainer,
            contentColor = MaterialTheme.colorScheme.onSecondaryContainer,
        )
        SourceType.EPUB -> MkTonalBadge(
            text = "EPUB",
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
        )
        SourceType.TXT -> MkTonalBadge(
            text = "TXT",
            containerColor = MaterialTheme.colorScheme.surfaceContainer,
            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun BookCover(book: BookSummary) {
    val swatches = listOf(
        Color(0xFF284F42) to Color(0xFF1A362D),
        Color(0xFF7D4A2A) to Color(0xFF543019),
        Color(0xFF394E5C) to Color(0xFF25343F),
        Color(0xFF564B5F) to Color(0xFF383040),
    )
    val (topColor, bottomColor) = swatches[(book.id.hashCode() and Int.MAX_VALUE) % swatches.size]
    val context = LocalContext.current
    var cover by remember(book.id, book.coverPath) { mutableStateOf(CoverThumbnails.cached(book)) }
    LaunchedEffect(book.id, book.coverPath) {
        if (cover == null) {
            cover = withContext(Dispatchers.IO) { CoverThumbnails.load(context.filesDir, book) }
        }
    }
    val shape = RoundedCornerShape(8.dp)
    Box(
        modifier = Modifier
            .width(54.dp)
            .aspectRatio(3f / 4f)
            .clip(shape)
            .border(0.75.dp, MaterialTheme.colorScheme.outlineVariant, shape)
            .drawBehind {
                drawRect(Brush.verticalGradient(listOf(topColor, bottomColor)))
                // Delicate book-spine crease line
                drawLine(
                    color = Color.White.copy(alpha = 0.16f),
                    start = Offset(6.dp.toPx(), 0f),
                    end = Offset(6.dp.toPx(), size.height),
                    strokeWidth = 1.dp.toPx(),
                )
            },
        contentAlignment = Alignment.BottomStart,
    ) {
        cover?.let { bitmap ->
            Image(
                bitmap = bitmap.asImageBitmap(),
                contentDescription = null,
                modifier = Modifier.matchParentSize(),
                contentScale = ContentScale.Crop,
            )
            return@Box
        }
        Surface(
            modifier = Modifier
                .align(Alignment.TopEnd)
                .padding(top = 5.dp, end = 5.dp),
            shape = RoundedCornerShape(3.dp),
            color = Color.White.copy(alpha = 0.16f),
        ) {
            Text(
                text = when (book.sourceType) {
                    SourceType.MKBOOK -> "图"
                    SourceType.EPUB -> "书"
                    SourceType.TXT -> "文"
                },
                style = MaterialTheme.typography.labelSmall.copy(fontSize = 8.sp),
                color = Color(0xFFF7F4EC),
                modifier = Modifier.padding(horizontal = 3.dp, vertical = 1.dp),
            )
        }
        Text(
            text = book.title,
            modifier = Modifier.padding(start = 8.dp, end = 5.dp, bottom = 6.dp),
            color = Color(0xFFF7F4EC),
            style = MaterialTheme.typography.labelSmall.copy(
                fontFamily = FontFamily.Serif,
                fontWeight = FontWeight.Medium,
                fontSize = 10.sp,
                lineHeight = 13.sp,
            ),
            maxLines = 3,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

private fun formatLastOpenedCompact(timestamp: Long?): String = if (timestamp == null) {
    "尚未阅读"
} else {
    "最近 ${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(timestamp))}"
}
