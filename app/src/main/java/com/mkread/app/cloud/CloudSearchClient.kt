package com.mkread.app.cloud

import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.doubleOrNull

data class NovelSourceInfo(
    val id: String,
    val label: String,
    val fastTxt: Boolean,
    val summary: String,
)

data class OnlineSearchResult(
    val source: String,
    val sourceLabel: String,
    val fastTxt: Boolean,
    val title: String,
    val author: String,
    val url: String,
    val description: String,
    val extra: String,
    val score: Int,
)

data class SourceSearchStat(
    val id: String,
    val label: String,
    val ok: Boolean,
    val count: Int,
    val elapsedMs: Long,
)

data class OnlineImportJob(
    val id: String,
    val source: String,
    val sourceLabel: String,
    val title: String,
    val author: String,
    val url: String = "",
    val status: String,
    val done: Int,
    val total: Int,
    val progress: Float,
    val message: String,
    val errorDetail: String = "",
    val bookId: String?,
    val chapterCount: Int,
    val packageSize: Long = 0L,
    val createdAt: String = "",
    val updatedAt: String = "",
    val finishedAt: String = "",
) {
    val isActive: Boolean get() = status == "queued" || status == "fetching" || status == "packaging"
    val isDone: Boolean get() = status == "done"
    val isFailed: Boolean get() = status == "failed"
    val displayTimeIso: String get() = finishedAt.ifBlank { updatedAt }.ifBlank { createdAt }
}

data class OnlineSearchResponse(
    val query: String,
    val found: Boolean,
    val results: List<OnlineSearchResult>,
    val sourceStats: List<SourceSearchStat>,
    val autoJob: OnlineImportJob?,
)

data class OnlineBookDetail(
    val source: String,
    val sourceLabel: String,
    val bookId: String,
    val url: String,
    val title: String,
    val author: String,
    val status: String,
    val category: String,
    val updatedAt: String,
    val chapterCount: Int,
    val importableChapters: Int,
    val vipChapters: Int,
    val wordCount: Long,
    val sizeBytes: Long,
    val sizeLabel: String,
    val exactSize: Boolean,
    val completenessLevel: String,
    val completenessNote: String,
    val firstChapter: String,
    val latestChapter: String,
    val previewHead: List<String>,
    val previewTail: List<String>,
    val sampleText: String,
    val description: String,
    val existingRevision: Int,
    val existingChapters: Int,
)

class CloudSearchClient(private val library: CloudLibrary) {
    private suspend fun requireServerAndToken(): Pair<String, String> {
        val server = library.refreshSettings().serverUrl.trimEnd('/')
        if (server.isBlank()) throw CloudHttpException(400, "尚未配置云端书库地址")
        val token = library.auth.accessToken()
            ?: throw CloudHttpException(401, "请先使用 Sub2API 个人账号登录云端书库")
        return server to token
    }

    suspend fun sources(): List<NovelSourceInfo> {
        val (server, token) = requireServerAndToken()
        val json = CloudHttp.getJson("$server/api/v1/search/sources", token)
        return parseSources(json)
    }

    suspend fun search(
        query: String,
        sourceIds: List<String> = emptyList(),
        autoImport: Boolean = true,
    ): OnlineSearchResponse {
        val (server, token) = requireServerAndToken()
        val body = JsonObject(
            mapOf(
                "query" to JsonPrimitive(query.trim()),
                "sources" to JsonArray(sourceIds.map(::JsonPrimitive)),
                "autoImport" to JsonPrimitive(autoImport),
            ),
        )
        val json = CloudHttp.postJsonObject("$server/api/v1/search", body, token)
        return parseSearchResponse(json)
    }

