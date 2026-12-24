package com.bx.xiutanmu.core.sniffer

import java.net.URLDecoder

/**
 * 一条嗅探结果。
 *
 * @property url 媒体直链或 `.m3u8` 清单地址
 * @property pageUrl 发现该媒体时所在的网页（下载时作为 Referer）
 * @property source 来源：network（网络请求）/ dom（页面元素）/ download（网页触发下载）
 * @property durationSeconds 预解析得到的时长（秒）；`.m3u8` 由 `#EXTINF` 累加得到
 * @property resolution 清晰度标签（如 `1080p` / `720p`）
 * @property variants Master `.m3u8` 解析出的多清晰度变体列表
 * @property segmentCount Media `.m3u8` 分片总数
 * @property isEncrypted 是否检测到非 NONE 的加密标记（加密流严禁绕过/下载）
 * @property isLive 是否为直播流（无 `#EXT-X-ENDLIST`）
 * @property isSegmentFallback 是否为分片兜底条目（UI 降透明灰显警示）
 */
data class SniffedMedia(
    val url: String,
    val kind: MediaKind,
    val mimeType: String,
    val fileName: String,
    val pageUrl: String?,
    val source: String,
    val sizeBytes: Long? = null,
    val durationSeconds: Double? = null,
    val resolution: String? = null,
    val variants: List<M3u8Variant> = emptyList(),
    val segmentCount: Int? = null,
    val isEncrypted: Boolean = false,
    val isLive: Boolean = false,
    val isSegmentFallback: Boolean = false,
    val coverUrl: String? = null,
    val detectedAt: Long = System.currentTimeMillis(),
) {
    /**
     * 是否属于 `<60s` 视频短片段：
     * - 仅对非直播视频与视频流生效，默认折叠不删；
     * - 直播流（[isLive]）与音频（[MediaKind.AUDIO]）均自动绕过 60s 规则，永远返回 false。
     */
    val isShortVideo: Boolean
        get() = !isLive &&
            (kind == MediaKind.VIDEO || kind == MediaKind.STREAM) &&
            durationSeconds != null &&
            durationSeconds > 0.0 &&
            durationSeconds < SHORT_VIDEO_THRESHOLD_SEC

    /** 是否为 HLS `.m3u8` 条目 */
    val isHls: Boolean
        get() = kind == MediaKind.STREAM && MediaClassifier.isM3u8(url, mimeType)

    /** 本版本是否支持直接下载 */
    val canDownload: Boolean
        get() = when {
            isEncrypted || isLive -> false
            kind == MediaKind.STREAM -> isHls
            else -> true
        }

    companion object {
        const val SHORT_VIDEO_THRESHOLD_SEC = 60.0
    }
}

/** 嗅探结果三段分类（与 UI 分段切换一致） */
enum class SniffBucket {
    /** 常规视频（含 ≥60s 或时长未知的直链视频与 `.m3u8`） */
    VIDEO,
    /** 音频（自动绕过 60s 规则） */
    AUDIO,
    /** 其他/短片段：`<60s` 短视频、图片/其他文件、分片兜底条目 */
    OTHER_OR_SHORT,
}

/** 归类工具：供 UI 与单元测试共用 */
object SniffBuckets {

    fun bucketOf(item: SniffedMedia): SniffBucket = when {
        item.kind == MediaKind.AUDIO -> SniffBucket.AUDIO
        item.isSegmentFallback || item.kind == MediaKind.SEGMENT -> SniffBucket.OTHER_OR_SHORT
        item.kind == MediaKind.IMAGE || item.kind == MediaKind.FILE -> SniffBucket.OTHER_OR_SHORT
        item.isShortVideo -> SniffBucket.OTHER_OR_SHORT
        else -> SniffBucket.VIDEO
    }

    /**
     * 常规视频列表（不含 <60s 短视频）：
     * 同页同根域同时长若同时检出明文流与加密流，明文可下载流置顶、加密重复项折叠置底（由 [encryptedDuplicates] 返回）。
     */
    fun mainVideos(items: List<SniffedMedia>): List<SniffedMedia> {
        val all = items.filter { bucketOf(it) == SniffBucket.VIDEO }
        val dupEncrypted = encryptedDuplicateUrls(all)
        return all.filterNot { it.url in dupEncrypted }
            .sortedWith(
                compareByDescending<SniffedMedia> { it.canDownload }
                    .thenByDescending { it.url.contains("douyinvod.com", ignoreCase = true) },
            )
    }

