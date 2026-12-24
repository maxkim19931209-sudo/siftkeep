package com.bx.xiutanmu.core.ai

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.StatFs
import androidx.appcompat.app.AppCompatDelegate
import androidx.core.content.ContextCompat
import androidx.core.os.LocaleListCompat
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.BuildConfig
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.diagnostics.DiagnosticsLog
import com.bx.xiutanmu.core.download.DownloadRequest
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.core.resolver.AuthorFeedFetcher
import com.bx.xiutanmu.core.resolver.YtDlpBridge
import com.bx.xiutanmu.core.settings.SearchEngine
import com.bx.xiutanmu.core.settings.ThemeMode
import com.bx.xiutanmu.core.sniffer.MediaKind
import com.bx.xiutanmu.core.sniffer.TitleCleaner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import kotlin.coroutines.resume

/**
 * 全套 17 个受控「软件管家」本地工具执行器，供 BYOK AI 助手通过 Function Calling 调用。
 *
 * 硬红线：
 * - 绝不暴露 Cookie 明文、API Key、Keystore、NAS Token 或私密磁盘路径；
 * - 绝不删除相册/磁盘原文件；
 * - 设置项与拦截规则严格走白名单，本地可随时撤回。
 */
class SiftkeepToolExecutor(
    private val context: Context,
    private val container: AppContainer,
    private val controller: BrowserController,
    private val onSwitchToBrowse: () -> Unit,
) {
    @Volatile
    private var lastExtractedVideos: List<com.bx.xiutanmu.core.resolver.AuthorWorkItem> = emptyList()

    @Volatile
    private var lastExtractedCreators: List<com.bx.xiutanmu.core.browser.PageCreatorItem> = emptyList()

    /** 返回当前内置浏览器页面的脱敏上下文提示（含去敏 URL、标题及最近提取的视频/作者列表，绝不含 Cookie/Token） */
    fun currentBrowserContextHint(): String? {
        val st = controller.state.value
        val url = st.url.trim()
        val hasUrl = url.startsWith("http://") || url.startsWith("https://")
        val videos = lastExtractedVideos
        val creators = lastExtractedCreators
        if (!hasUrl && videos.isEmpty() && creators.isEmpty()) return null
        return buildString {
            if (hasUrl) {
                val safeUrl = sanitizeUrlForAi(url)
                val safeTitle = st.title.trim().take(80)
                append("当前内置浏览器页面：URL=").append(safeUrl)
                if (safeTitle.isNotEmpty()) append(" | 标题=").append(safeTitle)
            }
            if (creators.isNotEmpty()) {
                append("\n最近已提取作者主页：")
                creators.take(5).forEachIndexed { i, c ->
                    if (i > 0) append("；")
                    append(c.name.take(30)).append(" -> ").append(sanitizeUrlForAi(c.profileUrl))
                }
            }
            if (videos.isNotEmpty()) {
                append("\n最近已提取视频列表（按标题模糊匹配后可直接调 preview_video）：")
                videos.take(12).forEachIndexed { i, v ->
                    append("\n").append(i + 1).append(". ").append(v.title.take(50))
                    append(" | ").append(sanitizeUrlForAi(v.url))
                }
            }
        }
    }

    /** 执行单个受控工具调用，返回脱敏 JSON 字符串 */
    suspend fun execute(name: String, argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        return when (name) {
            // 仅在用户主动发起时操作内置浏览器公开网页与当前页常规可保存媒体（严禁后台静默批量爬取）
            "open_site_search" -> openSiteSearch(
                site = args.optString("site").trim(),
                keyword = args.optString("keyword").trim(),
            )
            "preview_latest_video" -> previewLatestVideo(
                pageUrl = args.optString("page_url").ifBlank { args.optString("pageUrl") }.trim(),
            )
            "preview_video" -> previewVideo(
                rawUrl = args.optString("url").ifBlank { args.optString("video_url") }.trim(),
                keyword = args.optString("keyword").ifBlank { args.optString("title") }.trim(),
            )
            "enqueue_media_url" -> enqueueMediaUrl(
                url = args.optString("url").trim(),
                title = args.optString("title").trim().ifBlank { null },
            )
            "open_url" -> openUrl(
                url = args.optString("url").trim(),
                desktopUa = if (args.has("desktop_ua")) args.optBoolean("desktop_ua") else null,
                switchToBrowser = args.optBoolean("switch_to_browser", true),
            )
            "reload_current_page" -> reloadCurrentPage(
                desktopUa = if (args.has("desktop_ua")) args.optBoolean("desktop_ua") else null,
            )
            "extract_page_links" -> extractPageLinks(args.optInt("limit", 20).coerceIn(1, 30))
            "parse_url" -> parseUrl(args.optString("url").trim())
            "download_url" -> downloadUrl(
                rawUrl = args.optString("url").trim(),
                title = args.optString("title").trim().ifBlank { null },
                audioOnly = args.optBoolean("audio_only", false),
            )
            "batch_download" -> JSONObject()
                .put("ok", false)
                .put("error", "不支持后台批量下载，请逐条确认或在浏览页手动勾选保存。")
                .toString()
            "get_download_queue" -> getDownloadQueue()
            "control_download" -> controlDownload(
                taskId = args.optLong("task_id", -1L),
                action = args.optString("action").trim().lowercase(),
            )
            "search_library" -> searchLibrary(
                query = args.optString("query").ifBlank { args.optString("keyword") }.trim().ifBlank { null },
                mediaType = args.optString("media_type").ifBlank { args.optString("type") }.trim().ifBlank { null },
                tag = args.optString("tag").trim().ifBlank { null },
                favorite = if (args.has("favorite")) args.optBoolean("favorite") else null,
                limit = args.optInt("limit", 15).coerceIn(1, 30),
            )
            "read_library_note" -> readLibraryNote(
                itemId = args.optLong("item_id", -1L).takeIf { it > 0L },
                query = args.optString("query").trim().ifBlank { null },
            )
            "update_library_meta" -> updateLibraryMeta(args)
            "play_library_item" -> playLibraryItem(
                itemId = args.optLong("item_id", -1L),
                query = args.optString("query").trim().ifBlank { null },
            )
            "play_queue" -> playQueue(args.optJSONArray("item_ids"))
            "control_playback" -> controlPlayback(
                action = args.optString("action").trim().lowercase(),
                speed = if (args.has("speed")) args.optDouble("speed", 1.0).toFloat() else null,
            )
            "set_sleep_timer" -> setSleepTimer(
                mode = args.optString("mode").trim().lowercase(),
                minutes = args.optInt("minutes", 30),
            )
            "update_app_setting" -> updateAppSetting(
                key = args.optString("key").trim().lowercase(),
                value = args.optString("value").trim(),
            )
            "manage_shield_rule" -> manageShieldRule(
                action = args.optString("action").trim().lowercase(),
                domain = args.optString("domain").trim(),
            )
            "get_diagnostics" -> getDiagnostics()
            "run_self_check" -> runSelfCheck()
            "get_recent_errors" -> getRecentErrors(args.optInt("limit", 20).coerceIn(1, 50))
            "inspect_current_page" -> inspectCurrentPage()
            "extract_and_summarize_media" -> extractAndSummarizeMedia(
                itemId = args.optLong("item_id", -1L).takeIf { it > 0L },
                query = args.optString("query").takeIf { it.isNotBlank() },
            )
            "inspect_video_frames" -> inspectVideoFrames(
                itemId = args.optLong("item_id", -1L).takeIf { it > 0L },
                query = args.optString("query").takeIf { it.isNotBlank() },
                mode = args.optString("mode", "full").trim().lowercase(),
                question = args.optString("question").trim(),
            )
            "refresh_library_cover" -> refreshLibraryCover(
                itemId = args.optLong("item_id", -1L),
            )
            else -> JSONObject().put("ok", false).put("error", "不支持的工具：$name").toString()
        }
    }

    // ---------- 1. 浏览器与提取 ----------

    /** 在内置浏览器直接打开常见站点的公开搜索结果页，并切到「浏览」Tab（自动清洗语音冗余词） */
    private suspend fun openSiteSearch(site: String, keyword: String): String {
        val kw = cleanSearchKeyword(keyword)
        if (kw.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "请提供要搜索的关键词或 UP 主名").toString()
        }
        val (normalizedSite, url) = buildSiteSearchUrl(site, kw)
        withContext(Dispatchers.Main) {
            onSwitchToBrowse()
        }
        delay(60L)
        withContext(Dispatchers.Main) {
            when (normalizedSite) {
                "bilibili" -> controller.setDesktopUaForHost("bilibili.com", true)
                "douyin" -> controller.setDesktopUaForHost("douyin.com", true)
            }
            controller.load(url)
        }
        return JSONObject()
            .put("ok", true)
            .put("status", "opened")
            .put("site", normalizedSite)
            .put("keyword", kw)
            .put("url", url)
            .put("note", "已打开公开搜索页，请用户点进目标页面后再识别或保存")
            .toString()
    }

    /** 仅预检单条公开视频的真实标题与时长（支持直接传 url 或按标题关键词匹配已提取列表，绝不自动下载） */
    private suspend fun previewVideo(rawUrl: String, keyword: String): String = withContext(Dispatchers.IO) {
        val matchedFromCache = if (rawUrl.isBlank() && keyword.isNotBlank()) {
            matchVideoByKeyword(lastExtractedVideos, keyword)
        } else {
            null
        }
        val candidateUrl = rawUrl.ifBlank { matchedFromCache?.url.orEmpty() }.trim()
        val clean = AuthorFeedFetcher.cleanSharedUrl(candidateUrl)
            ?: return@withContext JSONObject()
                .put("ok", false)
                .put("status", "not_found")
                .put("error", if (keyword.isNotBlank()) "未在已提取列表中找到包含「$keyword」的视频，请先打开对应页面或确认标题。" else "请提供有效的公开视频链接。")
                .toString()
        val res = withTimeoutOrNull(15_000L) {
            YtDlpBridge.previewSinglePublicVideo(context, clean)
        }
        if (res == null) {
            // 若单视频预检超时但缓存有真实标题，仍可回退缓存信息供用户确认
            if (matchedFromCache != null && !YtDlpBridge.isBareVideoIdTitle(matchedFromCache.title, matchedFromCache.id)) {
                return@withContext JSONObject()
                    .put("ok", true)
                    .put("status", "ok")
                    .put("title", matchedFromCache.title)
                    .put("duration", formatDurationSec(matchedFromCache.durationSec))
                    .put("url", sanitizeUrlForAi(matchedFromCache.url))
                    .toString()
            }
            return@withContext JSONObject()
                .put("ok", false)
                .put("status", "timeout")
                .put("error", "读取视频元数据超时（15s），建议直接在内置浏览器点进该视频后保存。")
                .toString()
        }
        res.fold(
            onSuccess = { item ->
                val displayTitle = if (!YtDlpBridge.isBareVideoIdTitle(item.title, item.id)) {
                    item.title
                } else {
                    matchedFromCache?.title?.takeIf { !YtDlpBridge.isBareVideoIdTitle(it, matchedFromCache.id) } ?: item.title
                }
                JSONObject()
                    .put("ok", true)
                    .put("status", "ok")
                    .put("title", displayTitle)
                    .put("duration", formatDurationSec(item.durationSec))
                    .put("url", sanitizeUrlForAi(item.url))
                    .apply { if (!item.coverUrl.isNullOrBlank()) put("cover_url", item.coverUrl) }
                    .toString()
            },
            onFailure = { err ->
                if (matchedFromCache != null && !YtDlpBridge.isBareVideoIdTitle(matchedFromCache.title, matchedFromCache.id)) {
                    JSONObject()
                        .put("ok", true)
                        .put("status", "ok")
                        .put("title", matchedFromCache.title)
                        .put("duration", formatDurationSec(matchedFromCache.durationSec))
                        .put("url", sanitizeUrlForAi(matchedFromCache.url))
                        .toString()
                } else {
                    JSONObject()
                        .put("ok", false)
                        .put("status", "restricted_or_empty")
                        .put("error", err.message ?: "该视频暂无公开元数据或需要登录")
                        .toString()
                }
            },
        )
    }

    private fun formatDurationSec(durationSec: Long?): String {
        val d = durationSec ?: 0L
        return when {
            d >= 3600L -> "%d:%02d:%02d".format(d / 3600L, (d % 3600L) / 60L, d % 60L)
            d > 0L -> "%02d:%02d".format(d / 60L, d % 60L)
            else -> "时长未知"
        }
    }

    /** 仅预检公开主页/空间最新一条公开视频元数据（15s 超时，绝不自动下载，不绕过 DRM/VIP/登录） */
    private suspend fun previewLatestVideo(pageUrl: String): String = withContext(Dispatchers.IO) {
        val candidate = pageUrl.ifBlank { controller.state.value.url }.trim()
        val clean = AuthorFeedFetcher.cleanSharedUrl(candidate)
            ?: return@withContext JSONObject()
                .put("ok", false)
                .put("status", "invalid_url")
                .put("error", "当前没有可识别的公开主页链接，请先在内置浏览器打开对方主页。")
                .toString()
        val normalized = AuthorFeedFetcher.normalizeAuthorUrl(clean)
        val res = withTimeoutOrNull(20_000L) {
            YtDlpBridge.previewLatestPublicVideo(context, normalized)
        }
        if (res == null) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("status", "timeout")
                .put("error", "读取主页最新一条超时（20s），建议直接在内置浏览器点进该视频后保存。")
                .toString()
        }
        res.fold(
            onSuccess = { item ->
                JSONObject()
                    .put("ok", true)
                    .put("status", "ok")
                    .put("title", item.title)
                    .put("duration", formatDurationSec(item.durationSec))
                    .put("url", sanitizeUrlForAi(item.url))
                    .apply { if (!item.coverUrl.isNullOrBlank()) put("cover_url", item.coverUrl) }
                    .toString()
            },
            onFailure = { err ->
                JSONObject()
                    .put("ok", false)
                    .put("status", "restricted_or_empty")
                    .put("error", err.message ?: "该页面暂无公开可访问视频或需要登录")
                    .toString()
            },
        )
    }

    /** 仅在用户明确确认后，将单条公开视频加入现有本地保存队列（若标题为空或裸 BV 号则交由 yt-dlp 真实标题覆盖） */
    private suspend fun enqueueMediaUrl(url: String, title: String?): String {
        val effectiveTitle = title?.takeIf { !YtDlpBridge.isBareVideoIdTitle(it) }
        return downloadUrl(rawUrl = url, title = effectiveTitle, audioOnly = false)
    }

    private suspend fun openUrl(url: String, desktopUa: Boolean?, switchToBrowser: Boolean): String {
        val clean = AuthorFeedFetcher.cleanSharedUrl(url)
            ?: return JSONObject().put("ok", false).put("error", "未识别到有效 http(s) 链接").toString()
        val normalized = AuthorFeedFetcher.normalizeAuthorUrl(clean)
        if (switchToBrowser) {
            withContext(Dispatchers.Main) { onSwitchToBrowse() }
            delay(60L)
        }
        withContext(Dispatchers.Main) {
            if (desktopUa != null) {
                val host = runCatching { URI(normalized).host.orEmpty() }.getOrDefault("")
                if (host.isNotEmpty()) controller.setDesktopUaForHost(host, desktopUa)
            } else if (AuthorFeedFetcher.isDouyinUserPage(normalized)) {
                controller.setDesktopUaForHost("douyin.com", true)
            } else if (AuthorFeedFetcher.isBilibiliSpacePage(normalized) || normalized.contains("search.bilibili.com", true)) {
                controller.setDesktopUaForHost("bilibili.com", true)
            }
            controller.load(normalized)
        }
        // 短轮询确认 WebView 已确实切离旧页并开始导航至目标域/路径
        val targetHost = runCatching { URI(normalized).host.orEmpty().lowercase() }.getOrDefault("")
        val deadline = System.currentTimeMillis() + 1_200L
        var actualUrl = normalized
        while (System.currentTimeMillis() < deadline) {
            val webUrl = withContext(Dispatchers.Main) { controller.webView.url.orEmpty() }
            if (webUrl.startsWith("http") && (targetHost.isEmpty() || webUrl.contains(targetHost, true))) {
                actualUrl = webUrl
                break
            }
            delay(120L)
        }
        return JSONObject()
            .put("ok", true)
            .put("opened_url", sanitizeUrlForAi(normalized))
            .put("current_url", sanitizeUrlForAi(actualUrl))
            .put("desktop_ua", desktopUa ?: (AuthorFeedFetcher.isDouyinUserPage(normalized) || AuthorFeedFetcher.isBilibiliSpacePage(normalized)))
            .toString()
    }

    private suspend fun reloadCurrentPage(desktopUa: Boolean?): String {
        val url = controller.state.value.url
        if (url.isBlank()) {
            return JSONObject().put("ok", false).put("error", "当前浏览器尚未打开网页").toString()
        }
        withContext(Dispatchers.Main) {
            if (desktopUa != null) {
                val host = runCatching { URI(url).host.orEmpty() }.getOrDefault("")
                if (host.isNotEmpty()) controller.setDesktopUaForHost(host, desktopUa)
            }
            controller.reload()
        }
        return JSONObject()
            .put("ok", true)
            .put("url", sanitizeUrlForAi(url))
            .put("desktop_ua", controller.isDesktopUaActive())
            .toString()
    }

    private suspend fun extractPageLinks(limit: Int): String {
        val deadline = System.currentTimeMillis() + 8_000L
        while (System.currentTimeMillis() < deadline - 3_000L) {
            val st = controller.state.value
            if (st.active && st.progress >= 100 && st.url.startsWith("http")) break
            delay(250L)
        }
        var best = com.bx.xiutanmu.core.browser.PageLinksResult()
        var stableRounds = 0
        // 轮询等待 DOM 就绪并稳定：仅在 videos.size >= 1 或 creators.size >= 1 且结果稳定（或达到 >=3 视频）后返回
        while (System.currentTimeMillis() < deadline) {
            val cur = withContext(Dispatchers.Main) {
                withTimeoutOrNull(2_000L) {
                    suspendCancellableCoroutine { cont ->
                        controller.extractPageLinksStructured { res ->
                            if (cont.isActive) cont.resume(res)
                        }
                    }
                } ?: com.bx.xiutanmu.core.browser.PageLinksResult()
            }
            val improved = cur.videos.size > best.videos.size || cur.creators.size > best.creators.size
            if (improved) {
                best = cur
                stableRounds = 0
            } else if (best.videos.isNotEmpty() || best.creators.isNotEmpty()) {
                stableRounds++
            }
            if (best.videos.size >= 3 && stableRounds >= 1) break
            if ((best.videos.isNotEmpty() || best.creators.isNotEmpty()) && stableRounds >= 2) break
            delay(500L)
        }
        val pageUrl = sanitizeUrlForAi(controller.state.value.url)
        // 缓存最近一次提取的公开作品与作者主页，供后续按关键词模糊匹配直接调 preview_video
        if (best.videos.isNotEmpty()) lastExtractedVideos = best.videos.take(30)
        if (best.creators.isNotEmpty()) lastExtractedCreators = best.creators.take(10)
        val creatorsArr = JSONArray()
        best.creators.take(10).forEach { c ->
            creatorsArr.put(
                JSONObject()
                    .put("name", c.name)
                    .put("profile_url", sanitizeUrlForAi(c.profileUrl)),
            )
        }
        val videosArr = JSONArray()
        best.videos.take(limit).forEachIndexed { idx, w ->
            videosArr.put(
                JSONObject()
                    .put("index", idx + 1)
                    .put("title", w.title)
                    .put("url", sanitizeUrlForAi(w.url))
                    .apply {
                        if ((w.durationSec ?: 0L) > 0L) put("duration", formatDurationSec(w.durationSec))
                    },
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("page_url", pageUrl)
            .put("creator_count", creatorsArr.length())
            .put("video_count", videosArr.length())
            .put("count", videosArr.length())
            .put("creators", creatorsArr)
            .put("videos", videosArr)
            .toString()
    }

    private suspend fun parseUrl(rawUrl: String): String = withContext(Dispatchers.IO) {
        val clean = AuthorFeedFetcher.cleanSharedUrl(rawUrl)
            ?: return@withContext JSONObject().put("ok", false).put("error", "未识别到有效链接").toString()
        val normalized = AuthorFeedFetcher.normalizeAuthorUrl(clean)
        if (AuthorFeedFetcher.isDouyinUserPage(normalized)) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("hint", "抖音主页需用通道 B 提取，建议调用 open_url 打开桌面版后再调用 extract_page_links。")
                .put("normalized_url", sanitizeUrlForAi(normalized))
                .toString()
        }
        // 单条视频优先走 resolveDirectMedia，顺带提取公开字幕轨
        val single = YtDlpBridge.resolveDirectMedia(context, normalized, audioOnly = false)
        if (single.isSuccess) {
            val m = single.getOrThrow()
            val subText = m.subtitleTrackUrl?.let { SubtitleSummaryHelper.fetchAndFormatSubtitles(container.http, it) }
            return@withContext JSONObject()
                .put("ok", true)
                .put("single", true)
                .put("title", m.title)
                .put("mime_type", m.mimeType)
                .put("subtitle_langs", JSONArray(m.subtitleLangs))
                .put("has_subtitles", !subText.isNullOrBlank())
                .apply { if (!subText.isNullOrBlank()) put("subtitles_excerpt", subText.take(2600)) }
                .toString()
        }
        val playlist = YtDlpBridge.fetchPlaylistMetadata(context, normalized, 1, 10)
        playlist.fold(
            onSuccess = { list ->
                val arr = JSONArray()
                list.take(10).forEach { w ->
                    arr.put(
                        JSONObject()
                            .put("id", w.id)
                            .put("title", w.title)
                            .put("url", sanitizeUrlForAi(w.url))
                            .put("duration_sec", w.durationSec ?: JSONObject.NULL),
                    )
                }
                JSONObject()
                    .put("ok", true)
                    .put("count", list.size)
                    .put("items", arr)
                    .toString()
            },
            onFailure = { err ->
                JSONObject()
                    .put("ok", false)
                    .put("error", err.message?.take(200) ?: err.javaClass.simpleName)
                    .toString()
            },
        )
    }

    // ---------- 2. 下载与队列 ----------

    private suspend fun downloadUrl(rawUrl: String, title: String?, audioOnly: Boolean): String =
        withContext(Dispatchers.IO) {
            val clean = AuthorFeedFetcher.cleanSharedUrl(rawUrl)
                ?: return@withContext JSONObject().put("ok", false).put("error", "未识别到有效链接").toString()
            val ext = if (audioOnly) "m4a" else "mp4"
            val isDirectMedia = clean.substringBefore('?').lowercase().let { p ->
                p.endsWith(".mp4") || p.endsWith(".m4a") || p.endsWith(".mp3") ||
                    p.endsWith(".m3u8") || p.endsWith(".flv") || p.endsWith(".webm")
            }
            if (!isDirectMedia) {
                // 优先检查当前已登录浏览器是否已在目标页识别出可下载直链（如抖音），直接与手动保存共用同一套 Cookie/UA/Referer 链路
                val currentPage = controller.state.value.url
                val samePageSniffed = if (!audioOnly && currentPage.isNotBlank() &&
                    (currentPage.contains(clean.substringBefore('?'), true) || clean.contains(currentPage.substringBefore('?'), true))
                ) {
                    container.sniffer.items.value.firstOrNull { m ->
                        !m.isSegmentFallback && !m.isLive && !m.isEncrypted && m.source != "ytdlp" &&
                            m.kind == MediaKind.VIDEO
                    }
                } else {
                    null
                }
                if (samePageSniffed != null) {
                    val directName = TitleCleaner.toFileName(title ?: samePageSniffed.fileName, ext, "siftkeep.$ext")
                    container.downloads.enqueue(
                        DownloadRequest(
                            url = samePageSniffed.url,
                            fileName = directName,
                            mimeType = samePageSniffed.mimeType,
                            kind = MediaKind.VIDEO,
                            referer = currentPage,
                            isHls = samePageSniffed.isHls,
                            coverUrl = samePageSniffed.coverUrl,
                            headers = container.webHeaders.forUrl(samePageSniffed.url, currentPage),
                        ),
                    )
                    delay(150L)
                    val latest = container.downloads.records.first().firstOrNull { it.url == samePageSniffed.url }
                    return@withContext JSONObject()
                        .put("ok", true)
                        .put("mode", "session_direct")
                        .put("task_id", latest?.id ?: -1L)
                        .put("title", title ?: directName)
                        .put("enqueued_file", latest?.fileName ?: directName)
                        .put("status", latest?.status ?: DownloadStatus.QUEUED)
                        .put("audio_only", false)
                        .toString()
                }
                // 网页视频页（如 B 站 BV / YouTube / 抖音）：走 yt-dlp + ffmpeg 合并，并透传当前 WebView UA 与已登录会话直链兜底
                val currentUa = withContext(Dispatchers.Main) { controller.currentUserAgent() }
                container.downloads.enqueueYtDlpDownload(
                    pageUrl = clean,
                    titleHint = title,
                    audioOnly = audioOnly,
                    userAgent = currentUa,
                    webViewFallback = { url -> controller.resolvePlayableStreamInSession(url) },
                )
                delay(150L)
                val latest = container.downloads.records.first().firstOrNull { it.url == clean }
                val fileName = latest?.fileName ?: TitleCleaner.toFileName(title, ext, "siftkeep.$ext")
                return@withContext JSONObject()
                    .put("ok", true)
                    .put("mode", "ytdlp_merge")
                    .put("task_id", latest?.id ?: -1L)
                    .put("title", title ?: fileName)
                    .put("enqueued_file", fileName)
                    .put("status", latest?.status ?: DownloadStatus.QUEUED)
                    .put("audio_only", audioOnly)
                    .toString()
            }
            val finalTitle = TitleCleaner.toFileName(title, ext, "siftkeep.$ext")
            container.downloads.enqueue(
                DownloadRequest(
                    url = clean,
                    fileName = finalTitle,
                    mimeType = if (audioOnly) "audio/mp4" else "video/mp4",
                    kind = if (audioOnly) MediaKind.AUDIO else MediaKind.VIDEO,
                    referer = clean,
                    isHls = clean.contains(".m3u8", true),
                    headers = container.webHeaders.forUrl(clean, clean),
                ),
            )
            delay(150L)
            val latest = container.downloads.records.first().firstOrNull { it.url == clean }
            JSONObject()
                .put("ok", true)
                .put("mode", "direct")
                .put("task_id", latest?.id ?: -1L)
                .put("title", title ?: finalTitle)
                .put("enqueued_file", latest?.fileName ?: finalTitle)
                .put("status", latest?.status ?: DownloadStatus.QUEUED)
                .put("audio_only", audioOnly)
                .toString()
        }

    private suspend fun batchDownload(urlsArr: JSONArray?, audioOnly: Boolean): String =
        withContext(Dispatchers.IO) {
            if (urlsArr == null || urlsArr.length() == 0) {
                return@withContext JSONObject().put("ok", false).put("error", "urls 列表为空").toString()
            }
            val limit = urlsArr.length().coerceAtMost(10)
            var okCount = 0
            for (i in 0 until limit) {
                val u = urlsArr.optString(i).trim()
                if (u.isEmpty()) continue
                if (i > 0) delay(800L)
                val res = runCatching { JSONObject(downloadUrl(u, null, audioOnly)).optBoolean("ok") }.getOrDefault(false)
                if (res) okCount++
            }
            JSONObject()
                .put("ok", okCount > 0)
                .put("enqueued", okCount)
                .put("requested", limit)
                .toString()
        }

    private suspend fun getDownloadQueue(): String = withContext(Dispatchers.IO) {
        val all = container.downloads.records.first()
        val active = all.filter { it.status != DownloadStatus.DONE }.take(20)
        val arr = JSONArray()
        active.forEach { t ->
            arr.put(
                JSONObject()
                    .put("task_id", t.id)
                    .put("file_name", t.fileName)
                    .put("status", t.status)
                    .put("downloaded_bytes", t.downloadedBytes)
                    .put("total_bytes", t.totalBytes),
            )
        }
        JSONObject()
            .put("ok", true)
            .put("count", arr.length())
            .put("tasks", arr)
            .toString()
    }

    private fun controlDownload(taskId: Long, action: String): String {
        if (taskId <= 0L) return JSONObject().put("ok", false).put("error", "无效的 task_id").toString()
        when (action) {
            "pause" -> container.downloads.pause(taskId)
            "resume", "retry" -> container.downloads.resume(taskId)
            else -> return JSONObject().put("ok", false).put("error", "不支持的动作：$action").toString()
        }
        return JSONObject().put("ok", true).put("task_id", taskId).put("action", action).toString()
    }

    // ---------- 3. 库整理与智能播放 ----------

    private suspend fun searchLibrary(
        query: String?,
        mediaType: String?,
        tag: String?,
        favorite: Boolean?,
        limit: Int,
    ): String = withContext(Dispatchers.IO) {
        val all = container.downloads.records.first()
        val completed = all.filter { it.status == DownloadStatus.DONE }
        val filtered = completed.filter { item ->
            val matchType = when (mediaType?.lowercase()) {
                "audio", "音频" -> item.mimeType.startsWith("audio/") || item.fileName.endsWith(".m4a", true) || item.fileName.endsWith(".mp3", true)
                "video", "视频" -> item.mimeType.startsWith("video/") || item.fileName.endsWith(".mp4", true) || item.fileName.endsWith(".ts", true)
                "note", "doc", "document", "笔记", "文档" -> item.kind == "NOTE" || item.kind == "DOCUMENT" || item.mimeType.startsWith("text/") || item.mimeType == "application/pdf"
                "image", "图片" -> item.kind == "IMAGE" || item.mimeType.startsWith("image/")
                else -> true
            }
            val matchTag = tag.isNullOrBlank() || item.tag.contains(tag, ignoreCase = true)
            val matchFav = favorite == null || item.isFavorite == favorite
            val matchKw = query.isNullOrBlank() ||
                item.fileName.contains(query, ignoreCase = true) ||
                item.tag.contains(query, ignoreCase = true)
            matchType && matchTag && matchFav && matchKw
        }.take(limit)

        val arr = JSONArray()
        filtered.forEach { item ->
            val hasCover = container.thumbnails.hasCachedCover(item.id)
            arr.put(
                JSONObject()
                    .put("item_id", item.id)
                    .put("file_name", item.fileName)
                    .put("mime_type", item.mimeType)
                    .put("size_bytes", item.totalBytes.takeIf { it > 0 } ?: item.downloadedBytes)
                    .put("duration_ms", item.durationMs)
                    .put("favorite", item.isFavorite)
                    .put("tag", item.tag)
                    .put("hasCover", hasCover)
                    .put("cover_status", if (hasCover) "cached" else "missing"),
            )
        }
        JSONObject()
            .put("ok", true)
            .put("filter_type", mediaType ?: "all")
            .put("matched", filtered.size)
            .put("total_items_in_library", completed.size)
            .put("items", arr)
            .toString()
    }

    private suspend fun updateLibraryMeta(args: JSONObject): String = withContext(Dispatchers.IO) {
        val itemId = args.optLong("item_id", -1L)
        if (itemId <= 0L) return@withContext JSONObject().put("ok", false).put("error", "无效的 item_id").toString()
        val existing = container.downloads.records.first().firstOrNull { it.id == itemId }
            ?: return@withContext JSONObject().put("ok", false).put("error", "库中未找到该条目").toString()

        if (args.has("favorite")) {
            container.downloads.toggleFavorite(itemId, args.optBoolean("favorite"))
        }
        val displayTitle = args.optString("display_title").trim()
        if (displayTitle.isNotEmpty()) {
            container.downloads.updateDisplayTitle(itemId, displayTitle)
        }
        val currentTags = existing.tag.split(',', ' ').map { it.trim() }.filter { it.isNotEmpty() }.toMutableSet()
        args.optJSONArray("add_tags")?.let { arr ->
            for (i in 0 until arr.length()) arr.optString(i).trim().takeIf { it.isNotEmpty() }?.let { currentTags.add(it) }
        }
        args.optJSONArray("remove_tags")?.let { arr ->
            for (i in 0 until arr.length()) currentTags.remove(arr.optString(i).trim())
        }
        if (args.has("add_tags") || args.has("remove_tags")) {
            container.downloads.setTag(listOf(itemId), currentTags.joinToString(","))
        }
        JSONObject().put("ok", true).put("item_id", itemId).toString()
    }

    private suspend fun playLibraryItem(itemId: Long, query: String?): String = withContext(Dispatchers.IO) {
        val done = container.downloads.records.first().filter { it.status == DownloadStatus.DONE }
        val target = when {
            itemId > 0L -> done.firstOrNull { it.id == itemId }
            !query.isNullOrBlank() -> done.firstOrNull { it.fileName.contains(query, true) || it.tag.contains(query, true) }
            else -> done.firstOrNull()
        } ?: return@withContext JSONObject().put("ok", false).put("error", "未找到可播放条目").toString()
        val speed = container.settings.defaultPlaybackSpeed.first()
        withContext(Dispatchers.Main) {
            container.player.open(target, speed)
        }
        JSONObject().put("ok", true).put("playing", target.fileName).toString()
    }

    private suspend fun playQueue(idsArr: JSONArray?): String = withContext(Dispatchers.IO) {
        if (idsArr == null || idsArr.length() == 0) {
            return@withContext JSONObject().put("ok", false).put("error", "item_ids 为空").toString()
        }
        val doneMap = container.downloads.records.first()
            .filter { it.status == DownloadStatus.DONE }
            .associateBy { it.id }
        val items = mutableListOf<com.bx.xiutanmu.core.database.DownloadEntity>()
        for (i in 0 until idsArr.length()) {
            val id = idsArr.optString(i).toLongOrNull() ?: idsArr.optLong(i, -1L)
            doneMap[id]?.let { items += it }
        }
        if (items.isEmpty()) return@withContext JSONObject().put("ok", false).put("error", "未匹配到库中条目").toString()
        val speed = container.settings.defaultPlaybackSpeed.first()
        withContext(Dispatchers.Main) {
            container.player.openQueue(items, speed)
        }
        JSONObject().put("ok", true).put("count", items.size).put("first", items[0].fileName).toString()
    }

    private suspend fun controlPlayback(action: String, speed: Float?): String {
        withContext(Dispatchers.Main) {
            when (action) {
                "play" -> container.player.play()
                "pause" -> container.player.pause()
                "next" -> container.player.next()
                "prev" -> container.player.prev()
                "set_speed" -> speed?.let { container.player.setSpeed(it.coerceIn(0.5f, 2.0f)) }
            }
        }
        return JSONObject().put("ok", true).put("action", action).toString()
    }

    private suspend fun setSleepTimer(mode: String, minutes: Int): String {
        withContext(Dispatchers.Main) {
            when (mode) {
                "off" -> container.player.setSleepTimer(0)
                "after_current" -> container.player.setSleepAfterCurrent()
                "minutes" -> container.player.setSleepTimer(minutes.coerceIn(1, 600))
            }
        }
        return JSONObject().put("ok", true).put("mode", mode).put("minutes", minutes).toString()
    }

    // ---------- 4. 设置与规则管家（严格白名单） ----------

    private suspend fun updateAppSetting(key: String, value: String): String {
        val v = value.lowercase()
        val ok = when (key) {
            "theme" -> {
                val mode = when (v) {
                    "system", "跟随系统" -> ThemeMode.SYSTEM
                    "chalk", "paper", "素白" -> ThemeMode.PAPER
                    "obsidian", "darkroom", "dark", "曜黑" -> ThemeMode.DARKROOM
                    else -> null
                } ?: return JSONObject().put("ok", false).put("error", "无效主题值：$value").toString()
                container.settings.setThemeMode(mode)
                true
            }
            "language" -> {
                val tag = when (v) {
                    "system", "跟随系统" -> ""
                    "zh", "zh-cn", "中文" -> "zh-CN"
                    "en", "english", "英语", "英文" -> "en"
                    else -> return JSONObject().put("ok", false).put("error", "无效语言值：$value").toString()
                }
                withContext(Dispatchers.Main) {
                    val locales = if (tag.isEmpty()) LocaleListCompat.getEmptyLocaleList()
                    else LocaleListCompat.forLanguageTags(tag)
                    AppCompatDelegate.setApplicationLocales(locales)
                }
                true
            }
            "search_engine" -> {
                val se = when (v) {
                    "bing" -> SearchEngine.BING
                    "ddg", "duckduckgo" -> SearchEngine.DUCKDUCKGO
                    "baidu", "百度" -> SearchEngine.BAIDU
                    "google" -> SearchEngine.GOOGLE
                    else -> return JSONObject().put("ok", false).put("error", "无效搜索引擎：$value").toString()
                }
                container.settings.setSearchEngine(se)
                true
            }
            "default_desktop_ua" -> {
                container.settings.setDesktopUa(v == "true" || v == "1" || v == "on")
                true
            }
            "wifi_only_download" -> {
                container.settings.setWifiOnlyDownload(v == "true" || v == "1" || v == "on")
                true
            }
            "shield_mute" -> {
                container.settings.setSilentInterceptNotice(v == "true" || v == "1" || v == "on")
                true
            }
            "clipboard_preview" -> {
                container.clipboardSettings.setAutoPreview(v == "true" || v == "1" || v == "on")
                true
            }
            else -> return JSONObject().put("ok", false).put("error", "不在白名单内的设置项：$key").toString()
        }
        return JSONObject().put("ok", ok).put("key", key).put("value", value).toString()
    }

    private suspend fun manageShieldRule(action: String, domain: String): String {
        val host = domain.trim().lowercase().removePrefix("https://").removePrefix("http://").substringBefore('/')
        if (host.isBlank() || !host.contains('.')) {
            return JSONObject().put("ok", false).put("error", "无效域名：$domain").toString()
        }
        when (action) {
            "add_block" -> container.adBlocker.addUserBlockHost(host)
            "add_allow" -> container.adBlocker.addAllowedHost(host)
            "remove_custom" -> {
                container.adBlocker.removeUserBlockHost(host)
                container.adBlocker.removeAllowedHost(host)
            }
            else -> return JSONObject().put("ok", false).put("error", "不支持的动作：$action").toString()
        }
        return JSONObject().put("ok", true).put("action", action).put("domain", host).toString()
    }

    // ---------- 5. 诊断 ----------

    private fun getDiagnostics(): String {
        val st = controller.state.value
        val blocked = container.adBlocker.blockedDomainsOnPage.value.take(20)
        val blockedArr = JSONArray()
        blocked.forEach { b -> blockedArr.put(b) }
        val sniffed = container.sniffer.items.value.take(10)
        val sniffArr = JSONArray()
        sniffed.forEach { s ->
            sniffArr.put(
                JSONObject()
                    .put("file_name", s.fileName)
                    .put("kind", s.kind.name)
                    .put("host", runCatching { URI(s.url).host.orEmpty() }.getOrDefault(""))
                    .put("is_live", s.isLive)
                    .put("is_encrypted", s.isEncrypted),
            )
        }
        return buildSanitizedDiagnosticsJson(
            appVersion = formatAppVersion(BuildConfig.VERSION_NAME, BuildConfig.IS_FULL),
            androidRelease = "Android ${Build.VERSION.RELEASE} (SDK ${Build.VERSION.SDK_INT})",
            currentUrl = st.url,
            desktopUa = controller.isDesktopUaActive(),
            blockedArray = blockedArr,
            sniffedArray = sniffArr,
            navLog = controller.dumpRecentNavLog(),
        )
    }

    /** 只读自我体检：引擎状态、规则数、存储余量与 SAF 可写性、库异常条目统计、权限状态（严禁含私密路径/凭证） */
    private suspend fun runSelfCheck(): String = withContext(Dispatchers.IO) {
        val nativeDir = context.applicationInfo.nativeLibraryDir
        val hasYtDlpNative = BuildConfig.IS_FULL && runCatching {
            java.io.File(nativeDir).list()?.any { it.contains("python", true) } == true
        }.getOrDefault(false)
        val hasFfmpegNative = BuildConfig.IS_FULL && runCatching {
            java.io.File(nativeDir).list()?.any { it.contains("ffmpeg", true) } == true
        }.getOrDefault(false)

        val freeMb = runCatching {
            val st = StatFs(context.filesDir.path)
            st.availableBytes / (1024L * 1024L)
        }.getOrDefault(-1L)

        val customTreeStr = container.settings.customStorageTreeUri.first()
        val safConfigured = customTreeStr.isNotBlank()
        val safWritable = if (!safConfigured) {
            true
        } else {
            runCatching {
                val u = Uri.parse(customTreeStr)
                context.contentResolver.persistedUriPermissions.any { it.uri == u && it.isWritePermission }
            }.getOrDefault(false)
        }

        val allRecords = container.downloads.records.first()
        val done = allRecords.filter { it.status == DownloadStatus.DONE }
        val thumbDir = java.io.File(context.cacheDir, "thumbs_v2")
        var missingCover = 0
        var unknownDuration = 0
        var brokenIndex = 0
        done.forEach { rec ->
            if (rec.durationMs <= 0L) unknownDuration++
            if (!java.io.File(thumbDir, "${rec.id}.jpg").exists()) missingCover++
            val u = rec.contentUri
            if (u.isNullOrBlank() || !ExternalShare.fileExists(context, Uri.parse(u))) brokenIndex++
        }

        val micGranted = ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
        val notifGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(context, Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED
        } else {
            true
        }

        // 脱敏读取 NAS 与 AI（LLM / ASR / VLM）配置状态：仅返回布尔值与协议/模型名，绝不暴露凭证、Key 或 IP
        val nasEndpoint = container.settings.nasEndpoint.first()
        val nasProtocol = container.settings.nasProtocol.first().name.lowercase()
        val aiEnabled = container.settings.aiEnabled.first()
        val aiLlmConfigured = aiEnabled && container.aiKeyStore.hasApiKey()
        val aiLlmModel = container.settings.aiModel.first().ifBlank { "" }
        val aiAsrConfigured = container.aiKeyStore.hasAsrApiKey()
        val aiAsrModel = container.settings.asrModel.first().ifBlank { "" }
        val vlmReuse = container.settings.vlmReuseLlm.first()
        val aiVlmConfigured = if (vlmReuse) aiLlmConfigured else container.aiKeyStore.hasVlmApiKey()
        val aiVlmModel = container.settings.vlmModel.first().ifBlank { "" }

        JSONObject()
            .put("ok", true)
            .put("app_version", formatAppVersion(BuildConfig.VERSION_NAME, BuildConfig.IS_FULL))
            .put("is_full_edition", BuildConfig.IS_FULL)
            .put("ytdlp_native_present", hasYtDlpNative)
            .put("ffmpeg_native_present", hasFfmpegNative)
            .put("builtin_rules_count", container.adBlocker.ruleCount.value)
            .put("custom_allow_count", container.adBlocker.allowedHosts.value.size)
            .put("custom_block_count", container.adBlocker.userBlockHosts.value.size)
            .put("free_storage_mb", freeMb)
            .put("saf_custom_dir_configured", safConfigured)
            .put("saf_custom_dir_writable", safWritable)
            .put("library_total", done.size)
            .put("library_missing_cover", missingCover)
            .put("library_unknown_duration", unknownDuration)
            .put("library_broken_index", brokenIndex)
            .put("permission_record_audio", micGranted)
            .put("permission_notifications", notifGranted)
            .put("nas_configured", nasEndpoint.isNotBlank())
            .put("nas_protocol", nasProtocol)
            .put("ai_llm_configured", aiLlmConfigured)
            .put("ai_llm_model", if (aiLlmConfigured) aiLlmModel else "")
            .put("ai_asr_configured", aiAsrConfigured)
            .put("ai_asr_model", if (aiAsrConfigured) aiAsrModel else "")
            .put("ai_vlm_configured", aiVlmConfigured)
            .put("ai_vlm_model", if (aiVlmConfigured) aiVlmModel else "")
            .toString()
    }

    /** 只读最近 N 条脱敏运行错误（解析异常、下载失败、WebView HTTP/SSL 错误、嗅探超时） */
    private suspend fun getRecentErrors(limit: Int): String = withContext(Dispatchers.IO) {
        val items = JSONArray()
        DiagnosticsLog.snapshot().takeLast(limit).forEach { entry ->
            items.put(
                JSONObject()
                    .put("source", entry.source)
                    .put("host", entry.host)
                    .put("http_code", entry.httpStatus ?: JSONObject.NULL)
                    .put("reason", entry.detail ?: entry.httpStatus?.let { "HTTP $it" } ?: "runtime_error"),
            )
        }
        val failedDownloads = container.downloads.records.first()
            .filter { it.status == DownloadStatus.FAILED }
            .take(limit)
        failedDownloads.forEach { d ->
            val host = runCatching { URI(d.url).host.orEmpty() }.getOrDefault("")
            val safeErr = (d.error ?: "download_failed")
                .replace(Regex("/storage/emulated/\\d+/[^\\s]+"), "<local_path>")
                .take(120)
            items.put(
                JSONObject()
                    .put("source", "download")
                    .put("host", host)
                    .put("reason", safeErr),
            )
        }
        JSONObject()
            .put("ok", true)
            .put("count", items.length())
            .put("errors", items)
            .toString()
    }

    /** 只读检测当前浏览器页面状态（UA、移动版跳转、可见视频链接数、blob 流数、疑似下载提示条/遮罩数） */
    private suspend fun inspectCurrentPage(): String {
        val st = controller.state.value
        val url = st.url
        if (!st.active || url.isBlank()) {
            return JSONObject().put("ok", true).put("active", false).put("note", "当前未打开网页").toString()
        }
        val isMobileList = url.contains("m.bilibili.com/space/", true) ||
            url.contains("iesdouyin.com/share/", true) ||
            url.contains("m.douyin.com/", true)
        val domJson = withContext(Dispatchers.Main) {
            withTimeoutOrNull(2_000L) {
                suspendCancellableCoroutine<String?> { cont ->
                    controller.webView.evaluateJavascript(INSPECT_PAGE_JS) { raw ->
                        if (cont.isActive) cont.resume(raw)
                    }
                }
            }
        }
        val parsedDom = runCatching {
            if (domJson.isNullOrBlank() || domJson == "null") null
            else JSONObject(JSONObject("{\"v\":$domJson}").getString("v"))
        }.getOrNull()

        return JSONObject()
            .put("ok", true)
            .put("active", true)
            .put("url", sanitizeUrlForAi(url))
            .put("ua_mode", if (controller.isDesktopUaActive()) "desktop" else "mobile")
            .put("redirected_to_mobile_list", isMobileList)
            .put("visible_video_links", parsedDom?.optInt("videoLinks", 0) ?: 0)
            .put("blob_stream_count", parsedDom?.optInt("blobStreams", 0) ?: 0)
            .put("suspected_app_banners", parsedDom?.optInt("appBanners", 0) ?: 0)
            .toString()
    }

    /** 三段式提取文稿并提炼摘要（支持当前正在播放的视频、库内 item_id 或关键词） */
    private suspend fun extractAndSummarizeMedia(itemId: Long?, query: String?): String = withContext(Dispatchers.IO) {
        val target = when {
            itemId != null -> container.downloads.records.first().firstOrNull { it.id == itemId }
            !query.isNullOrBlank() -> container.downloads.records.first().firstOrNull {
                it.status == DownloadStatus.DONE && it.fileName.contains(query, ignoreCase = true)
            }
            else -> container.player.state.value.activeItem
                ?: container.downloads.records.first().firstOrNull { it.status == DownloadStatus.DONE }
        } ?: return@withContext JSONObject()
            .put("ok", false)
            .put("error", "未找到对应媒体条目，请先打开视频或提供关键词")
            .toString()

        MediaKnowledgeEngine.getOrDistill(context, container, target, forceRefresh = false).fold(
            onSuccess = { sum ->
                JSONObject()
                    .put("ok", true)
                    .put("item_id", target.id)
                    .put("title", target.fileName)
                    .put("source_type", sum.sourceType)
                    .put("one_liner", sum.oneLiner)
                    .put("bullets", JSONArray(sum.bullets))
                    .put("actions", JSONArray(sum.actions))
                    .put(
                        "chapters",
                        JSONArray().apply {
                            sum.chapters.forEach { c ->
                                put(JSONObject().put("time_sec", c.timeSec).put("label", c.label))
                            }
                        },
                    )
                    .toString()
            },
            onFailure = { err ->
                JSONObject()
                    .put("ok", false)
                    .put("title", target.fileName)
                    .put("error", err.message ?: err.javaClass.simpleName)
                    .toString()
            },
        )
    }

    /** 看视频画面问答：离线智能抽帧（当前帧 / 整段关键帧）并调用视觉模型（VLM）防重数作答 */
    private suspend fun inspectVideoFrames(
        itemId: Long?,
        query: String?,
        mode: String,
        question: String,
    ): String = withContext(Dispatchers.IO) {
        val target = when {
            itemId != null -> container.downloads.records.first().firstOrNull { it.id == itemId }
            !query.isNullOrBlank() -> container.downloads.records.first().firstOrNull {
                it.status == DownloadStatus.DONE && it.fileName.contains(query, ignoreCase = true)
            }
            else -> container.player.state.value.activeItem
                ?: container.downloads.records.first().firstOrNull {
                    it.status == DownloadStatus.DONE && (it.kind == "VIDEO" || it.mimeType.startsWith("video/"))
                }
        } ?: return@withContext JSONObject()
            .put("ok", false)
            .put("error", "未找到可分析的视频条目，请先保存或打开视频")
            .toString()

        val uriStr = target.contentUri
            ?: return@withContext JSONObject().put("ok", false).put("error", "该视频缺少本地文件路径").toString()

        val reuseLlm = container.settings.vlmReuseLlm.first()
        val vBase = if (reuseLlm) container.settings.aiBaseUrl.first() else container.settings.vlmBaseUrl.first()
        val vModel = container.settings.vlmModel.first()
        val vKey = (if (reuseLlm) container.aiKeyStore.loadApiKey() else container.aiKeyStore.loadVlmApiKey()).orEmpty()
        val uri = android.net.Uri.parse(uriStr)

        val framesRes = if (mode == "current") {
            val posMs = container.player.state.value.positionMs.takeIf { container.player.state.value.activeItem?.id == target.id } ?: target.lastPositionMs
            VideoFrameExtractor.extractCurrentFrame(context, uri, posMs).map { listOf(it) }
        } else {
            VideoFrameExtractor.extractKeyFrames(context, uri, target.durationMs)
        }

        val frames = framesRes.getOrElse { err ->
            return@withContext JSONObject()
                .put("ok", false)
                .put("title", target.fileName)
                .put("error", err.message ?: "视频抽帧失败")
                .toString()
        }

        container.aiClient.askVisionFrames(
            baseUrl = vBase,
            model = vModel,
            apiKey = vKey,
            title = target.fileName,
            frames = frames,
            question = question.ifBlank { "请描述视频画面核心内容与细节" },
        ).fold(
            onSuccess = { answer ->
                JSONObject()
                    .put("ok", true)
                    .put("title", target.fileName)
                    .put("mode", if (mode == "current") "current" else "full")
                    .put("frame_count", frames.size)
                    .put("answer", answer)
                    .toString()
            },
            onFailure = { err ->
                JSONObject()
                    .put("ok", false)
                    .put("title", target.fileName)
                    .put("error", err.message ?: err.javaClass.simpleName)
                    .toString()
            },
        )
    }

    /** 读取库内笔记/文档正文或已缓存的音视频逐字稿与摘要（严格仅限库内条目） */
    private suspend fun readLibraryNote(itemId: Long?, query: String?): String = withContext(Dispatchers.IO) {
        val done = container.downloads.records.first().filter { it.status == DownloadStatus.DONE }
        val target = when {
            itemId != null -> done.firstOrNull { it.id == itemId }
            !query.isNullOrBlank() -> done.firstOrNull { it.fileName.contains(query, true) || it.tag.contains(query, true) }
            else -> done.firstOrNull { it.kind == "NOTE" || it.kind == "DOCUMENT" || it.mimeType.startsWith("text/") }
                ?: done.firstOrNull()
        } ?: return@withContext JSONObject().put("ok", false).put("error", "库内未找到对应的笔记或文档").toString()

        val knowledge = container.database.mediaKnowledgeDao().getByDownloadId(target.id)
        JSONObject()
            .put("ok", true)
            .put("item_id", target.id)
            .put("title", target.fileName)
            .put("kind", target.kind)
            .put("tag", target.tag)
            .put("content", knowledge?.transcript?.take(4000).orEmpty())
            .put("summary_json", knowledge?.summaryJson?.take(1500).orEmpty())
            .toString()
    }

    /** 为缺图或误取徽章封面的库内条目重新提取本地缩略图 */
    private suspend fun refreshLibraryCover(itemId: Long): String = withContext(Dispatchers.IO) {
        if (itemId <= 0L) return@withContext JSONObject().put("ok", false).put("error", "无效的 item_id").toString()
        val item = container.downloads.records.first().firstOrNull { it.id == itemId }
            ?: return@withContext JSONObject().put("ok", false).put("error", "库中未找到该条目").toString()
        val uri = item.contentUri
            ?: return@withContext JSONObject().put("ok", false).put("error", "条目缺少本地文件 Uri").toString()
        val isAudio = item.kind == "AUDIO" || item.mimeType.startsWith("audio/")
        val bmp = container.thumbnails.forceRefreshThumbnail(item.id, uri, isAudio)
        JSONObject()
            .put("ok", bmp != null)
            .put("item_id", item.id)
            .put("file_name", item.fileName)
            .put("hasCover", bmp != null)
            .apply { if (bmp == null) put("error", "未能从本地媒体提取到有效画面帧") }
            .toString()
    }

    companion object {
        /** 规范化单一版本号（0.6.5 起不再拼接 -full / -lite 后缀） */
        fun formatAppVersion(versionName: String, isFull: Boolean = true): String =
            versionName.trim().replace(Regex("(?i)(-(full|lite))+$"), "")

        /** 脱敏 URL：去除 query 中的敏感参数（token/key/cookie/auth/sig 等） */
        fun sanitizeUrlForAi(url: String): String {
            if (url.isBlank()) return ""
            val base = url.substringBefore('?').substringBefore('#')
            val query = url.substringAfter('?', "").substringBefore('#')
            if (query.isEmpty()) return base
            val safePairs = query.split('&').mapNotNull { kv ->
                val k = kv.substringBefore('=').lowercase()
                if (k.contains("token") || k.contains("key") || k.contains("cookie") ||
                    k.contains("auth") || k.contains("secret") || k.contains("sig") || k.contains("pass")
                ) {
                    null
                } else {
                    kv.take(64)
                }
            }
            return if (safePairs.isEmpty()) base else "$base?${safePairs.joinToString("&")}"
        }

        /** 构造脱敏诊断 JSON（不含 Cookie、API Key、NAS Token 与本机路径） */
        fun buildSanitizedDiagnosticsJson(
            appVersion: String,
            androidRelease: String,
            currentUrl: String,
            desktopUa: Boolean,
            blockedArray: JSONArray,
            sniffedArray: JSONArray,
            navLog: String,
        ): String {
            val sanitizedLog = navLog
                .replace(Regex("(?i)(cookie|authorization|token|api[_-]?key|password)=[^&\\s]+"), "$1=***")
                .replace(Regex("/storage/emulated/\\d+/[^\\s]+"), "<local_path>")
                .take(800)
            return JSONObject()
                .put("app_version", appVersion)
                .put("android", androidRelease)
                .put("current_url", sanitizeUrlForAi(currentUrl))
                .put("desktop_ua", desktopUa)
                .put("blocked_domains", blockedArray)
                .put("sniffed_items", sniffedArray)
                .put("recent_nav_log", sanitizedLog)
                .toString()
        }

        /** 清洗语音搜索关键词中的常见冗余词（阿破组/UP主/博主/老师/这个/那个人等），仅保留主体名称 */
        fun cleanSearchKeyword(raw: String): String {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return ""
            val noisePattern = Regex(
                """(?i)(帮我搜一下|帮我找一下|帮我搜|搜一下|搜索|找一下|查一下|阿破组|阿婆主|阿普主|up\s*主|u\s*主|博主|作者|老师|那个人|这个|那个|这位|最新一集|最新一期|最新视频|的\s*主页|的\s*空间|的\s*视频|一下)""",
            )
            val cleaned = trimmed
                .replace(noisePattern, " ")
                .replace(Regex("""[，。！？、,.!?「」『』《》"']+"""), " ")
                .replace(Regex("""\s+"""), " ")
                .trim()
            return cleaned.ifBlank { trimmed }
        }

        /** 按标题子串在已提取公开视频列表中模糊匹配（忽略大小写与空白） */
        fun matchVideoByKeyword(
            videos: List<com.bx.xiutanmu.core.resolver.AuthorWorkItem>,
            keyword: String,
        ): com.bx.xiutanmu.core.resolver.AuthorWorkItem? {
            val kw = keyword.trim().lowercase().replace(Regex("""\s+"""), "")
            if (kw.isEmpty() || videos.isEmpty()) return null
            // 优先完整子串命中
            videos.firstOrNull { v ->
                v.title.lowercase().replace(Regex("""\s+"""), "").contains(kw)
            }?.let { return it }
            // 次优先按拆词命中率最高
            val tokens = keyword.trim().lowercase().split(Regex("""[\s，,、]+""")).filter { it.length >= 2 }
            if (tokens.isEmpty()) return null
            return videos.maxByOrNull { v ->
                val low = v.title.lowercase()
                tokens.count { low.contains(it) }
            }?.takeIf { v -> tokens.any { v.title.lowercase().contains(it) } }
        }

        /** 构造常见站点公开搜索页 URL（纯 Kotlin 可单测） */
        fun buildSiteSearchUrl(site: String, keyword: String): Pair<String, String> {
            val encoded = java.net.URLEncoder.encode(cleanSearchKeyword(keyword), "UTF-8")
            val key = site.trim().lowercase()
            return when {
                key in setOf("bilibili", "bili", "b站", "哔哩哔哩") ->
                    "bilibili" to "https://search.bilibili.com/all?keyword=$encoded"
                key in setOf("douyin", "抖音") ->
                    "douyin" to "https://www.douyin.com/search/$encoded"
                key in setOf("youtube", "yt", "油管") ->
                    "youtube" to "https://www.youtube.com/results?search_query=$encoded"
                key in setOf("xiaohongshu", "xhs", "小红书") ->
                    "xiaohongshu" to "https://www.xiaohongshu.com/search_result?keyword=$encoded"
                key in setOf("baidu", "百度") ->
                    "baidu" to "https://www.baidu.com/s?wd=$encoded"
                key in setOf("google", "谷歌") ->
                    "google" to "https://www.google.com/search?q=$encoded"
                else ->
                    "bing" to "https://www.bing.com/search?q=$encoded"
            }
        }

        /** OpenAI Function Calling 双层受控工具白名单（内置浏览器公开网页 + 本地库内资料与只读体检；严禁后台批量爬取与扫盘） */
        fun toolDefinitionsJson(): JSONArray = JSONArray().apply {
            put(
                toolDef(
                    "open_site_search",
                    "在内置浏览器中打开指定站点的公开搜索结果页并切换到浏览页（遇到“去B站/抖音/YouTube/某站搜XX”时优先调用）",
                    JSONObject()
                        .put("site", prop("string", "站点标识：bilibili / douyin / youtube / xiaohongshu / bing / baidu / google"))
                        .put("keyword", prop("string", "必填：搜索关键词或作者/UP主名")),
                    listOf("site", "keyword"),
                ),
            )
            put(
                toolDef(
                    "preview_latest_video",
                    "仅读取公开主页或空间页（如 B 站空间 space.bilibili.com/{mid}）最新 1 条公开视频的真实标题、时长与链接，绝不自动下载，用于向用户确认后再保存",
                    JSONObject()
                        .put("page_url", prop("string", "可选：公开主页/空间 URL；留空时自动读取内置浏览器当前页")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "preview_video",
                    "仅预检指定单条公开视频（或按标题关键词匹配最近已提取列表中的视频）的真实标题与时长，弹出「确认保存到库」卡片，绝不自动下载",
                    JSONObject()
                        .put("url", prop("string", "可选：单条公开视频 URL（从已提取列表命中时直接传入）"))
                        .put("keyword", prop("string", "可选：视频标题关键词（未传 url 时自动从最近已提取列表按子串模糊匹配）")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "enqueue_media_url",
                    "仅在用户明确点击确认或口头回复「确定保存」后调用，将该单条公开视频加入本地保存队列",
                    JSONObject()
                        .put("url", prop("string", "单条公开视频链接"))
                        .put("title", prop("string", "视频标题")),
                    listOf("url", "title"),
                ),
            )
            put(
                toolDef(
                    "open_url",
                    "在内置浏览器中打开公开网页或站点公开搜索结果页（如 B 站 https://search.bilibili.com/all?keyword=关键词）",
                    JSONObject()
                        .put("url", prop("string", "公开网页或公开搜索页 http(s) URL"))
                        .put("desktop_ua", prop("boolean", "可选：是否以桌面版 UA 打开"))
                        .put("switch_to_browser", prop("boolean", "是否切到浏览页展示，默认 true")),
                    listOf("url"),
                ),
            )
            put(
                toolDef(
                    "reload_current_page",
                    "刷新内置浏览器当前公开网页，可选切换桌面/移动版 UA",
                    JSONObject().put("desktop_ua", prop("boolean", "可选：true 为桌面版，false 为移动版")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "extract_page_links",
                    "识别内置浏览器当前公开网页上可见的常规作品链接与作者主页链接（不含 Cookie 与私密路径）",
                    JSONObject(),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "inspect_current_page",
                    "查看内置浏览器当前公开网页的只读状态（UA 模式、可见媒体链接数、已识别可保存媒体列表）",
                    JSONObject(),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "parse_url",
                    "识别单个公开网页链接的标题、时长与常规媒体格式信息（不触碰 DRM/付费墙受保护内容）",
                    JSONObject().put("url", prop("string", "公开视频或音频页面链接")),
                    listOf("url"),
                ),
            )
            put(
                toolDef(
                    "download_url",
                    "将用户明确指定的单个公开常规媒体加入本地保存任务队列",
                    JSONObject()
                        .put("url", prop("string", "公开媒体或页面链接"))
                        .put("audio_only", prop("boolean", "可选：是否仅保存音频，默认 false")),
                    listOf("url"),
                ),
            )
            put(toolDef("get_download_queue", "查看当前进行中/排队/暂停/失败的本地任务列表", JSONObject(), emptyList()))
            put(
                toolDef(
                    "control_download",
                    "暂停、恢复或重试指定本地任务",
                    JSONObject()
                        .put("task_id", prop("integer", "任务 ID"))
                        .put("action", prop("string", "pause | resume | retry")),
                    listOf("task_id", "action"),
                ),
            )
            put(
                toolDef(
                    "search_library",
                    "查询本地「库」中已保存的视频、音频、图片、文档或笔记",
                    JSONObject()
                        .put("query", prop("string", "可选标题或标签关键词"))
                        .put("media_type", prop("string", "可选：video / audio / image / note / doc"))
                        .put("tag", prop("string", "可选分类标签"))
                        .put("favorite", prop("boolean", "可选是否仅查收藏"))
                        .put("limit", prop("integer", "返回上限，默认 15")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "read_library_note",
                    "读取本地「库」内笔记、文本文档正文或已缓存的音视频逐字稿与摘要",
                    JSONObject()
                        .put("item_id", prop("integer", "可选库条目 item_id"))
                        .put("query", prop("string", "可选标题关键词；不填默认读取最新笔记")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "update_library_meta",
                    "更新库中条目的标签、收藏状态或显示标题（仅改索引元数据，绝不动磁盘原文件）",
                    JSONObject()
                        .put("item_id", prop("integer", "库条目 item_id"))
                        .put("add_tags", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")))
                        .put("remove_tags", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")))
                        .put("favorite", prop("boolean", "是否收藏"))
                        .put("display_title", prop("string", "新的索引显示标题")),
                    listOf("item_id"),
                ),
            )
            put(
                toolDef(
                    "play_library_item",
                    "在内置播放器打开库中的单条媒体",
                    JSONObject()
                        .put("item_id", prop("integer", "可选 item_id"))
                        .put("query", prop("string", "可选标题关键词")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "play_queue",
                    "按顺序连播多条库内媒体",
                    JSONObject().put("item_ids", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))),
                    listOf("item_ids"),
                ),
            )
            put(
                toolDef(
                    "control_playback",
                    "控制内置播放器播放、暂停、下一首、上一首或调整倍速",
                    JSONObject()
                        .put("action", prop("string", "play | pause | next | prev | set_speed"))
                        .put("speed", prop("number", "倍速 0.5–2.0")),
                    listOf("action"),
                ),
            )
            put(
                toolDef(
                    "set_sleep_timer",
                    "设置播放器睡眠定时关闭",
                    JSONObject()
                        .put("mode", prop("string", "off | after_current | minutes"))
                        .put("minutes", prop("integer", "定时分钟数")),
                    listOf("mode"),
                ),
            )
            put(
                toolDef(
                    "update_app_setting",
                    "修改受控白名单内的应用设置（theme/language/search_engine/default_desktop_ua/wifi_only_download/shield_mute/clipboard_preview）",
                    JSONObject()
                        .put("key", prop("string", "白名单设置键"))
                        .put("value", prop("string", "目标值")),
                    listOf("key", "value"),
                ),
            )
            put(
                toolDef(
                    "manage_shield_rule",
                    "管理本地自定义黑白域名名单",
                    JSONObject()
                        .put("action", prop("string", "add_block | add_allow | remove_custom"))
                        .put("domain", prop("string", "目标域名")),
                    listOf("action", "domain"),
                ),
            )
            put(toolDef("get_diagnostics", "获取脱敏应用诊断信息", JSONObject(), emptyList()))
            put(
                toolDef(
                    "run_self_check",
                    "只读自我体检：检查内置引擎、规则数、存储余量、库异常条目与当前配置状态",
                    JSONObject(),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "get_recent_errors",
                    "获取最近 N 条脱敏运行错误",
                    JSONObject().put("limit", prop("integer", "返回条数上限，默认 20")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "extract_and_summarize_media",
                    "对库内视频/音频提取文稿并输出结论、核心要点、可执行步骤与章节时间戳",
                    JSONObject()
                        .put("item_id", prop("integer", "可选：库内条目 ID"))
                        .put("query", prop("string", "可选：标题关键词")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "inspect_video_frames",
                    "对库内视频离线抽帧并调用视觉模型回答画面问题",
                    JSONObject()
                        .put("item_id", prop("integer", "可选：库内视频 ID"))
                        .put("query", prop("string", "可选：视频标题关键词"))
                        .put("mode", prop("string", "current（当前帧）或 full（整段均匀关键帧，默认）"))
                        .put("question", prop("string", "用户对画面的提问")),
                    listOf("question"),
                ),
            )
            put(
                toolDef(
                    "refresh_library_cover",
                    "为缺封面或封面异常的库内视频/音频强制重新提取本地缩略图",
                    JSONObject().put("item_id", prop("integer", "库条目 item_id")),
                    listOf("item_id"),
                ),
            )
        }

        private const val INSPECT_PAGE_JS = """
            (function(){try{
              var vLinks=0;
              document.querySelectorAll('a[href]').forEach(function(a){
                var h=a.href||'';
                if(/(\/video\/|\/note\/|\/BV|watch\?v=)/i.test(h)) vLinks++;
              });
              var blobs=0;
              document.querySelectorAll('video,audio,source').forEach(function(m){
                var s=m.currentSrc||m.src||'';
                if(s.indexOf('blob:')===0) blobs++;
              });
              var banners=0;
              document.querySelectorAll('div,section,aside,a,button').forEach(function(el){
                var st=window.getComputedStyle(el);
                if(st.display==='none'||st.visibility==='hidden') return;
                if(st.position==='fixed'||st.position==='sticky'){
                  var t=(el.innerText||'').trim();
                  if(t.length>0&&t.length<40&&/(打开App|打开看看|下载App|Open in App|打开抖音|下载客户端)/i.test(t)) banners++;
                }
              });
              return JSON.stringify({videoLinks:vLinks,blobStreams:blobs,appBanners:banners});
            }catch(e){return '{}';}})();
        """

        private fun prop(type: String, desc: String): JSONObject =
            JSONObject().put("type", type).put("description", desc)

        private fun toolDef(
            name: String,
            description: String,
            properties: JSONObject,
            required: List<String>,
        ): JSONObject = JSONObject()
            .put("type", "function")
            .put(
                "function",
                JSONObject()
                    .put("name", name)
                    .put("description", description)
                    .put(
                        "parameters",
                        JSONObject()
                            .put("type", "object")
                            .put("properties", properties)
                            .put("required", JSONArray(required)),
                    ),
            )
    }
}
