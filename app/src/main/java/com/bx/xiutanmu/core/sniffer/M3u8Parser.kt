package com.bx.xiutanmu.core.sniffer

import java.net.URI
import java.util.Locale

/** Master Playlist 中的单个清晰度变体 */
data class M3u8Variant(
    val url: String,
    val resolution: String?,
    val width: Int?,
    val height: Int?,
    val bandwidth: Long?,
    val label: String,
)

/** Media Playlist 中的单个媒体分片 */
data class M3u8Segment(
    val url: String,
    val durationSeconds: Double,
)

/** `.m3u8` 清单解析结果 */
sealed interface M3u8Manifest {
    data class Master(val variants: List<M3u8Variant>) : M3u8Manifest

    data class Media(
        val segments: List<M3u8Segment>,
        val durationSeconds: Double,
        val isEncrypted: Boolean,
        val encryptionMethod: String?,
        val initSegmentUrl: String?,
        val isLive: Boolean,
    ) : M3u8Manifest
}

/**
 * 纯 Kotlin 的 HLS（RFC 8216）`.m3u8` 清单解析器（无 Android 依赖，可单元测试）。
 *
 * 仅解析公开明文清单中的清晰度、时长、分片地址与加密标记；
 * 检测到 `METHOD` 非 `NONE` 的 `#EXT-X-KEY` 时仅记录 `isEncrypted = true`，不做任何解密或绕过。
 */
object M3u8Parser {

    private val ATTR_REGEX = Regex("""([A-Z0-9-]+)=("([^"]*)"|([^,]*))""")

    fun parse(baseUrl: String, content: String): M3u8Manifest? {
        val lines = content.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .toList()
        if (lines.none { it.startsWith("#EXTM3U") }) return null

        val isMaster = lines.any { it.startsWith("#EXT-X-STREAM-INF:") }
        return if (isMaster) parseMaster(baseUrl, lines) else parseMedia(baseUrl, lines)
    }

    private fun parseMaster(baseUrl: String, lines: List<String>): M3u8Manifest.Master {
        val variants = mutableListOf<M3u8Variant>()
        var pendingAttrs: Map<String, String>? = null

        for (line in lines) {
            if (line.startsWith("#EXT-X-STREAM-INF:")) {
                pendingAttrs = parseAttributes(line.substringAfter(':'))
            } else if (!line.startsWith("#") && pendingAttrs != null) {
                val attrs = pendingAttrs
                pendingAttrs = null
                val resolved = resolveUrl(baseUrl, line)
                val res = attrs["RESOLUTION"]
                val dims = res?.lowercase(Locale.US)?.split('x')
                val width = dims?.getOrNull(0)?.toIntOrNull()
                val height = dims?.getOrNull(1)?.toIntOrNull()
                val bandwidth = attrs["BANDWIDTH"]?.toLongOrNull()
                val name = attrs["NAME"]?.takeIf { it.isNotBlank() }
                val label = buildVariantLabel(height, width, bandwidth, name)
                variants += M3u8Variant(
                    url = resolved,
                    resolution = res,
                    width = width,
                    height = height,
                    bandwidth = bandwidth,
                    label = label,
                )
            }
        }
        val sorted = variants
            .distinctBy { it.url }
            .sortedWith(
                compareByDescending<M3u8Variant> { it.height ?: 0 }
                    .thenByDescending { it.bandwidth ?: 0L },
            )
        return M3u8Manifest.Master(sorted)
    }

    private fun parseMedia(baseUrl: String, lines: List<String>): M3u8Manifest.Media {
        val segments = mutableListOf<M3u8Segment>()
        var pendingDuration: Double? = null
        var isEncrypted = false
        var encryptionMethod: String? = null
        var initSegmentUrl: String? = null
        var hasEndList = false
        var playlistType: String? = null
        var mediaSequence = 0L

        for (line in lines) {
            when {
                line.startsWith("#EXT-X-MEDIA-SEQUENCE:") -> {
                    mediaSequence = line.substringAfter(':').trim().toLongOrNull() ?: 0L
                }
                line.startsWith("#EXT-X-KEY:") -> {
                    val method = parseAttributes(line.substringAfter(':'))["METHOD"]?.uppercase(Locale.US)
                    if (!method.isNullOrEmpty() && method != "NONE") {
                        isEncrypted = true
                        encryptionMethod = method
                    }
                }
                line.startsWith("#EXT-X-MAP:") -> {
                    val uri = parseAttributes(line.substringAfter(':'))["URI"]
                    if (!uri.isNullOrBlank() && initSegmentUrl == null) {
                        initSegmentUrl = resolveUrl(baseUrl, uri)
                    }
                }
                line.startsWith("#EXT-X-PLAYLIST-TYPE:") -> {
                    playlistType = line.substringAfter(':').trim().uppercase(Locale.US)
                }
                line.startsWith("#EXT-X-ENDLIST") -> {
                    hasEndList = true
                }
                line.startsWith("#EXTINF:") -> {
                    val rawDur = line.substringAfter(':').substringBefore(',').trim()
                    pendingDuration = rawDur.toDoubleOrNull()?.coerceAtLeast(0.0) ?: 0.0
                }
                !line.startsWith("#") && pendingDuration != null -> {
                    segments += M3u8Segment(resolveUrl(baseUrl, line), pendingDuration)
                    pendingDuration = null
                }
            }
        }

        val totalDuration = segments.sumOf { it.durationSeconds }
        // 按 EXT-X-ENDLIST 缺失 + 滑窗特征（MEDIA-SEQUENCE > 0 或非 VOD）判定 LIVE
        val isLive = !hasEndList && (mediaSequence > 0L || playlistType != "VOD") && segments.isNotEmpty()
        return M3u8Manifest.Media(
            segments = segments,
            durationSeconds = totalDuration,
            isEncrypted = isEncrypted,
            encryptionMethod = encryptionMethod,
            initSegmentUrl = initSegmentUrl,
            isLive = isLive,
        )
    }

    private fun parseAttributes(raw: String): Map<String, String> {
        val out = LinkedHashMap<String, String>()
        for (m in ATTR_REGEX.findAll(raw)) {
            val key = m.groupValues[1].uppercase(Locale.US)
            val value = m.groupValues[3].ifEmpty { m.groupValues[4] }
            out[key] = value
        }
        return out
    }

    private fun buildVariantLabel(height: Int?, width: Int?, bandwidth: Long?, name: String?): String = when {
        height != null && height > 0 -> "${height}p"
        width != null && width > 0 -> "${width}w"
        !name.isNullOrBlank() -> name
        bandwidth != null && bandwidth > 0 -> {
            val mbps = bandwidth / 1_000_000.0
            if (mbps >= 1.0) String.format(Locale.US, "%.1f Mbps", mbps)
            else "${bandwidth / 1000} Kbps"
        }
        else -> "默认画质"
    }

    /** 将清单内的相对路径解析为完整 URL */
    fun resolveUrl(baseUrl: String, ref: String): String {
        val trimmed = ref.trim()
        if (trimmed.startsWith("http://", true) || trimmed.startsWith("https://", true)) {
            return trimmed
        }
        return runCatching { URI(baseUrl).resolve(trimmed).toString() }.getOrDefault(trimmed)
    }
}
