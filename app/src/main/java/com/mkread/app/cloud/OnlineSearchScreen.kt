package com.mkread.app.cloud

import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.CheckCircle
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.Close
import androidx.compose.material.icons.outlined.Search
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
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
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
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
    var autoImport by rememberSaveable { mutableStateOf(true) }
    var selectedSourceId by rememberSaveable { mutableStateOf("") }
    var sources by remember { mutableStateOf<List<NovelSourceInfo>>(emptyList()) }
    var searching by remember { mutableStateOf(false) }
    var searchResponse by remember { mutableStateOf<OnlineSearchResponse?>(null) }
    var errorMessage by remember { mutableStateOf<String?>(null) }
    var activeJob by remember { mutableStateOf<OnlineImportJob?>(null) }
    var syncingBook by remember { mutableStateOf(false) }
    var syncedLocalBookId by remember { mutableStateOf<String?>(null) }
    var syncedTitle by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(library) {
        signedIn = library.auth.session != null
        if (signedIn) {
            runCatching { client.sources() }.onSuccess { sources = it }
            runCatching { client.recentJobs() }.onSuccess { jobs ->
                jobs.firstOrNull { it.isActive }?.let { activeJob = it }
            }
        }
    }

    // Poll active server-side download/packaging job and auto-sync into phone shelf when done.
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

    fun startImport(item: OnlineSearchResult) {
        errorMessage = null
        syncedLocalBookId = null
        syncedTitle = null
        scope.launch {
            try {
                activeJob = client.startImport(item)
            } catch (err: Exception) {
                errorMessage = err.message ?: "启动导入失败"
            }
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("全网搜书") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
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
                    .padding(24.dp),
                verticalArrangement = Arrangement.Center,
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                Text("请先登录云端书库", style = MaterialTheme.typography.titleMedium)
                Spacer(Modifier.height(8.dp))
                Text(
                    "全网搜书由你的专属服务器负责检索、抓取与打包，并自动同步到手机书架。",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Spacer(Modifier.height(16.dp))
                Button(onClick = onOpenCloud) { Text("前往登录云端书库") }
            }
            return@Scaffold
        }

        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding),
            contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            item(key = "search-box") {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = query,
                            onValueChange = { query = it },
                            placeholder = { Text("输入小说书名或作者…") },
                            singleLine = true,
                            trailingIcon = {
                                if (query.isNotEmpty()) {
                                    IconButton(onClick = { query = "" }) {
                                        Icon(Icons.Outlined.Close, contentDescription = "清空")
                                    }
                                }
                            },
                            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                            keyboardActions = KeyboardActions(onSearch = { executeSearch() }),
                            modifier = Modifier.weight(1f),
                        )
                        Button(
                            onClick = ::executeSearch,
                            enabled = query.isNotBlank() && !searching,
                        ) {
                            if (searching) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(18.dp),
                                    strokeWidth = 2.dp,
                                )
                            } else {
                                Icon(Icons.Outlined.Search, contentDescription = null, modifier = Modifier.size(18.dp))
                                Text("搜书", modifier = Modifier.padding(start = 4.dp))
                            }
                        }
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text("找到后自动导入书库", style = MaterialTheme.typography.bodyMedium)
                            Text(
                                "服务端找到匹配小说后立即后台下载并同步到书架，可随时返回继续看书",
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
                            FilterChip(
                                selected = selectedSourceId.isEmpty(),
                                onClick = { selectedSourceId = "" },
                                label = { Text("全部书源 (${sources.size})") },
                            )
                            sources.forEach { src ->
                                FilterChip(
                                    selected = selectedSourceId == src.id,
                                    onClick = { selectedSourceId = src.id },
                                    label = { Text(src.label) },
                                )
                            }
                        }
                    }
                }
            }

            if (errorMessage != null) {
                item(key = "error-card") {
                    Card(
                        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.errorContainer),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Text(
                            text = errorMessage.orEmpty(),
                            color = MaterialTheme.colorScheme.onErrorContainer,
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.padding(14.dp),
                        )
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
                        onOpenBook = onOpenBook,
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
                            "共找到 ${resp.results.size} 条结果（$statLine）"
                        } else {
                            "全网未找到《${resp.query}》（$statLine）"
                        },
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }

                if (!resp.found) {
                    item(key = "not-found") {
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(18.dp),
                                verticalArrangement = Arrangement.spacedBy(6.dp),
                            ) {
                                Text("没有找到《${resp.query}》", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    "已检索全部可用书源，暂未匹配到该小说。建议缩短书名关键词、去掉副标题或尝试搜索作者名。",
                                    style = MaterialTheme.typography.bodyMedium,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }
                } else {
                    items(resp.results, key = { "${it.source}:${it.url}" }) { item ->
                        SearchResultCard(
                            item = item,
                            busy = activeJob?.isActive == true && activeJob?.title == item.title && activeJob?.source == item.source,
                            onImport = { startImport(item) },
                        )
                    }
                }
            } else if (!searching && activeJob == null) {
                item(key = "hint") {
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(16.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Text("支持的内置书源", style = MaterialTheme.typography.titleSmall)
                            Text(
                                "1. TXT520 整本直下（支持 1-3 秒极速下载全本）\n" +
                                    "2. 飘天文学（热门连载与完结中文网文，含封面）\n" +
                                    "3. 全本小说网（经典完结长篇小说）\n" +
                                    "4. SF 轻小说 / 轻之文库（二次元与轻小说，含封面分卷）",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ImportJobCard(
    job: OnlineImportJob,
    syncingBook: Boolean,
    localBookId: String?,
    syncedTitle: String?,
    onOpenBook: (String) -> Unit,
) {
    val containerColor = when {
        job.isFailed -> MaterialTheme.colorScheme.errorContainer
        job.isDone && !syncingBook -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.secondaryContainer
    }
    Card(
        colors = CardDefaults.cardColors(containerColor = containerColor),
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
                Text(
                    text = job.title.ifBlank { "后台导入任务" },
                    style = MaterialTheme.typography.titleSmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Text(
                    text = when {
                        syncingBook -> "同步到手机…"
                        job.isDone -> "已入库"
                        job.isFailed -> "失败"
                        else -> "${(job.progress * 100).toInt()}%"
                    },
                    style = MaterialTheme.typography.labelMedium,
                )
            }
            if (job.isActive || syncingBook) {
                if (syncingBook || job.progress <= 0f) {
                    LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                } else {
                    LinearProgressIndicator(
                        progress = { job.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
            }
            Text(
                text = when {
                    syncingBook -> "服务端打包完成，正在同步《${syncedTitle ?: job.title}》到手机书架…"
                    job.isDone && localBookId != null -> "已自动导入书库并同步到手机（${job.chapterCount} 章），现在即可阅读"
                    else -> job.message
                },
                style = MaterialTheme.typography.bodySmall,
            )
            if (job.isDone && !syncingBook && localBookId != null) {
                Button(onClick = { onOpenBook(localBookId) }) {
                    Icon(Icons.Outlined.CheckCircle, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text("立即阅读", modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}

@Composable
private fun SearchResultCard(
    item: OnlineSearchResult,
    busy: Boolean,
    onImport: () -> Unit,
) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Text(
                    text = item.title,
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                SuggestionChip(
                    onClick = {},
                    label = { Text(item.sourceLabel, style = MaterialTheme.typography.labelSmall) },
                )
            }
            val meta = buildList {
                if (item.author.isNotBlank()) add("作者：${item.author}")
                if (item.extra.isNotBlank()) add(item.extra)
            }.joinToString(" | ")
            if (meta.isNotBlank()) {
                Text(
                    text = meta,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (item.description.isNotBlank()) {
                Text(
                    text = item.description,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 3,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.End,
            ) {
                OutlinedButton(onClick = onImport, enabled = !busy) {
                    Icon(Icons.Outlined.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                    Text(if (busy) "导入中…" else "导入书库", modifier = Modifier.padding(start = 6.dp))
                }
            }
        }
    }
}
