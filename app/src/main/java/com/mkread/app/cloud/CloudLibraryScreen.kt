package com.mkread.app.cloud

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DeleteOutline
import androidx.compose.material.icons.outlined.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mkread.app.BuildConfig
import java.text.DateFormat
import java.util.Date
import kotlinx.coroutines.launch
import org.json.JSONObject

private data class AccelCandidateUi(
    val id: String,
    val label: String,
    val ok: Boolean,
    val rttMs: Long,
)

private data class AccelStatusUi(
    val supported: Boolean = false,
    val enabled: Boolean = false,
    val running: Boolean = false,
    val strategy: String = "fastest",
    val activeLabel: String = "",
    val activeSource: String = "",
    val activeRttMs: Long = -1L,
    val failoverCount: Int = 0,
    val lastSwitchReason: String = "",
    val error: String = "",
    val candidates: List<AccelCandidateUi> = emptyList(),
)

private fun parseAccelStatus(raw: String): AccelStatusUi {
    return runCatching {
        val obj = JSONObject(raw)
        val arr = obj.optJSONArray("candidates")
        val list = buildList {
            if (arr != null) {
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    add(
                        AccelCandidateUi(
                            id = item.optString("id"),
                            label = item.optString("label"),
                            ok = item.optBoolean("ok", false),
                            rttMs = item.optLong("rtt_ms", -1L),
                        ),
                    )
                }
            }
        }
        AccelStatusUi(
            supported = obj.optBoolean("supported", false),
            enabled = obj.optBoolean("enabled", false),
            running = obj.optBoolean("running", false),
            strategy = obj.optString("strategy", "fastest"),
            activeLabel = obj.optString("active_label", ""),
            activeSource = obj.optString("active_source", ""),
            activeRttMs = obj.optLong("active_rtt_ms", -1L),
            failoverCount = obj.optInt("failover_count", 0),
            lastSwitchReason = obj.optString("last_switch_reason", ""),
            error = obj.optString("error", ""),
            candidates = list,
        )
    }.getOrElse { AccelStatusUi() }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CloudLibraryScreen(
    library: CloudLibrary,
    proxyAccel: ProxyAccelManager? = null,
    onOpenBook: ((String) -> Unit)? = null,
    onBack: () -> Unit,
) {
    val scope = rememberCoroutineScope()
    val status by library.status.collectAsState()
    var session by remember { mutableStateOf(library.auth.session) }
    var serverUrl by remember { mutableStateOf(BuildConfig.CLOUD_SERVER_URL) }
    var email by remember { mutableStateOf("admin@sub2api.local") }
    var password by remember { mutableStateOf("") }
    var lastSynced by remember { mutableStateOf<Long?>(null) }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    var messageIsError by remember { mutableStateOf(true) }
    var remoteBooks by remember { mutableStateOf<List<CloudCatalogBook>>(emptyList()) }
    var booksLoading by remember { mutableStateOf(false) }
    var booksError by remember { mutableStateOf<String?>(null) }
    var bookFilter by remember { mutableStateOf("") }
    var deleteCandidate by remember { mutableStateOf<CloudCatalogBook?>(null) }
    var deleteLocalToo by remember { mutableStateOf(true) }
    var deletingBookId by remember { mutableStateOf<String?>(null) }
    var accelUi by remember(proxyAccel) {
        mutableStateOf(proxyAccel?.let { parseAccelStatus(it.statusJson) } ?: AccelStatusUi())
    }

    suspend fun reloadRemoteBooks() {
        if (library.auth.session == null) {
            remoteBooks = emptyList()
            booksError = null
            return
        }
        booksLoading = true
        booksError = null
        runCatching { library.listRemoteBooks() }
            .onSuccess { remoteBooks = it }
            .onFailure { err ->
                if ((err as? CloudHttpException)?.status == 401) {
                    session = library.auth.session
                }
                booksError = err.message ?: "读取云端书目失败"
            }
        booksLoading = false
    }

    DisposableEffect(proxyAccel) {
        if (proxyAccel == null) {
            onDispose { }
        } else {
            val listener = ProxyAccelManager.StatusListener { json ->
                accelUi = parseAccelStatus(json)
            }
            proxyAccel.addListener(listener)
            onDispose { proxyAccel.removeListener(listener) }
        }
    }

    LaunchedEffect(library) {
        val settings = library.refreshSettings()
        serverUrl = settings.serverUrl
        lastSynced = library.lastSyncedAt()
        reloadRemoteBooks()
    }
    LaunchedEffect(status.lastSyncedAt) {
        status.lastSyncedAt?.let {
            lastSynced = it
            reloadRemoteBooks()
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("云端书库") },
                navigationIcon = {
                    IconButton(onClick = onBack) {
                        Icon(Icons.AutoMirrored.Outlined.ArrowBack, contentDescription = "返回")
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .verticalScroll(rememberScrollState())
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Sub2API 统一个人账号", style = MaterialTheme.typography.titleMedium)
                    val current = session
                    if (current != null) {
                        Text("已登录：${current.displayName ?: current.subject}")
                        Text(
                            "设备令牌已加密保存在系统密钥库中，活跃使用自动续期 180 天，重启手机免重登。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedButton(onClick = {
                            scope.launch {
                                library.auth.signOut()
                                session = null
                                remoteBooks = emptyList()
                                booksError = null
                                messageIsError = false
                                message = "已退出当前账号"
                            }
                        }) { Text("退出登录") }
                    } else {
                        Text(
                            "使用你的 Sub2API 管理员账号密码登录一次，即可自动同步云书库里上传的小说（仅限站长本人私有）。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        OutlinedTextField(
                            value = email,
                            onValueChange = { email = it },
                            label = { Text("管理员邮箱") },
                            singleLine = true,
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        OutlinedTextField(
                            value = password,
                            onValueChange = { password = it },
                            label = { Text("登录密码") },
                            singleLine = true,
                            visualTransformation = PasswordVisualTransformation(),
                            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Button(
                            enabled = !busy && email.isNotBlank() && password.isNotEmpty(),
                            onClick = {
                                busy = true
                                message = null
                                scope.launch {
                                    library.saveSettings(serverUrl)
                                    session = runCatching { library.auth.signInWithPassword(email, password) }
                                        .onFailure {
                                            messageIsError = true
                                            message = "登录失败：${it.message}"
                                        }
                                        .onSuccess { password = "" }
                                        .getOrNull()
                                    busy = false
                                    if (session != null) {
                                        library.requestSyncNow()
                                        reloadRemoteBooks()
                                        if (proxyAccel?.isEnabled == true) {
                                            proxyAccel.refreshPoolAndProbe()
                                        }
                                    }
                                }
                            },
                            modifier = Modifier.fillMaxWidth(),
                        ) { Text(if (busy) "登录中…" else "登录并同步云书库") }
                    }
                }
            }

            if (proxyAccel != null) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("⚡ 智能代理加速", style = MaterialTheme.typography.titleMedium)
                                Text(
                                    text = if (accelUi.running) {
                                        val rtt = if (accelUi.activeRttMs > 0) " (${accelUi.activeRttMs}ms)" else ""
                                        val strat = if (accelUi.strategy == "priority") "优先级优先" else "最快节点优先"
                                        "当前节点：${accelUi.activeLabel.ifBlank { "测速中" }}$rtt | $strat"
                                    } else if (accelUi.enabled) {
                                        "正在启动加速通道并自动测速优选…"
                                    } else {
                                        "已关闭（默认走手机直连）"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            Switch(
                                checked = accelUi.enabled,
                                onCheckedChange = { enabled -> proxyAccel.setEnabled(enabled) },
                            )
                        }
                        Text(
                            "开启后将自动使用 Sub2API 代理管理平台配置的加速池，同时加速云端书库同步、大体积书籍/语音包下载与应用内更新；节点不稳定时秒级自动切备用，高质量节点恢复稳定后自动切回。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                        if (accelUi.lastSwitchReason.isNotBlank()) {
                            Text(
                                "最近切换：${accelUi.lastSwitchReason}",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.primary,
                            )
                        }
                        if (accelUi.error.isNotBlank()) {
                            Text(
                                accelUi.error,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.error,
                            )
                        }
                        if (accelUi.candidates.isNotEmpty()) {
                            FlowRow(
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                accelUi.candidates.forEach { cand ->
                                    val rttText = if (cand.ok && cand.rttMs > 0) "${cand.rttMs}ms" else "不可达"
                                    AssistChip(
                                        onClick = {},
                                        label = { Text("${cand.label} ($rttText)") },
                                    )
                                }
                            }
                        }
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            OutlinedButton(
                                enabled = session != null,
                                onClick = { proxyAccel.refreshPoolAndProbe() },
                            ) { Text("同步代理池并测速") }
                        }
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("同步", style = MaterialTheme.typography.titleMedium)
                    if (status.running) LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        text = status.message ?: lastSynced?.let {
                            "上次同步：${DateFormat.getDateTimeInstance().format(Date(it))}"
                        } ?: "还没有同步过",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    Text(
                        "联网时每 6 小时自动同步一次，在 Sub2API 网页上传的小说会自动同步到「${CloudLibrary.CLOUD_FOLDER_NAME}」书架文件夹。",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Button(
                        enabled = !status.running && session != null,
                        onClick = {
                            scope.launch {
                                runCatching { library.sync() }
                                reloadRemoteBooks()
                            }
                        },
                    ) { Text("立即同步") }
                }
            }

            if (session != null) {
                Card(Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Column(Modifier.weight(1f)) {
                                Text("云端书库书目", style = MaterialTheme.typography.titleMedium)
                                val totalBytes = remoteBooks.sumOf { it.packageSize }
                                Text(
                                    text = if (remoteBooks.isEmpty()) {
                                        if (booksLoading) "正在加载云端书目…" else "当前云端还没有书籍"
                                    } else {
                                        "共 ${remoteBooks.size} 本 | 占用 ${formatCloudSize(totalBytes)}"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                            IconButton(
                                enabled = !booksLoading && deletingBookId == null,
                                onClick = { scope.launch { reloadRemoteBooks() } },
                            ) {
                                Icon(Icons.Outlined.Refresh, contentDescription = "刷新云端书目")
                            }
                        }

                        if (remoteBooks.size >= 6) {
                            OutlinedTextField(
                                value = bookFilter,
                                onValueChange = { bookFilter = it },
                                placeholder = { Text("筛选书名或作者…") },
                                singleLine = true,
                                modifier = Modifier.fillMaxWidth(),
                            )
                        }

                        if (booksLoading && remoteBooks.isEmpty()) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                                horizontalArrangement = Arrangement.Center,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                                Text("正在拉取云端书目…", modifier = Modifier.padding(start = 10.dp))
                            }
                        } else if (booksError != null) {
                            Text(
                                text = "加载云端书目失败：$booksError",
                                color = MaterialTheme.colorScheme.error,
                                style = MaterialTheme.typography.bodySmall,
                            )
                        } else {
                            val kw = bookFilter.trim().lowercase()
                            val filtered = if (kw.isEmpty()) {
                                remoteBooks
                            } else {
                                remoteBooks.filter {
                                    it.title.lowercase().contains(kw) || it.author.lowercase().contains(kw)
                                }
                            }
                            if (filtered.isEmpty()) {
                                Text(
                                    text = if (remoteBooks.isEmpty()) {
                                        "通过「全网搜书」或网页端上传的书籍会显示在这里，支持直接管理或从云端删除。"
                                    } else {
                                        "没有匹配的云端书籍"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            } else {
                                filtered.forEachIndexed { idx, book ->
                                    if (idx > 0) HorizontalDivider()
                                    CloudCatalogBookRow(
                                        book = book,
                                        deleting = deletingBookId == book.id,
                                        onOpen = book.localBookId?.let { localId ->
                                            onOpenBook?.let { opener -> { opener(localId) } }
                                        },
                                        onDelete = {
                                            deleteLocalToo = book.localBookId != null
                                            deleteCandidate = book
                                        },
                                    )
                                }
                            }
                        }
                    }
                }
            }

            Card(Modifier.fillMaxWidth()) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("服务器", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = serverUrl,
                        onValueChange = { serverUrl = it },
                        label = { Text("云端书库地址") },
                        placeholder = { Text(BuildConfig.CLOUD_SERVER_URL) },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedButton(onClick = {
                            scope.launch {
                                library.saveSettings(serverUrl)
                                session = library.auth.session
                                messageIsError = false
                                message = "已保存服务器地址"
                                reloadRemoteBooks()
                            }
                        }) { Text("保存") }
                        OutlinedButton(onClick = {
                            serverUrl = BuildConfig.CLOUD_SERVER_URL
                            scope.launch {
                                library.saveSettings(serverUrl)
                                session = library.auth.session
                                messageIsError = false
                                message = "已重置为默认地址"
                                reloadRemoteBooks()
                            }
                        }) { Text("恢复默认") }
                    }
                }
            }

            message?.let {
                Text(
                    text = it,
                    color = if (messageIsError) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.primary,
                )
            }
        }
    }

    deleteCandidate?.let { target ->
        AlertDialog(
            onDismissRequest = { if (deletingBookId == null) deleteCandidate = null },
            title = { Text("从云端删除《${target.title}》？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text(
                        "删除后服务器上的云端书籍文件将被永久移除，不会再同步到其他设备。",
                        style = MaterialTheme.typography.bodyMedium,
                    )
                    if (target.localBookId != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clickable(enabled = deletingBookId == null) { deleteLocalToo = !deleteLocalToo },
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(
                                checked = deleteLocalToo,
                                onCheckedChange = { deleteLocalToo = it },
                                enabled = deletingBookId == null,
                            )
                            Text(
                                text = "同时移出本机书架中的副本",
                                style = MaterialTheme.typography.bodyMedium,
                            )
                        }
                    }
                }
            },
            confirmButton = {
                TextButton(
                    enabled = deletingBookId == null,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                    onClick = {
                        deletingBookId = target.id
                        val removeLocal = target.localBookId != null && deleteLocalToo
                        scope.launch {
                            runCatching { library.deleteRemoteBook(target.id, alsoRemoveLocal = removeLocal) }
                                .onSuccess { localRemoved ->
                                    remoteBooks = remoteBooks.filterNot { it.id == target.id }
                                    deleteCandidate = null
                                    messageIsError = false
                                    message = if (localRemoved) {
                                        "已从云端和本机书架删除《${target.title}》"
                                    } else {
                                        "已从云端书库删除《${target.title}》"
                                    }
                                }
                                .onFailure { err ->
                                    messageIsError = true
                                    message = "云端删除失败：${err.message ?: "请检查网络连接"}"
                                }
                            deletingBookId = null
                        }
                    },
                ) {
                    Text(if (deletingBookId == target.id) "删除中…" else "确认删除")
                }
            },
            dismissButton = {
                TextButton(
                    enabled = deletingBookId == null,
                    onClick = { deleteCandidate = null },
                ) { Text("取消") }
            },
        )
    }
}