    /** 与同域名同时长明文流重复的加密流（折叠置底） */
    fun encryptedDuplicates(items: List<SniffedMedia>): List<SniffedMedia> {
        val all = items.filter { bucketOf(it) == SniffBucket.VIDEO }
        val dupUrls = encryptedDuplicateUrls(all)
        return all.filter { it.url in dupUrls }
    }

    private fun encryptedDuplicateUrls(videos: List<SniffedMedia>): Set<String> {
        val clearStreams = videos.filter { !it.isEncrypted && it.canDownload && it.durationSeconds != null }
        if (clearStreams.isEmpty()) return emptySet()
        return videos.filter { enc ->
            enc.isEncrypted && enc.durationSeconds != null && clearStreams.any { clear ->
                MediaSniffer.rootDomainOf(enc.url) == MediaSniffer.rootDomainOf(clear.url) &&
                    kotlin.math.abs((enc.durationSeconds) - (clear.durationSeconds ?: 0.0)) <= 2.0
            }
        }.map { it.url }.toHashSet()
    }

    /** `<60s` 短视频列表（默认折叠不删） */
    fun shortVideos(items: List<SniffedMedia>): List<SniffedMedia> =
        items.filter { it.isShortVideo }

    /** 音频列表（自动绕过 60s 规则） */
    fun audios(items: List<SniffedMedia>): List<SniffedMedia> =
        items.filter { bucketOf(it) == SniffBucket.AUDIO }

    /**
     * 其他/短片段列表：短视频在前，其他文件居中，分片兜底置底；
     * 若当前页已检出某根域的 `.m3u8`，自动去噪折叠同源 `*.m4s` / `*.ts` 实时分片。
     */
    fun othersAndShort(items: List<SniffedMedia>): List<SniffedMedia> {
        val m3u8Roots = items.filter { it.isHls }.mapNotNull { MediaSniffer.rootDomainOf(it.url) }.toHashSet()
        return items.filter { bucketOf(it) == SniffBucket.OTHER_OR_SHORT }
            .filterNot { it.isSegmentFallback && m3u8Roots.isNotEmpty() && MediaSniffer.rootDomainOf(it.url) in m3u8Roots }
            .sortedBy {
                when {
                    it.isShortVideo -> 0
                    !it.isSegmentFallback -> 1
                    else -> 2
                }
            }
    }
}

/** 文件名工具 */
object FileNames {
    private val ILLEGAL = Regex("[\\\\/:*?\"<>|\\p{Cntrl}]")

    /** 清理非法字符并限制长度，保留扩展名 */
    fun sanitize(name: String, maxLength: Int = 96): String {
        val cleaned = ILLEGAL.replace(name, "_").trim().trim('.')
        if (cleaned.isEmpty()) return "file"
        if (cleaned.length <= maxLength) return cleaned
        val ext = cleaned.substringAfterLast('.', "")
        val base = cleaned.substringBeforeLast('.')
        val keep = (maxLength - ext.length - 1).coerceAtLeast(8)
        return if (ext.isNotEmpty() && ext.length <= 6) base.take(keep) + "." + ext else cleaned.take(maxLength)
    }

    /**
     * 从 URL 推导文件名；若无合适扩展名则用 [fallbackExt] 补全。
     */
    fun fromUrl(url: String, fallbackExt: String?, prefix: String = "xiutanmu"): String {
        val path = url.substringBefore('#').substringBefore('?')
        val last = runCatching { URLDecoder.decode(path.substringAfterLast('/'), "UTF-8") }
            .getOrDefault(path.substringAfterLast('/'))
        var name = last.ifBlank { "${prefix}_${System.currentTimeMillis()}" }
        val ext = name.substringAfterLast('.', "")
        if (fallbackExt != null && (ext.isEmpty() || ext.length > 5)) {
            name = "$name.$fallbackExt"
        }
        return sanitize(name)
    }
}
