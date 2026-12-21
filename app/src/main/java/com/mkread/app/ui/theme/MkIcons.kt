package com.mkread.app.ui.theme

import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.unit.dp

/**
 * MKread v2.0 Bespoke Linear Icon System (60 icons, 24dp keyline grid, 1.65dp round stroke).
 * Generated 1:1 from Figma Design System Board 02 (Iconography & Brand).
 */
object MkIcons {
    private fun linearIcon(
        name: String,
        strokePaths: List<String>,
        fillPaths: List<String> = emptyList(),
    ): ImageVector {
        val builder = ImageVector.Builder(
            name = name,
            defaultWidth = 24.dp,
            defaultHeight = 24.dp,
            viewportWidth = 24f,
            viewportHeight = 24f,
        )
        strokePaths.forEach { d ->
            builder.addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                stroke = SolidColor(Color.Black),
                strokeLineWidth = 1.65f,
                strokeLineCap = StrokeCap.Round,
                strokeLineJoin = StrokeJoin.Round,
            )
        }
        fillPaths.forEach { d ->
            builder.addPath(
                pathData = PathParser().parsePathString(d).toNodes(),
                fill = SolidColor(Color.Black),
            )
        }
        return builder.build()
    }

    val CloudCheck: ImageVector by lazy { linearIcon("CloudCheck", listOf("M17.5 19H7a5 5 0 0 1-.8-9.9A6.5 6.5 0 0 1 18.8 11a4 4 0 0 1-1.3 8z", "M9.5 14l2 2 3.5-3.5")) }
    val CloudOff: ImageVector by lazy { linearIcon("CloudOff", listOf("M3 3l18 18M9.5 6.2A6.5 6.5 0 0 1 18.8 11a4 4 0 0 1 1.6 6.2M17 19H7a5 5 0 0 1-.8-9.9")) }
    val CloudSync: ImageVector by lazy { linearIcon("CloudSync", listOf("M17.5 19H7a5 5 0 0 1-.8-9.9A6.5 6.5 0 0 1 18.8 11a4 4 0 0 1-1.3 8z", "M12 12v5M9.5 14.5L12 12l2.5 2.5")) }
    val Cloud: ImageVector by lazy { linearIcon("Cloud", listOf("M17.5 19H7a5 5 0 0 1-.8-9.9A6.5 6.5 0 0 1 18.8 11a4 4 0 0 1-1.3 8z")) }
    val CloudLogin: ImageVector by lazy { linearIcon("CloudLogin", listOf("M15 3h4a2 2 0 0 1 2 2v14a2 2 0 0 1-2 2h-4M10 17l5-5-5-5M15 12H3")) }
    val CloudLogout: ImageVector by lazy { linearIcon("CloudLogout", listOf("M9 21H5a2 2 0 0 1-2-2V5a2 2 0 0 1 2-2h4M16 17l5-5-5-5M21 12H9")) }
    val CloudProxyRadar: ImageVector by lazy { linearIcon("CloudProxyRadar", listOf("M10 12a2 2 0 1 0 4 0a2 2 0 1 0 -4 0z", "M16.2 7.8a6 6 0 0 1 0 8.4M7.8 16.2a6 6 0 0 1 0-8.4M19.1 4.9a10 10 0 0 1 0 14.2M4.9 19.1a10 10 0 0 1 0-14.2")) }
    val CloudServer: ImageVector by lazy { linearIcon("CloudServer", listOf("M5 4h14a2 2 0 0 1 2 2v2a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-2a2 2 0 0 1 2 -2z", "M5 14h14a2 2 0 0 1 2 2v2a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-2a2 2 0 0 1 2 -2z", "M7 7h.01M7 17h.01")) }
    val CloudUpdateArrow: ImageVector by lazy { linearIcon("CloudUpdateArrow", listOf("M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z", "M12 16V8M8.5 11.5L12 8l3.5 3.5")) }
    val CloudUser: ImageVector by lazy { linearIcon("CloudUser", listOf("M8 8a4 4 0 1 0 8 0a4 4 0 1 0 -8 0z", "M5 20a7 7 0 0 1 14 0")) }
    val LibraryBookOpen: ImageVector by lazy { linearIcon("LibraryBookOpen", listOf("M2 5h6a4 4 0 0 1 4 4v11a3 3 0 0 0-3-3H2zM22 5h-6a4 4 0 0 0-4 4v11a3 3 0 0 1 3-3h7z")) }
    val LibraryBookmark: ImageVector by lazy { linearIcon("LibraryBookmark", listOf("M6 3h12a1 1 0 0 1 1 1v17l-7-4-7 4V4a1 1 0 0 1 1-1z")) }
    val LibraryBookshelf: ImageVector by lazy { linearIcon("LibraryBookshelf", listOf("M4 19V5a2 2 0 0 1 2-2h2v16H4zM10 19V7h4v12h-4zM16 19l3-13 3 .8-3 12.2h-3zM3 20h18")) }
    val LibraryFileEpub: ImageVector by lazy { linearIcon("LibraryFileEpub", listOf("M5 4a2 2 0 0 1 2-2h11v18H7a2 2 0 0 1-2-2V4z", "M5 18a2 2 0 0 1 2-2h11M9 8h6")) }
    val LibraryFileText: ImageVector by lazy { linearIcon("LibraryFileText", listOf("M14 2H6a2 2 0 0 0-2 2v16a2 2 0 0 0 2 2h12a2 2 0 0 0 2-2V8z", "M14 2v6h6M8 13h8M8 17h5")) }
    val LibraryFolderMerge: ImageVector by lazy { linearIcon("LibraryFolderMerge", listOf("M6 4v6a4 4 0 0 0 4 4h8M14 10l4 4-4 4M6 20v-4")) }
    val LibraryFolderPlus: ImageVector by lazy { linearIcon("LibraryFolderPlus", listOf("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7zM12 11v6M9 14h6")) }
    val LibraryFolder: ImageVector by lazy { linearIcon("LibraryFolder", listOf("M3 7a2 2 0 0 1 2-2h4l2 2h8a2 2 0 0 1 2 2v8a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2V7z")) }
    val LibraryImageBook: ImageVector by lazy { linearIcon("LibraryImageBook", listOf("M5 4h14a2 2 0 0 1 2 2v12a2 2 0 0 1 -2 2h-14a2 2 0 0 1 -2 -2v-12a2 2 0 0 1 2 -2z", "M7 9.5a1.5 1.5 0 1 0 3 0a1.5 1.5 0 1 0 -3 0z", "M21 15l-5-5-6 6-3-3-4 4")) }
    val LibraryUpload: ImageVector by lazy { linearIcon("LibraryUpload", listOf("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M17 8l-5-5-5 5M12 3v12")) }
    val NavArrowLeft: ImageVector by lazy { linearIcon("NavArrowLeft", listOf("M19 12H5M12 19l-7-7 7-7")) }
    val NavCheck: ImageVector by lazy { linearIcon("NavCheck", listOf("M20 6L9 17l-5-5")) }
    val NavChevronRight: ImageVector by lazy { linearIcon("NavChevronRight", listOf("M9 18l6-6-6-6")) }
    val NavClose: ImageVector by lazy { linearIcon("NavClose", listOf("M18 6L6 18M6 6l12 12")) }
    val NavFilter: ImageVector by lazy { linearIcon("NavFilter", listOf("M3 5h18l-7 8v5l-4 2v-7L3 5z")) }
    val NavMoreVertical: ImageVector by lazy { linearIcon("NavMoreVertical", listOf(), listOf("M10.8 5a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0 -2.4 0z", "M10.8 12a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0 -2.4 0z", "M10.8 19a1.2 1.2 0 1 0 2.4 0a1.2 1.2 0 1 0 -2.4 0z")) }
    val NavPlus: ImageVector by lazy { linearIcon("NavPlus", listOf("M12 5v14M5 12h14")) }
    val NavRefresh: ImageVector by lazy { linearIcon("NavRefresh", listOf("M21 12a9 9 0 1 1-2.64-6.36L21 8", "M21 3v5h-5")) }
    val NavSearch: ImageVector by lazy { linearIcon("NavSearch", listOf("M4 11a7 7 0 1 0 14 0a7 7 0 1 0 -14 0z", "M20 20l-3.5-3.5")) }
    val NavSort: ImageVector by lazy { linearIcon("NavSort", listOf("M3 7h18M6 12h12M10 17h4")) }
    val ReaderAutoPage: ImageVector by lazy { linearIcon("ReaderAutoPage", listOf("M4 6h10a4 4 0 0 1 4 4v8M14 14l4 4 4-4M4 12h7M4 18h5")) }
    val ReaderEditPen: ImageVector by lazy { linearIcon("ReaderEditPen", listOf("M12 20h9M16.5 3.5a2.1 2.1 0 0 1 3 3L7 19l-4 1 1-4L16.5 3.5z")) }
    val ReaderHeadphones: ImageVector by lazy { linearIcon("ReaderHeadphones", listOf("M3 18v-6a9 9 0 0 1 18 0v6", "M21 19a2 2 0 0 1-2 2h-1a2 2 0 0 1-2-2v-3a2 2 0 0 1 2-2h3zM3 19a2 2 0 0 0 2 2h1a2 2 0 0 0 2-2v-3a2 2 0 0 0-2-2H3z")) }
    val ReaderPause: ImageVector by lazy { linearIcon("ReaderPause", listOf("M7 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1 -1 1h-2a1 1 0 0 1 -1 -1v-14a1 1 0 0 1 1 -1z", "M15 4h2a1 1 0 0 1 1 1v14a1 1 0 0 1 -1 1h-2a1 1 0 0 1 -1 -1v-14a1 1 0 0 1 1 -1z")) }
    val ReaderPlay: ImageVector by lazy { linearIcon("ReaderPlay", listOf("M7 5l12 7-12 7V5z")) }
    val ReaderRotateCcw: ImageVector by lazy { linearIcon("ReaderRotateCcw", listOf("M3 12a9 9 0 1 0 3-6.7L3 8", "M3 3v5h5")) }
    val ReaderSkipBack: ImageVector by lazy { linearIcon("ReaderSkipBack", listOf("M19 20L9 12l10-8v16zM5 19V5")) }
    val ReaderSkipForward: ImageVector by lazy { linearIcon("ReaderSkipForward", listOf("M5 4l10 8-10 8V4zM19 5v14")) }
    val ReaderSpeed: ImageVector by lazy { linearIcon("ReaderSpeed", listOf("M12 14l4-4M4.9 19.1A10 10 0 1 1 19.1 19.1")) }
    val ReaderToc: ImageVector by lazy { linearIcon("ReaderToc", listOf("M8 6h13M8 12h13M8 18h13M3 6h.01M3 12h.01M3 18h.01")) }
    val ReaderTypography: ImageVector by lazy { linearIcon("ReaderTypography", listOf("M4 7V5h16v2M9 19h6M12 5v14")) }
    val ReaderVolume: ImageVector by lazy { linearIcon("ReaderVolume", listOf("M11 5L6 9H2v6h4l5 4V5zM15.5 8.5a5 5 0 0 1 0 7M19 5a9 9 0 0 1 0 14")) }
    val SearchBoltFast: ImageVector by lazy { linearIcon("SearchBoltFast", listOf("M13 2L3 14h8l-1 8 10-12h-8l1-8z")) }
    val SearchDownloadDone: ImageVector by lazy { linearIcon("SearchDownloadDone", listOf("M12 3v10M8 9l4 4 4-4M5 19h14")) }
    val SearchDownload: ImageVector by lazy { linearIcon("SearchDownload", listOf("M21 15v4a2 2 0 0 1-2 2H5a2 2 0 0 1-2-2v-4M7 10l5 5 5-5M12 15V3")) }
    val SearchEye: ImageVector by lazy { linearIcon("SearchEye", listOf("M2 12s4-7 10-7 10 7 10 7-4 7-10 7-10-7-10-7z", "M9 12a3 3 0 1 0 6 0a3 3 0 1 0 -6 0z")) }
    val SearchGlobe: ImageVector by lazy { linearIcon("SearchGlobe", listOf("M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z", "M3 12h18M12 3a14 14 0 0 1 0 18M12 3a14 14 0 0 0 0 18")) }
    val SearchHistoryLog: ImageVector by lazy { linearIcon("SearchHistoryLog", listOf("M3 12a9 9 0 1 0 3-6.7L3 8", "M3 3v5h5M12 7v5l3 2")) }
    val SearchInfoCircle: ImageVector by lazy { linearIcon("SearchInfoCircle", listOf("M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z", "M12 16v-4M12 8h.01")) }
    val SearchLockVip: ImageVector by lazy { linearIcon("SearchLockVip", listOf("M6 11h12a2 2 0 0 1 2 2v6a2 2 0 0 1 -2 2h-12a2 2 0 0 1 -2 -2v-6a2 2 0 0 1 2 -2z", "M8 11V7a4 4 0 0 1 8 0v4")) }
    val SearchRetry: ImageVector by lazy { linearIcon("SearchRetry", listOf("M21 12a9 9 0 1 1-2.64-6.36L21 8M21 3v5h-5")) }
    val SearchShieldCheck: ImageVector by lazy { linearIcon("SearchShieldCheck", listOf("M12 3l8 3v6c0 5-3.5 8-8 9-4.5-1-8-4-8-9V6l8-3z", "M9 12l2 2 4-4")) }
    val SearchSnailLimit: ImageVector by lazy { linearIcon("SearchSnailLimit", listOf("M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z", "M12 7v5l3 1.5")) }
    val SearchTrash: ImageVector by lazy { linearIcon("SearchTrash", listOf("M3 6h18M8 6V4h8v2M19 6l-1 14a2 2 0 0 1-2 2H8a2 2 0 0 1-2-2L5 6")) }
    val ThemeBrightness: ImageVector by lazy { linearIcon("ThemeBrightness", listOf("M7 12a5 5 0 1 0 10 0a5 5 0 1 0 -10 0z", "M12 1v2M12 21v2M4.2 4.2l1.4 1.4M18.4 18.4l1.4 1.4")) }
    val ThemeLineHeight: ImageVector by lazy { linearIcon("ThemeLineHeight", listOf("M6 4v16M3 7l3-3 3 3M3 17l3 3 3-3M12 6h9M12 12h9M12 18h9")) }
    val ThemeMargin: ImageVector by lazy { linearIcon("ThemeMargin", listOf("M4 4v16M20 4v16M8 9h8M8 15h8")) }
    val ThemeMoon: ImageVector by lazy { linearIcon("ThemeMoon", listOf("M21 12.8A9 9 0 1 1 11.2 3a7 7 0 0 0 9.8 9.8z")) }
    val ThemeSun: ImageVector by lazy { linearIcon("ThemeSun", listOf("M8 12a4 4 0 1 0 8 0a4 4 0 1 0 -8 0z", "M12 2v2M12 20v2M4.9 4.9l1.4 1.4M17.7 17.7l1.4 1.4M2 12h2M20 12h2M4.9 19.1l1.4-1.4M17.7 6.3l1.4-1.4")) }
    val ThemeSystemTheme: ImageVector by lazy { linearIcon("ThemeSystemTheme", listOf("M3 12a9 9 0 1 0 18 0a9 9 0 1 0 -18 0z", "M12 3v18a9 9 0 0 0 0-18z")) }
}
