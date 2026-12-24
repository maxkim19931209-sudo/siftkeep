package com.bx.xiutanmu.core.sniffer

import com.bx.xiutanmu.core.browser.autoTagged
import com.bx.xiutanmu.core.resolver.AuthorFeedFetcher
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
import java.net.URI
import java.util.Locale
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

    @Volatile
    private var currentPageTitle: String? = null

    @Volatile
    private var currentPageCover: String? = null

    /** 主框架开始加载新页面：页面（忽略 #锚点）变化时清空列表并取消旧页探测 */
    fun onPageStarted(url: String) {
        val old = _pageUrl.value
        _pageUrl.value = url
        if (old == null || old.substringBefore('#') != url.substringBefore('#')) clear()
        if (AuthorFeedFetcher.isYouTubeVideoUrl(url)) {
            add(
                url = url,
                kind = MediaKind.VIDEO,
                mime = "video/mp4",
                fileName = "YouTube 视频（点击用 yt-dlp 解析）",
                pageUrl = url,
                source = "ytdlp",
                skipProbe = true,
            )
        }
    }

    /** 更新当前页面的候选标题与封面（og:title → h1 → document.title → 描述；video poster → og:image → 大图） */
    fun onPageTitle(
        ogTitle: String?,
        h1Title: String?,
        docTitle: String?,
        descFallback: String? = null,
        coverUrl: String? = null,
    ) {
        if (!coverUrl.isNullOrBlank() && coverUrl.startsWith("http") &&
            !com.bx.xiutanmu.core.download.ThumbnailCache.isBlockedCoverUrl(coverUrl)
        ) {
            currentPageCover = coverUrl
        }
        val cleaned = TitleCleaner.pickAndClean(ogTitle, h1Title, docTitle, descFallback)
        if (cleaned != null) currentPageTitle = cleaned
        if (cleaned == null && currentPageCover == null) return
        val pageIsLive = isLivePageUrl(_pageUrl.value)
        _items.update { list ->
            list.map { item ->
                // 非直播间页面的预加载直播流绝不套用当前点播视频标题
                if (item.isSegmentFallback || item.kind == MediaKind.IMAGE || (item.isLive && !pageIsLive)) item
                else item.copy(
                    fileName = if (cleaned != null) TitleCleaner.toFileName(cleaned, null, item.fileName) else item.fileName,
                    coverUrl = item.coverUrl ?: currentPageCover,
                )
            }
        }
    }

    /** 查找同页面下的互补音/视频轨（供 DASH 分离流自动合并使用） */
    fun findCompanionTrack(pageUrl: String?, needAudio: Boolean, excludeUrl: String): SniffedMedia? {
        val list = _items.value
        val samePage = if (!pageUrl.isNullOrBlank()) {
            list.filter { it.pageUrl == pageUrl && it.url != excludeUrl && !it.isLive && !it.isEncrypted }
        } else {
            list.filter { it.url != excludeUrl && !it.isLive && !it.isEncrypted }
        }
        return if (needAudio) {
            samePage.firstOrNull { it.kind == MediaKind.AUDIO || it.mimeType.startsWith("audio/") }
                ?: samePage.filter { !it.isSegmentFallback && (it.sizeBytes ?: Long.MAX_VALUE) < 5L * 1024 * 1024 }
                    .minByOrNull { it.sizeBytes ?: Long.MAX_VALUE }
        } else {
            samePage.filter { it.kind == MediaKind.VIDEO && !it.isSegmentFallback }
                .maxByOrNull { it.sizeBytes ?: 0L }
        }
    }

    /** 来自网络请求观察 */
    fun onRequest(url: String, pageUrl: String?) {
        if (isBlacklistedMediaHost(url)) return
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
            if (isBlacklistedMediaHost(u)) continue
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
        if (MediaClassifier.isExcludedPackage(url, mimeType, fileName)) return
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
        currentPageTitle = null
        currentPageCover = null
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
        skipProbe: Boolean = false,
    ) {
        val key = url.substringBefore('#')
        if (!seen.add(key)) return
        val looksLive = isLiveStreamUrl(key)
        val pageIsLive = isLivePageUrl(pageUrl ?: _pageUrl.value)
        // 当前为点播视频页且非直播间页时，直接过滤 pull-flv-*.douyincdn.com 等预加载直播流，不混入识别列表也不套用当前视频标题
        if (looksLive && !pageIsLive && isPreloadedDouyinLiveUrl(key)) {
            return
        }
        val effectiveSegmentFallback = isSegmentFallback || (looksLive && !pageIsLive)
        val rawName = if (skipProbe) {
            fileName
        } else if (looksLive && !fileName.contains("直播")) {
            val ext = fileName.substringAfterLast('.', "flv")
            val base = if (pageIsLive) (currentPageTitle?.takeIf { it.isNotBlank() } ?: "直播流") else "预加载直播流"
            FileNames.sanitize("${base}_直播.$ext")
        } else if (!effectiveSegmentFallback && kind != MediaKind.IMAGE) {
            val cleaned = currentPageTitle?.takeIf { it.isNotBlank() }
            if (cleaned != null) {
                TitleCleaner.toFileName(cleaned, null, fileName)
            } else if (isDouyinVodUrl(key)) {
                formatDouyinFallbackName(size)
            } else {
                fileName
            }
        } else {
            fileName
        }
        val item = SniffedMedia(
            url = key,
            kind = kind,
            mimeType = mime,
            fileName = rawName,
            pageUrl = pageUrl,
            source = source,
            sizeBytes = size,
            isLive = looksLive,
            isSegmentFallback = effectiveSegmentFallback,
            coverUrl = if (!effectiveSegmentFallback) currentPageCover else null,
        )
        _items.update { list -> mergeWithMirrorDedup(list, item).take(MAX_ITEMS) }

        if (skipProbe || isSegmentFallback) return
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
        val builder = Request.Builder().url(url).get().autoTagged()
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
                    val builder = Request.Builder().url(item.url).head().autoTagged()
                    headersProvider(item.url, item.pageUrl).forEach { (k, v) -> builder.header(k, v) }
                    http.newCall(builder.build()).execute().use { resp ->
                        if (!resp.isSuccessful) return@use
                        val len = resp.header("Content-Length")?.toLongOrNull()
                        val type = resp.header("Content-Type")?.substringBefore(';')?.trim()
                        val realKind = MediaClassifier.kindForMime(type)
                        // 明确为网页/文本/安装包的误判项直接移除
                        if (MediaClassifier.isExcludedPackage(item.url, type) ||
                            (type != null && (type.startsWith("text/html") || type.startsWith("application/json")))
                        ) {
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
        _items.update { list ->
            val updated = list.map { if (it.url == url) transform(it) else it }
            val target = updated.firstOrNull { it.url == url } ?: return@update updated
            // HEAD 探测拿到 Content-Length 后再执行一次跨 CDN 镜像去重（保留最新项）
            val others = updated.filterNot { it.url == url }
            mergeWithMirrorDedup(others, target)
        }
    }

    companion object {
        private const val MAX_ITEMS = 200
        private const val MAX_CONCURRENT_PROBES = 3
        private const val MAX_PROBES_PER_PAGE = 40
        private const val MAX_SEGMENTS_PER_PAGE = 12
        private const val MAX_M3U8_BYTES = 2 * 1024 * 1024

        private val VIDEO_ID_KEYS = setOf("video_id", "vid", "file_id", "item_id", "media_id")
        private val MULTI_PART_TLDS = setOf("com.cn", "net.cn", "org.cn", "gov.cn", "co.uk", "co.jp")

        /**
         * 跨 CDN 镜像去重：同一根域名、相同文件类型，且 Content-Length 完全一致或 path/核心 video_id 相同，
         * 直接合并为一条（保留最新项，继承已有探测元数据）。
         */
        internal fun mergeWithMirrorDedup(existing: List<SniffedMedia>, incoming: SniffedMedia): List<SniffedMedia> {
            val dupIndex = existing.indexOfFirst { isMirrorDuplicate(it, incoming) }
            if (dupIndex < 0) return listOf(incoming) + existing
            val old = existing[dupIndex]
            // 抖音同域多条预加载/低清流合并时：优先保留 DOM 正在播放且体积更大的主视频轨
            val preferOld = isDouyinVodUrl(old.url) && isDouyinVodUrl(incoming.url) && (
                (old.source == "dom" && incoming.source != "dom") ||
                    ((old.sizeBytes ?: 0L) > (incoming.sizeBytes ?: 0L) && incoming.source != "dom")
                )
            val primary = if (preferOld) old else incoming
            val secondary = if (preferOld) incoming else old
            val mergedSize = maxOf(primary.sizeBytes ?: -1L, secondary.sizeBytes ?: -1L).takeIf { it > 0L }
            val mergedName = if (isDouyinVodUrl(primary.url) && primary.fileName.startsWith("抖音视频")) {
                formatDouyinFallbackName(mergedSize)
            } else {
                primary.fileName
            }
            val merged = primary.copy(
                fileName = mergedName,
                sizeBytes = mergedSize,
                durationSeconds = primary.durationSeconds ?: secondary.durationSeconds,
                resolution = primary.resolution ?: secondary.resolution,
                variants = primary.variants.ifEmpty { secondary.variants },
                segmentCount = primary.segmentCount ?: secondary.segmentCount,
                isEncrypted = primary.isEncrypted || secondary.isEncrypted,
                isLive = primary.isLive || secondary.isLive,
                coverUrl = primary.coverUrl ?: secondary.coverUrl,
            )
            val rest = existing.filterIndexed { index, _ -> index != dupIndex }
            return listOf(merged) + rest
        }

        internal fun isMirrorDuplicate(a: SniffedMedia, b: SniffedMedia): Boolean {
            if (a.url == b.url) return true
            if (a.kind != b.kind) return false
            if (a.isSegmentFallback || b.isSegmentFallback) return false

            val rootA = rootDomainOf(a.url) ?: return false
            val rootB = rootDomainOf(b.url) ?: return false
            if (rootA != rootB) return false

            // 条件 1：Content-Length 完全一致
            if (a.sizeBytes != null && a.sizeBytes > 0L && a.sizeBytes == b.sizeBytes) {
                return true
            }
            // 条件 1b：同根域的「不同 CDN 节点」、扩展名相同、体积相近（误差 ≤ 0.5%，且均 ≥ 512 KB）
            if (isNearSizeMirror(a, b)) {
                return true
            }
            // 条件 2：核心 video_id 查询参数相同
            val idA = extractCoreVideoId(a.url)
            val idB = extractCoreVideoId(b.url)
            if (idA != null && idA == idB) {
                return true
            }
            // 条件 3：URL path 完全相同（忽略主机与签名 query）
            val pathA = normalizedPathOf(a.url)
            val pathB = normalizedPathOf(b.url)
            if (pathA != null && pathA == pathB) return true

            // 条件 4：直播流同根域同格式（如多条 flive.douyincdn.com 的 .flv 或同清晰度 .m3u8）按流名去重合并
            if ((a.isLive || b.isLive) && extOf(a.url) == extOf(b.url)) {
                val stemA = liveStreamStem(a.url)
                val stemB = liveStreamStem(b.url)
                if (stemA != null && stemA == stemB) return true
            }
            // 条件 5：douyinvod.com 同页面短时间内多条预加载/低清视频流自动折叠，仅保留主视频（优先 DOM 正在播放且体积最大）
            if (isDouyinVodUrl(a.url) && isDouyinVodUrl(b.url) && a.kind == MediaKind.VIDEO && b.kind == MediaKind.VIDEO) {
                return true
            }
            return false
        }

        internal fun isDouyinVodUrl(url: String): Boolean {
            val root = rootDomainOf(url) ?: return false
            return root == "douyinvod.com" || root == "zjcdn.com"
        }

        internal fun formatDouyinFallbackName(sizeBytes: Long?): String {
            if (sizeBytes == null || sizeBytes <= 0L) return "抖音视频.mp4"
            val mb = sizeBytes / (1024.0 * 1024.0)
            val label = if (mb >= 1.0) String.format(Locale.US, "%.1f MB", mb) else "${(sizeBytes / 1024).coerceAtLeast(1)} KB"
            return "抖音视频 · $label.mp4"
        }

        internal fun isLivePageUrl(pageUrl: String?): Boolean {
            val l = pageUrl?.lowercase(Locale.US).orEmpty()
            if (l.isEmpty()) return false
            return l.contains("live.douyin.com") ||
                l.contains("webcast.amemv.com") ||
                l.contains("live.bilibili.com") ||
                l.contains("/live/") ||
                l.contains("/webcast/")
        }

        internal fun isPreloadedDouyinLiveUrl(url: String): Boolean {
            val l = url.lowercase(Locale.US)
            return l.contains("douyincdn.com") && (l.contains("pull-flv") || l.contains("pull-hls") || l.contains("flive."))
        }

        private fun isLiveStreamUrl(url: String): Boolean {
            val l = url.lowercase(Locale.US)
            val ext = extOf(url)
            if (ext != "flv" && ext != "m3u8") return false
            return l.contains("flive.") || l.contains("pull-") || l.contains("douyincdn.com") || l.contains("/live/")
        }

        /** 嗅探黑名单域名（推广宣传片等干扰源） */
        internal fun isBlacklistedMediaHost(url: String): Boolean {
            val root = rootDomainOf(url) ?: return false
            return root == "bytednsdoc.com"
        }

        private fun liveStreamStem(url: String): String? {
            val last = url.substringBefore('#').substringBefore('?').substringAfterLast('/').substringBeforeLast('.')
            if (last.length < 6) return null
            // 去掉常见清晰度/码率后缀（如 _or4 / _sd5 / _hd5 / _uhd）后比对主流名
            return last.replace(Regex("""_(or|sd|hd|uhd|ld|md|origin)\d*$""", RegexOption.IGNORE_CASE), "")
        }

        private const val NEAR_SIZE_MIN_BYTES = 512L * 1024
        private const val NEAR_SIZE_RATIO = 0.005

        private fun isNearSizeMirror(a: SniffedMedia, b: SniffedMedia): Boolean {
            val sa = a.sizeBytes ?: return false
            val sb = b.sizeBytes ?: return false
            if (sa < NEAR_SIZE_MIN_BYTES || sb < NEAR_SIZE_MIN_BYTES) return false
            val hostA = runCatching { URI(a.url).host }.getOrNull() ?: return false
            val hostB = runCatching { URI(b.url).host }.getOrNull() ?: return false
            if (hostA.equals(hostB, ignoreCase = true)) return false // 同一节点的不同文件不视为镜像
            if (extOf(a.url) != extOf(b.url)) return false
            val diff = kotlin.math.abs(sa - sb).toDouble()
            return diff <= maxOf(sa, sb) * NEAR_SIZE_RATIO
        }

        private fun extOf(url: String): String =
            url.substringBefore('#').substringBefore('?').substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.US)

        internal fun rootDomainOf(url: String): String? {
            val host = runCatching { URI(url).host?.lowercase(Locale.US)?.trimEnd('.') }.getOrNull()
                ?: return null
            val parts = host.split('.').filter { it.isNotEmpty() }
            if (parts.size < 2) return host
            val lastTwo = "${parts[parts.size - 2]}.${parts[parts.size - 1]}"
            return if (lastTwo in MULTI_PART_TLDS && parts.size >= 3) {
                "${parts[parts.size - 3]}.$lastTwo"
            } else {
                lastTwo
            }
        }

        private fun extractCoreVideoId(url: String): String? {
            val query = url.substringBefore('#').substringAfter('?', "")
            if (query.isEmpty()) return null
            for (pair in query.split('&')) {
                val eq = pair.indexOf('=')
                if (eq <= 0) continue
                val k = pair.substring(0, eq).lowercase(Locale.US)
                if (k in VIDEO_ID_KEYS) {
                    val v = pair.substring(eq + 1).trim()
                    if (v.isNotEmpty()) return "$k=$v"
                }
            }
            return null
        }

        private fun normalizedPathOf(url: String): String? {
            val path = runCatching { URI(url).path }.getOrNull()?.trimEnd('/') ?: return null
            // 过滤掉过短的通用路径（如 /play 或 /video）以免误合并不同视频
            if (path.length < 8 || path.count { it == '/' } < 1) return null
            return path
        }
    }
}
