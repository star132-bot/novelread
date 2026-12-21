package com.mkread.app.feature.reader

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.pager.HorizontalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import com.mkread.app.R
import com.mkread.app.playback.SentenceId
import com.mkread.app.ui.theme.MkIcons
import com.mkread.app.ui.theme.MkRadius
import com.mkread.app.ui.theme.ThemeMode
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filter
import kotlinx.coroutines.launch

@Composable
fun ReaderRoute(
    viewModel: ReaderViewModel,
    onBack: () -> Unit,
    onOpenEditor: (String) -> Unit,
    narrationController: ReaderNarrationController? = null,
    nightModeEnabled: Boolean = false,
    onToggleNightMode: (() -> Unit)? = null,
    displaySettings: ReaderDisplaySettings = ReaderDisplaySettings(),
    onDisplaySettingsChange: ((ReaderDisplaySettings) -> Unit)? = null,
    themeMode: ThemeMode? = null,
    onThemeModeChange: ((ThemeMode) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val state by viewModel.uiState.collectAsState()
    val playbackState = narrationController?.state?.collectAsState()?.value
        ?: ReaderPlaybackUiState()
    val latestState by rememberUpdatedState(state)
    val snackbarHostState = remember { SnackbarHostState() }
    val lifecycleOwner = LocalLifecycleOwner.current
    val context = LocalContext.current
    val notificationPermission = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) { }
    val requestNotificationsOnce = {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            notificationPermission.launch(Manifest.permission.POST_NOTIFICATIONS)
        }
    }
    DisposableEffect(lifecycleOwner, viewModel) {
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_STOP) {
                viewModel.onAction(ReaderAction.Checkpoint)
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }
    BackHandler { viewModel.onAction(ReaderAction.Exit) }
    var narrateChapterOnLoad by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(state, narrateChapterOnLoad) {
        val targetChapterId = narrateChapterOnLoad ?: return@LaunchedEffect
        val loaded = state as? ReaderUiState.Loaded ?: return@LaunchedEffect
        if (loaded.chapter.id != targetChapterId || loaded.pages.isEmpty()) return@LaunchedEffect
        narrateChapterOnLoad = null
        val first = loaded.sentences.firstOrNull() ?: return@LaunchedEffect
        viewModel.onAction(ReaderAction.ReadFromOffset(first.startInclusive))
    }
    val narrationActive = playbackState.status == ReaderPlaybackStatus.PLAYING ||
        playbackState.status == ReaderPlaybackStatus.PREPARING
    val onReaderAction: (ReaderAction) -> Unit = { action ->
        val loaded = state as? ReaderUiState.Loaded
        val targetChapterId = when (action) {
            is ReaderAction.GoToChapter -> action.chapterId
            ReaderAction.NextChapter -> loaded?.chapters?.getOrNull(loaded.chapterIndex + 1)?.id
            ReaderAction.PreviousChapter -> loaded?.chapters?.getOrNull(loaded.chapterIndex - 1)?.id
            else -> null
        }
        if (targetChapterId != null && narrationActive && targetChapterId != loaded?.chapter?.id) {
            narrateChapterOnLoad = targetChapterId
        }
        viewModel.onAction(action)
    }
    LaunchedEffect(viewModel, narrationController) {
        viewModel.events.collect { event ->
            when (event) {
                is ReaderEvent.OpenEditor -> onOpenEditor(event.chapterId)
                is ReaderEvent.ReadFromHere -> {
                    val loaded = latestState as? ReaderUiState.Loaded
                    if (loaded != null && loaded.chapter.id == event.chapterId) {
                        requestNotificationsOnce()
                        narrationController?.start(loaded, event.sentence)
                    }
                }
                is ReaderEvent.ShowMessage -> snackbarHostState.showSnackbar(event.message)
                ReaderEvent.CloseReader -> onBack()
            }
        }
    }
    LaunchedEffect(playbackState.activeSentence) {
        viewModel.onAction(ReaderAction.PlaybackSentenceChanged(playbackState.activeSentence))
    }
    LaunchedEffect(playbackState.message) {
        playbackState.message?.let { snackbarHostState.showSnackbar(it) }
    }
    ReaderScreen(
        state = state,
        playbackState = playbackState,
        nightModeEnabled = nightModeEnabled,
        onToggleNightMode = onToggleNightMode,
        snackbarHostState = snackbarHostState,
        onAction = onReaderAction,
        displaySettings = displaySettings,
        onDisplaySettingsChange = onDisplaySettingsChange,
        themeMode = themeMode,
        onThemeModeChange = onThemeModeChange,
        onPlaybackAction = { action ->
            val controller = narrationController ?: return@ReaderScreen
            val loaded = state as? ReaderUiState.Loaded
            when (action) {
                ReaderPlaybackAction.Toggle -> when {
                    playbackState.isPlaying -> controller.pause()
                    playbackState.status == ReaderPlaybackStatus.PAUSED &&
                        (loaded == null || playbackState.activeSentence.isOnCurrentPage(loaded)) ->
                        controller.play()
                    loaded != null -> {
                        val sentence = loaded.sentences.firstOnPage(loaded)
                        if (sentence != null) {
                            requestNotificationsOnce()
                            viewModel.onAction(ReaderAction.ReadFromOffset(sentence.startInclusive))
                        }
                    }
                    else -> Unit
                }
                ReaderPlaybackAction.Previous, ReaderPlaybackAction.Next -> if (loaded != null) {
                    val delta = if (action == ReaderPlaybackAction.Next) 1 else -1
                    val current = loaded.currentNarrationSentence(playbackState.activeSentence)
                    val position = current?.let(loaded.sentences::indexOf) ?: -1
                    val target = loaded.sentences.getOrNull(position + delta)
                    val nextChapter = loaded.chapters.getOrNull(loaded.chapterIndex + 1)
                    when {
                        target != null -> {
                            requestNotificationsOnce()
                            viewModel.onAction(ReaderAction.ReadFromOffset(target.startInclusive))
                        }
                        delta > 0 && nextChapter != null -> {
                            narrateChapterOnLoad = nextChapter.id
                            viewModel.onAction(ReaderAction.NextChapter)
                        }
                        current != null -> {
                            requestNotificationsOnce()
                            viewModel.onAction(ReaderAction.ReadFromOffset(current.startInclusive))
                        }
                    }
                } else {
                    Unit
                }
                ReaderPlaybackAction.Replay -> when {
                    playbackState.status == ReaderPlaybackStatus.PLAYING ||
                        playbackState.status == ReaderPlaybackStatus.PAUSED -> controller.replay()
                    loaded != null -> loaded.currentNarrationSentence(playbackState.activeSentence)?.let {
                        requestNotificationsOnce()
                        viewModel.onAction(ReaderAction.ReadFromOffset(it.startInclusive))
                    }
                    else -> Unit
                }
                is ReaderPlaybackAction.SetSpeed -> controller.setSpeed(action.value)
                is ReaderPlaybackAction.SetEmotionEnabled -> {
                    controller.setEmotionEnabled(action.enabled)
                }
                is ReaderPlaybackAction.SetVoice -> controller.setVoice(action.voiceId)
                is ReaderPlaybackAction.DownloadVoicePack -> controller.downloadVoicePack(action.modelId)
                ReaderPlaybackAction.RefreshVoicePacks -> controller.refreshVoicePacks()
            }
        },
        onBack = { viewModel.onAction(ReaderAction.Exit) },
        modifier = modifier,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReaderScreen(
    state: ReaderUiState,
    snackbarHostState: SnackbarHostState,
    onAction: (ReaderAction) -> Unit,
    onBack: () -> Unit,
    playbackState: ReaderPlaybackUiState = ReaderPlaybackUiState(),
    onPlaybackAction: (ReaderPlaybackAction) -> Unit = {},
    nightModeEnabled: Boolean = false,
    onToggleNightMode: (() -> Unit)? = null,
    displaySettings: ReaderDisplaySettings = ReaderDisplaySettings(),
    onDisplaySettingsChange: ((ReaderDisplaySettings) -> Unit)? = null,
    themeMode: ThemeMode? = null,
    onThemeModeChange: ((ThemeMode) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val loaded = state as? ReaderUiState.Loaded
    var menuExpanded by remember { mutableStateOf(false) }
    var chapterListVisible by remember { mutableStateOf(false) }
    var displaySheetVisible by remember { mutableStateOf(false) }
    var chromeVisible by remember { mutableStateOf(true) }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            if (chromeVisible) {
                Column(modifier = Modifier.testTag("reader-top-bar")) {
                    TopAppBar(
                        colors = TopAppBarDefaults.topAppBarColors(
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            titleContentColor = MaterialTheme.colorScheme.onSurface,
                            navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                            actionIconContentColor = MaterialTheme.colorScheme.onSurface,
                        ),
                        title = {
                            if (loaded != null) {
                                Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
                                    Text(
                                        text = loaded.book.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = loaded.chapter.title,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            } else {
                                Text(
                                    text = stringResource(R.string.app_name),
                                    style = MaterialTheme.typography.titleMedium,
                                    maxLines = 1,
                                )
                            }
                        },
                        navigationIcon = {
                            IconButton(onClick = onBack) {
                                Icon(
                                    imageVector = MkIcons.NavArrowLeft,
                                    contentDescription = stringResource(R.string.reader_back),
                                    modifier = Modifier.size(21.dp),
                                )
                            }
                        },
                        actions = {
                            if (loaded != null) {
                                IconButton(onClick = { chapterListVisible = true }) {
                                    Icon(
                                        imageVector = MkIcons.ReaderToc,
                                        contentDescription = stringResource(R.string.chapter_list_title),
                                        modifier = Modifier.size(20.dp),
                                    )
                                }
                                if (onDisplaySettingsChange != null) {
                                    IconButton(onClick = { displaySheetVisible = true }) {
                                        Icon(
                                            imageVector = MkIcons.ReaderTypography,
                                            contentDescription = stringResource(R.string.reader_display_settings),
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                if (onToggleNightMode != null) {
                                    IconButton(onClick = onToggleNightMode) {
                                        Icon(
                                            imageVector = if (nightModeEnabled) MkIcons.ThemeSun else MkIcons.ThemeMoon,
                                            contentDescription = if (nightModeEnabled) {
                                                stringResource(R.string.reader_night_mode_on)
                                            } else {
                                                stringResource(R.string.reader_night_mode)
                                            },
                                            modifier = Modifier.size(20.dp),
                                        )
                                    }
                                }
                                Box {
                                    IconButton(onClick = { menuExpanded = true }) {
                                        Icon(
                                            imageVector = MkIcons.NavMoreVertical,
                                            contentDescription = stringResource(R.string.reader_more),
                                            modifier = Modifier.size(20.dp),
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
                                            text = { Text(stringResource(R.string.reader_edit_chapter)) },
                                            onClick = {
                                                menuExpanded = false
                                                onAction(ReaderAction.OpenEditor)
                                            },
                                        )
                                        if (onDisplaySettingsChange != null) {
                                            DropdownMenuItem(
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = MkIcons.ReaderTypography,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                },
                                                text = { Text(stringResource(R.string.reader_display_settings)) },
                                                onClick = {
                                                    menuExpanded = false
                                                    displaySheetVisible = true
                                                },
                                            )
                                        }
                                        if (onToggleNightMode != null) {
                                            DropdownMenuItem(
                                                leadingIcon = {
                                                    Icon(
                                                        imageVector = if (nightModeEnabled) MkIcons.ThemeSun else MkIcons.ThemeMoon,
                                                        contentDescription = null,
                                                        modifier = Modifier.size(18.dp),
                                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                                    )
                                                },
                                                text = {
                                                    Text(
                                                        if (nightModeEnabled) {
                                                            stringResource(R.string.reader_night_mode_on)
                                                        } else {
                                                            stringResource(R.string.reader_night_mode)
                                                        },
                                                    )
                                                },
                                                onClick = {
                                                    menuExpanded = false
                                                    onToggleNightMode()
                                                },
                                            )
                                        }
                                    }
                                }
                            }
                        },
                    )
                    HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                }
            }
        },
        bottomBar = {
            if (chromeVisible && loaded != null) {
                ReaderBottomBar(
                    chapterIndex = loaded.chapterIndex,
                    chapterCount = loaded.chapters.size,
                    currentPage = loaded.currentPage,
                    pageCount = loaded.pages.size,
                    paginationComplete = loaded.paginationComplete,
                    onPreviousChapter = { onAction(ReaderAction.PreviousChapter) },
                    onPreviousPage = { onAction(ReaderAction.PreviousPage) },
                    onNextPage = { onAction(ReaderAction.NextPage) },
                    onNextChapter = { onAction(ReaderAction.NextChapter) },
                    playbackState = playbackState,
                    onPlaybackAction = onPlaybackAction,
                )
            }
        },
    ) { contentPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
            contentAlignment = Alignment.Center,
        ) {
            when (state) {
                ReaderUiState.Loading -> CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
                is ReaderUiState.Error -> ReaderErrorState(state, onAction)
                is ReaderUiState.Loaded -> ReaderLoadedContent(
                    state = state,
                    displaySettings = displaySettings,
                    snackbarHostState = snackbarHostState,
                    onAction = onAction,
                    onToggleChrome = { chromeVisible = !chromeVisible },
                )
            }
        }
    }
    if (chapterListVisible && loaded != null) {
        ChapterListSheet(
            chapters = loaded.chapters,
            currentChapterId = loaded.chapter.id,
            onSelectChapter = { chapterId ->
                chapterListVisible = false
                onAction(ReaderAction.GoToChapter(chapterId))
            },
            onDismiss = { chapterListVisible = false },
        )
    }
    if (displaySheetVisible && onDisplaySettingsChange != null) {
        ReaderDisplaySheet(
            settings = displaySettings,
            onSettingsChange = onDisplaySettingsChange,
            themeMode = themeMode,
            onThemeModeChange = onThemeModeChange,
            onDismiss = { displaySheetVisible = false },
        )
    }
}

private fun ReaderUiState.Loaded.currentNarrationSentence(active: SentenceId?): SentenceRange? =
    active
        ?.takeIf { it.isOnCurrentPage(this) }
        ?.let { id -> sentences.firstOrNull { id.start in it.startInclusive until it.endExclusive } }
        ?: sentences.firstOnPage(this)

private fun SentenceId?.isOnCurrentPage(reader: ReaderUiState.Loaded): Boolean {
    if (this == null || bookId != reader.book.id || chapterId != reader.chapter.id) return false
    val page = reader.pages.getOrNull(reader.currentPage) ?: return true
    return start < page.endExclusive && end > page.start
}

private fun List<SentenceRange>.firstOnPage(reader: ReaderUiState.Loaded): SentenceRange? {
    val page = reader.pages.getOrNull(reader.currentPage)
    return if (page == null) {
        nearestBoundary(reader.characterOffset)
    } else {
        firstOrNull { it.endExclusive > page.start && it.startInclusive < page.endExclusive }
            ?: nearestBoundary(page.start)
    }
}

@Composable
private fun ReaderErrorState(
    state: ReaderUiState.Error,
    onAction: (ReaderAction) -> Unit,
) {
    Column(
        modifier = Modifier.padding(horizontal = 32.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Icon(
            imageVector = MkIcons.SearchInfoCircle,
            contentDescription = null,
            modifier = Modifier.size(32.dp),
            tint = MaterialTheme.colorScheme.error,
        )
        Text(
            text = state.message,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (state.retryable) {
            Button(
                onClick = { onAction(ReaderAction.Retry) },
                shape = RoundedCornerShape(MkRadius.Full),
            ) {
                Text(stringResource(R.string.reader_retry))
            }
        }
    }
}

@Composable
private fun ReaderLoadedContent(
    state: ReaderUiState.Loaded,
    displaySettings: ReaderDisplaySettings,
    snackbarHostState: SnackbarHostState,
    onAction: (ReaderAction) -> Unit,
    onToggleChrome: () -> Unit,
) {
    var viewportSize by remember { mutableStateOf(IntSize.Zero) }
    val scope = rememberCoroutineScope()
    val density = LocalDensity.current
    Box(
        modifier = Modifier
            .fillMaxSize()
            .onSizeChanged { viewportSize = it },
        contentAlignment = Alignment.Center,
    ) {
        if (state.pages.isEmpty()) {
            Column(
                modifier = Modifier.testTag("reader-preparing"),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                CircularProgressIndicator(
                    modifier = Modifier.size(28.dp),
                    strokeWidth = 2.5.dp,
                    color = MaterialTheme.colorScheme.primary,
                )
                Text(
                    text = stringResource(R.string.reader_preparing),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            ReaderPager(
                state = state,
                onAction = onAction,
                onToggleChrome = onToggleChrome,
                onCopied = {
                    scope.launch {
                        snackbarHostState.showSnackbar(
                            message = it,
                            withDismissAction = false,
                        )
                    }
                },
            )
        }
    }
    LaunchedEffect(viewportSize, state.paginationSpec, density.fontScale, displaySettings) {
        if (viewportSize.width > 0 && viewportSize.height > 0) {
            val updatedSpec = state.paginationSpec.copy(
                widthPx = viewportSize.width,
                heightPx = viewportSize.height,
                fontScale = density.fontScale,
            ).withDisplaySettings(displaySettings, density.density)
            if (updatedSpec != state.paginationSpec) {
                onAction(ReaderAction.LayoutChanged(updatedSpec))
            }
        }
    }
}

@Composable
private fun ReaderPager(
    state: ReaderUiState.Loaded,
    onAction: (ReaderAction) -> Unit,
    onToggleChrome: () -> Unit,
    onCopied: (String) -> Unit,
) {
    val copiedLabel = stringResource(R.string.reader_copied)
    val targetPage = state.currentPage.coerceIn(0, state.pages.lastIndex)
    val pagerState = rememberPagerState(
        initialPage = targetPage,
        pageCount = { state.pages.size },
    )
    LaunchedEffect(pagerState, targetPage) {
        if (pagerState.currentPage != targetPage) pagerState.scrollToPage(targetPage)
        snapshotFlow { pagerState.currentPage }
            .distinctUntilChanged()
            .filter { it != targetPage }
            .collect { page ->
                onAction(ReaderAction.GoToPage(page))
            }
    }

    HorizontalPager(
        state = pagerState,
        key = { index -> state.pages[index].index },
        beyondViewportPageCount = 1,
        modifier = Modifier
            .fillMaxSize()
            .testTag("reader-pager"),
    ) { pageIndex ->
        val range = state.pages[pageIndex]
        val onPageTap: (ReaderPageTap) -> Unit = { zone ->
            when (zone) {
                ReaderPageTap.Previous -> onAction(ReaderAction.PreviousPage)
                ReaderPageTap.Center -> onToggleChrome()
                ReaderPageTap.Next -> onAction(ReaderAction.NextPage)
            }
        }
        val illustration = illustrationOnPage(state.text, range)
        if (illustration != null) {
            IllustrationPage(
                bookId = state.book.id,
                image = illustration,
                horizontalMarginPx = state.paginationSpec.horizontalMarginPx,
                onPageTap = onPageTap,
                modifier = Modifier
                    .fillMaxSize()
                    .testTag("reader-page-${range.index}"),
            )
            return@HorizontalPager
        }
        SelectablePageText(
            chapterText = state.text,
            pageRange = range,
            selectedRange = state.selectedRange,
            activeSentenceRange = state.activeSentenceRange,
            spec = state.paginationSpec,
            onSelectionChanged = { selection ->
                onAction(
                    selection?.let {
                        ReaderAction.SelectionChanged(it.startInclusive, it.endExclusive)
                    } ?: ReaderAction.ClearSelection,
                )
            },
            onEditChapter = { selection ->
                onAction(ReaderAction.SelectionChanged(selection.startInclusive, selection.endExclusive))
                onAction(ReaderAction.OpenEditor)
            },
            onReadFromHere = { selection ->
                onAction(ReaderAction.SelectionChanged(selection.startInclusive, selection.endExclusive))
                onAction(ReaderAction.ReadFromSelection)
            },
            onTextTap = { characterOffset ->
                onAction(ReaderAction.ReadFromOffset(characterOffset))
            },
            onCopied = { onCopied(copiedLabel) },
            onPageTap = onPageTap,
            modifier = Modifier
                .fillMaxSize()
                .testTag("reader-page-${range.index}"),
        )
    }
}
