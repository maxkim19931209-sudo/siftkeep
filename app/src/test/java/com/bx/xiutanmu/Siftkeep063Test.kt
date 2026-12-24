package com.bx.xiutanmu

import com.bx.xiutanmu.core.ai.SiftkeepToolExecutor
import com.bx.xiutanmu.core.diagnostics.DiagnosticsLog
import com.bx.xiutanmu.core.download.DownloadRepository
import com.bx.xiutanmu.core.sniffer.MediaKind
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** 0.6.3-full 核心回归单测：假 MP4 Content-Type 拒绝、脱敏错误黑匣子、版本去重 */
class Siftkeep063Test {

    @Test
    fun rejectsHtmlAndJsonSavedAsVideoOrAudio() {
        assertTrue(DownloadRepository.isRejectedFakeMediaContentType("text/html; charset=utf-8", MediaKind.VIDEO))
        assertTrue(DownloadRepository.isRejectedFakeMediaContentType("application/json", MediaKind.AUDIO))
        assertFalse(DownloadRepository.isRejectedFakeMediaContentType("video/mp4", MediaKind.VIDEO))
        assertFalse(DownloadRepository.isRejectedFakeMediaContentType("audio/mp4", MediaKind.AUDIO))
        assertFalse(DownloadRepository.isRejectedFakeMediaContentType("text/html", MediaKind.FILE))
    }

    @Test
    fun diagnosticsLogSanitizesSecretsAndLocalPaths() {
        DiagnosticsLog.recordRuntimeError(
            source = "player",
            urlOrHost = "https://www.bilibili.com/video/BV1xx?token=secret123",
            detail = "MediaPlayer error 1/-2147483648 /storage/emulated/0/Movies/Siftkeep/a.mp4 cookie=sid",
        )
        val last = DiagnosticsLog.snapshot().last()
        assertEquals("player", last.source)
        assertEquals("www.bilibili.com", last.host)
        val d = last.detail.orEmpty()
        assertTrue(d.contains("1/-2147483648"))
        assertFalse(d.contains("/storage/emulated/0"))
        assertFalse(d.contains("sid"))
    }

    @Test
    fun version063FormattedCleanly() {
        assertEquals("0.6.3-full", SiftkeepToolExecutor.formatAppVersion("0.6.3-full", isFull = true))
    }
}
