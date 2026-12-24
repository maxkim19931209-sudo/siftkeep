package com.bx.xiutanmu.core.sniffer

import com.bx.xiutanmu.core.audio.AudioFormats

/** 媒体类别 */
enum class MediaKind(val label: String) {
    VIDEO("视频"),
    AUDIO("音频"),
    /** m3u8 / mpd 等流媒体清单 */
    STREAM("流媒体"),
    /** .ts / .m4s 等分片兜底条目 */
    SEGMENT("分片"),
    IMAGE("图片"),
    FILE("文件"),
}

/** 分类结果 */
data class Classified(val kind: MediaKind, val mimeType: String, val extension: String)

/**
 * 纯规则的直链媒体分类器（无 Android 依赖，可单元测试）。
 *
 * 依据 URL 路径扩展名判断，并兼容常见「查询参数携带 mime」的写法；
 * `.ts` / `.m4s` 等分片归为 [MediaKind.SEGMENT] 作兜底（由 UI 降透明灰显警示），
 * 忽略 `.key` 及 blob:/data: 地址。
 */
object MediaClassifier {

    private val VIDEO_EXT = mapOf(
        "mp4" to "video/mp4",
        "m4v" to "video/x-m4v",
        "webm" to "video/webm",
        "mkv" to "video/x-matroska",
        "mov" to "video/quicktime",
        "flv" to "video/x-flv",
        "3gp" to "video/3gpp",
        "avi" to "video/x-msvideo",
    )

    private val STREAM_EXT = mapOf(
        "m3u8" to "application/vnd.apple.mpegurl",
        "mpd" to "application/dash+xml",
    )

    private val SEGMENT_EXT = mapOf(
        "ts" to "video/mp2t",
        "m4s" to "video/iso.segment",
        "m4f" to "video/iso.segment",
        "cmfv" to "video/mp4",
        "cmfa" to "audio/mp4",
    )

    private val IGNORED_EXT = setOf("key", "apk")
    private const val APK_MIME = "application/vnd.android.package-archive"

    /** 是否为应排除的安装包（.apk 或 APK MIME） */
    fun isExcludedPackage(url: String, mimeType: String? = null, fileName: String? = null): Boolean {
        val m = mimeType?.lowercase()?.substringBefore(';')?.trim()
        if (m == APK_MIME) return true
        val pathExt = url.substringBefore('#').substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase()
        if (pathExt == "apk") return true
        val nameExt = fileName?.substringAfterLast('.', "")?.lowercase()
        return nameExt == "apk"
    }

    fun classify(url: String): Classified? {
        val lower = url.lowercase()
        if (!lower.startsWith("http://") && !lower.startsWith("https://")) return null
        val noFragment = url.substringBefore('#')
        val path = noFragment.substringBefore('?')
        val lastSegment = path.substringAfterLast('/')
        val ext = lastSegment.substringAfterLast('.', "").lowercase()

        if (ext in IGNORED_EXT) return null
        VIDEO_EXT[ext]?.let { return Classified(MediaKind.VIDEO, it, ext) }
        AudioFormats.mimeForExtension(ext)?.let { return Classified(MediaKind.AUDIO, it, ext) }
        STREAM_EXT[ext]?.let { return Classified(MediaKind.STREAM, it, ext) }
        SEGMENT_EXT[ext]?.let { return Classified(MediaKind.SEGMENT, it, ext) }

        // 查询参数中的 mime 提示，例如 mime=video%2Fmp4、mime_type=video_mp4
        val query = noFragment.substringAfter('?', "").lowercase()
        if (query.isNotEmpty()) {
            if (MIME_VIDEO_HINT.containsMatchIn(query)) return Classified(MediaKind.VIDEO, "video/mp4", "mp4")
            if (MIME_AUDIO_HINT.containsMatchIn(query)) return Classified(MediaKind.AUDIO, "audio/mp4", "m4a")
        }
        return null
    }

    /** 是否为 HLS `.m3u8` 清单 */
    fun isM3u8(url: String, mimeType: String? = null): Boolean {
        val path = url.substringBefore('#').substringBefore('?').lowercase()
        if (path.endsWith(".m3u8")) return true
        val m = mimeType?.lowercase()?.substringBefore(';')?.trim()
        return m == "application/vnd.apple.mpegurl" || m == "application/x-mpegurl"
    }

    /** 根据 MIME 推断类别（用于下载监听、HEAD 探测结果修正） */
    fun kindForMime(mime: String?): MediaKind? {
        val m = mime?.lowercase()?.substringBefore(';')?.trim() ?: return null
        return when {
            m.startsWith("video/") -> MediaKind.VIDEO
            m.startsWith("audio/") -> MediaKind.AUDIO
            m.startsWith("image/") -> MediaKind.IMAGE
            m == "application/vnd.apple.mpegurl" || m == "application/x-mpegurl" || m == "application/dash+xml" -> MediaKind.STREAM
            else -> null
        }
    }

    /** MIME → 扩展名 */
    fun extensionForMime(mime: String?): String? {
        val m = mime?.lowercase()?.substringBefore(';')?.trim() ?: return null
        VIDEO_EXT.entries.firstOrNull { it.value == m }?.let { return it.key }
        STREAM_EXT.entries.firstOrNull { it.value == m }?.let { return it.key }
        SEGMENT_EXT.entries.firstOrNull { it.value == m }?.let { return it.key }
        AudioFormats.extensionForMime(m)?.let { return it }
        return when (m) {
            "image/jpeg" -> "jpg"
            "image/png" -> "png"
            "image/gif" -> "gif"
            "image/webp" -> "webp"
            "image/avif" -> "avif"
            "image/heic" -> "heic"
            "image/svg+xml" -> "svg"
            "image/bmp" -> "bmp"
            else -> null
        }
    }

    private val MIME_VIDEO_HINT = Regex("(^|&)(mime|mime_type|mimetype|type)=video(%2f|/|_)")
    private val MIME_AUDIO_HINT = Regex("(^|&)(mime|mime_type|mimetype|type)=audio(%2f|/|_)")
}
