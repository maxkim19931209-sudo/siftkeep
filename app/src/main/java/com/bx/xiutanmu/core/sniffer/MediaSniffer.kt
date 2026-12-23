package com.bx.xiutanmu.core.sniffer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import okhttp3.OkHttpClient
import okhttp3.Request
import java.util.concurrent.ConcurrentHashMap

/**
 * 基础直链嗅探器。
 *
 * 信息来源：
 * 1. WebView `shouldInterceptRequest` 观察到的网络请求（只读，不修改、不代理）；
 * 2. 页面 `<video>/<audio>/<source>` 元素的 src（JS 只读扫描）；
 * 3. 网页触发的文件下载（DownloadListener）。
 *
 * 只收集明文直链：blob:/MSE、加密分片与 DRM 内容不做任何处理。
 */
class MediaSniffer(
    private val http: OkHttpClient,
    private val scope: CoroutineScope,
    private val headersProvider: (url: String, referer: String?) -> Map<String, String>,
) {
    private val _items = MutableStateFlow<List<SniffedMedia>>(emptyList())
    val items: StateFlow<List<SniffedMedia>> = _items.asStateFlow()

    private val _pageUrl = MutableStateFlow<String?>(null)
    val pageUrl: StateFlow<String?> = _pageUrl.asStateFlow()

    private val seen = ConcurrentHashMap.newKeySet<String>()
    private val probeLimiter = Semaphore(3)

    /** 主框架开始加载新页面：页面（忽略 #锚点）变化时清空列表 */
    fun onPageStarted(url: String) {
        val old = _pageUrl.value
        _pageUrl.value = url
        if (old == null || old.substringBefore('#') != url.substringBefore('#')) clear()
    }

    /** 来自网络请求观察 */
    fun onRequest(url: String, pageUrl: String?) {
        val c = MediaClassifier.classify(url) ?: return
        add(url, c.kind, c.mimeType, FileNames.fromUrl(url, c.extension), pageUrl, "network")
    }

    /** 来自页面元素扫描 */
    fun onDomSources(urls: List<String>, pageUrl: String?) {
        for (u in urls) {
            val c = MediaClassifier.classify(u)
            if (c != null) {
                add(u, c.kind, c.mimeType, FileNames.fromUrl(u, c.extension), pageUrl, "dom")
            } else if (u.startsWith("http", ignoreCase = true)) {
                // 媒体元素的 src 即使没有扩展名也大概率是媒体，交给 HEAD 探测修正类型
                add(u, MediaKind.VIDEO, "video/mp4", FileNames.fromUrl(u, "mp4"), pageUrl, "dom")
            }
        }
    }

    /** 来自网页触发的下载 */
    fun onDownloadOffered(url: String, fileName: String, mimeType: String?, size: Long, pageUrl: String?) {
        val kind = MediaClassifier.kindForMime(mimeType)
            ?: MediaClassifier.classify(url)?.kind
            ?: MediaKind.FILE
        add(url, kind, mimeType ?: "application/octet-stream", FileNames.sanitize(fileName), pageUrl, "download", size.takeIf { it > 0 })
    }

    fun clear() {
        seen.clear()
        _items.value = emptyList()
    }

    private fun add(
        url: String,
        kind: MediaKind,
        mime: String,
        fileName: String,
        pageUrl: String?,
        source: String,
        size: Long? = null,
    ) {
        val key = url.substringBefore('#')
        if (!seen.add(key)) return
        val item = SniffedMedia(key, kind, mime, fileName, pageUrl, source, size)
        _items.update { (listOf(item) + it).take(MAX_ITEMS) }
        if (size == null && kind != MediaKind.STREAM) probe(item)
    }

    /** HEAD 探测体积与真实类型（携带与网页一致的 UA/Cookie/Referer） */
    private fun probe(item: SniffedMedia) {
        scope.launch(Dispatchers.IO) {
            probeLimiter.withPermit {
                runCatching {
                    val builder = Request.Builder().url(item.url).head()
                    headersProvider(item.url, item.pageUrl).forEach { (k, v) -> builder.header(k, v) }
                    http.newCall(builder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val len = resp.header("Content-Length")?.toLongOrNull()
                        val type = resp.header("Content-Type")?.substringBefore(';')?.trim()
                        val realKind = MediaClassifier.kindForMime(type)
                        // 明确为网页/文本的误判项直接移除
                        if (type != null && (type.startsWith("text/html") || type.startsWith("application/json"))) {
                            _items.update { list -> list.filterNot { it.url == item.url } }
                            return@use
                        }
                        _items.update { list ->
                            list.map {
                                if (it.url != item.url) it else it.copy(
                                    sizeBytes = len ?: it.sizeBytes,
                                    kind = realKind ?: it.kind,
                                    mimeType = if (realKind != null && type != null) type else it.mimeType,
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    companion object {
        private const val MAX_ITEMS = 200
    }
}
