package com.mkread.app.navigation

import android.net.Uri
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.rememberNavController
import androidx.navigation.navArgument
import com.mkread.app.AppContainer
import com.mkread.app.BuildConfig
import com.mkread.app.cloud.CloudLibraryScreen
import com.mkread.app.cloud.OnlineSearchScreen
import com.mkread.app.cloud.ProxyAccelManager
import com.mkread.app.feature.library.LibraryRoute
import com.mkread.app.feature.library.LibraryViewModel
import com.mkread.app.feature.library.LibraryViewModelFactory
import com.mkread.app.feature.reader.ChapterEditorRoute
import com.mkread.app.feature.reader.ReaderRoute
import com.mkread.app.feature.reader.ReaderViewModel
import com.mkread.app.feature.reader.ReaderViewModelFactory
import com.mkread.app.speech.SpikeScreen
import com.mkread.app.ui.theme.ThemeMode

@Composable
fun MkreadNavHost(
    container: AppContainer,
    onOpenBook: ((String) -> Unit)? = null,
    nightModeEnabled: Boolean = false,
    onToggleNightMode: (() -> Unit)? = null,
    themeMode: ThemeMode? = null,
    onThemeModeChange: ((ThemeMode) -> Unit)? = null,
    modifier: Modifier = Modifier,
) {
    val navController = rememberNavController()
    val openBook: (String) -> Unit = onOpenBook ?: { bookId ->
        navController.navigate(readerRoute(bookId))
    }
    NavHost(
        navController = navController,
        startDestination = LIBRARY_ROUTE,
        modifier = modifier,
    ) {
        composable(LIBRARY_ROUTE) {
            val factory = remember(container) {
                LibraryViewModelFactory(
                    repository = container.repository,
                    importManager = container.importScheduler,
                    fragmentAssembler = container.fragmentAssembler,
                )
            }
            val libraryViewModel: LibraryViewModel = viewModel(factory = factory)
            var accelEnabled by remember(container) { mutableStateOf(container.proxyAccel.isEnabled) }
            DisposableEffect(container) {
                val listener = ProxyAccelManager.StatusListener {
                    accelEnabled = container.proxyAccel.isEnabled
                }
                container.proxyAccel.addListener(listener)
                onDispose { container.proxyAccel.removeListener(listener) }
            }
            LibraryRoute(
                viewModel = libraryViewModel,
                narration = container.narrationController,
                onOpenBook = openBook,
                onOpenSpeechDebug = if (BuildConfig.DEBUG) {
                    { navController.navigate(SPEECH_DEBUG_ROUTE) }
                } else {
                    null
                },
                cloudLibrary = container.cloudLibrary,
                onOpenCloud = { navController.navigate(CLOUD_ROUTE) { launchSingleTop = true } },
                onOpenOnlineSearch = { navController.navigate(SEARCH_ROUTE) { launchSingleTop = true } },
                onCheckUpdate = container.appUpdater::checkNow,
                accelEnabled = accelEnabled,
                onToggleAccel = {
                    val next = !container.proxyAccel.isEnabled
                    container.proxyAccel.setEnabled(next)
                    accelEnabled = next
                },
            )
        }
        composable(CLOUD_ROUTE) {
            CloudLibraryScreen(
                library = container.cloudLibrary,
                proxyAccel = container.proxyAccel,
                onOpenBook = openBook,
                onBack = navController::popBackStack,
            )
        }
        composable(SEARCH_ROUTE) {
            OnlineSearchScreen(
                library = container.cloudLibrary,
                onBack = navController::popBackStack,
                onOpenCloud = { navController.navigate(CLOUD_ROUTE) { launchSingleTop = true } },
                onOpenBook = openBook,
            )
        }
        composable(
            route = READER_ROUTE,
            arguments = listOf(navArgument(BOOK_ID_ARGUMENT) { type = NavType.StringType }),
        ) { backStackEntry ->
            val bookId = requireNotNull(backStackEntry.arguments?.getString(BOOK_ID_ARGUMENT))
            val factory = remember(container, bookId) {
                readerViewModelFactory(container, bookId)
            }
            val readerViewModel: ReaderViewModel = viewModel(factory = factory)
            val displaySettings by container.readerDisplaySettings.settings.collectAsState()
            ReaderRoute(
                viewModel = readerViewModel,
                narrationController = container.narrationController,
                nightModeEnabled = nightModeEnabled,
                onToggleNightMode = onToggleNightMode,
                displaySettings = displaySettings,
                onDisplaySettingsChange = container.readerDisplaySettings::update,
                themeMode = themeMode,
                onThemeModeChange = onThemeModeChange,
                onBack = navController::popBackStack,
                onOpenEditor = { chapterId ->
                    navController.navigate(chapterEditorRoute(bookId, chapterId)) {
                        launchSingleTop = true
                    }
                },
            )
        }
        composable(
            route = CHAPTER_EDITOR_ROUTE,
            arguments = listOf(
                navArgument(BOOK_ID_ARGUMENT) { type = NavType.StringType },
                navArgument(CHAPTER_ID_ARGUMENT) { type = NavType.StringType },
            ),
        ) { backStackEntry ->
            val bookId = requireNotNull(backStackEntry.arguments?.getString(BOOK_ID_ARGUMENT))
            val chapterId = requireNotNull(backStackEntry.arguments?.getString(CHAPTER_ID_ARGUMENT))
            val readerEntry = remember(backStackEntry, navController, bookId) {
                navController.getBackStackEntry(readerRoute(bookId))
            }
            val factory = remember(container, bookId) {
                readerViewModelFactory(container, bookId)
            }
            val readerViewModel: ReaderViewModel = viewModel(
                viewModelStoreOwner = readerEntry,
                factory = factory,
            )
            ChapterEditorRoute(
                viewModel = readerViewModel,
                chapterId = chapterId,
                onClose = navController::popBackStack,
            )
        }
        if (BuildConfig.DEBUG) {
            composable(SPEECH_DEBUG_ROUTE) {
                SpikeScreen()
            }
        }
    }
}

private fun readerRoute(bookId: String): String = "reader/${Uri.encode(bookId)}"

private fun chapterEditorRoute(bookId: String, chapterId: String): String =
    "editor/${Uri.encode(bookId)}/${Uri.encode(chapterId)}"

private fun readerViewModelFactory(container: AppContainer, bookId: String) = ReaderViewModelFactory(
    bookId = bookId,
    bookSource = container.readerBookSource,
    contentRepository = container.chapterContentRepository,
    positionRepository = container.readingPositionRepository,
    paginationEngine = container.paginationEngine,
    chapterEditor = container.chapterEditor,
    initialSpec = container.initialReaderSpec,
)

private const val LIBRARY_ROUTE = "library"
private const val BOOK_ID_ARGUMENT = "bookId"
private const val CHAPTER_ID_ARGUMENT = "chapterId"
private const val READER_ROUTE = "reader/{$BOOK_ID_ARGUMENT}"
private const val CHAPTER_EDITOR_ROUTE = "editor/{$BOOK_ID_ARGUMENT}/{$CHAPTER_ID_ARGUMENT}"
private const val SPEECH_DEBUG_ROUTE = "debug/speech"
private const val CLOUD_ROUTE = "cloud"
private const val SEARCH_ROUTE = "search"
