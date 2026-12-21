package com.mkread.app.cloud

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.mkread.app.ui.theme.MkFilterPill
import com.mkread.app.ui.theme.MkIcons
import com.mkread.app.ui.theme.MkPaperCard
import com.mkread.app.ui.theme.MkPillSearchField
import com.mkread.app.ui.theme.MkRadius
import com.mkread.app.ui.theme.MkSpacing
import com.mkread.app.ui.theme.MkTheme
import com.mkread.app.ui.theme.MkTonalBadge
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun OnlineSearchScreen(
    library: CloudLibrary,
    onBack: () -> Unit,
    onOpenCloud: () -> Unit,
    onOpenBook: (String) -> Unit,
) {
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    val client = remember(library) { CloudSearchClient(library) }

    var signedIn by remember { mutableStateOf(library.auth.session != null) }
    var query by rememberSaveable { mutableStateOf("") }
    var autoImport by rememberSaveable { mutableStateOf(false) }
    var selectedSourceId by rememberSaveable { mutableStateOf("") }
    var sources by remember { mutableStateOf<List<NovelSourceInfo>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchResponse by remember { mutableStateOf<OnlineSearchResponse?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<OnlineImportJob?>(null) }
    var recentJobs by remember { mutableStateOf<List<OnlineImportJob>>(emptyList()) }
    var logsLoading by remember { mutableStateOf(false) }
    var showLogsSheet by remember { mutableStateOf(false) }
    var openingLogBookId by remember { mutableStateOf<String?>(null) }
    var syncingBook by remember { mutableStateOf(false) }
    var syncedLocalBookId by remember { mutableStateOf<String?>(null) }
    var syncedTitle by remember { mutableStateOf<String?>(null) }

    var detailTarget by remember { mutableStateOf<OnlineSearchResult?>(null) }
    var detailLoading by remember { mutableStateOf(false) }
    var detailData by remember { mutableStateOf<OnlineBookDetail?>(null) }
    var detailError by remember { mutableStateOf<String?>(null) }

    suspend fun refreshLogs(selectLatestIfIdle: Boolean = false) {
        logsLoading = true
        runCatching { client.recentJobs() }.onSuccess { jobs ->
            recentJobs = jobs
            if (selectLatestIfIdle) {
                val running = jobs.firstOrNull { it.isActive }
                if (running != null) {
                    activeJob = running
                } else if (activeJob == null && jobs.isNotEmpty()) {
                    val latest = jobs.first()
                    activeJob = latest
                    if (latest.isDone && latest.bookId != null) {
                        syncedTitle = latest.title
                        syncedLocalBookId = runCatching { library.findLocalBookIdByCatalogId(latest.bookId) }.getOrNull()
                    }
                }
            }
        }
        logsLoading = false
    }

    LaunchedEffect(library) {
        signedIn = library.auth.session != null
        if (signedIn) {
            runCatching { client.sources() }.onSuccess { sources = it }
            refreshLogs(selectLatestIfIdle = true)
        }
    }

    LaunchedEffect(activeJob?.id, activeJob?.status) {
        val job = activeJob ?: return@LaunchedEffect
        if (!job.isActive) return@LaunchedEffect
        while (true) {
            delay(1300)
            val latest = runCatching { client.pollJob(job.id) }.getOrNull() ?: continue
            activeJob = latest
            if (!latest.isActive) {
                if (latest.isDone) {
                    syncingBook = true
                    syncedLocalBookId = null
                    syncedTitle = latest.title
                    runCatching { library.sync() }
                    latest.bookId?.let { catalogId ->
                        syncedLocalBookId = runCatching { library.findLocalBookIdByCatalogId(catalogId) }.getOrNull()
                    }
                    syncingBook = false
                }
                refreshLogs(selectLatestIfIdle = false)
                break
            }
        }
    }

    fun executeSearch() {
        val q = query.trim()
        if (q.isEmpty() || searching) return
        focusManager.clearFocus()
        searching = true
        errorMessage = null
        syncedLocalBookId = null
        syncedTitle = null
        scope.launch {
            try {
                val res = client.search(
                    query = q,
                    sourceIds = if (selectedSourceId.isNotEmpty()) listOf(selectedSourceId) else emptyList(),
                    autoImport = autoImport,
                )
                searchResponse = res
                if (res.autoJob != null) {
                    activeJob = res.autoJob
                    refreshLogs(selectLatestIfIdle = false)
                }
            } catch (err: CloudHttpException) {
                if (err.status == 401 || err.status == 403) {
                    signedIn = false
                }
                errorMessage = err.message ?: "搜索失败"
            } catch (err: Exception) {
                errorMessage = "搜索失败：${err.message ?: "请检查网络连接"}"
            } finally {
                searching = false
            }
        }
    }

    fun openDetail(item: OnlineSearchResult) {
        detailTarget = item
        detailLoading = true
        detailData = null
        detailError = null
        scope.launch {
            try {
                val loaded = client.detail(item)
                if (detailTarget?.url == item.url) {
                    detailData = loaded
                }
            } catch (err: Exception) {
                if (detailTarget?.url == item.url) {
                    detailError = err.message ?: "读取书籍详情失败"
                }
            } finally {
                if (detailTarget?.url == item.url) {
                    detailLoading = false
                }
            }
        }
    }

    fun startImport(source: String, url: String, title: String, author: String) {
        errorMessage = null
        syncedLocalBookId = null
        syncedTitle = null
        scope.launch {
            try {
                activeJob = client.startImport(source = source, url = url, title = title, author = author)
                refreshLogs(selectLatestIfIdle = false)
            } catch (err: Exception) {
                errorMessage = err.message ?: "启动导入失败"
            }
        }
    }

    fun startImport(item: OnlineSearchResult) =
        startImport(source = item.source, url = item.url, title = item.title, author = item.author)

    fun openCatalogBookFromLog(catalogBookId: String) {
        if (openingLogBookId != null) return
        openingLogBookId = catalogBookId
        errorMessage = null
        scope.launch {
            try {
                var localId = runCatching { library.findLocalBookIdByCatalogId(catalogBookId) }.getOrNull()
                if (localId == null) {
                    runCatching { library.sync() }
                    localId = runCatching { library.findLocalBookIdByCatalogId(catalogBookId) }.getOrNull()
                }
                if (localId != null) {
                    showLogsSheet = false
                    onOpenBook(localId)
                } else {
                    errorMessage = "未在本地找到该书，请稍后在云端书库点一次同步。"
                }
            } finally {
                openingLogBookId = null
            }
        }
    }

    val latestLog = recentJobs.firstOrNull()
    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        topBar = {
            TopAppBar(
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.background,
                    titleContentColor = MaterialTheme.colorScheme.onSurface,
                    navigationIconContentColor = MaterialTheme.colorScheme.onSurface,
                ),
                title = {
                    Text(
                        text = "全网搜书",
                        style = MaterialTheme.typography.titleLarge,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(
                            imageVector = MkIcons.NavArrowLeft,
                            contentDescription = "返回",
                            modifier = Modifier.size(21.dp),
                        )
                    }
                },
                actions = {
                    if (signedIn) {
                        val logBg = when {
                            latestLog?.isFailed == true -> MaterialTheme.colorScheme.errorContainer
                            latestLog?.isDone == true || latestLog?.isActive == true -> MaterialTheme.colorScheme.primaryContainer
                            else -> MaterialTheme.colorScheme.surfaceContainer
                        }
                        val logFg = when {
                            latestLog?.isFailed == true -> MaterialTheme.colorScheme.error
                            latestLog?.isDone == true || latestLog?.isActive == true -> MaterialTheme.colorScheme.onPrimaryContainer
                            else -> MaterialTheme.colorScheme.onSurfaceVariant
                        }
                        val logBorder = when {
                            latestLog?.isFailed == true -> MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
                            latestLog?.isDone == true || latestLog?.isActive == true -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
                            else -> MaterialTheme.colorScheme.outlineVariant
                        }
                        Surface(
                            onClick = {
                                showLogsSheet = true
                                scope.launch { refreshLogs(selectLatestIfIdle = false) }
                            },
                            shape = RoundedCornerShape(MkRadius.Full),
                            color = logBg,
                            border = BorderStroke(1.dp, logBorder),
                            modifier = Modifier.padding(end = 12.dp),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(5.dp),
                            ) {
                                Icon(
                                    imageVector = MkIcons.SearchHistoryLog,
                                    contentDescription = null,
                                    modifier = Modifier.size(15.dp),
                                    tint = logFg,
                                )
                                val countText = if (recentJobs.isNotEmpty()) " (${recentJobs.size})" else ""
                                Text(
                                    text = "下载日志$countText",
                                    style = MaterialTheme.typography.labelMedium.merge(MkTheme.tabularNumbers),
                                    fontWeight = FontWeight.SemiBold,
                                    color = logFg,
                                )
                            }
                        }
                    }
                },
            )
        },
    ) { padding ->
        if (!signedIn) {
            Column(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .padding(horizontal = 32.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Icon(
                    imageVector = MkIcons.SearchGlobe,
                    contentDescription = null,
                    modifier = Modifier.size(44.dp),
                    tint = MaterialTheme.colorScheme.primary,
                )
                Spacer(Modifier.height(14.dp))
                Text(
                    text = "请先登录云端书库",
                    style = MaterialTheme.typography.titleMedium.merge(MkTheme.literaryTitle),
                )
                Spacer(Modifier.height(8.dp))
                Text(
                    text = "全网搜书由你的专属服务器负责检索、查验完整性与打包，并自动同步到手机书架。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                )
                Spacer(Modifier.height(18.dp))
                Button(
                    onClick = onOpenCloud,
                    shape = RoundedCornerShape(MkRadius.Full),
                    contentPadding = PaddingValues(horizontal = 24.dp, vertical = 12.dp),
                ) {
                    Text("前往登录云端书库")
                }
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = MkSpacing.Md, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "search-box") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        MkPillSearchField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = "输入小说书名或作者…",
                            onSearch = ::executeSearch,
                            onClear = { query = "" },
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = ::executeSearch,
                            enabled = query.isNotBlank() && !searching,
                            shape = RoundedCornerShape(MkRadius.Full),
                            contentPadding = PaddingValues(horizontal = 18.dp, vertical = 0.dp),
                            modifier = Modifier.height(42.dp),
                        ) {
                            if (searching) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(16.dp),
                                    strokeWidth = 2.dp,
                                    color = MaterialTheme.colorScheme.onPrimary,
                                )
                            } else {
                                Text("搜书", style = MaterialTheme.typography.labelLarge)
                            }
                        }
                    }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f).padding(end = 10.dp)) {
                            Text(
                                text = "精准匹配自动导入",
                                style = MaterialTheme.typography.bodyMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                            )
                            Text(
                                text = "关闭时可先查验大小、章数、完结状态与首章试读后再入库",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Switch(checked = autoImport, onCheckedChange = { autoImport = it })
                    }

                    if (sources.isNotEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .horizontalScroll(rememberScrollState()),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            MkFilterPill(
                                label = "全部书源",
                                count = sources.size,
                                selected = selectedSourceId.isEmpty(),
                                onClick = { selectedSourceId = "" },
                            )
                            sources.forEach { src ->
                                MkFilterPill(
                                    label = src.label,
                                    selected = selectedSourceId == src.id,
                                    onClick = { selectedSourceId = src.id },
                                )
                            }
                        }
                    }
                }
            }

            if (errorMessage != null) {
                item(key = "error-card") {
                    Surface(
                        shape = RoundedCornerShape(MkRadius.Md),
                        color = MaterialTheme.colorScheme.errorContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier.padding(14.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = MkIcons.SearchInfoCircle,
                                contentDescription = null,
                                modifier = Modifier.size(18.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = errorMessage.orEmpty(),
                                color = MaterialTheme.colorScheme.onErrorContainer,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
            }

            activeJob?.let { job ->
                item(key = "active-job") {
                    ImportJobCard(
                        job = job,
                        syncingBook = syncingBook,
                        localBookId = syncedLocalBookId,
                        syncedTitle = syncedTitle,
                        openingBook = openingLogBookId != null,
                        onOpenBook = onOpenBook,
                        onOpenCatalogBook = ::openCatalogBookFromLog,
                        onRetry = if (job.isFailed && job.url.isNotBlank()) {
                            { startImport(job.source, job.url, job.title, job.author) }
                        } else {
                            null
                        },
                        onShowLogs = {
                            showLogsSheet = true
                            scope.launch { refreshLogs(selectLatestIfIdle = false) }
                        },
                        onDismiss = if (!job.isActive && !syncingBook) {
                            { activeJob = null }
                        } else {
                            null
                        },
                    )
                }
            }

            val resp = searchResponse
            if (resp != null) {
                item(key = "summary") {
                    val statLine = resp.sourceStats.joinToString(" | ") { s ->
                        "${s.label}:${if (s.ok) s.count else "超时"}"
                    }
                    Text(
                        text = if (resp.found) {
                            "共找到 ${resp.results.size} 条结果 | $statLine"
                        } else {
                            "全网未找到《${resp.query}》 | $statLine"
                        },
                        style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (!resp.found) {
                    item(key = "not-found") {
                        MkPaperCard(modifier = Modifier.fillMaxWidth()) {
                            Text(
                                text = "没有找到《${resp.query}》",
                                style = MaterialTheme.typography.titleMedium.merge(MkTheme.literaryTitle),
                            )
                            Spacer(Modifier.height(6.dp))
                            Text(
                                text = "已检索全部可用书源，暂未匹配到该小说。建议缩短书名关键词、去掉副标题或尝试搜索作者名。",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                } else {
                    items(resp.results, key = { "${it.source}:${it.url}" }) { item ->
                        SearchResultCard(
                            item = item,
                            busy = activeJob?.isActive == true && activeJob?.title == item.title && activeJob?.source == item.source,
                            onInspect = { openDetail(item) },
                            onImport = { startImport(item) },
                        )
                    }
                }
            } else if (!searching) {
                if (recentJobs.isNotEmpty()) {
                    item(key = "recent-logs-card") {
                        RecentLogsPreviewCard(
                            jobs = recentJobs.take(4),
                            totalCount = recentJobs.size,
                            openingBookId = openingLogBookId,
                            onShowAll = {
                                showLogsSheet = true
                                scope.launch { refreshLogs(selectLatestIfIdle = false) }
                            },
                            onOpenCatalogBook = ::openCatalogBookFromLog,
                            onRetry = { j -> startImport(j.source, j.url, j.title, j.author) },
                        )
                    }
                }
                item(key = "hint") {
                    MkPaperCard(modifier = Modifier.fillMaxWidth()) {
                        Text(
                            text = "支持的内置书源",
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.onSurface,
                        )
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "1. TXT520 整本直下（1-3 秒极速下载全本，展示精确体积）\n" +
                                "2. 飘天文学（热门连载与完结网文，支持封面与目录查验）\n" +
                                "3. 全本小说网（经典完结长篇高速并发抓章）\n" +
                                "4. SF 轻小说 / 轻之文库（轻小说专源，自动识别 VIP 锁章）",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }

    if (showLogsSheet) {
        DownloadLogsSheet(
            jobs = recentJobs,
            loading = logsLoading,
            openingBookId = openingLogBookId,
            onDismiss = { showLogsSheet = false },
            onRefresh = { scope.launch { refreshLogs(selectLatestIfIdle = false) } },
            onClearFinished = {
                scope.launch {
                    runCatching { client.clearFinishedJobs() }
                    if (activeJob?.isActive != true) {
                        activeJob = null
                    }
                    refreshLogs(selectLatestIfIdle = false)
                }
            },
            onOpenCatalogBook = ::openCatalogBookFromLog,
            onRetry = { j ->
                showLogsSheet = false
                startImport(j.source, j.url, j.title, j.author)
            },
        )
    }

    val target = detailTarget
    if (target != null) {
        BookDetailSheet(
            item = target,
            loading = detailLoading,
            detail = detailData,
            error = detailError,
            onDismiss = {
                detailTarget = null
                detailData = null
                detailError = null
            },
            onRetry = { openDetail(target) },
            onConfirmImport = {
                detailTarget = null
                startImport(target)
            },
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun BookDetailSheet(
    item: OnlineSearchResult,
    loading: Boolean,
    detail: OnlineBookDetail?,
    error: String?,
    onDismiss: () -> Unit,
    onRetry: () -> Unit,
    onConfirmImport: () -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = MkRadius.Xl, topEnd = MkRadius.Xl),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 20.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.Top,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(
                        text = detail?.title?.ifBlank { item.title } ?: item.title,
                        style = MaterialTheme.typography.titleLarge.merge(MkTheme.literaryTitle),
                        color = MaterialTheme.colorScheme.onSurface,
                    )
                    val sub = buildList {
                        val au = detail?.author?.ifBlank { item.author } ?: item.author
                        if (au.isNotBlank()) add(au)
                        add(detail?.sourceLabel?.ifBlank { item.sourceLabel } ?: item.sourceLabel)
                        if (!detail?.category.isNullOrBlank()) add(detail!!.category)
                        if (!detail?.updatedAt.isNullOrBlank()) add("更新 ${detail!!.updatedAt}")
                    }.joinToString(" | ")
                    Text(
                        text = sub,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = onDismiss, modifier = Modifier.size(32.dp)) {
                    Icon(
                        imageVector = MkIcons.NavClose,
                        contentDescription = "关闭",
                        modifier = Modifier.size(18.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f, fill = false)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                when {
                    loading -> {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 28.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(20.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "正在读取精确体积、总章数、首尾目录与第一章试读…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 12.dp),
                            )
                        }
                    }
                    error != null -> {
                        Surface(
                            shape = RoundedCornerShape(MkRadius.Md),
                            color = MaterialTheme.colorScheme.errorContainer,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.error.copy(alpha = 0.35f)),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                                Text(
                                    text = "读取详情失败：$error",
                                    color = MaterialTheme.colorScheme.onErrorContainer,
                                    style = MaterialTheme.typography.bodySmall,
                                )
                                OutlinedButton(
                                    onClick = onRetry,
                                    shape = RoundedCornerShape(MkRadius.Full),
                                ) { Text("重试读取详情") }
                            }
                        }
                    }
                    detail != null -> {
                        val verdictBg = when (detail.completenessLevel) {
                            "complete" -> MkTheme.extended.successContainer
                            "partial" -> MaterialTheme.colorScheme.errorContainer
                            else -> MkTheme.extended.warningContainer
                        }
                        val verdictFg = when (detail.completenessLevel) {
                            "complete" -> MkTheme.extended.onSuccessContainer
                            "partial" -> MaterialTheme.colorScheme.onErrorContainer
                            else -> MkTheme.extended.onWarningContainer
                        }
                        val verdictIconColor = when (detail.completenessLevel) {
                            "complete" -> MkTheme.extended.success
                            "partial" -> MaterialTheme.colorScheme.error
                            else -> MkTheme.extended.warning
                        }
                        val verdictIcon = when (detail.completenessLevel) {
                            "complete" -> MkIcons.SearchShieldCheck
                            "partial" -> MkIcons.SearchLockVip
                            else -> MkIcons.SearchInfoCircle
                        }
                        Surface(
                            shape = RoundedCornerShape(MkRadius.Md),
                            color = verdictBg,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                Icon(
                                    imageVector = verdictIcon,
                                    contentDescription = null,
                                    modifier = Modifier.size(20.dp),
                                    tint = verdictIconColor,
                                )
                                Text(
                                    text = detail.completenessNote.ifBlank { "已完成书籍完整性核验" },
                                    color = verdictFg,
                                    style = MaterialTheme.typography.bodySmall,
                                    fontWeight = FontWeight.Medium,
                                )
                            }
                        }

                        if (detail.existingRevision > 0) {
                            Surface(
                                shape = RoundedCornerShape(MkRadius.Sm),
                                color = MaterialTheme.colorScheme.secondaryContainer,
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Row(
                                    modifier = Modifier.padding(horizontal = 12.dp, vertical = 9.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    Icon(
                                        imageVector = MkIcons.Cloud,
                                        contentDescription = null,
                                        modifier = Modifier.size(16.dp),
                                        tint = MaterialTheme.colorScheme.secondary,
                                    )
                                    Text(
                                        text = "云书库已有旧版（r${detail.existingRevision} | ${detail.existingChapters} 章），确认导入将保留进度并升级全本",
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSecondaryContainer,
                                    )
                                }
                            }
                        }

                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DetailMetricBox(
                                label = if (detail.exactSize) "精确大小" else "预估大小",
                                value = detail.sizeLabel.ifBlank { formatBytesCompact(detail.sizeBytes) },
                                modifier = Modifier.weight(1f),
                            )
                            DetailMetricBox(
                                label = "连载状态",
                                value = detail.status.ifBlank { "未知" },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            DetailMetricBox(
                                label = "可导入章数",
                                value = if (detail.chapterCount > 0) {
                                    "${detail.importableChapters} / ${detail.chapterCount} 章"
                                } else {
                                    "整本自动分章"
                                },
                                modifier = Modifier.weight(1f),
                            )
                            DetailMetricBox(
                                label = "约计字数",
                                value = formatWordCount(detail.wordCount),
                                modifier = Modifier.weight(1f),
                            )
                        }

                        if (detail.firstChapter.isNotBlank() || detail.latestChapter.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(MkRadius.Md),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                    Text(
                                        text = "目录首尾章查验",
                                        style = MaterialTheme.typography.labelLarge,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                    if (detail.firstChapter.isNotBlank()) {
                                        Text(
                                            text = "首章：${detail.firstChapter}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        )
                                    }
                                    if (detail.latestChapter.isNotBlank()) {
                                        Text(
                                            text = "尾章：${detail.latestChapter}",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.primary,
                                            fontWeight = FontWeight.Medium,
                                        )
                                    }
                                    if (detail.previewHead.isNotEmpty()) {
                                        Text(
                                            text = "开头：${detail.previewHead.joinToString(" / ")}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MkTheme.extended.onSurfaceMuted,
                                        )
                                    }
                                    if (detail.previewTail.isNotEmpty()) {
                                        Text(
                                            text = "结尾：${detail.previewTail.joinToString(" / ")}",
                                            style = MaterialTheme.typography.labelSmall,
                                            color = MkTheme.extended.onSurfaceMuted,
                                        )
                                    }
                                }
                            }
                        }

                        if (detail.description.isNotBlank()) {
                            Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                                Text(
                                    text = "内容简介",
                                    style = MaterialTheme.typography.labelLarge,
                                    fontWeight = FontWeight.SemiBold,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = detail.description,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }

                        if (detail.sampleText.isNotBlank()) {
                            Surface(
                                shape = RoundedCornerShape(MkRadius.Md),
                                color = MaterialTheme.colorScheme.surfaceContainerLow,
                                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                                modifier = Modifier.fillMaxWidth(),
                            ) {
                                Column(Modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(
                                        text = "第一章正文试读",
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        color = MaterialTheme.colorScheme.secondary,
                                    )
                                    Text(
                                        text = "${detail.sampleText}…",
                                        style = MaterialTheme.typography.bodySmall.copy(
                                            fontFamily = FontFamily.Serif,
                                            lineHeight = 22.sp,
                                        ),
                                        color = MaterialTheme.colorScheme.onSurface,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Surface(
                    onClick = onDismiss,
                    shape = RoundedCornerShape(MkRadius.Full),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                    modifier = Modifier
                        .weight(0.75f)
                        .height(44.dp),
                ) {
                    Box(contentAlignment = Alignment.Center) {
                        Text(
                            text = "取消",
                            style = MaterialTheme.typography.labelLarge,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                Button(
                    onClick = onConfirmImport,
                    enabled = !loading,
                    shape = RoundedCornerShape(MkRadius.Full),
                    modifier = Modifier
                        .weight(1.4f)
                        .height(44.dp),
                ) {
                    Icon(
                        imageVector = MkIcons.SearchDownload,
                        contentDescription = null,
                        modifier = Modifier.size(17.dp),
                    )
                    Spacer(Modifier.width(6.dp))
                    Text("确认导入书库")
                }
            }
        }
    }
}

@Composable
private fun DetailMetricBox(label: String, value: String, modifier: Modifier = Modifier) {
    Surface(
        shape = RoundedCornerShape(MkRadius.Sm),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = modifier,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MkTheme.extended.onSurfaceMuted,
            )
            Text(
                text = value,
                style = MaterialTheme.typography.titleSmall.merge(MkTheme.tabularNumbers),
                fontWeight = FontWeight.SemiBold,
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

private fun formatBytesCompact(bytes: Long): String {
    if (bytes <= 0L) return "未知"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "约 ${"%.1f".format(kb)} KB"
    val mb = kb / 1024.0
    return "约 ${"%.2f".format(mb)} MB"
}

private fun formatWordCount(words: Long): String {
    if (words <= 0L) return "未知"
    return if (words >= 10_000L) "约 ${"%.1f".format(words / 10_000.0)} 万字" else "约 $words 字"
}

private fun formatExactBytes(bytes: Long): String {
    if (bytes <= 0L) return ""
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${"%.1f".format(kb)} KB"
    val mb = kb / 1024.0
    return "${"%.2f".format(mb)} MB"
}

private val LOG_TIME_FORMATTER: DateTimeFormatter = DateTimeFormatter.ofPattern("MM-dd HH:mm:ss")

private fun formatIsoTime(iso: String): String {
    if (iso.isBlank()) return ""
    return runCatching {
        Instant.parse(iso).atZone(ZoneId.systemDefault()).format(LOG_TIME_FORMATTER)
    }.getOrElse { iso.take(19).replace('T', ' ') }
}

@Composable
private fun ImportJobCard(
    job: OnlineImportJob,
    syncingBook: Boolean,
    localBookId: String?,
    syncedTitle: String?,
    openingBook: Boolean,
    onOpenBook: (String) -> Unit,
    onOpenCatalogBook: (String) -> Unit,
    onRetry: (() -> Unit)?,
    onShowLogs: () -> Unit,
    onDismiss: (() -> Unit)?,
) {
    val containerColor = when {
        job.isFailed -> MaterialTheme.colorScheme.errorContainer
        job.isDone && !syncingBook -> MkTheme.extended.successContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val contentColor = when {
        job.isFailed -> MaterialTheme.colorScheme.onErrorContainer
        job.isDone && !syncingBook -> MkTheme.extended.onSuccessContainer
        else -> MaterialTheme.colorScheme.onPrimaryContainer
    }
    val borderColor = when {
        job.isFailed -> MaterialTheme.colorScheme.error.copy(alpha = 0.35f)
        else -> MaterialTheme.colorScheme.primary.copy(alpha = 0.25f)
    }
    Surface(
        shape = RoundedCornerShape(MkRadius.Md),
        color = containerColor,
        contentColor = contentColor,
        border = BorderStroke(1.dp, borderColor),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.weight(1f),
                ) {
                    if (job.isDone && !syncingBook) {
                        Icon(
                            imageVector = MkIcons.SearchDownloadDone,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MkTheme.extended.success,
                        )
                    } else if (job.isFailed) {
                        Icon(
                            imageVector = MkIcons.SearchInfoCircle,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                    Text(
                        text = job.title.ifBlank { "后台导入任务" },
                        style = MaterialTheme.typography.titleSmall,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Text(
                        text = when {
                            syncingBook -> "同步中…"
                            job.isDone -> "下载成功"
                            job.isFailed -> "下载失败"
                            else -> "${(job.progress * 100).toInt()}%"
                        },
                        style = MaterialTheme.typography.labelMedium.merge(MkTheme.tabularNumbers),
                        fontWeight = FontWeight.SemiBold,
                    )
                    if (onDismiss != null) {
                        IconButton(onClick = onDismiss, modifier = Modifier.size(26.dp)) {
                            Icon(
                                imageVector = MkIcons.NavClose,
                                contentDescription = "收起",
                                modifier = Modifier.size(15.dp),
                            )
                        }
                    }
                }
            }
            val metaLine = buildList {
                if (job.sourceLabel.isNotBlank()) add(job.sourceLabel)
                if (job.isDone && job.chapterCount > 0) add("${job.chapterCount} 章")
                if (job.isDone && job.packageSize > 0L) add(formatExactBytes(job.packageSize))
                val ts = formatIsoTime(job.displayTimeIso)
                if (ts.isNotBlank()) add(ts)
            }.joinToString(" | ")
            if (metaLine.isNotBlank()) {
                Text(
                    text = metaLine,
                    style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                )
            }
            if (job.isActive || syncingBook) {
                if (syncingBook || job.progress <= 0f) {
                    LinearProgressIndicator(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.7f),
                    )
                } else {
                    LinearProgressIndicator(
                        progress = { job.progress },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(4.dp),
                        color = MaterialTheme.colorScheme.primary,
                        trackColor = MaterialTheme.colorScheme.surfaceContainerLowest.copy(alpha = 0.7f),
                        strokeCap = StrokeCap.Round,
                        gapSize = 0.dp,
                        drawStopIndicator = {},
                    )
                }
            }
            Text(
                text = when {
                    syncingBook -> "服务端打包完成，正在同步《${syncedTitle ?: job.title}》到手机书架…"
                    job.isDone && localBookId != null -> job.message.ifBlank { "已自动导入书库并同步到手机（${job.chapterCount} 章），现在即可阅读" }
                    else -> job.message
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (job.isFailed && job.errorDetail.isNotBlank() && !job.message.contains(job.errorDetail)) {
                Text(
                    text = "详情：${job.errorDetail}",
                    style = MaterialTheme.typography.labelSmall,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (job.isDone && !syncingBook) {
                    when {
                        localBookId != null -> {
                            Button(
                                onClick = { onOpenBook(localBookId) },
                                shape = RoundedCornerShape(MkRadius.Full),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            ) {
                                Icon(MkIcons.LibraryBookOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                                Spacer(Modifier.width(6.dp))
                                Text("立即阅读")
                            }
                        }
                        job.bookId != null -> {
                            Button(
                                onClick = { onOpenCatalogBook(job.bookId) },
                                enabled = !openingBook,
                                shape = RoundedCornerShape(MkRadius.Full),
                                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                            ) {
                                Text(if (openingBook) "正在同步…" else "同步并阅读")
                            }
                        }
                    }
                }
                if (onRetry != null) {
                    Button(
                        onClick = onRetry,
                        shape = RoundedCornerShape(MkRadius.Full),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.error,
                            contentColor = MaterialTheme.colorScheme.onError,
                        ),
                        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 6.dp),
                    ) {
                        Icon(MkIcons.SearchRetry, contentDescription = null, modifier = Modifier.size(15.dp))
                        Spacer(Modifier.width(5.dp))
                        Text("重试下载")
                    }
                }
                TextButton(onClick = onShowLogs) {
                    Text("全部下载日志")
                }
            }
        }
    }
}

@Composable
private fun RecentLogsPreviewCard(
    jobs: List<OnlineImportJob>,
    totalCount: Int,
    openingBookId: String?,
    onShowAll: () -> Unit,
    onOpenCatalogBook: (String) -> Unit,
    onRetry: (OnlineImportJob) -> Unit,
) {
    MkPaperCard(
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val okCnt = jobs.count { it.isDone }
            val failCnt = jobs.count { it.isFailed }
            Column(Modifier.weight(1f)) {
                Text("最近下载与导入日志", style = MaterialTheme.typography.titleSmall)
                Text(
                    text = "服务端持久保存（本页成功 $okCnt | 失败 $failCnt）",
                    style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            TextButton(onClick = onShowAll) {
                Text("查看全部 ($totalCount)")
            }
        }
        Spacer(Modifier.height(6.dp))
        jobs.forEachIndexed { index, job ->
            if (index > 0) {
                HorizontalDivider(
                    modifier = Modifier.padding(vertical = 8.dp),
                    color = MaterialTheme.colorScheme.outlineVariant,
                )
            }
            DownloadLogRow(
                job = job,
                opening = openingBookId == job.bookId,
                onOpenCatalogBook = onOpenCatalogBook,
                onRetry = onRetry,
            )
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun DownloadLogsSheet(
    jobs: List<OnlineImportJob>,
    loading: Boolean,
    openingBookId: String?,
    onDismiss: () -> Unit,
    onRefresh: () -> Unit,
    onClearFinished: () -> Unit,
    onOpenCatalogBook: (String) -> Unit,
    onRetry: (OnlineImportJob) -> Unit,
) {
    val sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)
    val okCnt = jobs.count { it.isDone }
    val failCnt = jobs.count { it.isFailed }
    val activeCnt = jobs.count { it.isActive }
    ModalBottomSheet(
        onDismissRequest = onDismiss,
        sheetState = sheetState,
        shape = RoundedCornerShape(topStart = MkRadius.Xl, topEnd = MkRadius.Xl),
        containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding()
                .padding(horizontal = 18.dp)
                .padding(bottom = 16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "下载与导入日志 (${jobs.size})",
                        style = MaterialTheme.typography.titleLarge,
                    )
                    Text(
                        text = if (jobs.isEmpty()) {
                            "暂无服务端记录"
                        } else {
                            "成功 $okCnt | 失败 $failCnt" + if (activeCnt > 0) " | 进行中 $activeCnt" else ""
                        },
                        style = MaterialTheme.typography.bodySmall.merge(MkTheme.tabularNumbers),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    Surface(
                        onClick = onRefresh,
                        enabled = !loading,
                        shape = RoundedCornerShape(MkRadius.Full),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = MkIcons.NavRefresh,
                                contentDescription = "刷新日志",
                                modifier = Modifier.size(14.dp),
                                tint = MaterialTheme.colorScheme.onSurface,
                            )
                            Text("刷新", style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    if (okCnt + failCnt > 0) {
                        Surface(
                            onClick = onClearFinished,
                            enabled = !loading,
                            shape = RoundedCornerShape(MkRadius.Full),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Text(
                                text = "清空已结束",
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(horizontal = 11.dp, vertical = 6.dp),
                            )
                        }
                    }
                }
            }

            if (loading && jobs.isEmpty()) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 24.dp),
                    horizontalArrangement = Arrangement.Center,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator(
                        modifier = Modifier.size(20.dp),
                        strokeWidth = 2.dp,
                        color = MaterialTheme.colorScheme.primary,
                    )
                    Text("正在加载服务端日志…", modifier = Modifier.padding(start = 10.dp))
                }
            } else if (jobs.isEmpty()) {
                Text(
                    text = "还没有全网下载导入记录。搜索书籍并点击导入后，这里会持久记录每次下载是否成功、章数体积或具体失败原因。",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(vertical = 20.dp),
                )
            } else {
                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    items(jobs, key = { it.id }) { job ->
                        Surface(
                            shape = RoundedCornerShape(MkRadius.Md),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            border = BorderStroke(
                                1.dp,
                                if (job.isFailed) MaterialTheme.colorScheme.error.copy(alpha = 0.55f)
                                else MaterialTheme.colorScheme.outlineVariant,
                            ),
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            DownloadLogRow(
                                job = job,
                                opening = openingBookId == job.bookId,
                                onOpenCatalogBook = onOpenCatalogBook,
                                onRetry = onRetry,
                                modifier = Modifier.padding(12.dp),
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun DownloadLogRow(
    job: OnlineImportJob,
    opening: Boolean,
    onOpenCatalogBook: (String) -> Unit,
    onRetry: (OnlineImportJob) -> Unit,
    modifier: Modifier = Modifier,
) {
    val badgeBg = when {
        job.isDone -> MkTheme.extended.successContainer
        job.isFailed -> MaterialTheme.colorScheme.errorContainer
        else -> MaterialTheme.colorScheme.primaryContainer
    }
    val badgeFg = when {
        job.isDone -> MkTheme.extended.success
        job.isFailed -> MaterialTheme.colorScheme.error
        else -> MaterialTheme.colorScheme.primary
    }
    val badgeText = when {
        job.isDone -> "下载成功"
        job.isFailed -> "下载失败"
        else -> "下载中 ${(job.progress * 100).toInt()}%"
    }

    Column(
        modifier = modifier.fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MkTonalBadge(
                text = badgeText,
                containerColor = badgeBg,
                contentColor = badgeFg,
            )
            Text(
                text = job.title.ifBlank { "未命名任务" },
                style = MaterialTheme.typography.titleSmall.merge(MkTheme.literaryTitle),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            val ts = formatIsoTime(job.displayTimeIso)
            if (ts.isNotBlank()) {
                Text(
                    text = ts,
                    style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                    color = MkTheme.extended.onSurfaceMuted,
                )
            }
        }
        val meta = buildList {
            if (job.sourceLabel.isNotBlank()) add(job.sourceLabel)
            if (job.author.isNotBlank()) add(job.author)
            if (job.isDone && job.chapterCount > 0) add("${job.chapterCount} 章")
            if (job.isDone && job.packageSize > 0L) add(formatExactBytes(job.packageSize))
        }.joinToString(" | ")
        if (meta.isNotBlank()) {
            Text(
                text = meta,
                style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (job.message.isNotBlank()) {
            Text(
                text = job.message,
                style = MaterialTheme.typography.bodySmall,
                color = if (job.isFailed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        if (job.isFailed && job.errorDetail.isNotBlank() && !job.message.contains(job.errorDetail)) {
            Text(
                text = "详情：${job.errorDetail}",
                style = MaterialTheme.typography.labelSmall,
                color = MkTheme.extended.onSurfaceMuted,
            )
        }
        if ((job.isDone && !job.bookId.isNullOrBlank()) || (job.isFailed && job.url.isNotBlank())) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (job.isDone && !job.bookId.isNullOrBlank()) {
                    Surface(
                        onClick = { onOpenCatalogBook(job.bookId) },
                        enabled = !opening,
                        shape = RoundedCornerShape(MkRadius.Full),
                        color = MaterialTheme.colorScheme.primaryContainer,
                    ) {
                        Text(
                            text = if (opening) "同步中…" else "立即阅读",
                            style = MaterialTheme.typography.labelMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
                        )
                    }
                }
                if (job.isFailed && job.url.isNotBlank()) {
                    Surface(
                        onClick = { onRetry(job) },
                        shape = RoundedCornerShape(MkRadius.Full),
                        color = MaterialTheme.colorScheme.errorContainer,
                    ) {
                        Row(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Icon(
                                imageVector = MkIcons.SearchRetry,
                                contentDescription = null,
                                modifier = Modifier.size(13.dp),
                                tint = MaterialTheme.colorScheme.error,
                            )
                            Text(
                                text = "重试下载",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.SemiBold,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SearchResultCard(
    item: OnlineSearchResult,
    busy: Boolean,
    onInspect: () -> Unit,
    onImport: () -> Unit,
) {
    val speedBadge = remember(item.source, item.sourceLabel) {
        val key = "${item.source} ${item.sourceLabel}".lowercase()
        when {
            "txt520" in key || "直下" in key -> Triple("整本直下", true, false)
            "quanben" in key || "全本" in key -> Triple("极速抓章", true, false)
            "piaotia" in key || "飘天" in key || "wenku" in key || "sf" in key -> Triple("分章抓取", false, true)
            else -> null
        }
    }

    MkPaperCard(
        onClick = onInspect,
        modifier = Modifier.fillMaxWidth(),
        contentPadding = PaddingValues(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Text(
                text = item.title,
                style = MaterialTheme.typography.titleMedium.merge(MkTheme.literaryTitle),
                color = MaterialTheme.colorScheme.onSurface,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f),
            )
            if (speedBadge != null) {
                val (label, fast, caution) = speedBadge
                MkTonalBadge(
                    text = label,
                    containerColor = when {
                        fast -> MkTheme.extended.successContainer
                        caution -> MkTheme.extended.warningContainer
                        else -> MaterialTheme.colorScheme.surfaceContainer
                    },
                    contentColor = when {
                        fast -> MkTheme.extended.success
                        caution -> MkTheme.extended.warning
                        else -> MaterialTheme.colorScheme.onSurfaceVariant
                    },
                )
            }
        }
        Spacer(Modifier.height(6.dp))
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            MkTonalBadge(
                text = item.sourceLabel,
                containerColor = MaterialTheme.colorScheme.primaryContainer,
                contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
            )
            val meta = buildList {
                if (item.author.isNotBlank()) add(item.author)
                if (item.extra.isNotBlank()) add(item.extra)
            }.joinToString(" | ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (item.description.isNotBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(
                text = item.description,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            OutlinedButton(
                onClick = onInspect,
                shape = RoundedCornerShape(MkRadius.Full),
                border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp),
            ) {
                Icon(
                    imageVector = MkIcons.SearchInfoCircle,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                    tint = MaterialTheme.colorScheme.onSurface,
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = "查看详情 / 大小",
                    style = MaterialTheme.typography.labelMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    maxLines = 1,
                )
            }
            Button(
                onClick = onImport,
                enabled = !busy,
                shape = RoundedCornerShape(MkRadius.Full),
                contentPadding = PaddingValues(horizontal = 12.dp, vertical = 0.dp),
                modifier = Modifier
                    .weight(1f)
                    .height(38.dp),
            ) {
                Icon(
                    imageVector = MkIcons.SearchDownload,
                    contentDescription = null,
                    modifier = Modifier.size(15.dp),
                )
                Spacer(Modifier.width(5.dp))
                Text(
                    text = if (busy) "导入中…" else "导入书库",
                    style = MaterialTheme.typography.labelMedium,
                    maxLines = 1,
                )
            }
        }
    }
}
