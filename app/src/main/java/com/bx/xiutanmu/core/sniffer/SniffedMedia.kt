package com.bx.xiutanmu.core.sniffer

import java.net.URLDecoder

/**
 * 一条嗅探结果。
 *
 * @property url 媒体直链
 * @property pageUrl 发现该媒体时所在的网页（下载时作为 Referer）
 * @property source 来源：network（网络请求）/ dom（页面元素）/ download（网页触发下载）
 */
data class SniffedMedia(
    val url: String,
    val kind: MediaKind,
    val mimeType: String,
    val fileName: String,
    val pageUrl: String?,
    val source: String,
    val sizeBytes: Long? = null,
    val detectedAt: Long = System.currentTimeMillis(),
)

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
