package com.bx.xiutanmu.core.sniffer

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class M3u8ParserTest {

    @Test
    fun `解析 Master Playlist 并按清晰度降序排列`() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-STREAM-INF:BANDWIDTH=800000,RESOLUTION=640x360
            low/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=5000000,RESOLUTION=1920x1080
            high/index.m3u8
            #EXT-X-STREAM-INF:BANDWIDTH=2500000,RESOLUTION=1280x720
            https://cdn2.example.com/720/index.m3u8
        """.trimIndent()

        val parsed = M3u8Parser.parse("https://cdn.example.com/vod/master.m3u8", m3u8) as M3u8Manifest.Master
        assertEquals(3, parsed.variants.size)
        assertEquals("1080p", parsed.variants[0].label)
        assertEquals("https://cdn.example.com/vod/high/index.m3u8", parsed.variants[0].url)
        assertEquals("720p", parsed.variants[1].label)
        assertEquals("https://cdn2.example.com/720/index.m3u8", parsed.variants[1].url)
        assertEquals("360p", parsed.variants[2].label)
    }

    @Test
    fun `解析 Media Playlist 时长、分片与点播结束标记`() {
        val m3u8 = """
            #EXTM3U
            #EXT-X-VERSION:3
            #EXT-X-TARGETDURATION:10
            #EXTINF:9.5,
            seg0.ts
            #EXTINF:10.0,
            /abs/seg1.ts
            #EXTINF:5.5,
            seg2.ts
            #EXT-X-ENDLIST
        """.trimIndent()

        val parsed = M3u8Parser.parse("https://cdn.example.com/v/index.m3u8", m3u8) as M3u8Manifest.Media
        assertEquals(3, parsed.segments.size)
        assertEquals(25.0, parsed.durationSeconds, 0.001)
        assertEquals("https://cdn.example.com/v/seg0.ts", parsed.segments[0].url)
        assertEquals("https://cdn.example.com/abs/seg1.ts", parsed.segments[1].url)
        assertFalse(parsed.isEncrypted)
        assertFalse(parsed.isLive)
        assertNull(parsed.initSegmentUrl)
    }

    @Test
    fun `检测加密清单与 fMP4 初始化分片`() {
        val encrypted = """
            #EXTM3U
            #EXT-X-KEY:METHOD=AES-128,URI="enc.key"
            #EXT-X-MAP:URI="init.mp4"
            #EXTINF:6.0,
            seg0.m4s
            #EXT-X-ENDLIST
        """.trimIndent()

        val parsed = M3u8Parser.parse("https://cdn.example.com/drm/index.m3u8", encrypted) as M3u8Manifest.Media
        assertTrue(parsed.isEncrypted)
        assertEquals("AES-128", parsed.encryptionMethod)
        assertEquals("https://cdn.example.com/drm/init.mp4", parsed.initSegmentUrl)
    }

    @Test
    fun `METHOD=NONE 不判定为加密，缺少 ENDLIST 判定为直播`() {
        val live = """
            #EXTM3U
            #EXT-X-KEY:METHOD=NONE
            #EXTINF:4.0,
            live_101.ts
            #EXTINF:4.0,
            live_102.ts
        """.trimIndent()

        val parsed = M3u8Parser.parse("https://live.example.com/stream.m3u8", live) as M3u8Manifest.Media
        assertFalse(parsed.isEncrypted)
        assertTrue(parsed.isLive)
    }

    @Test
    fun `非 M3U8 文本返回 null`() {
        assertNull(M3u8Parser.parse("https://example.com/x.m3u8", "<html>404</html>"))
    }
}