    suspend fun detail(item: OnlineSearchResult): OnlineBookDetail {
        val (server, token) = requireServerAndToken()
        val body = JsonObject(
            mapOf(
                "source" to JsonPrimitive(item.source),
                "url" to JsonPrimitive(item.url),
                "title" to JsonPrimitive(item.title),
                "author" to JsonPrimitive(item.author),
            ),
        )
        val json = CloudHttp.postJsonObject("$server/api/v1/search/detail", body, token)
        val detailObj = json["detail"] as? JsonObject
            ?: throw CloudHttpException(500, "服务端未返回书籍详情")
        return parseDetail(detailObj)
    }

    suspend fun startImport(item: OnlineSearchResult): OnlineImportJob =
        startImport(source = item.source, url = item.url, title = item.title, author = item.author)

    suspend fun startImport(
        source: String,
        url: String,
        title: String,
        author: String = "",
    ): OnlineImportJob {
        val (server, token) = requireServerAndToken()
        val body = JsonObject(
            mapOf(
                "source" to JsonPrimitive(source),
                "url" to JsonPrimitive(url),
                "title" to JsonPrimitive(title),
                "author" to JsonPrimitive(author),
            ),
        )
        val json = CloudHttp.postJsonObject("$server/api/v1/search/import", body, token)
        val jobObj = json["job"] as? JsonObject
            ?: throw CloudHttpException(500, "服务端未返回导入任务信息")
        return parseJob(jobObj)
    }

    suspend fun pollJob(jobId: String): OnlineImportJob {
        val (server, token) = requireServerAndToken()
        val json = CloudHttp.getJson("$server/api/v1/search/jobs/$jobId", token)
        val jobObj = json["job"] as? JsonObject
            ?: throw CloudHttpException(404, "未找到该导入任务")
        return parseJob(jobObj)
    }

    suspend fun recentJobs(): List<OnlineImportJob> {
        val (server, token) = requireServerAndToken()
        val json = CloudHttp.getJson("$server/api/v1/search/jobs", token)
        return (json["jobs"] as? JsonArray).orEmpty().mapNotNull { el ->
            (el as? JsonObject)?.let(::parseJob)
        }
    }

    suspend fun clearFinishedJobs(): Int {
        val (server, token) = requireServerAndToken()
        val json = CloudHttp.postJsonObject("$server/api/v1/search/jobs/clear", JsonObject(emptyMap()), token)
        return json.long("removed")?.toInt() ?: 0
    }