@Composable
private fun CloudCatalogBookRow(
    book: CloudCatalogBook,
    deleting: Boolean,
    onOpen: (() -> Unit)?,
    onDelete: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = book.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val meta = buildList {
                if (book.author.isNotBlank()) add(book.author)
                add("${book.chapterCount} 章")
                if (book.packageSize > 0L) add(formatCloudSize(book.packageSize))
                add(if (book.localBookId != null) "已同步本机" else "仅在云端")
            }.joinToString(" | ")
            Text(
                text = meta,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (onOpen != null) {
            TextButton(onClick = onOpen, enabled = !deleting) {
                Text("阅读")
            }
        }
        IconButton(onClick = onDelete, enabled = !deleting) {
            if (deleting) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                Icon(
                    imageVector = Icons.Outlined.DeleteOutline,
                    contentDescription = "删除云端书籍",
                    tint = MaterialTheme.colorScheme.error,
                )
            }
        }
    }
}

private fun formatCloudSize(bytes: Long): String {
    if (bytes <= 0L) return "0 B"
    val kb = bytes / 1024.0
    if (kb < 1024.0) return "${"%.1f".format(kb)} KB"
    val mb = kb / 1024.0
    if (mb < 1024.0) return "${"%.2f".format(mb)} MB"
    return "${"%.2f".format(mb / 1024.0)} GB"
}
