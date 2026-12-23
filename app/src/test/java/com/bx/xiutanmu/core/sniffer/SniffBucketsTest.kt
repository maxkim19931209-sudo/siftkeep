package com.bx.xiutanmu.core.sniffer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SniffBucketsTest {

    @Test
    fun `三段分类：短视频折叠、音频绕过60秒规则、分片兜底归入其他`() {
        val longVideo = SniffedMedia(
            url = "https://cdn.example.com/movie.m3u8",
            kind = MediaKind.STREAM,
            mimeType = "application/vnd.apple.mpegurl",
            fileName = "movie.m3u8",
            pageUrl = null,
            source = "network",
            durationSeconds = 125.0,
        )
        val shortVideo = SniffedMedia(
            url = "https://cdn.example.com/ad.m3u8",
            kind = MediaKind.STREAM,
            mimeType = "application/vnd.apple.mpegurl",
            fileName = "ad.m3u8",
            pageUrl = null,
            source = "network",
            durationSeconds = 15.0,
        )
        val shortAudio = SniffedMedia(
            url = "https://cdn.example.com/ding.mp3",
            kind = MediaKind.AUDIO,
            mimeType = "audio/mpeg",
            fileName = "ding.mp3",
            pageUrl = null,
            source = "network",
            durationSeconds = 12.0,
        )
        val segment = SniffedMedia(
            url = "https://cdn.example.com/seg_001.ts",
            kind = MediaKind.SEGMENT,
            mimeType = "video/mp2t",
            fileName = "seg_001.ts",
            pageUrl = null,
            source = "network",
            isSegmentFallback = true,
        )

        val all = listOf(longVideo, shortVideo, shortAudio, segment)

        assertTrue(shortVideo.isShortVideo)
        assertFalse(longVideo.isShortVideo)
        // 音频自动绕过 60 秒规则
        assertFalse(shortAudio.isShortVideo)

        assertEquals(listOf(longVideo), SniffBuckets.mainVideos(all))
        assertEquals(listOf(shortVideo), SniffBuckets.shortVideos(all))
        assertEquals(listOf(shortAudio), SniffBuckets.audios(all))
        // 其他/短片段：短视频排在分片兜底之前
        assertEquals(listOf(shortVideo, segment), SniffBuckets.othersAndShort(all))
    }

    @Test
    fun `加密流与直播流不可下载，明文点播 M3U8 可下载`() {
        val vod = SniffedMedia(
            url = "https://cdn.example.com/vod.m3u8",
            kind = MediaKind.STREAM,
            mimeType = "application/vnd.apple.mpegurl",
            fileName = "vod.m3u8",
            pageUrl = null,
            source = "network",
        )
        assertTrue(vod.canDownload)
        assertFalse(vod.copy(isEncrypted = true).canDownload)
        assertFalse(vod.copy(isLive = true).canDownload)
    }
}
