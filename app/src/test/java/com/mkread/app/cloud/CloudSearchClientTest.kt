package com.mkread.app.cloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class CloudSearchClientTest {
    @Test
    fun parsesFoundSearchResponseWithAutoJob() {
        val payload = """
            {
              "ok": true,
              "query": "诡秘之主",
              "found": true,
              "results": [
                {
                  "source": "piaotia",
                  "sourceLabel": "飘天文学",
                  "fastTxt": false,
                  "title": "诡秘之主",
                  "author": "爱潜水的乌贼",
                  "url": "https://www.piaotia.com/bookinfo/9/9459.html",
                  "description": "蒸汽与机械的浪潮中",
                  "extra": "精准匹配 | 全本目录",
                  "score": 100
                }
              ],
              "sourceStats": [
                {"id": "piaotia", "label": "飘天文学", "ok": true, "count": 1, "elapsedMs": 420}
              ],
              "autoJob": {
                "id": "imp_1234567890ab",
                "source": "piaotia",
                "sourceLabel": "飘天文学",
                "title": "诡秘之主",
                "author": "爱潜水的乌贼",
                "status": "fetching",
                "done": 120,
                "total": 1435,
                "progress": 0.08,
                "message": "正在抓取章节 120/1435…",
                "book": null
              }
            }
        """.trimIndent()

        val resp = CloudSearchClient.parseSearchResponse(Json.parseToJsonElement(payload).jsonObject)
        assertTrue(resp.found)
        assertEquals(1, resp.results.size)
        assertEquals("诡秘之主", resp.results.first().title)
        assertEquals("爱潜水的乌贼", resp.results.first().author)
        assertNotNull(resp.autoJob)
        assertTrue(resp.autoJob!!.isActive)
        assertEquals(120, resp.autoJob!!.done)
    }

    @Test
    fun parsesNotFoundSearchResponse() {
        val payload = """
            {
              "ok": true,
              "query": "不存在的书",
              "found": false,
              "results": [],
              "sourceStats": [
                {"id": "txt520", "label": "TXT520 整本直下", "ok": true, "count": 0, "elapsedMs": 210}
              ],
              "autoJob": null
            }
        """.trimIndent()

        val resp = CloudSearchClient.parseSearchResponse(Json.parseToJsonElement(payload).jsonObject)
        assertFalse(resp.found)
        assertTrue(resp.results.isEmpty())
        assertNull(resp.autoJob)
    }

    @Test
    fun parsesCompletedImportJobWithBookId() {
        val payload = """
            {
              "id": "imp_abcdef012345",
              "source": "txt520",
              "sourceLabel": "TXT520 整本直下",
              "title": "斗破苍穹",
              "author": "天蚕土豆",
              "status": "done",
              "done": 580,
              "total": 580,
              "progress": 1.0,
              "message": "已自动导入云书库",
              "book": {
                "id": "web-txt520-50853",
                "title": "斗破苍穹",
                "author": "天蚕土豆",
                "chapterCount": 580
              }
            }
        """.trimIndent()

        val job = CloudSearchClient.parseJob(Json.parseToJsonElement(payload).jsonObject)
        assertTrue(job.isDone)
        assertFalse(job.isActive)
        assertEquals("web-txt520-50853", job.bookId)
        assertEquals(580, job.chapterCount)
    }

    @Test
    fun parsesBookDetailWithSizeAndCompleteness() {
        val payload = """
            {
              "source": "sfacg",
              "sourceLabel": "SF 轻小说",
              "bookId": "web-sfacg-348791",
              "url": "https://book.sfacg.com/Novel/348791",
              "title": "因为作死我被变成了弱气吸血鬼",
              "author": "一之濑夕风",
              "status": "已完结",
              "category": "轻小说",
              "updatedAt": "2023/7/17",
              "chapterCount": 575,
              "importableChapters": 86,
              "vipChapters": 489,
              "wordCount": 182000,
              "sizeBytes": 509600,
              "sizeLabel": "约 498 KB",
              "exactSize": false,
              "completenessLevel": "partial",
              "completenessNote": "不完整：源站共 575 章，其中 489 章为 VIP 锁章无法抓取，仅可导入 86 章免费正文",
              "firstChapter": "序章",
              "latestChapter": "番外：茉莉花开（十九）",
              "previewHead": ["序章", "第1章"],
              "previewTail": ["番外：茉莉花开（十九）"],
              "sampleText": "第一章试读文本",
              "description": "简介内容",
              "existingRevision": 0,
              "existingChapters": 0
            }
        """.trimIndent()

        val detail = CloudSearchClient.parseDetail(Json.parseToJsonElement(payload).jsonObject)
        assertEquals("约 498 KB", detail.sizeLabel)
        assertEquals("partial", detail.completenessLevel)
        assertEquals(86, detail.importableChapters)
        assertEquals(489, detail.vipChapters)
        assertEquals("序章", detail.firstChapter)
        assertEquals(2, detail.previewHead.size)
    }

    @Test
    fun parsesPersistedDownloadLogEntriesForSuccessAndFailure() {
        val donePayload = """
            {
              "id": "imp_111122223333",
              "source": "piaotia",
              "sourceLabel": "飘天文学",
              "title": "斗破苍穹",
              "author": "天蚕土豆",
              "url": "https://www.piaotia.com/bookinfo/0/706.html",
              "status": "done",
              "done": 1646,
              "total": 1646,
              "progress": 1.0,
              "chapterCount": 1646,
              "packageSize": 7254016,
              "bookId": "web-piaotia-706",
              "message": "下载并入库成功：《斗破苍穹》（1646 章 | 6.92 MB | 耗时 42.3s）",
              "errorDetail": "",
              "book": null,
              "createdAt": "2026-12-13T03:40:00Z",
              "updatedAt": "2026-12-13T03:40:42Z",
              "finishedAt": "2026-12-13T03:40:42Z"
            }
        """.trimIndent()

        val doneJob = CloudSearchClient.parseJob(Json.parseToJsonElement(donePayload).jsonObject)
        assertTrue(doneJob.isDone)
        assertEquals("web-piaotia-706", doneJob.bookId)
        assertEquals(1646, doneJob.chapterCount)
        assertEquals(7254016L, doneJob.packageSize)
        assertEquals("https://www.piaotia.com/bookinfo/0/706.html", doneJob.url)
        assertEquals("2026-12-13T03:40:42Z", doneJob.displayTimeIso)

        val failPayload = """
            {
              "id": "imp_444455556666",
              "source": "piaotia",
              "sourceLabel": "飘天文学",
              "title": "测试书",
              "author": "",
              "url": "https://www.piaotia.com/bookinfo/0/999.html",
              "status": "failed",
              "done": 15,
              "total": 300,
              "progress": 0.045,
              "chapterCount": 0,
              "packageSize": 0,
              "bookId": "",
              "message": "导入失败：飘天文学触发频率限制 (HTTP 429)",
              "errorDetail": "[fetching] SourceError: HTTP 429",
              "book": null,
              "createdAt": "2026-12-13T03:41:00Z",
              "updatedAt": "2026-12-13T03:41:12Z",
              "finishedAt": "2026-12-13T03:41:12Z"
            }
        """.trimIndent()

        val failJob = CloudSearchClient.parseJob(Json.parseToJsonElement(failPayload).jsonObject)
        assertTrue(failJob.isFailed)
        assertFalse(failJob.isActive)
        assertNull(failJob.bookId)
        assertEquals("[fetching] SourceError: HTTP 429", failJob.errorDetail)
    }

    @Test
    fun parsesRemoteCloudCatalogAndFiltersDeletedBooks() {
        val payload = """
            {
              "ok": true,
              "books": [
                {
                  "id": "web-piaotia-49",
                  "revision": 1,
                  "title": "斗罗大陆",
                  "author": "唐家三少",
                  "description": "来源：飘天文学",
                  "chapterCount": 714,
                  "totalChars": 2950000,
                  "packageSize": 4122569,
                  "deleted": false,
                  "updatedAt": "2026-12-12T19:59:36Z"
                },
                {
                  "id": "old-removed",
                  "revision": 2,
                  "title": "已删旧书",
                  "author": "",
                  "chapterCount": 10,
                  "totalChars": 10000,
                  "packageSize": 20480,
                  "deleted": true,
                  "updatedAt": "2026-12-12T10:00:00Z"
                }
              ],
              "hasMore": false
            }
        """.trimIndent()

        val books = CloudLibrary.parseRemoteCatalog(Json.parseToJsonElement(payload).jsonObject)
        assertEquals(1, books.size)
        assertEquals("web-piaotia-49", books.first().id)
        assertEquals("斗罗大陆", books.first().title)
        assertEquals(714, books.first().chapterCount)
        assertEquals(4122569L, books.first().packageSize)
    }
}
