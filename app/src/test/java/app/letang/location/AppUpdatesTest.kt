package app.letang.location

import java.io.ByteArrayInputStream
import org.junit.Assert.*
import org.junit.Test

class AppUpdatesTest {
    private val release = UpdateResult.Available(NewRelease("v1.0.9", "更新说明", null, 0))
    private val page = "https://github.com/xiaobo121388/LazyRoam/releases/latest"
    private val api = "https://api.github.com/repos/xiaobo121388/LazyRoam/releases/latest"

    @Test
    fun unchangedApiResponseReusesOnlyValidatedMetadata() {
        val headers = mutableListOf<String?>()
        val replies =
            listOf(
                    GitHubReply(200, "valid", etag = "a"),
                    GitHubReply(304),
                    GitHubReply(200, "newer", etag = "b"),
                    GitHubReply(304),
                )
                .iterator()
        val lookup =
            ReleaseLookup(
                fetch = { url, etag ->
                    assertEquals(api, url)
                    headers.add(etag)
                    replies.next()
                },
                decode = { key, data ->
                    assertEquals("metadata", key)
                    if (data == "valid") UpdateResult.Current else release
                },
            )
        assertEquals(UpdateResult.Current, lookup.latest())
        assertEquals(UpdateResult.Current, lookup.latest())
        assertEquals(release, lookup.latest())
        assertEquals(release, lookup.latest())
        assertEquals(listOf(null, "a", "a", "b"), headers)
    }

    @Test
    fun rateLimitStillChecksTheOfficialLinkOnEveryVisit() {
        for ((limited, resumeAt) in
            listOf(
                GitHubReply(403, resetAt = 600) to 600L,
                GitHubReply(429, retryAfter = 120) to 220L,
            )) {
            val calls = mutableListOf<String>()
            val lookup =
                ReleaseLookup(
                    fetch = { url, etag ->
                        calls.add(url)
                        assertNull(etag)
                        if (url == page) GitHubReply(302, location = release.release.page)
                        else if (calls.size == 1) limited else GitHubReply(200, body = "ok")
                    },
                    decode = { key, data ->
                        if (key == "tag") {
                            assertEquals("v1.0.9", data)
                            release
                        } else UpdateResult.Current
                    },
                )
            assertEquals(release, lookup.latest(100))
            assertEquals(release, lookup.latest(resumeAt - 1))
            assertEquals(UpdateResult.Current, lookup.latest(resumeAt))
            assertEquals(listOf(api, page, page, api), calls)
        }
    }

    @Test
    fun malformedDataAndUnexpectedRedirectsDoNotReuseOldNotices() {
        val replies =
            listOf(
                    GitHubReply(200, "ok", etag = "a"),
                    GitHubReply(200, "broken", etag = "b"),
                    GitHubReply(302, location = "https://example.com/releases/tag/v9.0.0"),
                    GitHubReply(500),
                    GitHubReply(200, location = release.release.page),
                )
                .iterator()
        val lookup =
            ReleaseLookup(
                fetch = { url, etag ->
                    if (url == page) assertNull(etag)
                    assertNotEquals("b", etag)
                    if (!replies.hasNext()) throw java.io.IOException()
                    replies.next()
                },
                decode = { _, data ->
                    check(data == "ok")
                    release
                },
            )
        assertEquals(release, lookup.latest())
        repeat(3) { assertEquals(UpdateResult.Unreachable, lookup.latest()) }
    }

    @Test
    fun onlyTrustVersionTagsAtTheProjectReleaseEndpoint() {
        val url = "https://github.com/xiaobo121388/LazyRoam/releases/tag/v1.2.10"
        assertEquals("v1.2.10", releaseTag(url))
        for (bad in
            listOf(
                null,
                url.replace("https:", "http:"),
                url.replace("github.com", "github.com.example.org"),
                url.replace("xiaobo121388", "example"),
                url + "/asset",
                url + "?param=1",
                url + "-beta",
                url + "#fragment",
                url + "%2F..",
            )) assertNull(releaseTag(bad))
        assertEquals(url, NewRelease("v1.2.10", "", null, 0).page)
        assertNull(release.release.download)
        val apk = NewRelease("v1.0.9", "", "LazyRoam-v1.0.9-x86_64.apk", 200)
        assertEquals(
            "https://github.com/xiaobo121388/LazyRoam/releases/download/v1.0.9/LazyRoam-v1.0.9-x86_64.apk",
            apk.download,
        )
    }

    @Test
    fun metadataIsUtf8AndBoundedEvenWithoutContentLength() {
        val bytes = """{"body":"中国城市"}""".toByteArray()
        assertEquals(String(bytes), readRelease(ByteArrayInputStream(bytes)))
        assertThrows(IllegalArgumentException::class.java) {
            readRelease(ByteArrayInputStream(ByteArray(256 * 1024 + 1)))
        }
    }

    @Test
    fun renderShortTextWithoutMarkdownOrClickableTargets() {
        val markdown =
            """
            # 新版
            - **摇杆** 保持移动
            - 修复 [地图](https://example.org) 缩放
            ![大图](https://example.org/x.png)
            | 下载 | 文件 |
            <img src="https://example.org">
            ### 下载文件
            覆盖安装同签名的旧版本即可。
            """
                .trimIndent()
        assertEquals("摇杆 保持移动\n修复 地图 缩放", releaseSummary(markdown))
        assertEquals("", releaseSummary(""))
        assertTrue(releaseSummary("字".repeat(501)).length <= 301)
    }

    @Test
    fun foregroundAndManualChecksShareAnInFlightRequest() {
        val callbacks = mutableListOf<(UpdateResult) -> Unit>()
        val visit = UpdateVisit { callbacks.add(it) }
        var delivered = 0
        visit.onReady = { delivered++ }
        visit.check()
        visit.check()
        visit.check(manual = true)
        assertEquals(1, callbacks.size)
        callbacks.single()(UpdateResult.Current)
        assertEquals(UpdateResult.Current, visit.pending)
        assertEquals(1, delivered)
        visit.dismiss()
        visit.check()
        assertEquals(1, callbacks.size)
        visit.check(manual = true)
        assertEquals(2, callbacks.size)
        callbacks[1](release)
        assertEquals(release, visit.pending)
    }

    @Test
    fun onlyNewVersionsInterruptAnAutomaticCheck() {
        for (outcome in listOf(UpdateResult.Current, UpdateResult.Unreachable, release)) {
            var signals = 0
            val visit = UpdateVisit { it(outcome) }
            visit.onReady = { signals++ }
            visit.check()
            assertEquals(if (outcome == release) 1 else 0, signals)
            if (outcome != release) {
                assertNull(visit.pending)
                visit.check(manual = true)
                assertEquals(outcome, visit.pending)
                assertEquals(1, signals)
            }
        }
    }

    @Test
    fun recreationPreservesPendingNoticeAndReentryChecksAgain() {
        var requests = 0
        var callback: ((UpdateResult) -> Unit)? = null
        val request: ((UpdateResult) -> Unit) -> Unit = {
            requests++
            callback = it
        }
        val visit = UpdateVisit(request)
        visit.onReady = { fail("Old activity received an update") }
        visit.check()
        visit.onReady = null
        callback!!(release)
        assertEquals(release, visit.pending)
        visit.check()
        assertEquals(1, requests)
        visit.dismiss()
        visit.check()
        assertNull(visit.pending)
        assertEquals(1, requests)
        val next = UpdateVisit(request)
        next.check()
        assertEquals(2, requests)
        callback!!(release)
        assertEquals(release, next.pending)
        assertNull(visit.pending)
    }
}