    companion object {
        internal fun parseSources(json: JsonObject): List<NovelSourceInfo> =
            (json["sources"] as? JsonArray).orEmpty().mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                NovelSourceInfo(
                    id = obj.str("id") ?: return@mapNotNull null,
                    label = obj.str("label") ?: return@mapNotNull null,
                    fastTxt = (obj["fastTxt"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    summary = obj.str("summary").orEmpty(),
                )
            }

        internal fun parseSearchResponse(json: JsonObject): OnlineSearchResponse {
            val results = (json["results"] as? JsonArray).orEmpty().mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                OnlineSearchResult(
                    source = obj.str("source") ?: return@mapNotNull null,
                    sourceLabel = obj.str("sourceLabel") ?: obj.str("source").orEmpty(),
                    fastTxt = (obj["fastTxt"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    title = obj.str("title") ?: return@mapNotNull null,
                    author = obj.str("author").orEmpty(),
                    url = obj.str("url") ?: return@mapNotNull null,
                    description = obj.str("description").orEmpty(),
                    extra = obj.str("extra").orEmpty(),
                    score = obj.long("score")?.toInt() ?: 0,
                )
            }
            val stats = (json["sourceStats"] as? JsonArray).orEmpty().mapNotNull { el ->
                val obj = el as? JsonObject ?: return@mapNotNull null
                SourceSearchStat(
                    id = obj.str("id") ?: return@mapNotNull null,
                    label = obj.str("label") ?: obj.str("id").orEmpty(),
                    ok = (obj["ok"] as? JsonPrimitive)?.booleanOrNull ?: false,
                    count = obj.long("count")?.toInt() ?: 0,
                    elapsedMs = obj.long("elapsedMs") ?: 0L,
                )
            }
            val autoJob = (json["autoJob"] as? JsonObject)?.let(::parseJob)
            return OnlineSearchResponse(
                query = json.str("query").orEmpty(),
                found = (json["found"] as? JsonPrimitive)?.booleanOrNull ?: results.isNotEmpty(),
                results = results,
                sourceStats = stats,
                autoJob = autoJob,
            )
        }

        internal fun parseJob(obj: JsonObject): OnlineImportJob {
            val book = obj["book"] as? JsonObject
            val progressDouble = (obj["progress"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
            val bookId = book?.str("id")?.ifBlank { null } ?: obj.str("bookId")?.ifBlank { null }
            val chapterCount = book?.long("chapterCount")?.toInt()
                ?: obj.long("chapterCount")?.toInt()
                ?: 0
            val packageSize = book?.long("packageSize")
                ?: obj.long("packageSize")
                ?: 0L
            return OnlineImportJob(
                id = obj.str("id").orEmpty(),
                source = obj.str("source").orEmpty(),
                sourceLabel = obj.str("sourceLabel") ?: obj.str("source").orEmpty(),
                title = book?.str("title")?.ifBlank { null } ?: obj.str("title").orEmpty(),
                author = book?.str("author")?.ifBlank { null } ?: obj.str("author").orEmpty(),
                url = obj.str("url").orEmpty(),
                status = obj.str("status").orEmpty(),
                done = obj.long("done")?.toInt() ?: 0,
                total = obj.long("total")?.toInt() ?: 0,
                progress = progressDouble.toFloat().coerceIn(0f, 1f),
                message = obj.str("message").orEmpty(),
                errorDetail = obj.str("errorDetail").orEmpty(),
                bookId = bookId,
                chapterCount = chapterCount,
                packageSize = packageSize,
                createdAt = obj.str("createdAt").orEmpty(),
                updatedAt = obj.str("updatedAt").orEmpty(),
                finishedAt = obj.str("finishedAt").orEmpty(),
            )
        }

        internal fun parseDetail(obj: JsonObject): OnlineBookDetail {
            fun strList(key: String): List<String> =
                (obj[key] as? JsonArray).orEmpty().mapNotNull { (it as? JsonPrimitive)?.takeIf { p -> p.isString }?.content }
            return OnlineBookDetail(
                source = obj.str("source").orEmpty(),
                sourceLabel = obj.str("sourceLabel") ?: obj.str("source").orEmpty(),
                bookId = obj.str("bookId").orEmpty(),
                url = obj.str("url").orEmpty(),
                title = obj.str("title").orEmpty(),
                author = obj.str("author").orEmpty(),
                status = obj.str("status").orEmpty(),
                category = obj.str("category").orEmpty(),
                updatedAt = obj.str("updatedAt").orEmpty(),
                chapterCount = obj.long("chapterCount")?.toInt() ?: 0,
                importableChapters = obj.long("importableChapters")?.toInt() ?: 0,
                vipChapters = obj.long("vipChapters")?.toInt() ?: 0,
                wordCount = obj.long("wordCount") ?: 0L,
                sizeBytes = obj.long("sizeBytes") ?: 0L,
                sizeLabel = obj.str("sizeLabel").orEmpty(),
                exactSize = (obj["exactSize"] as? JsonPrimitive)?.booleanOrNull ?: false,
                completenessLevel = obj.str("completenessLevel") ?: "unknown",
                completenessNote = obj.str("completenessNote").orEmpty(),
                firstChapter = obj.str("firstChapter").orEmpty(),
                latestChapter = obj.str("latestChapter").orEmpty(),
                previewHead = strList("previewHead"),
                previewTail = strList("previewTail"),
                sampleText = obj.str("sampleText").orEmpty(),
                description = obj.str("description").orEmpty(),
                existingRevision = obj.long("existingRevision")?.toInt() ?: 0,
                existingChapters = obj.long("existingChapters")?.toInt() ?: 0,
            )
        }
    }
}
