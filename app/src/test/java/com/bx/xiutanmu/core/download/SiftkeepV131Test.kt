package com.bx.xiutanmu.core.download

import com.bx.xiutanmu.core.ai.ContentOnlySummaryEngine
import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.core.sniffer.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class SiftkeepV131Test {

    @Test
    fun normalizeDownloadUrlPreventsDoubleEncoding() {
        val alreadyEncoded = "https://cdn.example.com/path%2Fto%2Fvideo.mp4?name=%E6%B5%8B%E8%AF%95&sig=abc%3D%3D"
        val normalized = DownloadNetworkPolicy.normalizeDownloadUrl(alreadyEncoded)
        assertEquals(alreadyEncoded, normalized)
        assertFalse(normalized.contains("%25"))

        val withSpacesAndZh = "https://cdn.example.com/my video/中文.mp4"
        val encoded = DownloadNetworkPolicy.normalizeDownloadUrl(withSpacesAndZh)
        assertTrue(encoded.contains("my%20video"))
        assertFalse(encoded.contains(" "))
        assertFalse(encoded.contains("%25"))
    }

    @Test
    fun extractOriginProducesSchemeHostAndNonDefaultPort() {
        assertEquals("https://example.com", DownloadNetworkPolicy.extractOrigin("https://example.com/watch?v=1"))
        assertEquals("https://example.com:8443", DownloadNetworkPolicy.extractOrigin("https://example.com:8443/a/b"))
        assertEquals(null, DownloadNetworkPolicy.extractOrigin("not-a-url"))
    }

    @Test
    fun retryPolicyStopsImmediatelyOnClientErrorsAndAllowsRecoverable() {
        assertFalse(DownloadNetworkPolicy.shouldRetryHttpStatus(400))
        assertFalse(DownloadNetworkPolicy.shouldRetryHttpStatus(401))
        assertFalse(DownloadNetworkPolicy.shouldRetryHttpStatus(403))
        assertFalse(DownloadNetworkPolicy.shouldRetryHttpStatus(404))
        assertFalse(DownloadNetworkPolicy.shouldRetryHttpStatus(410))

        assertTrue(DownloadNetworkPolicy.shouldRetryHttpStatus(408))
        assertTrue(DownloadNetworkPolicy.shouldRetryHttpStatus(429))
        assertTrue(DownloadNetworkPolicy.shouldRetryHttpStatus(500))
        assertTrue(DownloadNetworkPolicy.shouldRetryHttpStatus(503))
        assertEquals(2, DownloadNetworkPolicy.MAX_RETRIES)
    }

    @Test
    fun parseContentRangeValidatesBoundsAndRejectsInvalid() {
        assertEquals(102400L, DownloadNetworkPolicy.parseContentRangeTotal("bytes 0-63/102400", expectedStart = 0L))
        assertEquals(-1L, DownloadNetworkPolicy.parseContentRangeTotal("bytes 10-63/102400", expectedStart = 0L))
        assertEquals(-1L, DownloadNetworkPolicy.parseContentRangeTotal("bytes 0-0/0", expectedStart = 0L))
        assertEquals(-1L, DownloadNetworkPolicy.parseContentRangeTotal("invalid-header"))
    }

    @Test
    fun magicBytesAcceptsOctetStreamMediaAndBlocksHtmlOrJsonErrorPages() {
        // MP4 ftyp header with application/octet-stream
        val mp4Head = byteArrayOf(0x00, 0x00, 0x00, 0x20, 'f'.code.toByte(), 't'.code.toByte(), 'y'.code.toByte(), 'p'.code.toByte(), 'i'.code.toByte(), 's'.code.toByte(), 'o'.code.toByte(), 'm'.code.toByte())
        val okMp4 = DownloadNetworkPolicy.evaluateResponsePayload(200, "application/octet-stream", mp4Head, MediaKind.VIDEO)
        assertTrue(okMp4.accepted)
        assertEquals(MagicPayloadKind.MEDIA, okMp4.magicKind)
        assertEquals("video/mp4", okMp4.inferredMime)

        // HTML error page disguised as octet-stream
        val htmlHead = "<!DOCTYPE html><html><head><title>403 Forbidden</title></head></html>".toByteArray()
        val badHtml = DownloadNetworkPolicy.evaluateResponsePayload(200, "application/octet-stream", htmlHead, MediaKind.VIDEO)
        assertFalse(badHtml.accepted)
        assertEquals(MagicPayloadKind.HTML_ERROR, badHtml.magicKind)

        // JSON error response disguised as video/mp4
        val jsonHead = """{"code":403,"message":"expired token"}""".toByteArray()
        val badJson = DownloadNetworkPolicy.evaluateResponsePayload(200, "video/mp4", jsonHead, MediaKind.VIDEO)
        assertFalse(badJson.accepted)
        assertEquals(MagicPayloadKind.JSON_ERROR, badJson.magicKind)
    }

    @Test
    fun logSanitizerMasksSensitiveQueryParamsAndHeaders() {
        val raw = "https://cdn.example.com/v.mp4?id=123&token=secretTokenValue&sig=deadbeef&cookie=abc"
        val clean = DownloadNetworkPolicy.sanitizeUrlForLog(raw)
        assertTrue(clean.contains("id=123"))
        assertFalse(clean.contains("secretTokenValue"))
        assertFalse(clean.contains("deadbeef"))
        assertTrue(clean.contains("token=***"))
        assertTrue(clean.contains("sig=***"))

        val headers = DownloadNetworkPolicy.sanitizeHeadersForLog(
            mapOf("User-Agent" to "Siftkeep", "Cookie" to "SESS=123", "Authorization" to "Bearer xyz"),
        )
        assertEquals("Siftkeep", headers["User-Agent"])
        assertEquals("***", headers["Cookie"])
        assertEquals("***", headers["Authorization"])
    }

    @Test
    fun contentOnlyCleanupRemovesStaleTempDirectoriesOnly() {
        val tmpRoot = Files.createTempDirectory("siftkeep_v131_test").toFile()
        try {
            val stale1 = File(tmpRoot, "content_only_abc12345").apply { mkdirs() }
            File(stale1, "audio.m4a").writeBytes(ByteArray(32))
            val keepDir = File(tmpRoot, "other_cache").apply { mkdirs() }

            val removed = ContentOnlySummaryEngine.cleanupStaleTempDirs(tmpRoot)
            assertEquals(1, removed)
            assertFalse(stale1.exists())
            assertTrue(keepDir.exists())
        } finally {
            tmpRoot.deleteRecursively()
        }
    }

    @Test
    fun errorFormatterProvidesClearBreakForNotMediaAndHttp400() {
        val msg = ErrorFormatter.toUserMessage("服务器返回了网页错误页而非媒体文件（HTTP 200）", isEnglish = false)
        assertTrue(msg.contains("服务器未返回媒体文件"))
        assertTrue(msg.contains("\n"))
        assertFalse(msg.contains("在浏览器中打\n开"))

        val msg400 = ErrorFormatter.toUserMessage("HTTP 400 (cdn.example.com)", isEnglish = false)
        assertTrue(msg400.contains("400"))
    }
}
