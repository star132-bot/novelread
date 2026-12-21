package com.mkread.app.feature.library

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.KeyboardArrowDown
import androidx.compose.material.icons.outlined.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExtendedFloatingActionButton
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.PlainTooltip
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TooltipBox
import androidx.compose.material3.TooltipDefaults
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberTooltipState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.scale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mkread.app.BuildConfig
import com.mkread.app.R
import com.mkread.app.cloud.CloudLibrary
import com.mkread.app.core.database.ShelfFolderEntity
import com.mkread.app.core.model.BookSummary
import com.mkread.app.core.model.LibrarySort
import com.mkread.app.feature.reader.ReaderNarrationController
import com.mkread.app.speech.InstalledVoiceProvider
import com.mkread.app.speech.InstalledVoiceSummary
import com.mkread.app.speech.VoiceCatalog
import com.mkread.app.speech.VoiceImportActivity
import com.mkread.app.speech.VoiceModel
import com.mkread.app.speech.VoicePackStatus
import com.mkread.app.ui.theme.MkBrandMark
import com.mkread.app.ui.theme.MkDangerCheckRow
import com.mkread.app.ui.theme.MkDangerDialogHeader
import com.mkread.app.ui.theme.MkEmptyShelfArt
import com.mkread.app.ui.theme.MkFilterPill
import com.mkread.app.ui.theme.MkIcons
import com.mkread.app.ui.theme.MkPillSearchField
import com.mkread.app.ui.theme.MkRadius
import com.mkread.app.ui.theme.MkSpacing
import com.mkread.app.ui.theme.MkTheme
import com.mkread.app.ui.theme.MkTonalBadge
import kotlinx.coroutines.launch

sealed interface LibraryDialog {
    val book: BookSummary

    data class Rename(override val book: BookSummary) : LibraryDialog
    data class Metadata(override val book: BookSummary) : LibraryDialog
    data class Remove(
        override val book: BookSummary,
        val cloudCatalogId: String? = null,
    ) : LibraryDialog
}

private data class FolderNameDialogState(val folder: ShelfFolderEntity?)

private data class FragmentAssemblyDialogState(
    val folder: ShelfFolderEntity,
    val fragments: List<BookFragmentSource>,
)

