package com.bx.xiutanmu.core.sniffer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaClassifierTest {

    @Test
    fun `按扩展名分类`() {
        assertEquals(MediaKind.VIDEO, MediaClassifier.classify("https://cdn.example.com/a/b/movie.MP4?token=1")?.kind)
        assertEquals(MediaKind.AUDIO, MediaClassifier.classify("https://cdn.example.com/song.m4a")?.kind)
        assertEquals(MediaKind.STREAM, MediaClassifier.classify("https://cdn.example.com/live/index.m3u8")?.kind)
    }

    @Test
    fun `查询参数中的 mime 提示`() {
        assertEquals(MediaKind.VIDEO, MediaClassifier.classify("https://v.example.com/play?id=1&mime=video%2Fmp4")?.kind)
        assertEquals(MediaKind.AUDIO, MediaClassifier.classify("https://v.example.com/play?mime_type=audio_mp4")?.kind)
    }

    @Test
    fun `忽略分片与非 http 地址`() {
        assertNull(MediaClassifier.classify("https://cdn.example.com/seg-001.ts"))
        assertNull(MediaClassifier.classify("https://cdn.example.com/chunk.m4s"))
        assertNull(MediaClassifier.classify("blob:https://example.com/uuid"))
        assertNull(MediaClassifier.classify("https://example.com/page.html"))
    }

    @Test
    fun `文件名推导与清理`() {
        assertEquals("movie.mp4", FileNames.fromUrl("https://x.com/a/movie.mp4?x=1", "mp4"))
        assertEquals("play.mp4", FileNames.fromUrl("https://x.com/play", "mp4"))
        assertEquals("a_b_c.mp3", FileNames.sanitize("a/b:c.mp3"))
    }
}
