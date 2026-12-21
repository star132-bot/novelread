package com.mkread.app.cloud

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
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
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.mkread.app.BuildConfig
import com.mkread.app.ui.theme.MkDangerCheckRow
import com.mkread.app.ui.theme.MkDangerDialogHeader
import com.mkread.app.ui.theme.MkIcons
import com.mkread.app.ui.theme.MkPaperCard
import com.mkread.app.ui.theme.MkPillSearchField
import com.mkread.app.ui.theme.MkRadius
import com.mkread.app.ui.theme.MkSpacing
import com.mkread.app.ui.theme.MkTheme
import com.mkread.app.ui.theme.MkTonalBadge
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
                        text = "云端书库与加速",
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
                    if (proxyAccel != null && accelUi.running) {
                        val badgeLabel = if (accelUi.activeRttMs > 0) {
                            "加速 ${accelUi.activeRttMs} ms"
                        } else {
                            "加速运行中"
                        }
                        MkTonalBadge(
                            text = badgeLabel,
                            containerColor = MkTheme.extended.successContainer,
                            contentColor = MkTheme.extended.success,
                            leadingDotColor = MkTheme.extended.success,
                            pill = true,
                            modifier = Modifier.padding(end = 14.dp),
                        )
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
                .padding(horizontal = MkSpacing.Md, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // Card 1: Account & Sync Unified Card
            MkPaperCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(MkRadius.Lg),
            ) {
                val current = session
                if (current != null) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(42.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = MkIcons.CloudUser,
                                contentDescription = null,
                                modifier = Modifier.size(20.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Column(
                            modifier = Modifier.weight(1f),
                            verticalArrangement = Arrangement.spacedBy(2.dp),
                        ) {
                            Text(
                                text = current.displayName ?: current.subject,
                                style = MaterialTheme.typography.titleSmall.copy(fontFamily = FontFamily.Monospace),
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                text = "Sub2API 个人云 | 180 天免重登生效中",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            onClick = {
                                scope.launch {
                                    library.auth.signOut()
                                    session = null
                                    remoteBooks = emptyList()
                                    booksError = null
                                    messageIsError = false
                                    message = "已退出当前账号"
                                }
                            },
                            shape = RoundedCornerShape(MkRadius.Full),
                            color = MaterialTheme.colorScheme.surfaceContainerLowest,
                            border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 10.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = MkIcons.CloudLogout,
                                    contentDescription = null,
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Text(
                                    text = "退出",
                                    style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Surface(
                        shape = RoundedCornerShape(MkRadius.Sm),
                        color = MaterialTheme.colorScheme.surfaceContainerLow,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    text = status.message ?: lastSynced?.let {
                                        "上次同步：${DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.SHORT).format(Date(it))}"
                                    } ?: "尚未同步云书库",
                                    style = MaterialTheme.typography.labelMedium.merge(MkTheme.tabularNumbers),
                                    color = MaterialTheme.colorScheme.onSurface,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f),
                                )
                                if (remoteBooks.isNotEmpty()) {
                                    Text(
                                        text = "${remoteBooks.size} 本",
                                        style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                                        color = MaterialTheme.colorScheme.primary,
                                        fontWeight = FontWeight.SemiBold,
                                    )
                                }
                            }
                            if (status.running) {
                                LinearProgressIndicator(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                )
                            } else {
                                LinearProgressIndicator(
                                    progress = { if (lastSynced != null) 1f else 0f },
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .height(4.dp),
                                    color = MaterialTheme.colorScheme.primary,
                                    trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
                                    strokeCap = StrokeCap.Round,
                                    gapSize = 0.dp,
                                    drawStopIndicator = {},
                                )
                            }
                            Text(
                                text = "联网时每 6 小时自动同步，网页端与全网搜书入库作品自动归入「${CloudLibrary.CLOUD_FOLDER_NAME}」",
                                style = MaterialTheme.typography.labelSmall,
                                color = MkTheme.extended.onSurfaceMuted,
                            )
                        }
                    }

                    Spacer(Modifier.height(12.dp))
                    Button(
                        enabled = !status.running,
                        onClick = {
                            scope.launch {
                                runCatching { library.sync() }
                                reloadRemoteBooks()
                            }
                        },
                        shape = RoundedCornerShape(MkRadius.Full),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                    ) {
                        Icon(
                            imageVector = MkIcons.CloudSync,
                            contentDescription = null,
                            modifier = Modifier.size(18.dp),
                        )
                        Spacer(Modifier.width(7.dp))
                        Text(if (status.running) "正在同步云端书库…" else "立即同步云端书库")
                    }
                } else {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Box(
                            modifier = Modifier
                                .size(38.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primaryContainer),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = MkIcons.CloudLogin,
                                contentDescription = null,
                                modifier = Modifier.size(19.dp),
                                tint = MaterialTheme.colorScheme.primary,
                            )
                        }
                        Column(Modifier.weight(1f)) {
                            Text("Sub2API 统一个人账号", style = MaterialTheme.typography.titleMedium)
                            Text(
                                text = "登录后设备令牌自动续期 180 天，重启免重登",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }
                    Spacer(Modifier.height(12.dp))
                    OutlinedTextField(
                        value = email,
                        onValueChange = { email = it },
                        label = { Text("管理员邮箱") },
                        singleLine = true,
                        shape = RoundedCornerShape(MkRadius.Sm),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(10.dp))
                    OutlinedTextField(
                        value = password,
                        onValueChange = { password = it },
                        label = { Text("登录密码") },
                        singleLine = true,
                        shape = RoundedCornerShape(MkRadius.Sm),
                        visualTransformation = PasswordVisualTransformation(),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Password),
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Spacer(Modifier.height(14.dp))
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
                        shape = RoundedCornerShape(MkRadius.Full),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(44.dp),
                    ) {
                        Text(if (busy) "登录中…" else "登录并同步云书库")
                    }
                }
            }

            // Card 2: Xray Smart Proxy Accelerator Card
            if (proxyAccel != null) {
                MkPaperCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(MkRadius.Lg),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Row(
                            modifier = Modifier.weight(1f).padding(end = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Icon(
                                imageVector = MkIcons.CloudProxyRadar,
                                contentDescription = null,
                                modifier = Modifier.size(22.dp),
                                tint = if (accelUi.running) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = "Xray 智能代理加速",
                                    style = MaterialTheme.typography.titleMedium,
                                    color = MaterialTheme.colorScheme.onSurface,
                                )
                                Text(
                                    text = if (accelUi.running) {
                                        val rtt = if (accelUi.activeRttMs > 0) " | RTT ${accelUi.activeRttMs} ms" else ""
                                        "当前：${accelUi.activeLabel.ifBlank { "测速中" }}$rtt"
                                    } else if (accelUi.enabled) {
                                        "正在启动加速通道并自动测速优选…"
                                    } else {
                                        "已关闭（默认走手机直连）"
                                    },
                                    style = MaterialTheme.typography.bodySmall.merge(MkTheme.tabularNumbers),
                                    color = if (accelUi.running) MkTheme.extended.success else MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                            }
                        }
                        Switch(
                            checked = accelUi.enabled,
                            onCheckedChange = { enabled -> proxyAccel.setEnabled(enabled) },
                        )
                    }

                    Spacer(Modifier.height(10.dp))
                    val strategyLabel = if (accelUi.strategy == "priority") "优先级优先" else "最低延迟优先"
                    Surface(
                        shape = RoundedCornerShape(MkRadius.Full),
                        color = MaterialTheme.colorScheme.surfaceContainer,
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        modifier = Modifier.fillMaxWidth(),
                    ) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 12.dp, vertical = 7.dp),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                text = "当前调度策略：$strategyLabel",
                                style = MaterialTheme.typography.labelMedium,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "故障自动转移 (${accelUi.failoverCount})",
                                style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                    }

                    if (accelUi.lastSwitchReason.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "最近切换：${accelUi.lastSwitchReason}",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                    if (accelUi.error.isNotBlank()) {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = accelUi.error,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.error,
                        )
                    }

                    if (accelUi.candidates.isNotEmpty()) {
                        Spacer(Modifier.height(10.dp))
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            accelUi.candidates.forEach { cand ->
                                val reachable = cand.ok && cand.rttMs > 0
                                val fast = reachable && cand.rttMs < 150
                                val bg = when {
                                    fast -> MkTheme.extended.successContainer
                                    reachable -> MkTheme.extended.warningContainer
                                    else -> MaterialTheme.colorScheme.errorContainer
                                }
                                val fg = when {
                                    fast -> MkTheme.extended.success
                                    reachable -> MkTheme.extended.warning
                                    else -> MaterialTheme.colorScheme.error
                                }
                                val rttText = if (reachable) "${cand.rttMs} ms" else "不可达"
                                MkTonalBadge(
                                    text = "${cand.label}  $rttText",
                                    containerColor = bg,
                                    contentColor = fg,
                                    leadingDotColor = fg,
                                    pill = true,
                                )
                            }
                        }
                    } else {
                        Spacer(Modifier.height(8.dp))
                        Text(
                            text = "开启后自动同步 Sub2API 加速池，加速云书库同步、大体积书包/语音包下载与应用更新，节点异常秒级自动切备用。",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    FilledTonalButton(
                        enabled = session != null,
                        onClick = { proxyAccel.refreshPoolAndProbe() },
                        shape = RoundedCornerShape(MkRadius.Full),
                        colors = ButtonDefaults.filledTonalButtonColors(
                            containerColor = MaterialTheme.colorScheme.primaryContainer,
                            contentColor = MaterialTheme.colorScheme.onPrimaryContainer,
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(42.dp),
                    ) {
                        Icon(
                            imageVector = MkIcons.NavRefresh,
                            contentDescription = null,
                            modifier = Modifier.size(16.dp),
                        )
                        Spacer(Modifier.width(6.dp))
                        Text("同步代理池并测速")
                    }
                }
            }

            // Card 3: Cloud Books Management Card
            if (session != null) {
                MkPaperCard(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(MkRadius.Lg),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text("云端书库书目管理", style = MaterialTheme.typography.titleMedium)
                            val totalBytes = remoteBooks.sumOf { it.packageSize }
                            Text(
                                text = if (remoteBooks.isEmpty()) {
                                    if (booksLoading) "正在加载云端书目…" else "当前云端还没有书籍"
                                } else {
                                    "共 ${remoteBooks.size} 本 | 总占用 ${formatCloudSize(totalBytes)}"
                                },
                                style = MaterialTheme.typography.bodySmall.merge(MkTheme.tabularNumbers),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        }
                        Surface(
                            onClick = { scope.launch { reloadRemoteBooks() } },
                            enabled = !booksLoading && deletingBookId == null,
                            shape = RoundedCornerShape(MkRadius.Full),
                            color = MaterialTheme.colorScheme.surfaceContainer,
                        ) {
                            Row(
                                modifier = Modifier.padding(horizontal = 12.dp, vertical = 6.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Icon(
                                    imageVector = MkIcons.NavRefresh,
                                    contentDescription = "刷新云端书目",
                                    modifier = Modifier.size(14.dp),
                                    tint = MaterialTheme.colorScheme.onSurface,
                                )
                                Text("刷新", style = MaterialTheme.typography.labelSmall)
                            }
                        }
                    }

                    if (remoteBooks.size >= 4 || bookFilter.isNotBlank()) {
                        Spacer(Modifier.height(10.dp))
                        MkPillSearchField(
                            value = bookFilter,
                            onValueChange = { bookFilter = it },
                            placeholder = "按书名或作者筛选云端书目…",
                            onClear = { bookFilter = "" },
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }

                    Spacer(Modifier.height(12.dp))
                    if (booksLoading && remoteBooks.isEmpty()) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 16.dp),
                            horizontalArrangement = Arrangement.Center,
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(18.dp),
                                strokeWidth = 2.dp,
                                color = MaterialTheme.colorScheme.primary,
                            )
                            Text(
                                text = "正在拉取云端书目…",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                modifier = Modifier.padding(start = 10.dp),
                            )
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
                                    "通过「全网搜书」或网页端上传的书籍会显示在这里，支持直接阅读或从云端永久删除。"
                                } else {
                                    "没有匹配的云端书籍"
                                },
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                            )
                        } else {
                            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                filtered.forEach { book ->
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

            // Card 4: Server Configuration Card
            MkPaperCard(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(MkRadius.Lg),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Icon(
                        imageVector = MkIcons.CloudServer,
                        contentDescription = null,
                        modifier = Modifier.size(19.dp),
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    Text("服务器配置", style = MaterialTheme.typography.titleMedium)
                }
                Spacer(Modifier.height(10.dp))
                OutlinedTextField(
                    value = serverUrl,
                    onValueChange = { serverUrl = it },
                    label = { Text("云端书库地址") },
                    placeholder = { Text(BuildConfig.CLOUD_SERVER_URL) },
                    singleLine = true,
                    shape = RoundedCornerShape(MkRadius.Sm),
                    modifier = Modifier.fillMaxWidth(),
                )
                Spacer(Modifier.height(10.dp))
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            scope.launch {
                                library.saveSettings(serverUrl)
                                session = library.auth.session
                                messageIsError = false
                                message = "已保存服务器地址"
                                reloadRemoteBooks()
                            }
                        },
                        shape = RoundedCornerShape(MkRadius.Full),
                        contentPadding = PaddingValues(horizontal = 20.dp, vertical = 8.dp),
                    ) { Text("保存") }
                    OutlinedButton(
                        onClick = {
                            serverUrl = BuildConfig.CLOUD_SERVER_URL
                            scope.launch {
                                library.saveSettings(serverUrl)
                                session = library.auth.session
                                messageIsError = false
                                message = "已重置为默认地址"
                                reloadRemoteBooks()
                            }
                        },
                        shape = RoundedCornerShape(MkRadius.Full),
                        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
                        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 8.dp),
                    ) { Text("恢复默认") }
                }
            }

            message?.let { feedback ->
                Surface(
                    shape = RoundedCornerShape(MkRadius.Sm),
                    color = if (messageIsError) MaterialTheme.colorScheme.errorContainer else MkTheme.extended.successContainer,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text(
                        text = feedback,
                        color = if (messageIsError) MaterialTheme.colorScheme.onErrorContainer else MkTheme.extended.onSuccessContainer,
                        style = MaterialTheme.typography.bodySmall,
                        modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
        }
    }

    deleteCandidate?.let { target ->
        AlertDialog(
            onDismissRequest = { if (deletingBookId == null) deleteCandidate = null },
            containerColor = MaterialTheme.colorScheme.surfaceContainerLowest,
            shape = RoundedCornerShape(MkRadius.Xl),
            title = { MkDangerDialogHeader("从云端删除《${target.title}》？") },
            text = {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Text(
                        text = "删除后服务器上的云端书籍文件将被永久移除，不会再同步到其他设备。",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    if (target.localBookId != null) {
                        MkDangerCheckRow(
                            label = "同时移出本机书架中的副本",
                            checked = deleteLocalToo,
                            onCheckedChange = { deleteLocalToo = it },
                            enabled = deletingBookId == null,
                        )
                    }
                }
            },
            confirmButton = {
                Button(
                    enabled = deletingBookId == null,
                    shape = RoundedCornerShape(MkRadius.Full),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = MaterialTheme.colorScheme.error,
                        contentColor = MaterialTheme.colorScheme.onError,
                    ),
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
                Surface(
                    onClick = { if (deletingBookId == null) deleteCandidate = null },
                    shape = RoundedCornerShape(MkRadius.Full),
                    color = MaterialTheme.colorScheme.surfaceContainer,
                ) {
                    Text(
                        text = "取消",
                        style = MaterialTheme.typography.labelLarge,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        modifier = Modifier.padding(horizontal = 18.dp, vertical = 10.dp),
                    )
                }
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
    Surface(
        shape = RoundedCornerShape(MkRadius.Md),
        color = MaterialTheme.colorScheme.surfaceContainerLow,
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant),
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Text(
                        text = book.title,
                        style = MaterialTheme.typography.titleSmall.merge(MkTheme.literaryTitle),
                        color = MaterialTheme.colorScheme.onSurface,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f, fill = false),
                    )
                    if (book.localBookId != null) {
                        MkTonalBadge(
                            text = "已同步本机",
                            containerColor = MkTheme.extended.successContainer,
                            contentColor = MkTheme.extended.success,
                        )
                    } else {
                        MkTonalBadge(
                            text = "仅在云端",
                            containerColor = MaterialTheme.colorScheme.surfaceContainer,
                            contentColor = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
                val meta = buildList {
                    if (book.author.isNotBlank()) add(book.author)
                    add("${book.chapterCount} 章")
                    if (book.packageSize > 0L) add(formatCloudSize(book.packageSize))
                }.joinToString(" | ")
                Text(
                    text = meta,
                    style = MaterialTheme.typography.labelSmall.merge(MkTheme.tabularNumbers),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            if (onOpen != null) {
                Surface(
                    onClick = onOpen,
                    enabled = !deleting,
                    shape = RoundedCornerShape(MkRadius.Full),
                    color = MaterialTheme.colorScheme.primaryContainer,
                ) {
                    Text(
                        text = "阅读",
                        style = MaterialTheme.typography.labelMedium,
                        fontWeight = FontWeight.SemiBold,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                        modifier = Modifier.padding(horizontal = 13.dp, vertical = 7.dp),
                    )
                }
            }
            Surface(
                onClick = onDelete,
                enabled = !deleting,
                shape = CircleShape,
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.size(34.dp),
            ) {
                Box(contentAlignment = Alignment.Center) {
                    if (deleting) {
                        CircularProgressIndicator(
                            modifier = Modifier.size(16.dp),
                            strokeWidth = 2.dp,
                            color = MaterialTheme.colorScheme.error,
                        )
                    } else {
                        Icon(
                            imageVector = MkIcons.SearchTrash,
                            contentDescription = "删除云端书籍",
                            modifier = Modifier.size(16.dp),
                            tint = MaterialTheme.colorScheme.error,
                        )
                    }
                }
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
