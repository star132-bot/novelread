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
}