@Composable
fun LibraryRoute(
    viewModel: LibraryViewModel,
    narration: ReaderNarrationController,
    onOpenBook: ((String) -> Unit)?,
    onOpenSpeechDebug: (() -> Unit)?,
    cloudLibrary: CloudLibrary? = null,
    onOpenCloud: (() -> Unit)? = null,
    onOpenOnlineSearch: (() -> Unit)? = null,
    onCheckUpdate: (() -> Unit)? = null,
    accelEnabled: Boolean? = null,
    onToggleAccel: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val state by viewModel.uiState.collectAsState()
    val folders by viewModel.folders.collectAsState()
    val selectedFolderId by viewModel.selectedFolderId.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var dialog by remember { mutableStateOf<LibraryDialog?>(null) }
    var voiceDialogVisible by remember { mutableStateOf(false) }
    var installedVoices by remember { mutableStateOf<List<InstalledVoiceSummary>>(emptyList()) }
    val narrationState by narration.state.collectAsState()
    var folderNameDialog by remember { mutableStateOf<FolderNameDialogState?>(null) }
    var movingBook by remember { mutableStateOf<BookSummary?>(null) }
    var deletingFolder by remember { mutableStateOf<ShelfFolderEntity?>(null) }
    var fragmentAssembly by remember { mutableStateOf<FragmentAssemblyDialogState?>(null) }
    val documentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) viewModel.onDocumentPicked(uri)
    }
    val voiceLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocument(),
    ) { uri ->
        if (uri != null) {
            context.startActivity(
                Intent(context, VoiceImportActivity::class.java)
                    .setAction(Intent.ACTION_VIEW)
                    .setDataAndType(uri, VOICE_PACKAGE_MIME_TYPE)
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
        }
    }
    val directoryScanner = remember(context) { AndroidBookDirectoryScanner(context) }
    val directoryLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.OpenDocumentTree(),
    ) { uri ->
        if (uri != null) {
            scope.launch {
                runCatching { directoryScanner.scan(uri) }
                    .onSuccess(viewModel::importDirectory)
                    .onFailure {
                        snackbarHostState.showSnackbar(context.getString(R.string.import_folder_failed))
                    }
            }
        }
    }
    fun openVoiceLibrary() {
        scope.launch {
            installedVoices = InstalledVoiceProvider(context.filesDir).installedVoices()
            narration.refreshVoicePacks()
            voiceDialogVisible = true
        }
    }

    LaunchedEffect(viewModel) {
        viewModel.events.collect { event ->
            when (event) {
                LibraryEvent.OpenDocumentPicker -> documentLauncher.launch(
                    BookImportScheduler.SUPPORTED_MIME_TYPES.toTypedArray(),
                )
                is LibraryEvent.OpenBook -> onOpenBook?.invoke(event.bookId)
                is LibraryEvent.ShowSnackbar -> snackbarHostState.showSnackbar(event.message)
                is LibraryEvent.RenameBook -> dialog = LibraryDialog.Rename(event.book)
                is LibraryEvent.EditMetadata -> dialog = LibraryDialog.Metadata(event.book)
                is LibraryEvent.ConfirmRemoval -> {
                    val catalogId = if (cloudLibrary?.auth?.session != null) {
                        runCatching { cloudLibrary.findCatalogIdForLocalBook(event.book.id) }.getOrNull()
                    } else {
                        null
                    }
                    dialog = LibraryDialog.Remove(event.book, cloudCatalogId = catalogId)
                }
            }
        }
    }

    LibraryScreen(
        state = state,
        snackbarHostState = snackbarHostState,
        dialog = dialog,
        folders = folders,
        selectedFolderId = selectedFolderId,
        onSearchQueryChange = viewModel::onSearchQueryChanged,
        onSortSelected = viewModel::onSortSelected,
        onImport = viewModel::requestImport,
        onImportDirectory = { directoryLauncher.launch(null) },
        onCreateFolder = { folderNameDialog = FolderNameDialogState(null) },
        onRenameFolder = { folder -> folderNameDialog = FolderNameDialogState(folder) },
        onDeleteFolder = { folder -> deletingFolder = folder },
        onAssembleFolder = { folder, books ->
            fragmentAssembly = FragmentAssemblyDialogState(
                folder = folder,
                fragments = books.map { book -> BookFragmentSource(book.id, book.title) },
            )
        },
        onSelectFolder = viewModel::selectFolder,
        onImportVoice = {
            voiceLauncher.launch(arrayOf(VOICE_PACKAGE_MIME_TYPE, "application/zip", "application/octet-stream"))
        },
        onManageVoices = ::openVoiceLibrary,
        onOpenBook = onOpenBook,
        onRename = viewModel::requestRename,
        onEditMetadata = viewModel::requestEditMetadata,
        onMoveToFolder = { book -> movingBook = book },
        onRemove = viewModel::requestRemove,
        onConfirmRename = { book, title ->
            dialog = null
            viewModel.confirmRename(book, title)
        },
        onConfirmMetadata = { book, title, author ->
            dialog = null
            viewModel.confirmMetadataEdit(book.id, title, author)
        },
        onConfirmRemove = { book ->
            dialog = null
            viewModel.confirmRemove(book.id)
        },
        onConfirmRemoveWithCloud = { book, catalogId ->
            dialog = null
            scope.launch {
                val cloud = cloudLibrary
                if (cloud == null) {
                    viewModel.confirmRemove(book.id)
                    return@launch
                }
                runCatching { cloud.deleteRemoteBook(catalogId, alsoRemoveLocal = true) }
                    .onSuccess {
                        snackbarHostState.showSnackbar("已从本地书架和云端书库删除《${book.title}》")
                    }
                    .onFailure { err ->
                        snackbarHostState.showSnackbar("云端删除失败：${err.message ?: "请检查网络连接"}")
                    }
            }
        },
        onDismissDialog = { dialog = null },
        onOpenSpeechDebug = onOpenSpeechDebug,
        onOpenCloud = onOpenCloud,
        onOpenOnlineSearch = onOpenOnlineSearch,
        onCheckUpdate = onCheckUpdate,
        accelEnabled = accelEnabled,
        onToggleAccel = onToggleAccel,
        modifier = modifier,
    )
    if (voiceDialogVisible) {
        val cloneReady = narrationState.voicePacks[VoiceModel.ZIPVOICE.id] is VoicePackStatus.Installed
        VoiceLibraryDialog(
            voices = if (cloneReady) installedVoices else emptyList(),
            selectedVoiceId = VoiceCatalog.find(narrationState.voiceId).let {
                if (it.model == VoiceModel.MATCHA || cloneReady) it.id else VoiceCatalog.DEFAULT_VOICE_ID
            },
            onSelect = { voiceId ->
                narration.setVoice(voiceId)
                voiceDialogVisible = false
                scope.launch {
                    snackbarHostState.showSnackbar(
                        context.getString(
                            if (voiceId == VoiceCatalog.DEFAULT_VOICE_ID || cloneReady) R.string.voice_selected
                            else R.string.voice_selected_downloading,
                        ),
                    )
                }
            },
            onDismiss = { voiceDialogVisible = false },
        )
    }
    folderNameDialog?.let { prompt ->
        FolderNameDialog(
            initialName = prompt.folder?.name.orEmpty(),
            title = if (prompt.folder == null) {
                stringResource(R.string.create_folder)
            } else {
                stringResource(R.string.rename_folder)
            },
            onConfirm = { name ->
                prompt.folder?.let { viewModel.renameFolder(it.id, name) }
                    ?: viewModel.createFolder(name)
                folderNameDialog = null
            },
            onDismiss = { folderNameDialog = null },
        )
    }
    movingBook?.let { book ->
        MoveBookDialog(
            book = book,
            folders = folders,
            onMove = { folderId ->
                viewModel.moveBook(book.id, folderId)
                movingBook = null
            },
            onDismiss = { movingBook = null },
        )
    }
    deletingFolder?.let { folder ->
        AlertDialog(
            onDismissRequest = { deletingFolder = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(MkRadius.Xl),
            title = { MkDangerDialogHeader(stringResource(R.string.delete_folder_title, folder.name)) },
            text = {
                Text(
                    text = stringResource(R.string.delete_folder_message),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            },
            confirmButton = {
                Button(
                    onClick = {
                        viewModel.deleteFolder(folder.id)
                        deletingFolder = null
                    },
                    shape = RoundedCornerShape(MkRadius.Full),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
                ) { Text(stringResource(R.string.delete_folder)) }
            },
            dismissButton = {
                TextButton(onClick = { deletingFolder = null }) { Text(stringResource(R.string.cancel)) }
            },
        )
    }
    fragmentAssembly?.let { assembly ->
        FragmentAssemblyDialog(
            initialTitle = assembly.folder.name,
            fragments = assembly.fragments,
            onConfirm = { title, orderedFragments ->
                viewModel.assembleFragments(
                    title = title,
                    folderId = assembly.folder.id,
                    fragments = orderedFragments,
                )
                fragmentAssembly = null
            },
            onDismiss = { fragmentAssembly = null },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryScreen(
    state: LibraryUiState,
    snackbarHostState: SnackbarHostState,
    dialog: LibraryDialog?,
    folders: List<ShelfFolderEntity>,
    selectedFolderId: String?,
    onSearchQueryChange: (String) -> Unit,
    onSortSelected: (LibrarySort) -> Unit,
    onImport: () -> Unit,
    onImportDirectory: () -> Unit,
    onCreateFolder: () -> Unit,
    onRenameFolder: (ShelfFolderEntity) -> Unit,
    onDeleteFolder: (ShelfFolderEntity) -> Unit,
    onAssembleFolder: (ShelfFolderEntity, List<BookSummary>) -> Unit,
    onSelectFolder: (String?) -> Unit,
    onImportVoice: () -> Unit,
    onManageVoices: () -> Unit,
    onOpenBook: ((String) -> Unit)?,
    onRename: (BookSummary) -> Unit,
    onEditMetadata: (BookSummary) -> Unit,
    onMoveToFolder: (BookSummary) -> Unit,
    onRemove: (BookSummary) -> Unit,
    onConfirmRename: (BookSummary, String) -> Unit,
    onConfirmMetadata: (BookSummary, String, String?) -> Unit,
    onConfirmRemove: (BookSummary) -> Unit,
    onConfirmRemoveWithCloud: ((BookSummary, String) -> Unit)? = null,
    onDismissDialog: () -> Unit,
    onOpenSpeechDebug: (() -> Unit)?,
    onOpenCloud: (() -> Unit)? = null,
    onOpenOnlineSearch: (() -> Unit)? = null,
    onCheckUpdate: (() -> Unit)? = null,
    accelEnabled: Boolean? = null,
    onToggleAccel: (() -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    var searchVisible by rememberSaveable { mutableStateOf(state.query.isNotEmpty()) }
    var sortExpanded by remember { mutableStateOf(false) }
    var moreExpanded by remember { mutableStateOf(false) }
    val searchLabel = stringResource(R.string.search)
    val closeSearchLabel = stringResource(R.string.close_search)
    val sortLabel = stringResource(R.string.sort)
    val importLabel = stringResource(R.string.import_book)
    val moreLabel = stringResource(R.string.more_options)
    val allBooks = (state as? LibraryUiState.Content)?.books.orEmpty()
    val selectedFolder = folders.firstOrNull { it.id == selectedFolderId }
    val selectedFolderBooks = allBooks.filter { book -> book.folderId == selectedFolderId }

    Scaffold(
        modifier = modifier.fillMaxSize(),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets.safeDrawing,
        snackbarHost = { SnackbarHost(snackbarHostState) },
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    actionIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                title = {
                    if (searchVisible) {
                        MkPillSearchField(
                            value = state.query,
                            onValueChange = onSearchQueryChange,
                            placeholder = stringResource(R.string.search_hint),
                            modifier = Modifier.fillMaxWidth(),
                            fieldModifier = Modifier.testTag("library-search"),
                            onClear = { onSearchQueryChange("") },
                        )
                    } else {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MkBrandMark(size = 28.dp)
                            Text(
                                text = "MKread",
                                style = MaterialTheme.typography.headlineSmall.copy(
                                    fontFamily = FontFamily.Serif,
                                    fontWeight = FontWeight.Bold,
                                    fontSize = 22.sp,
                                    letterSpacing = (-0.3).sp,
                                ),
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                        }
                    }
                },
                actions = {
                    if (onOpenOnlineSearch != null && !searchVisible) {
                        LibraryTooltipIconButton(
                            label = "全网搜书",
                            onClick = onOpenOnlineSearch,
                        ) {
                            Icon(
                                imageVector = MkIcons.SearchGlobe,
                                contentDescription = "全网搜书",
                                modifier = Modifier.size(22.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                    LibraryTooltipIconButton(
                        label = if (searchVisible) closeSearchLabel else searchLabel,
                        onClick = {
                            if (searchVisible) onSearchQueryChange("")
                            searchVisible = !searchVisible
                        },
                    ) {
                        Icon(
                            imageVector = if (searchVisible) MkIcons.NavClose else MkIcons.NavSearch,
                            contentDescription = null,
                            modifier = Modifier.size(21.dp),
                        )
                    }
                    Box {
                        LibraryTooltipIconButton(
                            label = sortLabel,
                            onClick = { sortExpanded = true },
                        ) {
                            Icon(
                                imageVector = MkIcons.NavSort,
                                contentDescription = null,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = sortExpanded,
                            onDismissRequest = { sortExpanded = false },
                            shape = RoundedCornerShape(MkRadius.Md),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            SortMenuItem(
                                label = stringResource(R.string.sort_last_opened),
                                selected = state.sort == LibrarySort.LAST_OPENED,
                                onClick = {
                                    sortExpanded = false
                                    onSortSelected(LibrarySort.LAST_OPENED)
                                },
                            )
                            SortMenuItem(
                                label = stringResource(R.string.sort_title),
                                selected = state.sort == LibrarySort.TITLE,
                                onClick = {
                                    sortExpanded = false
                                    onSortSelected(LibrarySort.TITLE)
                                },
                            )
                            SortMenuItem(
                                label = stringResource(R.string.sort_imported),
                                selected = state.sort == LibrarySort.IMPORTED,
                                onClick = {
                                    sortExpanded = false
                                    onSortSelected(LibrarySort.IMPORTED)
                                },
                            )
                        }
                    }
                    Box {
                        LibraryTooltipIconButton(
                            label = moreLabel,
                            onClick = { moreExpanded = true },
                        ) {
                            Icon(
                                imageVector = MkIcons.NavMoreVertical,
                                contentDescription = null,
                                modifier = Modifier.size(21.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = moreExpanded,
                            onDismissRequest = { moreExpanded = false },
                            shape = RoundedCornerShape(MkRadius.Lg),
                            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = MkIcons.LibraryFolderPlus,
                                        contentDescription = null,
                                        modifier = Modifier.size(19.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                text = { Text(stringResource(R.string.create_folder)) },
                                onClick = {
                                    moreExpanded = false
                                    onCreateFolder()
                                },
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = MkIcons.LibraryUpload,
                                        contentDescription = null,
                                        modifier = Modifier.size(19.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                text = { Text(stringResource(R.string.import_folder)) },
                                onClick = {
                                    moreExpanded = false
                                    onImportDirectory()
                                },
                            )
                            selectedFolder?.let { folder ->
                                if (state.query.isBlank() && selectedFolderBooks.size >= 2) {
                                    DropdownMenuItem(
                                        leadingIcon = {
                                            Icon(
                                                imageVector = MkIcons.LibraryFolderMerge,
                                                contentDescription = null,
                                                modifier = Modifier.size(19.dp),
                                                tint = MaterialTheme.colorScheme.primary,
                                            )
                                        },
                                        text = { Text(stringResource(R.string.assemble_fragments)) },
                                        enabled = state.importState == LibraryImportState.Idle,
                                        onClick = {
                                            moreExpanded = false
                                            onAssembleFolder(folder, selectedFolderBooks)
                                        },
                                    )
                                }
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = MkIcons.ReaderEditPen,
                                            contentDescription = null,
                                            modifier = Modifier.size(19.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    text = { Text(stringResource(R.string.rename_folder)) },
                                    onClick = {
                                        moreExpanded = false
                                        onRenameFolder(folder)
                                    },
                                )
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = MkIcons.SearchTrash,
                                            contentDescription = null,
                                            modifier = Modifier.size(19.dp),
                                            tint = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    text = {
                                        Text(
                                            text = stringResource(R.string.delete_folder),
                                            color = MaterialTheme.colorScheme.error,
                                        )
                                    },
                                    onClick = {
                                        moreExpanded = false
                                        onDeleteFolder(folder)
                                    },
                                )
                            }
                            HorizontalDivider(
                                modifier = Modifier.padding(vertical = 4.dp),
                                color = MaterialTheme.colorScheme.outlineVariant,
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = MkIcons.ReaderVolume,
                                        contentDescription = null,
                                        modifier = Modifier.size(19.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                text = { Text(stringResource(R.string.voice_library)) },
                                onClick = {
                                    moreExpanded = false
                                    onManageVoices()
                                },
                            )
                            DropdownMenuItem(
                                leadingIcon = {
                                    Icon(
                                        imageVector = MkIcons.SearchDownload,
                                        contentDescription = null,
                                        modifier = Modifier.size(19.dp),
                                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                },
                                text = { Text(stringResource(R.string.voice_import_action)) },
                                onClick = {
                                    moreExpanded = false
                                    onImportVoice()
                                },
                            )
                            if (onOpenOnlineSearch != null || onToggleAccel != null || onOpenCloud != null) {
                                HorizontalDivider(
                                    modifier = Modifier.padding(vertical = 4.dp),
                                    color = MaterialTheme.colorScheme.outlineVariant,
                                )
                            }
                            if (onOpenOnlineSearch != null) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = MkIcons.SearchGlobe,
                                            contentDescription = null,
                                            modifier = Modifier.size(19.dp),
                                            tint = MaterialTheme.colorScheme.primary,
                                        )
                                    },
                                    text = { Text("全网搜书") },
                                    onClick = {
                                        moreExpanded = false
                                        onOpenOnlineSearch()
                                    },
                                )
                            }
                            if (onToggleAccel != null && accelEnabled != null) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = MkIcons.CloudProxyRadar,
                                            contentDescription = null,
                                            modifier = Modifier.size(19.dp),
                                            tint = if (accelEnabled) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    text = { Text("智能代理加速") },
                                    trailingIcon = {
                                        Switch(
                                            checked = accelEnabled,
                                            onCheckedChange = null,
                                            modifier = Modifier.scale(0.78f),
                                        )
                                    },
                                    onClick = {
                                        moreExpanded = false
                                        onToggleAccel()
                                    },
                                )
                            }
                            if (onOpenCloud != null) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = MkIcons.Cloud,
                                            contentDescription = null,
                                            modifier = Modifier.size(19.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    text = { Text("云端书库") },
                                    onClick = {
                                        moreExpanded = false
                                        onOpenCloud()
                                    },
                                )
                            }
                            if (onCheckUpdate != null) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = MkIcons.CloudUpdateArrow,
                                            contentDescription = null,
                                            modifier = Modifier.size(19.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    text = {
                                        Text("检查更新（v${BuildConfig.VERSION_NAME}）")
                                    },
                                    onClick = {
                                        moreExpanded = false
                                        onCheckUpdate()
                                    },
                                )
                            }
                            if (onOpenSpeechDebug != null) {
                                DropdownMenuItem(
                                    leadingIcon = {
                                        Icon(
                                            imageVector = MkIcons.ReaderHeadphones,
                                            contentDescription = null,
                                            modifier = Modifier.size(19.dp),
                                            tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    },
                                    text = { Text(stringResource(R.string.debug_speech)) },
                                    onClick = {
                                        moreExpanded = false
                                        onOpenSpeechDebug()
                                    },
                                )
                            }
                        }
                    }
                },
            )
        },
        floatingActionButton = {
            if (state !is LibraryUiState.Empty || state.query.isNotBlank()) {
                ExtendedFloatingActionButton(
                    onClick = onImport,
                    modifier = Modifier.semantics { contentDescription = importLabel },
                    shape = RoundedCornerShape(MkRadius.Lg),
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                    icon = {
                        Icon(
                            imageVector = MkIcons.NavPlus,
                            contentDescription = null,
                            modifier = Modifier.size(20.dp),
                        )
                    },
                    text = {
                        Text(
                            text = "导入电子书",
                            style = MaterialTheme.typography.labelLarge,
                            fontWeight = FontWeight.SemiBold,
                        )
                    },
                )
            }
        },
    ) { contentPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(contentPadding),
        ) {
            if (state.importState == LibraryImportState.Importing) {
                LinearProgressIndicator(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(3.dp)
                        .semantics { contentDescription = "正在导入小说" },
                    color = MaterialTheme.colorScheme.primary,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                )
            }
            LibraryBody(
                state = state,
                onImport = onImport,
                folders = folders,
                selectedFolderId = selectedFolderId,
                onSelectFolder = onSelectFolder,
                onAssembleFolder = if (selectedFolder != null && state.query.isBlank() && selectedFolderBooks.size >= 2) {
                    { onAssembleFolder(selectedFolder, selectedFolderBooks) }
                } else {
                    null
                },
                onOpenCloud = onOpenCloud,
                onOpenBook = onOpenBook,
                onRename = onRename,
                onEditMetadata = onEditMetadata,
                onMoveToFolder = onMoveToFolder,
                onRemove = onRemove,
                modifier = Modifier.weight(1f),
            )
        }
    }

    when (dialog) {
        null -> Unit
        is LibraryDialog.Rename -> RenameDialog(
            dialog = dialog,
            onConfirm = onConfirmRename,
            onDismiss = onDismissDialog,
        )
        is LibraryDialog.Metadata -> MetadataDialog(
            dialog = dialog,
            onConfirm = onConfirmMetadata,
            onDismiss = onDismissDialog,
        )
        is LibraryDialog.Remove -> RemoveDialog(
            dialog = dialog,
            onConfirm = onConfirmRemove,
            onConfirmWithCloud = onConfirmRemoveWithCloud,
            onDismiss = onDismissDialog,
        )
    }
}

@Composable
internal fun FragmentAssemblyDialog(
    initialTitle: String,
    fragments: List<BookFragmentSource>,
    onConfirm: (String, List<BookFragmentSource>) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by rememberSaveable(initialTitle) { mutableStateOf(initialTitle) }
    var orderedFragments by remember(fragments) {
        mutableStateOf(naturallyOrderBookFragments(fragments))
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(MkRadius.Xl),
        title = {
            Text(
                text = stringResource(R.string.assemble_fragments_title),
                style = MaterialTheme.typography.titleMedium,
            )
        },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    label = { Text(stringResource(R.string.book_title)) },
                    singleLine = true,
                    shape = RoundedCornerShape(MkRadius.Sm),
                    modifier = Modifier.fillMaxWidth(),
                )
                Text(
                    text = stringResource(R.string.assemble_fragments_count, orderedFragments.size),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Surface(
                    shape = RoundedCornerShape(MkRadius.Sm),
                    color = MaterialTheme.colorScheme.surfaceContainerLow,
                    border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                ) {
                    LazyColumn(modifier = Modifier.heightIn(max = 280.dp)) {
                        itemsIndexed(
                            items = orderedFragments,
                            key = { _, fragment -> fragment.bookId },
                        ) { index, fragment ->
                            if (index > 0) {
                                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
                            }
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = "${index + 1}. ${fragment.title}",
                                    style = MaterialTheme.typography.bodyMedium,
                                    modifier = Modifier.weight(1f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                IconButton(
                                    enabled = index > 0,
                                    onClick = {
                                        orderedFragments = moveBookFragment(
                                            orderedFragments,
                                            fromIndex = index,
                                            toIndex = index - 1,
                                        )
                                    },
                                ) {
                                    Icon(
                                        Icons.Outlined.KeyboardArrowUp,
                                        contentDescription = stringResource(
                                            R.string.move_fragment_up,
                                            fragment.title,
                                        ),
                                    )
                                }
                                IconButton(
                                    enabled = index < orderedFragments.lastIndex,
                                    onClick = {
                                        orderedFragments = moveBookFragment(
                                            orderedFragments,
                                            fromIndex = index,
                                            toIndex = index + 1,
                                        )
                                    },
                                ) {
                                    Icon(
                                        Icons.Outlined.KeyboardArrowDown,
                                        contentDescription = stringResource(
                                            R.string.move_fragment_down,
                                            fragment.title,
                                        ),
                                    )
                                }
                            }
                        }
                    }
                }
                Text(
                    text = stringResource(R.string.assemble_fragments_cleanup),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        },
        confirmButton = {
            Button(
                enabled = title.isNotBlank() && orderedFragments.size >= 2,
                onClick = { onConfirm(title.trim(), orderedFragments) },
                shape = RoundedCornerShape(MkRadius.Full),
            ) {
                Text(stringResource(R.string.assemble_fragments_start))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun FolderNameDialog(
    initialName: String,
    title: String,
    onConfirm: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    var name by remember(initialName) { mutableStateOf(initialName) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(MkRadius.Xl),
        title = { Text(title, style = MaterialTheme.typography.titleMedium) },
        text = {
            OutlinedTextField(
                value = name,
                onValueChange = { name = it },
                label = { Text(stringResource(R.string.folder_name)) },
                singleLine = true,
                shape = RoundedCornerShape(MkRadius.Sm),
                modifier = Modifier.fillMaxWidth(),
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(name) },
                enabled = name.isNotBlank(),
                shape = RoundedCornerShape(MkRadius.Full),
            ) { Text(stringResource(R.string.save)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) }
        },
    )
}

@Composable
private fun MoveBookDialog(
    book: BookSummary,
    folders: List<ShelfFolderEntity>,
    onMove: (String?) -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(MkRadius.Xl),
        title = { Text(stringResource(R.string.move_to_folder), style = MaterialTheme.typography.titleMedium) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                item {
                    Surface(
                        onClick = { onMove(null) },
                        shape = RoundedCornerShape(MkRadius.Sm),
                        color = if (book.folderId == null) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(selected = book.folderId == null, onClick = { onMove(null) })
                            Text(stringResource(R.string.unfiled_books), style = MaterialTheme.typography.bodyMedium)
                        }
                    }
                }
                items(count = folders.size, key = { folders[it].id }) { index ->
                    val folder = folders[index]
                    val selected = book.folderId == folder.id
                    Surface(
                        onClick = { onMove(folder.id) },
                        shape = RoundedCornerShape(MkRadius.Sm),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 4.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { onMove(folder.id) },
                            )
                            Text(
                                text = folder.name,
                                style = MaterialTheme.typography.bodyMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

@Composable
private fun VoiceLibraryDialog(
    voices: List<InstalledVoiceSummary>,
    selectedVoiceId: String,
    onSelect: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val options = listOf(
        InstalledVoiceSummary(
            id = VoiceCatalog.DEFAULT_VOICE_ID,
            displayName = stringResource(R.string.voice_builtin),
            languages = listOf("zh-CN", "en"),
            emotions = listOf("neutral"),
        ),
    ) + voices.map { it.copy(id = VoiceCatalog.cloneId(it.id)) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(MkRadius.Xl),
        title = { Text(stringResource(R.string.voice_library), style = MaterialTheme.typography.titleMedium) },
        text = {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                items(count = options.size, key = { options[it].id }) { index ->
                    val voice = options[index]
                    val selected = voice.id == selectedVoiceId
                    Surface(
                        onClick = { onSelect(voice.id) },
                        shape = RoundedCornerShape(MkRadius.Sm),
                        color = if (selected) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(
                            1.dp,
                            if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant,
                        ),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            RadioButton(
                                selected = selected,
                                onClick = { onSelect(voice.id) },
                            )
                            Column(modifier = Modifier.weight(1f)) {
                                Text(voice.displayName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                                Text(
                                    voice.emotions.joinToString(" / "),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.close)) }
        },
    )
}

@Composable
private fun LibraryBody(
    state: LibraryUiState,
    onImport: () -> Unit,
    folders: List<ShelfFolderEntity>,
    selectedFolderId: String?,
    onSelectFolder: (String?) -> Unit,
    onAssembleFolder: (() -> Unit)?,
    onOpenCloud: (() -> Unit)?,
    onOpenBook: ((String) -> Unit)?,
    onRename: (BookSummary) -> Unit,
    onEditMetadata: (BookSummary) -> Unit,
    onMoveToFolder: (BookSummary) -> Unit,
    onRemove: (BookSummary) -> Unit,
    modifier: Modifier = Modifier,
) {
    when (state) {
        is LibraryUiState.Loading -> Box(
            modifier = modifier.fillMaxWidth(),
            contentAlignment = Alignment.Center,
        ) {
            CircularProgressIndicator(color = MaterialTheme.colorScheme.primary)
        }
        is LibraryUiState.Empty -> Column(modifier = modifier.fillMaxWidth()) {
            if (folders.isNotEmpty()) {
                FolderFilterRow(
                    folders = folders,
                    allCount = 0,
                    folderCounts = emptyMap(),
                    selectedFolderId = selectedFolderId,
                    onSelectFolder = onSelectFolder,
                )
            }
            EmptyLibrary(
                query = state.query,
                onImport = onImport,
                modifier = Modifier.weight(1f),
            )
        }
        is LibraryUiState.Error -> Box(
            modifier = modifier
                .fillMaxWidth()
                .padding(24.dp),
            contentAlignment = Alignment.Center,
        ) {
            Text(
                text = state.message,
                color = MaterialTheme.colorScheme.error,
                style = MaterialTheme.typography.bodyLarge,
            )
        }
        is LibraryUiState.Content -> Column(modifier = modifier.fillMaxWidth()) {
            val folderCounts = remember(state.books) {
                state.books.groupingBy { it.folderId }.eachCount()
            }
            val visibleBooks = if (selectedFolderId == null) {
                state.books
            } else {
                state.books.filter { it.folderId == selectedFolderId }
            }
            FolderFilterRow(
                folders = folders,
                allCount = state.books.size,
                folderCounts = folderCounts,
                selectedFolderId = selectedFolderId,
                onSelectFolder = onSelectFolder,
            )
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = MkSpacing.Md, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "按${sortName(state.sort)}排序 | 共 ${visibleBooks.size} 本",
                    style = MaterialTheme.typography.labelMedium.merge(MkTheme.tabularNumbers),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (onAssembleFolder != null) {
                    Surface(
                        onClick = onAssembleFolder,
                        shape = RoundedCornerShape(MkRadius.Full),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = MkIcons.LibraryFolderMerge,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "合并成书",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                } else if (onOpenCloud != null) {
                    Surface(
                        onClick = onOpenCloud,
                        shape = RoundedCornerShape(MkRadius.Full),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 10.dp, vertical = 5.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Icon(
                                imageVector = MkIcons.Cloud,
                                contentDescription = null,
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "云端书库",
                                style = MaterialTheme.typography.labelSmall,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                    }
                }
            }
            if (visibleBooks.isEmpty()) {
                EmptyLibrary(
                    query = "",
                    onImport = onImport,
                    modifier = Modifier.weight(1f),
                    folderScoped = true,
                )
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(top = 2.dp, bottom = 92.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(
                        count = visibleBooks.size,
                        key = { index -> visibleBooks[index].id },
                    ) { index ->
                        BookRow(
                            book = visibleBooks[index],
                            onOpenBook = onOpenBook,
                            onRename = onRename,
                            onEditMetadata = onEditMetadata,
                            onMoveToFolder = onMoveToFolder,
                            onRemove = onRemove,
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun FolderFilterRow(
    folders: List<ShelfFolderEntity>,
    allCount: Int,
    folderCounts: Map<String?, Int>,
    selectedFolderId: String?,
    onSelectFolder: (String?) -> Unit,
) {
    LazyRow(
        modifier = Modifier
            .fillMaxWidth()
            .padding(top = 4.dp, bottom = 2.dp),
        contentPadding = PaddingValues(horizontal = MkSpacing.Md),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        item(key = "folder-all") {
            MkFilterPill(
                label = stringResource(R.string.all_books),
                count = if (allCount > 0) allCount else null,
                selected = selectedFolderId == null,
                onClick = { onSelectFolder(null) },
            )
        }
        items(count = folders.size, key = { folders[it].id }) { index ->
            val folder = folders[index]
            val count = folderCounts[folder.id]
            MkFilterPill(
                label = folder.name,
                count = count?.takeIf { it > 0 },
                selected = selectedFolderId == folder.id,
                onClick = { onSelectFolder(folder.id) },
            )
        }
    }
}

@Composable
private fun EmptyLibrary(
    query: String,
    onImport: () -> Unit,
    modifier: Modifier = Modifier,
    folderScoped: Boolean = false,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .padding(horizontal = 32.dp, vertical = 24.dp),
        verticalArrangement = Arrangement.Center,
        horizontalAlignment = Alignment.CenterHorizontally,
    ) {
        MkEmptyShelfArt()
        Spacer(Modifier.height(16.dp))
        Text(
            text = when {
                query.isNotBlank() -> stringResource(R.string.library_no_results)
                folderScoped -> "当前文件夹暂无书籍"
                else -> stringResource(R.string.library_empty)
            },
            style = MaterialTheme.typography.titleMedium.merge(MkTheme.literaryTitle),
            color = MaterialTheme.colorScheme.onSurface,
            textAlign = TextAlign.Center,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(6.dp))
        Text(
            text = if (query.isBlank()) {
                "支持导入本地 TXT / EPUB / MKBook，也可通过全网搜书与云端书库同步入库"
            } else {
                "尝试更换关键词、缩短书名或切换「全部书籍」分组"
            },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
        if (query.isBlank() && !folderScoped) {
            Button(
                onClick = onImport,
                shape = RoundedCornerShape(MkRadius.Full),
                contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                modifier = Modifier.padding(top = 20.dp),
            ) {
                Icon(
                    imageVector = MkIcons.NavPlus,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                )
                Spacer(Modifier.width(6.dp))
                Text(stringResource(R.string.import_book))
            }
        }
    }
}

@Composable
private fun SortMenuItem(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    DropdownMenuItem(
        text = {
            Text(
                text = label,
                fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
            )
        },
        trailingIcon = {
            if (selected) {
                Icon(
                    imageVector = MkIcons.NavCheck,
                    contentDescription = null,
                    modifier = Modifier.size(18.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
            }
        },
        onClick = onClick,
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LibraryTooltipIconButton(
    label: String,
    onClick: () -> Unit,
    content: @Composable () -> Unit,
) {
    TooltipBox(
        positionProvider = TooltipDefaults.rememberPlainTooltipPositionProvider(),
        tooltip = { PlainTooltip { Text(label) } },
        state = rememberTooltipState(),
    ) {
        IconButton(
            onClick = onClick,
            modifier = Modifier.semantics { contentDescription = label },
        ) {
            content()
        }
    }
}

@Composable
private fun RenameDialog(
    dialog: LibraryDialog.Rename,
    onConfirm: (BookSummary, String) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(dialog.book.id) { mutableStateOf(dialog.book.title) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(MkRadius.Xl),
        title = { Text("重命名", style = MaterialTheme.typography.titleMedium) },
        text = {
            OutlinedTextField(
                value = title,
                onValueChange = { title = it },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("rename-title"),
                label = { Text(stringResource(R.string.book_title)) },
                shape = RoundedCornerShape(MkRadius.Sm),
                singleLine = true,
            )
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(dialog.book, title) },
                shape = RoundedCornerShape(MkRadius.Full),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun MetadataDialog(
    dialog: LibraryDialog.Metadata,
    onConfirm: (BookSummary, String, String?) -> Unit,
    onDismiss: () -> Unit,
) {
    var title by remember(dialog.book.id) { mutableStateOf(dialog.book.title) }
    var author by remember(dialog.book.id) { mutableStateOf(dialog.book.author.orEmpty()) }
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(MkRadius.Xl),
        title = { Text("编辑信息", style = MaterialTheme.typography.titleMedium) },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                OutlinedTextField(
                    value = title,
                    onValueChange = { title = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("metadata-title"),
                    label = { Text(stringResource(R.string.book_title)) },
                    shape = RoundedCornerShape(MkRadius.Sm),
                    singleLine = true,
                )
                OutlinedTextField(
                    value = author,
                    onValueChange = { author = it },
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("metadata-author"),
                    label = { Text(stringResource(R.string.book_author)) },
                    shape = RoundedCornerShape(MkRadius.Sm),
                    singleLine = true,
                )
            }
        },
        confirmButton = {
            Button(
                onClick = { onConfirm(dialog.book, title, author) },
                shape = RoundedCornerShape(MkRadius.Full),
            ) {
                Text(stringResource(R.string.save))
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) {
                Text(stringResource(R.string.cancel))
            }
        },
    )
}

@Composable
private fun RemoveDialog(
    dialog: LibraryDialog.Remove,
    onConfirm: (BookSummary) -> Unit,
    onConfirmWithCloud: ((BookSummary, String) -> Unit)? = null,
    onDismiss: () -> Unit,
) {
    var alsoDeleteCloud by remember(dialog.book.id, dialog.cloudCatalogId) { mutableStateOf(false) }
    val catalogId = dialog.cloudCatalogId
    val destructiveCloud = catalogId != null && alsoDeleteCloud
    AlertDialog(
        onDismissRequest = onDismiss,
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
        shape = RoundedCornerShape(MkRadius.Xl),
        title = { MkDangerDialogHeader("移出《${dialog.book.title}》？") },
        text = {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    text = if (destructiveCloud) {
                        "将同时从手机本地书架和云端书库永久删除该书，其他设备也不再同步。"
                    } else {
                        stringResource(R.string.source_file_retained)
                    },
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                if (catalogId != null && onConfirmWithCloud != null) {
                    MkDangerCheckRow(
                        label = "同时从云端书库永久删除",
                        checked = alsoDeleteCloud,
                        onCheckedChange = { alsoDeleteCloud = it },
                    )
                }
            }
        },
        confirmButton = {
            Button(
                onClick = {
                    if (destructiveCloud && onConfirmWithCloud != null) {
                        onConfirmWithCloud(dialog.book, catalogId)
                    } else {
                        onConfirm(dialog.book)
                    }
                },
                shape = RoundedCornerShape(MkRadius.Full),
                colors = ButtonDefaults.buttonColors(
                    containerColor = MaterialTheme.colorScheme.error,
                    contentColor = MaterialTheme.colorScheme.onError,
                ),
            ) {
                Text(
                    text = if (destructiveCloud) "删除本地与云端" else stringResource(R.string.confirm_remove),
                )
            }
        },
        dismissButton = {
            Surface(
                onClick = onDismiss,
                shape = RoundedCornerShape(MkRadius.Full),
                color = MaterialTheme.colorScheme.surfaceContainer,
            ) {
                Text(
                    text = stringResource(R.string.cancel),
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                )
            }
        },
    )
}

private fun sortName(sort: LibrarySort): String = when (sort) {
    LibrarySort.LAST_OPENED -> "最近阅读"
    LibrarySort.TITLE -> "按标题"
    LibrarySort.IMPORTED -> "最近导入"
}

private const val VOICE_PACKAGE_MIME_TYPE = "application/vnd.mkread.voice"
