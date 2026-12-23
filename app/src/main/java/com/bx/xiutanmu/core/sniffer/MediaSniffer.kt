package com.bx.xiutanmu.core.sniffer

import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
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
import java.util.concurrent.atomic.AtomicInteger

/**
 * 直链与 HLS（`.m3u8`）嗅探器。
 *
 * 信息来源：
 * 1. WebView `shouldInterceptRequest` 观察到的网络请求（只读，不修改、不代理）；
 * 2. 页面 `<video>/<audio>/<source>` 元素的 src（JS 只读扫描，外部已降频）；
 * 3. 网页触发的文件下载（DownloadListener）。
 *
 * 特性：
 * - `.m3u8` 异步预解析清晰度（Master Playlist）与总时长/加密标记（Media Playlist）；
 * - 探测并发限流（最多 3 并发，单页最多 40 次探测），切页时自动取消旧页在途探测；
 * - `.ts`/`.m4s` 分片仅作为低优先级兜底条目收纳（单页上限 12 条，不做 HEAD 探测）；
 * - 严禁绕过 VIP/DRM/加密流：检测到加密清单仅标记并禁止下载。
 */
class MediaSniffer(
    private val http: OkHttpClient,
    private val parentScope: CoroutineScope,
    private val headersProvider: (url: String, referer: String?) -> Map<String, String>,
) {
    private val _items = MutableStateFlow<List<SniffedMedia>>(emptyList())
    val items: StateFlow<List<SniffedMedia>> = _items.asStateFlow()

    private val _pageUrl = MutableStateFlow<String?>(null)
    val pageUrl: StateFlow<String?> = _pageUrl.asStateFlow()

    private val seen = ConcurrentHashMap.newKeySet<String>()
    private val probeLimiter = Semaphore(MAX_CONCURRENT_PROBES)
    private val probesInPage = AtomicInteger(0)
    private val segmentsInPage = AtomicInteger(0)

    @Volatile
    private var pageJob: Job = SupervisorJob()

    /** 主框架开始加载新页面：页面（忽略 #锚点）变化时清空列表并取消旧页探测 */
    fun onPageStarted(url: String) {
        val old = _pageUrl.value
        _pageUrl.value = url
        if (old == null || old.substringBefore('#') != url.substringBefore('#')) clear()
    }

    /** 来自网络请求观察 */
    fun onRequest(url: String, pageUrl: String?) {
        val c = MediaClassifier.classify(url) ?: return
        val isSegment = c.kind == MediaKind.SEGMENT
        if (isSegment && segmentsInPage.incrementAndGet() > MAX_SEGMENTS_PER_PAGE) return
        add(
            url = url,
            kind = c.kind,
            mime = c.mimeType,
            fileName = FileNames.fromUrl(url, c.extension),
            pageUrl = pageUrl,
            source = "network",
            isSegmentFallback = isSegment,
        )
    }

    /** 来自页面元素扫描 */
    fun onDomSources(urls: List<String>, pageUrl: String?) {
        for (u in urls) {
            val c = MediaClassifier.classify(u)
            if (c != null) {
                val isSegment = c.kind == MediaKind.SEGMENT
                if (isSegment && segmentsInPage.incrementAndGet() > MAX_SEGMENTS_PER_PAGE) continue
                add(u, c.kind, c.mimeType, FileNames.fromUrl(u, c.extension), pageUrl, "dom", isSegmentFallback = isSegment)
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
        add(
            url = url,
            kind = kind,
            mime = mimeType ?: "application/octet-stream",
            fileName = FileNames.sanitize(fileName),
            pageUrl = pageUrl,
            source = "download",
            size = size.takeIf { it > 0 },
            isSegmentFallback = kind == MediaKind.SEGMENT,
        )
    }

    fun clear() {
        pageJob.cancel()
        pageJob = SupervisorJob()
        seen.clear()
        probesInPage.set(0)
        segmentsInPage.set(0)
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
        isSegmentFallback: Boolean = false,
    ) {
        val key = url.substringBefore('#')
        if (!seen.add(key)) return
        val item = SniffedMedia(
            url = key,
            kind = kind,
            mimeType = mime,
            fileName = fileName,
            pageUrl = pageUrl,
            source = source,
            sizeBytes = size,
            isSegmentFallback = isSegmentFallback,
        )
        _items.update { (listOf(item) + it).take(MAX_ITEMS) }

        if (isSegmentFallback) return
        if (probesInPage.incrementAndGet() > MAX_PROBES_PER_PAGE) return

        val job = pageJob
        when {
            item.isHls -> launchM3u8Preparse(job, item)
            size == null && kind != MediaKind.STREAM -> launchHeadProbe(job, item)
        }
    }

    /** 异步预解析 `.m3u8`：提取清晰度、时长、分片数与加密/直播状态 */
    private fun launchM3u8Preparse(job: Job, item: SniffedMedia) {
        parentScope.launch(job + Dispatchers.IO) {
            probeLimiter.withPermit {
                val manifest = fetchM3u8(item.url, item.pageUrl) ?: return@withPermit
                when (manifest) {
                    is M3u8Manifest.Master -> {
                        val best = manifest.variants.firstOrNull()
                        // 对最高清晰度子流做一次二次预解析以获取时长与加密状态
                        val sub = best?.let { fetchM3u8(it.url, item.pageUrl) as? M3u8Manifest.Media }
                        updateItem(item.url) {
                            it.copy(
                                variants = manifest.variants,
                                resolution = best?.label ?: it.resolution,
                                durationSeconds = sub?.durationSeconds ?: it.durationSeconds,
                                segmentCount = sub?.segments?.size ?: it.segmentCount,
                                isEncrypted = sub?.isEncrypted ?: it.isEncrypted,
                                isLive = sub?.isLive ?: it.isLive,
                            )
                        }
                    }
                    is M3u8Manifest.Media -> {
                        updateItem(item.url) {
                            it.copy(
                                durationSeconds = manifest.durationSeconds,
                                segmentCount = manifest.segments.size,
                                isEncrypted = manifest.isEncrypted,
                                isLive = manifest.isLive,
                            )
                        }
                    }
                }
            }
        }
    }

    private fun fetchM3u8(url: String, referer: String?): M3u8Manifest? = runCatching {
        val builder = Request.Builder().url(url).get()
        headersProvider(url, referer).forEach { (k, v) -> builder.header(k, v) }
        http.newCall(builder.build()).execute().use { resp ->
            if (!resp.isSuccessful) return@use null
            val body = resp.body ?: return@use null
            val contentLen = body.contentLength()
            if (contentLen > MAX_M3U8_BYTES) return@use null
            val text = body.byteStream().bufferedReader().use { reader ->
                val sb = StringBuilder()
                val buf = CharArray(4096)
                var total = 0
                while (total < MAX_M3U8_BYTES) {
                    val n = reader.read(buf)
                    if (n < 0) break
                    sb.append(buf, 0, n)
                    total += n
                }
                sb.toString()
            }
            M3u8Parser.parse(resp.request.url.toString(), text)
        }
    }.getOrNull()

    /** HEAD 探测体积与真实类型（携带与网页一致的 UA/Cookie/Referer） */
    private fun launchHeadProbe(job: Job, item: SniffedMedia) {
        parentScope.launch(job + Dispatchers.IO) {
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
                        val becameHls = MediaClassifier.isM3u8(item.url, type)
                        updateItem(item.url) {
                            it.copy(
                                sizeBytes = len ?: it.sizeBytes,
                                kind = realKind ?: it.kind,
                                mimeType = if (realKind != null && type != null) type else it.mimeType,
                            )
                        }
                        if (becameHls) {
                            val updated = _items.value.firstOrNull { it.url == item.url }
                            if (updated != null) launchM3u8Preparse(job, updated)
                        }
                    }
                }
            }
        }
    }

    private fun updateItem(url: String, transform: (SniffedMedia) -> SniffedMedia) {
        _items.update { list -> list.map { if (it.url == url) transform(it) else it } }
    }

    companion object {
        private const val MAX_ITEMS = 200
        private const val MAX_CONCURRENT_PROBES = 3
        private const val MAX_PROBES_PER_PAGE = 40
        private const val MAX_SEGMENTS_PER_PAGE = 12
        private const val MAX_M3U8_BYTES = 2 * 1024 * 1024
    }
}
