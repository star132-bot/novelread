package com.mkread.app.feature.reader

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mkread.app.R
import com.mkread.app.core.files.ImportLimits
import com.mkread.app.ui.theme.MkIcons
import com.mkread.app.ui.theme.MkRadius
import com.mkread.app.ui.theme.MkTheme

data class ChapterEditorUiState(
    val chapterId: String,
    val title: String,
    val originalText: String,
    val draftText: String,
    val undoAvailable: Boolean,
    val isSaving: Boolean = false,
    val isUndoing: Boolean = false,
    val errorMessage: String? = null,
    val saveCompletedToken: Long = 0L,
) {
    val dirty: Boolean get() = draftText != originalText
    val busy: Boolean get() = isSaving || isUndoing
}

@Composable
fun ChapterEditorRoute(
    viewModel: ReaderViewModel,
    chapterId: String,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val editorState by viewModel.editorUiState.collectAsState()
    val readerState by viewModel.uiState.collectAsState()
    val loadedChapterId = (readerState as? ReaderUiState.Loaded)?.chapter?.id

    LaunchedEffect(chapterId, loadedChapterId, editorState?.chapterId) {
        if (editorState?.chapterId != chapterId) {
            viewModel.onAction(ReaderAction.PrepareEditor(chapterId))
        }
    }
    LaunchedEffect(editorState?.saveCompletedToken) {
        if ((editorState?.saveCompletedToken ?: 0L) > 0L) {
            viewModel.onAction(ReaderAction.CloseEditor)
            onClose()
        }
    }

    val current = editorState
    if (current == null) {
        Box(
            modifier = modifier.fillMaxSize(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(
                color = MaterialTheme.colorScheme.primary,
                modifier = Modifier.testTag("chapter-editor-loading"),
            )
        }
    } else {
        ChapterEditorScreen(
            state = current,
            onTextChanged = { viewModel.onAction(ReaderAction.EditDraft(it)) },
            onSave = { viewModel.onAction(ReaderAction.SaveEdit(current.draftText)) },
            onUndo = { viewModel.onAction(ReaderAction.Undo) },
            onClose = {
                viewModel.onAction(ReaderAction.CloseEditor)
                onClose()
            },
            modifier = modifier,
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChapterEditorScreen(
    state: ChapterEditorUiState,
    onTextChanged: (String) -> Unit,
    onSave: () -> Unit,
    onUndo: () -> Unit,
    onClose: () -> Unit,
    modifier: Modifier = Modifier,
    maxCharacters: Int = ImportLimits.CHAPTER_CHARACTERS,
) {
    var discardRequested by remember(state.chapterId) { mutableStateOf(false) }
    var validationError by remember(state.chapterId) { mutableStateOf<String?>(null) }
    val blankMessage = stringResource(R.string.chapter_editor_blank)
    val tooLargeMessage = stringResource(R.string.chapter_editor_too_large, maxCharacters)
    val saveLabel = stringResource(R.string.chapter_editor_save)
    val displayedError = validationError ?: state.errorMessage

    fun requestClose() {
        if (state.dirty) discardRequested = true else onClose()
    }

    BackHandler {
        if (!state.busy) requestClose()
    }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        topBar = {
            Column {
                TopAppBar(
                    colors = TopAppBarDefaults.topAppBarColors(
                        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                        titleContentColor = MaterialTheme.colorScheme.onSurface,
                        navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                        actionIconContentColor = MaterialTheme.colorScheme.onSurface,
                    ),
                    title = {
                        Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                            Text(
                                text = state.title,
                                style = MaterialTheme.typography.titleSmall,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "${state.draftText.length} 字" + if (state.dirty) " | 未保存" else " | 已同步",
                                style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                                color = if (state.dirty) MaterialTheme.colorScheme.secondary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    },
                    navigationIcon = {
                        IconButton(
                            onClick = ::requestClose,
                            enabled = !state.busy,
                        ) {
                            Icon(
                                imageVector = MkIcons.NavClose,
                                contentDescription = stringResource(R.string.chapter_editor_close),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                    },
                    actions = {
                        IconButton(
                            onClick = onUndo,
                            enabled = state.undoAvailable && !state.dirty && !state.busy,
                        ) {
                            Icon(
                                imageVector = MkIcons.ReaderRotateCcw,
                                contentDescription = stringResource(R.string.chapter_editor_undo),
                                modifier = Modifier.size(19.dp),
                            )
                        }
                        if (state.busy) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .testTag("chapter-editor-progress"),
                                contentAlignment = Alignment.Center,
                            ) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(20.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.primary,
                                )
                            }
                        }
                        Button(
                            onClick = {
                                validationError = when {
                                    state.draftText.isBlank() -> blankMessage
                                    state.draftText.length > maxCharacters -> tooLargeMessage
                                    else -> null
                                }
                                if (validationError == null) onSave()
                            },
                            enabled = state.dirty && !state.busy,
                            shape = RoundedCornerShape(MkRadius.Full),
                            contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                            modifier = Modifier
                                .padding(end = 10.dp)
                                .height(34.dp)
                                .semantics { contentDescription = saveLabel },
                        ) {
                            Text("保存", style = MaterialTheme.typography.labelLarge)
                        }
                    },
                )
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        },
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
        ) {
            if (displayedError != null) {
                Surface(
                    shape = RoundedCornerShape(MkRadius.Sm),
                    color = MaterialTheme.colorScheme.errorContainer,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp, vertical = 10.dp),
                ) {
                    Row(
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = MkIcons.SearchInfoCircle,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                        Text(
                            text = displayedError,
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }
                }
            }
            BasicTextField(
                value = state.draftText,
                onValueChange = { text ->
                    validationError = null
                    onTextChanged(text)
                },
                enabled = !state.busy,
                textStyle = MaterialTheme.typography.bodyLarge.merge(
                    TextStyle(
                        fontFamily = FontFamily.Serif,
                        fontSize = 16.sp,
                        lineHeight = 27.sp,
                        color = MaterialTheme.colorScheme.onBackground,
                    ),
                ),
                cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 20.dp, vertical = 16.dp)
                    .testTag("chapter-editor-text"),
            )
        }
    }

    if (discardRequested) {
        AlertDialog(
            onDismissRequest = { discardRequested = false },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(MkRadius.Xl),
            title = {
                Text(
                    text = stringResource(R.string.chapter_editor_discard_title),
                    style = MaterialTheme.typography.titleMedium,
                )
            },
            text = {
                Text(
                    text = stringResource(R.string.chapter_editor_discard_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                Button(
                    onClick = onClose,
                    shape = RoundedCornerShape(MkRadius.Full),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) {
                    Text(stringResource(R.string.chapter_editor_discard))
                }
            },
            dismissButton = {
                TextButton(onClick = { discardRequested = false }) {
                    Text(stringResource(R.string.chapter_editor_continue))
                }
            },
        )
    }
}
