package com.bx.xiutanmu.core.ai

import android.content.Context
import android.os.Build
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.BuildConfig
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.download.DownloadRequest
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.resolver.AuthorFeedFetcher
import com.bx.xiutanmu.core.resolver.YtDlpBridge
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
 * 受控本地工具执行器（5 个白名单函数），供 BYOK AI 助手通过 Function Calling 调用。
 *
 * 安全红线：
 * - 绝不返回 Cookie 明文、API Key、NAS Token 或本机绝对路径；
 * - 绝不提供删除相册原文件能力；
 * - 所有诊断信息均经过脱敏处理。
 */
class SiftkeepToolExecutor(
    private val context: Context,
    private val container: AppContainer,
    private val controller: BrowserController,
    private val onSwitchToBrowse: () -> Unit,
) {
    /** 执行单个工具调用，返回脱敏 JSON 字符串 */
    suspend fun execute(name: String, argumentsJson: String): String {
        val args = runCatching { JSONObject(argumentsJson.ifBlank { "{}" }) }.getOrDefault(JSONObject())
        return when (name) {
            "open_url" -> openUrl(
                url = args.optString("url").trim(),
                desktopUa = if (args.has("desktop_ua")) args.optBoolean("desktop_ua") else null,
                switchToBrowser = args.optBoolean("switch_to_browser", false),
            )
            "extract_page_links" -> extractPageLinks(
                limit = args.optInt("limit", 15).coerceIn(1, 30),
            )
            "parse_url" -> parseUrl(args.optString("url").trim())
            "download_url" -> downloadUrl(
                rawUrl = args.optString("url").trim(),
                title = args.optString("title").trim().ifBlank { null },
                audioOnly = args.optBoolean("audio_only", false),
            )
            "search_library" -> searchLibrary(
                keyword = args.optString("keyword").trim().ifBlank { null },
                type = args.optString("type").trim().ifBlank { null },
                limit = args.optInt("limit", 15).coerceIn(1, 30),
            )
            "get_diagnostics" -> getDiagnostics()
            else -> JSONObject().put("error", "不支持的工具：$name").toString()
        }
    }

    private suspend fun openUrl(url: String, desktopUa: Boolean?, switchToBrowser: Boolean): String {
        val clean = AuthorFeedFetcher.cleanSharedUrl(url)
            ?: return JSONObject().put("ok", false).put("error", "未识别到有效 http(s) 链接").toString()
        val normalized = AuthorFeedFetcher.normalizeAuthorUrl(clean)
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
            if (switchToBrowser) onSwitchToBrowse()
        }
        return JSONObject()
            .put("ok", true)
            .put("opened_url", sanitizeUrlForAi(normalized))
            .put("desktop_ua", desktopUa ?: (AuthorFeedFetcher.isDouyinUserPage(normalized) || AuthorFeedFetcher.isBilibiliSpacePage(normalized)))
            .toString()
    }

    /**
     * 读取当前 WebView 页面的可见视频链接（复用通道 B DOM 提取逻辑）。
     * 若页面仍在加载，短暂等待至 DOM 就绪（最多 8 秒），严禁暴露 Cookie 或本地路径。
     */
    private suspend fun extractPageLinks(limit: Int): String {
        val deadline = System.currentTimeMillis() + 8_000L
        // 1. 等待主框架加载进度达到 100%（最多 5.5 秒）
        while (System.currentTimeMillis() < deadline - 2_500L) {
            val st = controller.state.value
            if (st.active && st.progress >= 100 && st.url.startsWith("http")) break
            delay(250L)
        }
        // 2. 给 SPA 页面（如 search.bilibili.com / douyin）短暂渲染时间并重试提取
        var works = emptyList<com.bx.xiutanmu.core.resolver.AuthorWorkItem>()
        while (System.currentTimeMillis() < deadline) {
            works = withContext(Dispatchers.Main) {
                withTimeoutOrNull(2_000L) {
                    suspendCancellableCoroutine { cont ->
                        controller.extractVisibleWorks { list ->
                            if (cont.isActive) cont.resume(list)
                        }
                    }
                }.orEmpty()
            }
            if (works.isNotEmpty()) break
            delay(600L)
        }
        val pageUrl = sanitizeUrlForAi(controller.state.value.url)
        val arr = JSONArray()
        works.take(limit).forEachIndexed { idx, w ->
            arr.put(
                JSONObject()
                    .put("index", idx + 1)
                    .put("title", w.title)
                    .put("url", sanitizeUrlForAi(w.url)),
            )
        }
        return JSONObject()
            .put("ok", true)
            .put("page_url", pageUrl)
            .put("count", arr.length())
            .put("items", arr)
            .toString()
    }

    private suspend fun parseUrl(rawUrl: String): String = withContext(Dispatchers.IO) {
        val clean = AuthorFeedFetcher.cleanSharedUrl(rawUrl)
            ?: return@withContext JSONObject().put("ok", false).put("error", "未识别到有效链接").toString()
        val normalized = AuthorFeedFetcher.normalizeAuthorUrl(clean)
        if (AuthorFeedFetcher.isDouyinUserPage(normalized)) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("hint", "抖音主页需用通道 B 提取，建议调用 open_url 打开桌面版后在浏览器点击「提取当前页作品」。")
                .put("normalized_url", sanitizeUrlForAi(normalized))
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
                // 列表失败时尝试单条解析
                val single = YtDlpBridge.resolveDirectMedia(context, normalized, audioOnly = false)
                single.fold(
                    onSuccess = { m ->
                        JSONObject()
                            .put("ok", true)
                            .put("single", true)
                            .put("title", m.title)
                            .put("mime_type", m.mimeType)
                            .toString()
                    },
                    onFailure = {
                        JSONObject()
                            .put("ok", false)
                            .put("error", err.message?.take(200) ?: err.javaClass.simpleName)
                            .toString()
                    },
                )
            },
        )
    }

    private suspend fun downloadUrl(rawUrl: String, title: String?, audioOnly: Boolean): String =
        withContext(Dispatchers.IO) {
            val clean = AuthorFeedFetcher.cleanSharedUrl(rawUrl)
                ?: return@withContext JSONObject().put("ok", false).put("error", "未识别到有效链接").toString()
            val ext = if (audioOnly) "m4a" else "mp4"
            val direct = if (clean.contains(".mp4", true) || clean.contains(".m4a", true) || clean.contains(".m3u8", true)) {
                null
            } else {
                YtDlpBridge.resolveDirectMedia(context, clean, audioOnly = audioOnly).getOrNull()
            }
            val finalUrl = direct?.directUrl ?: clean
            val finalMime = direct?.mimeType ?: if (audioOnly) "audio/mp4" else "video/mp4"
            val finalTitle = TitleCleaner.toFileName(title ?: direct?.title, ext, "siftkeep.$ext")
            container.downloads.enqueue(
                DownloadRequest(
                    url = finalUrl,
                    fileName = finalTitle,
                    mimeType = finalMime,
                    kind = if (audioOnly) MediaKind.AUDIO else MediaKind.VIDEO,
                    referer = clean,
                    isHls = finalUrl.contains(".m3u8", true),
                    coverUrl = direct?.coverUrl,
                    headers = container.webHeaders.forUrl(finalUrl, clean),
                ),
            )
            JSONObject()
                .put("ok", true)
                .put("enqueued_file", finalTitle)
                .put("audio_only", audioOnly)
                .toString()
        }

    private suspend fun searchLibrary(keyword: String?, type: String?, limit: Int): String =
        withContext(Dispatchers.IO) {
            val all = container.downloads.records.first()
            val completed = all.filter { it.status == DownloadStatus.DONE }
            val filtered = completed.filter { item ->
                val matchType = when (type?.lowercase()) {
                    "audio", "音频" -> item.mimeType.startsWith("audio/") || item.fileName.endsWith(".m4a", true) || item.fileName.endsWith(".mp3", true)
                    "video", "视频" -> item.mimeType.startsWith("video/") || item.fileName.endsWith(".mp4", true) || item.fileName.endsWith(".ts", true)
                    else -> true
                }
                val matchKw = keyword.isNullOrBlank() ||
                    item.fileName.contains(keyword, ignoreCase = true) ||
                    item.tag.contains(keyword, ignoreCase = true)
                matchType && matchKw
            }.take(limit)

            val arr = JSONArray()
            filtered.forEach { item ->
                // 严禁返回本地绝对路径（contentUri / url 敏感参数）
                arr.put(
                    JSONObject()
                        .put("file_name", item.fileName)
                        .put("mime_type", item.mimeType)
                        .put("size_bytes", item.totalBytes.takeIf { it > 0 } ?: item.downloadedBytes)
                        .put("duration_ms", item.durationMs)
                        .put("favorite", item.isFavorite)
                        .put("tag", item.tag),
                )
            }
            JSONObject()
                .put("filter_type", type ?: "all")
                .put("matched", filtered.size)
                .put("total_items_in_library", completed.size)
                .put("items", arr)
                .toString()
        }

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

    companion object {
        /** 规范化版本号，避免 `0.6.1-full-full` 重复拼接后缀 */
        fun formatAppVersion(versionName: String, isFull: Boolean): String {
            val clean = versionName.trim()
            if (clean.endsWith("-full") || clean.endsWith("-lite")) return clean
            return if (isFull) "$clean-full" else "$clean-lite"
        }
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

        /** OpenAI Function Calling 工具定义列表 */
        fun toolDefinitionsJson(): JSONArray = JSONArray().apply {
            put(
                toolDef(
                    name = "open_url",
                    description = "在内置浏览器加载指定网页链接（例如搜索页或作者主页），可选择是否启用桌面版 UA",
                    properties = JSONObject()
                        .put("url", JSONObject().put("type", "string").put("description", "要打开的 http/https 链接"))
                        .put("desktop_ua", JSONObject().put("type", "boolean").put("description", "可选，是否使用桌面版 UA"))
                        .put("switch_to_browser", JSONObject().put("type", "boolean").put("description", "可选，是否立即切换到浏览页（连续提取下载时建议 false）")),
                    required = listOf("url"),
                ),
            )
            put(
                toolDef(
                    name = "extract_page_links",
                    description = "等待当前内置浏览器页面 DOM 就绪并提取可见视频标题与真实 URL 列表（支持 B站搜索页/空间页、抖音主页等）",
                    properties = JSONObject()
                        .put("limit", JSONObject().put("type", "integer").put("description", "返回条数上限，默认 15")),
                    required = emptyList(),
                ),
            )
            put(
                toolDef(
                    name = "parse_url",
                    description = "解析给定链接（视频/合集/作者主页），返回脱敏元数据或真实错误信息",
                    properties = JSONObject()
                        .put("url", JSONObject().put("type", "string").put("description", "待解析的网页或短链")),
                    required = listOf("url"),
                ),
            )
            put(
                toolDef(
                    name = "download_url",
                    description = "将指定视频或音频链接加入下载队列（遵循应用内 Wi-Fi 与并发设置）",
                    properties = JSONObject()
                        .put("url", JSONObject().put("type", "string").put("description", "媒体或视频页链接"))
                        .put("title", JSONObject().put("type", "string").put("description", "可选文件名标题"))
                        .put("audio_only", JSONObject().put("type", "boolean").put("description", "是否仅下载纯音频 m4a")),
                    required = listOf("url"),
                ),
            )
            put(
                toolDef(
                    name = "search_library",
                    description = "查询本地「库」中已保存的视频或音频元数据列表（不含敏感路径）",
                    properties = JSONObject()
                        .put("keyword", JSONObject().put("type", "string").put("description", "可选标题或标签关键字"))
                        .put("type", JSONObject().put("type", "string").put("description", "可选类型：audio 或 video"))
                        .put("limit", JSONObject().put("type", "integer").put("description", "返回条数上限，默认 15")),
                    required = emptyList(),
                ),
            )
            put(
                toolDef(
                    name = "get_diagnostics",
                    description = "获取当前页面与应用的脱敏诊断信息（版本、当前 URL、UA 模式、盾牌拦截域名、嗅探条目与最近跳转日志）",
                    properties = JSONObject(),
                    required = emptyList(),
                ),
            )
        }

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
