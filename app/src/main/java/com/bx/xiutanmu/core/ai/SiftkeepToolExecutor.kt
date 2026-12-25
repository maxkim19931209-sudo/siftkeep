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
import com.bx.xiutanmu.core.resolver.AuthorWorkItem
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
            "open_author_profile" -> openAuthorProfile(
                authorName = args.optString("author_name").ifBlank { args.optString("name").ifBlank { args.optString("keyword") } }.trim(),
                fallbackSwitchUserTab = args.optBoolean("fallback_switch_user_tab", true),
            )
            "click_element_by_text" -> clickElementByText(
                text = args.optString("text").ifBlank { args.optString("target") }.trim(),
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
                tags = args.optString("tags").trim().ifBlank { null },
            )
            "extract_page_article" -> extractPageArticle(args.optString("url").trim())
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
            "control_download", "control_download_task" -> controlDownload(
                taskId = args.optLong("task_id", args.optLong("taskId", -1L)),
                action = args.optString("action").trim().lowercase(),
            )
            "search_library" -> searchLibrary(
                query = args.optString("query").ifBlank { args.optString("keyword") }.trim().ifBlank { null },
                mediaType = args.optString("media_type").ifBlank { args.optString("type") }.trim().ifBlank { null },
                tag = args.optString("tag").trim().ifBlank { null },
                favorite = if (args.has("favorite")) args.optBoolean("favorite") else null,
                limit = args.optInt("limit", 15).coerceIn(1, 30),
            )
            "compare_library_items" -> compareLibraryItems(
                itemIdsJson = args.optJSONArray("item_ids"),
                query = args.optString("query").ifBlank { args.optString("keyword") }.trim().ifBlank { null },
                focus = args.optString("focus").trim().ifBlank { null },
            )
            "list_recent_library" -> listRecentLibrary(args.optInt("limit", 15).coerceIn(1, 30))
            "get_item_detail" -> getItemDetail(args.optLong("item_id", args.optLong("itemId", -1L)))
            "read_library_transcript" -> readLibraryTranscript(args.optLong("item_id", args.optLong("itemId", -1L)))
            "read_library_document" -> readLibraryDocument(
                itemId = args.optLong("item_id", args.optLong("itemId", -1L)),
                pageStart = args.optInt("page_start", args.optInt("pageStart", 1)).coerceAtLeast(1),
                pageEnd = args.optInt("page_end", args.optInt("pageEnd", 5)).coerceAtLeast(1),
                useVisionOcr = args.optBoolean("use_vision_ocr", false),
            )
            "read_library_note" -> readLibraryNote(
                itemId = args.optLong("item_id", -1L).takeIf { it > 0L },
                query = args.optString("query").trim().ifBlank { null },
            )
            "update_library_meta", "update_library_item" -> updateLibraryMeta(args)
            "create_library_note" -> createLibraryNote(
                title = args.optString("title").trim(),
                markdownContent = args.optString("markdown_content").ifBlank { args.optString("content") }.trim(),
                tags = args.optString("tags").ifBlank { args.optString("tag") }.trim(),
            )
            "append_library_note" -> appendLibraryNote(
                itemId = args.optLong("item_id", args.optLong("itemId", -1L)),
                content = args.optString("content").trim(),
            )
            "manage_playlist" -> managePlaylist(
                action = args.optString("action").trim().lowercase(),
                name = args.optString("name").trim(),
                playlistId = args.optLong("playlist_id", args.optLong("playlistId", -1L)),
                itemId = args.optLong("item_id", args.optLong("itemId", -1L)),
            )
            "remove_library_item" -> removeLibraryItem(
                itemId = args.optLong("item_id", args.optLong("itemId", -1L)),
                confirmed = args.optBoolean("confirmed", false),
            )
            "check_library_health" -> runSelfCheck()
            "search_ai_memory" -> searchAiMemory(args.optString("query").trim())
            "save_ai_memory" -> saveAiMemory(
                category = args.optString("category").trim().ifBlank { "偏好" },
                title = args.optString("title").trim(),
                content = args.optString("content").trim(),
            )
            "ffmpeg_extract_audio" -> ffmpegExtractAudio(args.optLong("item_id", args.optLong("itemId", -1L)))
            "ffmpeg_capture_keyframes" -> ffmpegCaptureKeyframes(
                itemId = args.optLong("item_id", args.optLong("itemId", -1L)),
                count = args.optInt("count", 4).coerceIn(1, 8),
            )
            "export_table_file" -> exportTableFile(args)
            "trigger_webdav_archive" -> triggerWebDavArchive()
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

    /** 在内置浏览器直接打开常见站点的公开搜索结果页（自动清洗语音冗余词、切桌面 UA 并等待搜索页 SPA 渲染就绪） */
    private suspend fun openSiteSearch(site: String, keyword: String): String {
        val kw = cleanSearchKeyword(keyword)
        if (kw.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "请提供要搜索的关键词或 UP 主名").toString()
        }
        val (normalizedSite, url) = buildSiteSearchUrl(site, kw)
        withContext(Dispatchers.Main) {
            onSwitchToBrowse()
        }
        delay(80L)
        withContext(Dispatchers.Main) {
            when (normalizedSite) {
                "bilibili" -> controller.setDesktopUaForHost("bilibili.com", true)
                "douyin" -> {
                    controller.setDesktopUaForHost("douyin.com", true)
                    controller.setDesktopUaForHost("so.douyin.com", true)
                }
            }
            controller.load(url)
        }
        // 等待搜索结果页真正加载并完成初步 SPA 渲染（最多 9s），防止紧接着调用 open_author_profile 时打在白屏上
        val deadline = System.currentTimeMillis() + 9_000L
        var captchaDetected = false
        while (System.currentTimeMillis() < deadline) {
            val st = controller.state.value
            if (st.active && st.url.startsWith("http") && st.progress >= 90) {
                val readyObj = evalJsObject(
                    """
                    (function(){
                      try {
                        $VISIBLE_CAPTCHA_FN_JS
                        var ready = document.readyState === 'complete';
                        var len = (document.body && document.body.innerText || '').trim().length;
                        var captcha = isVisibleCaptcha();
                        return JSON.stringify({ready:ready,len:len,captcha:!!captcha});
                      } catch(e) { return JSON.stringify({ready:false,len:0,captcha:false}); }
                    })()
                    """.trimIndent(),
                    timeoutMs = 1_500L,
                )
                if (readyObj != null) {
                    if (readyObj.optBoolean("captcha", false)) {
                        captchaDetected = true
                        break
                    }
                    if (readyObj.optBoolean("ready", false) && readyObj.optInt("len", 0) > 80) {
                        delay(1_200L)
                        break
                    }
                }
            }
            delay(350L)
        }
        if (!captchaDetected) {
            runCatching { extractPageLinks(12) }
        }
        val actualUrl = controller.state.value.url.ifBlank { url }
        return JSONObject()
            .put("ok", true)
            .put("status", if (captchaDetected) "captcha_required" else "opened")
            .put("captcha_detected", captchaDetected)
            .put("site", normalizedSite)
            .put("keyword", kw)
            .put("url", sanitizeUrlForAi(actualUrl))
            .put("creators_found", lastExtractedCreators.size)
            .put("videos_found", lastExtractedVideos.size)
            .put(
                "note",
                if (captchaDetected) {
                    "已打开搜索页，但当前触发安全验证弹窗，请先在浏览器中完成验证"
                } else {
                    "已打开公开搜索页并等待渲染就绪，可直接调用 open_author_profile 自动进入作者主页或 preview_latest_video 预检"
                },
            )
            .toString()
    }

    /**
     * 在当前 SPA 搜索页（如抖音/B站搜索页）自动定位并真实点击目标作者卡片进入作者主页：
     * - 兼容 `<a href="/user/...">`、`space.bilibili.com/...` 以及无 href 的 SPA 头像/昵称/用户卡片容器；
     * - 派发 pointerdown -> mousedown -> mouseup -> click 事件序列，兼容新窗口/同标签跳转；
     * - 跳转后轮询等待 URL 变更或作品列表渲染 + `document.readyState === 'complete'` 并额外等待 1.8s（总超时 12s）；
     * - 若首次未跳转，自动尝试切换“用户”Tab 后按作者名重新定位重试一次；仅当真实检测到验证码/滑块时才提示用户处理。
     */
    private suspend fun openAuthorProfile(authorName: String, fallbackSwitchUserTab: Boolean = true): String {
        val cleanName = authorName.trim()
        if (cleanName.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "请提供目标作者昵称或关键词").toString()
        }
        val initialUrl = controller.state.value.url
        if (!initialUrl.startsWith("http")) {
            return JSONObject().put("ok", false).put("error", "当前浏览器尚未打开搜索页或站点页面").toString()
        }

        // 先检查是否真实存在验证码/滑块拦截
        if (detectCaptchaOrLoginWall()) {
            return JSONObject()
                .put("ok", false)
                .put("captcha_detected", true)
                .put("error", "当前页面出现验证码或登录验证弹窗，请在浏览器中完成验证后再继续。")
                .toString()
        }

        // 优先检查已提取的 creators 缓存中是否有精确/模糊命中的公开主页直链（严格排除 /user/self 自己主页）
        val cachedCreator = lastExtractedCreators.firstOrNull { c ->
            !c.profileUrl.contains("/user/self", ignoreCase = true) &&
                (c.name.contains(cleanName, ignoreCase = true) || cleanName.contains(c.name, ignoreCase = true))
        }
        if (cachedCreator != null && cachedCreator.profileUrl.startsWith("http")) {
            val targetUrl = AuthorFeedFetcher.normalizeAuthorUrl(cachedCreator.profileUrl)
            withContext(Dispatchers.Main) {
                if (AuthorFeedFetcher.isDouyinUserPage(targetUrl) || AuthorFeedFetcher.isBilibiliSpacePage(targetUrl)) {
                    val host = runCatching { URI(targetUrl).host.orEmpty() }.getOrDefault("")
                    if (host.isNotEmpty()) controller.setDesktopUaForHost(host, true)
                }
                controller.load(targetUrl)
            }
            val ready = waitForProfilePageReady(initialUrl, targetUrl, timeoutMs = 12_000L)
            if (ready.captchaDetected) {
                return JSONObject()
                    .put("ok", false)
                    .put("captcha_detected", true)
                    .put("error", "进入主页时触发验证码或登录验证，请在浏览器中完成验证后再继续。")
                    .toString()
            }
            runCatching { extractPageLinks(12) }
            return JSONObject()
                .put("ok", true)
                .put("method", "cached_creator_url")
                .put("author_name", cachedCreator.name)
                .put("current_url", sanitizeUrlForAi(ready.finalUrl))
                .put("videos_found", lastExtractedVideos.size)
                .toString()
        }

        // 在当前 WebView DOM 中执行智能定位与真实事件序列点击（最多 2 轮：第 2 轮自动切「用户」Tab 重试）
        for (attempt in 0..1) {
            if (attempt == 1) {
                if (!fallbackSwitchUserTab) break
                val switched = clickUserTabInPage()
                if (!switched) break
                delay(1_800L)
            }
            val clickRes = dispatchAuthorCardClick(cleanName)
            if (clickRes.captchaDetected) {
                return JSONObject()
                    .put("ok", false)
                    .put("captcha_detected", true)
                    .put("error", "当前页面触发验证码或登录验证，请在浏览器中完成后再继续。")
                    .toString()
            }
            if (clickRes.directHref.startsWith("http")) {
                val targetUrl = AuthorFeedFetcher.normalizeAuthorUrl(clickRes.directHref)
                withContext(Dispatchers.Main) {
                    if (AuthorFeedFetcher.isDouyinUserPage(targetUrl) || AuthorFeedFetcher.isBilibiliSpacePage(targetUrl)) {
                        val host = runCatching { URI(targetUrl).host.orEmpty() }.getOrDefault("")
                        if (host.isNotEmpty()) controller.setDesktopUaForHost(host, true)
                    }
                    controller.load(targetUrl)
                }
            }
            if (clickRes.clicked || clickRes.directHref.startsWith("http")) {
                val ready = waitForProfilePageReady(initialUrl, clickRes.directHref.ifBlank { null }, timeoutMs = 12_000L)
                if (ready.captchaDetected) {
                    return JSONObject()
                        .put("ok", false)
                        .put("captcha_detected", true)
                        .put("error", "进入作者主页时出现验证码或登录验证，请在浏览器中完成验证后再继续。")
                        .toString()
                }
                if (ready.navigatedToProfile || ready.urlChanged) {
                    runCatching { extractPageLinks(12) }
                    return JSONObject()
                        .put("ok", true)
                        .put("method", if (attempt == 0) "dom_click" else "user_tab_retry_click")
                        .put("author_name", cleanName)
                        .put("current_url", sanitizeUrlForAi(ready.finalUrl))
                        .put("videos_found", lastExtractedVideos.size)
                        .toString()
                }
            }
        }

        return JSONObject()
            .put("ok", false)
            .put("captcha_detected", detectCaptchaOrLoginWall())
            .put("current_url", sanitizeUrlForAi(controller.state.value.url))
            .put("error", "未能在当前搜索页自动定位到「$cleanName」的主页入口，可尝试重新搜索该作者或切换桌面视图。")
            .toString()
    }

    /** 在当前 WebView 中按可见文案定位元素并派发真实点击事件序列，等待页面就绪 */
    private suspend fun clickElementByText(text: String): String {
        val target = text.trim()
        if (target.isEmpty()) {
            return JSONObject().put("ok", false).put("error", "请提供要点击的文本内容").toString()
        }
        val initialUrl = controller.state.value.url
        val res = dispatchAuthorCardClick(target)
        if (res.captchaDetected) {
            return JSONObject()
                .put("ok", false)
                .put("captcha_detected", true)
                .put("error", "当前页面存在验证码或登录验证，请在浏览器中完成验证。")
                .toString()
        }
        if (res.directHref.startsWith("http")) {
            withContext(Dispatchers.Main) { controller.load(res.directHref) }
        }
        if (!res.clicked && res.directHref.isBlank()) {
            return JSONObject().put("ok", false).put("error", "当前页面未找到包含「$target」的可点击元素").toString()
        }
        val ready = waitForProfilePageReady(initialUrl, res.directHref.ifBlank { null }, timeoutMs = 12_000L)
        if (ready.navigatedToProfile || ready.urlChanged) {
            runCatching { extractPageLinks(12) }
        }
        return JSONObject()
            .put("ok", true)
            .put("clicked_text", target)
            .put("url_changed", ready.urlChanged)
            .put("current_url", sanitizeUrlForAi(ready.finalUrl))
            .toString()
    }

    private data class DomClickResult(
        val clicked: Boolean = false,
        val directHref: String = "",
        val captchaDetected: Boolean = false,
    )

    private data class PageReadyResult(
        val navigatedToProfile: Boolean,
        val urlChanged: Boolean,
        val finalUrl: String,
        val captchaDetected: Boolean = false,
    )

    private suspend fun evalJsObject(js: String, timeoutMs: Long = 2_500L): JSONObject? {
        val raw = withContext(Dispatchers.Main) {
            withTimeoutOrNull(timeoutMs) {
                suspendCancellableCoroutine<String?> { cont ->
                    controller.webView.evaluateJavascript(js) { res ->
                        if (cont.isActive) cont.resume(res)
                    }
                }
            }
        } ?: return null
        return runCatching {
            when (val unwrapped = org.json.JSONTokener(raw).nextValue()) {
                is JSONObject -> unwrapped
                is String -> JSONObject(unwrapped)
                else -> null
            }
        }.getOrNull()
    }

    private suspend fun detectCaptchaOrLoginWall(): Boolean {
        val js = """
            (function(){
              try {
                $VISIBLE_CAPTCHA_FN_JS
                return JSON.stringify({captcha: !!isVisibleCaptcha()});
              } catch(e) { return JSON.stringify({captcha:false}); }
            })()
        """.trimIndent()
        return evalJsObject(js)?.optBoolean("captcha", false) == true
    }

    private suspend fun clickUserTabInPage(): Boolean {
        val js = """
            (function(){
              try {
                var nodes = Array.from(document.querySelectorAll('span,a,button,div[role="tab"],li'));
                for (var i = 0; i < nodes.length; i++) {
                  var el = nodes[i];
                  var txt = (el.innerText || '').trim();
                  if (txt === '用户' || txt === 'UP主' || txt === '作者') {
                    var rect = el.getBoundingClientRect();
                    if (rect.width > 12 && rect.height > 12 && rect.top >= 0 && rect.top < 360) {
                      ['pointerdown','mousedown','mouseup','click'].forEach(function(ev){
                        try { el.dispatchEvent(new MouseEvent(ev, {bubbles:true,cancelable:true,view:window})); } catch(_){}
                      });
                      try { el.click(); } catch(_){}
                      return JSON.stringify({ok:true});
                    }
                  }
                }
                return JSON.stringify({ok:false});
              } catch(e) { return JSON.stringify({ok:false}); }
            })()
        """.trimIndent()
        return evalJsObject(js)?.optBoolean("ok", false) == true
    }

    private suspend fun dispatchAuthorCardClick(authorName: String): DomClickResult {
        val quoted = JSONObject.quote(authorName)
        val js = """
            (function(){
              try {
                $VISIBLE_CAPTCHA_FN_JS
                var kw = $quoted.toLowerCase().trim();
                if (isVisibleCaptcha()) return JSON.stringify({clicked:false,href:'',captcha:true});

                // 临时劫持 window.open，避免新窗口导致 WebView 丢失跳转
                if (!window.__skOrigOpen) {
                  window.__skOrigOpen = window.open;
                  window.open = function(u){ if (u && typeof u === 'string') { location.href = u; } return window; };
                }

                // 1) 优先匹配带明确作者主页链接的 <a>（/user/ 或 space.bilibili.com，严格排除 /user/self）
                var links = Array.from(document.querySelectorAll('a[href]'));
                var bestLink = null;
                for (var i = 0; i < links.length; i++) {
                  var a = links[i];
                  var href = a.href || '';
                  if (/\/user\/self\b/i.test(href)) continue;
                  if (!(/\/user\/|space\.bilibili\.com\/\d+|youtube\.com\/@/i.test(href))) continue;
                  var ctx = ((a.innerText || '') + ' ' + ((a.closest('li,article,section,div') || a).innerText || '')).toLowerCase();
                  if (ctx.indexOf(kw) >= 0) {
                    bestLink = a;
                    break;
                  }
                }
                if (bestLink) {
                  bestLink.removeAttribute('target');
                  ['pointerdown','mousedown','mouseup','click'].forEach(function(ev){
                    try { bestLink.dispatchEvent(new MouseEvent(ev, {bubbles:true,cancelable:true,view:window})); } catch(_){}
                  });
                  try { bestLink.click(); } catch(_){}
                  return JSON.stringify({clicked:true,href:bestLink.href || '',captcha:false});
                }

                // 2) SPA 无 href 作者卡片/昵称/头像容器：优先匹配最短包含目标昵称的可见节点
                var candidates = Array.from(document.querySelectorAll('a,button,span,p,h1,h2,h3,div'));
                var picked = null;
                var pickedScore = 999999;
                for (var j = 0; j < candidates.length; j++) {
                  var el = candidates[j];
                  var t = (el.innerText || '').trim();
                  if (!t || t.length > 80) continue;
                  var low = t.toLowerCase();
                  if (low.indexOf(kw) < 0) continue;
                  var rect = el.getBoundingClientRect();
                  if (rect.width < 10 || rect.height < 10 || rect.top < 40 || rect.top > window.innerHeight * 1.4) continue;
                  // 跳过搜索输入框自身
                  if (el.tagName === 'INPUT' || el.closest('input,form[role="search"]')) continue;
                  var score = t.length + (low === kw ? 0 : 20);
                  if (score < pickedScore) {
                    pickedScore = score;
                    picked = el;
                  }
                }
                if (picked) {
                  var clickable = picked.closest('a,button,[role="link"],[role="button"]') || picked;
                  if (clickable.tagName === 'A') clickable.removeAttribute('target');
                  clickable.scrollIntoView({block:'center',behavior:'instant'});
                  ['pointerdown','mousedown','mouseup','click'].forEach(function(ev){
                    try { clickable.dispatchEvent(new MouseEvent(ev, {bubbles:true,cancelable:true,view:window})); } catch(_){}
                  });
                  try { clickable.click(); } catch(_){}
                  var href2 = (clickable.href && typeof clickable.href === 'string') ? clickable.href : '';
                  return JSON.stringify({clicked:true,href:href2,captcha:false});
                }
                return JSON.stringify({clicked:false,href:'',captcha:false});
              } catch(e) {
                return JSON.stringify({clicked:false,href:'',captcha:false});
              }
            })()
        """.trimIndent()
        val obj = evalJsObject(js) ?: return DomClickResult()
        return DomClickResult(
            clicked = obj.optBoolean("clicked", false),
            directHref = obj.optString("href").trim(),
            captchaDetected = obj.optBoolean("captcha", false),
        )
    }

    /** 导航后轮询等待页面就绪（URL 变更至 /user/ 或视频列表出现 + readyState===complete + 1.8s 异步渲染，总超时 12s） */
    private suspend fun waitForProfilePageReady(
        initialUrl: String,
        expectedUrl: String?,
        timeoutMs: Long = 12_000L,
    ): PageReadyResult {
        val deadline = System.currentTimeMillis() + timeoutMs
        var lastUrl = initialUrl
        var reachedProfile = false
        var urlChanged = false
        while (System.currentTimeMillis() < deadline) {
            val stateObj = evalJsObject(
                """
                (function(){
                  try {
                    $VISIBLE_CAPTCHA_FN_JS
                    var href = location.href || '';
                    var ready = document.readyState === 'complete';
                    var vCount = document.querySelectorAll('a[href*="/video/"],a[href*="/note/"],a[href*="bilibili.com/video/"],video').length;
                    var captcha = isVisibleCaptcha();
                    return JSON.stringify({href:href,ready:ready,vCount:vCount,captcha:!!captcha});
                  } catch(e) { return JSON.stringify({href:'',ready:false,vCount:0,captcha:false}); }
                })()
                """.trimIndent(),
                timeoutMs = 1_500L,
            )
            if (stateObj != null) {
                if (stateObj.optBoolean("captcha", false)) {
                    return PageReadyResult(false, urlChanged, stateObj.optString("href", lastUrl), captchaDetected = true)
                }
                val href = stateObj.optString("href").ifBlank { controller.state.value.url }
                lastUrl = href
                urlChanged = href.isNotBlank() && !href.equals(initialUrl, ignoreCase = true)
                val isProfileUrl = href.contains("/user/", true) ||
                    href.contains("space.bilibili.com/", true) ||
                    href.contains("youtube.com/@", true) ||
                    (!expectedUrl.isNullOrBlank() && href.contains(expectedUrl.substringBefore('?'), true))
                val ready = stateObj.optBoolean("ready", false)
                val vCount = stateObj.optInt("vCount", 0)
                if ((isProfileUrl || (urlChanged && vCount >= 1)) && ready) {
                    reachedProfile = isProfileUrl || vCount >= 1
                    // 额外等待 1.8s 让 SPA 异步作品列表渲染稳定
                    delay(1_800L)
                    break
                }
            }
            delay(400L)
        }
        return PageReadyResult(
            navigatedToProfile = reachedProfile,
            urlChanged = urlChanged,
            finalUrl = lastUrl.ifBlank { controller.state.value.url },
            captchaDetected = false,
        )
    }

    /** 按规范化 URL 或视频 ID 匹配最近一次页面提取到的公开视频缓存 */
    private fun matchVideoByUrlOrId(videos: List<AuthorWorkItem>, candidateUrl: String): AuthorWorkItem? {
        if (videos.isEmpty() || candidateUrl.isBlank()) return null
        val cleanTarget = candidateUrl.substringBefore('?').trimEnd('/').lowercase()
        val idRegex = Regex("""/(?:video|note)/(\d+)|(BV[0-9A-Za-z]{8,})""", RegexOption.IGNORE_CASE)
        val targetId = idRegex.find(cleanTarget)?.let { m ->
            m.groupValues[1].ifBlank { m.groupValues[2] }
        }?.lowercase().orEmpty()
        return videos.firstOrNull { item ->
            val itemClean = item.url.substringBefore('?').trimEnd('/').lowercase()
            if (itemClean == cleanTarget) return@firstOrNull true
            if (targetId.isNotEmpty()) {
                val itemId = item.id.lowercase().ifBlank {
                    idRegex.find(itemClean)?.let { m -> m.groupValues[1].ifBlank { m.groupValues[2] } }?.lowercase().orEmpty()
                }
                if (itemId == targetId || itemClean.contains(targetId)) return@firstOrNull true
            }
            false
        }
    }

    /** 构造基于已提取页面链接的兜底确认卡 JSON（不自动下载，由用户点击确认保存后再入队） */
    private fun buildExtractedFallbackPreviewJson(item: AuthorWorkItem): String {
        return JSONObject()
            .put("ok", true)
            .put("status", "ok")
            .put("title", item.title)
            .put("duration", formatDurationSec(item.durationSec))
            .put("url", sanitizeUrlForAi(item.url))
            .put("fallback_source", "extracted_page_links")
            .put("note", "已从当前页识别到视频链接与标题，点击「确认保存到库」即可入队（遇验证页请在浏览器内自行完成）")
            .apply { if (!item.coverUrl.isNullOrBlank()) put("cover_url", item.coverUrl) }
            .toString()
    }

    /** 仅预检单条公开视频的真实标题与时长（支持直接传 url 或按标题关键词匹配已提取列表，绝不自动下载） */
    private suspend fun previewVideo(rawUrl: String, keyword: String): String = withContext(Dispatchers.IO) {
        val matchedFromCache = when {
            rawUrl.isNotBlank() -> matchVideoByUrlOrId(lastExtractedVideos, rawUrl)
                ?: if (keyword.isNotBlank()) matchVideoByKeyword(lastExtractedVideos, keyword) else null
            keyword.isNotBlank() -> matchVideoByKeyword(lastExtractedVideos, keyword)
            else -> null
        }
        val candidateUrl = rawUrl.ifBlank { matchedFromCache?.url.orEmpty() }.trim()
        val clean = AuthorFeedFetcher.cleanSharedUrl(candidateUrl)
            ?: return@withContext JSONObject()
                .put("ok", false)
                .put("status", "not_found")
                .put("error", if (keyword.isNotBlank()) "未在已提取列表中找到包含「$keyword」的视频，请先打开对应页面或确认标题。" else "请提供有效的公开视频链接。")
                .toString()
        val currentPageUrl = controller.state.value.url
        val currentUa = withContext(Dispatchers.Main) { controller.currentUserAgent() }
        val res = withTimeoutOrNull(15_000L) {
            YtDlpBridge.previewSinglePublicVideo(
                context = context,
                videoUrl = clean,
                userAgent = currentUa,
                expectedSameSiteUrl = currentPageUrl.takeIf { it.isNotBlank() },
            )
        }
        if (res == null) {
            // 若单视频预检超时但缓存已有真实标题，直接返回确认卡数据供用户一键确认
            if (matchedFromCache != null && !YtDlpBridge.isBareVideoIdTitle(matchedFromCache.title, matchedFromCache.id)) {
                return@withContext buildExtractedFallbackPreviewJson(matchedFromCache)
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
                    buildExtractedFallbackPreviewJson(matchedFromCache)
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
        val currentPageUrl = controller.state.value.url
        val candidate = pageUrl.ifBlank { currentPageUrl }.trim()
        val clean = AuthorFeedFetcher.cleanSharedUrl(candidate)
            ?: return@withContext JSONObject()
                .put("ok", false)
                .put("status", "invalid_url")
                .put("error", "当前没有可识别的公开主页链接，请先在内置浏览器打开对方主页。")
                .toString()
        val normalized = AuthorFeedFetcher.normalizeAuthorUrl(clean)
        val currentUa = withContext(Dispatchers.Main) { controller.currentUserAgent() }
        val isDouyinUserPage = normalized.contains("douyin.com/user/", ignoreCase = true) ||
            normalized.contains("iesdouyin.com/share/user/", ignoreCase = true)

        // 抖音主页 yt-dlp 原生不支持列表预检，优先复用当前页 extract_page_links 拿到的第 1 条真实视频
        if (isDouyinUserPage) {
            if (lastExtractedVideos.none { YtDlpBridge.isSameRegistrableSite(it.url, normalized) } &&
                YtDlpBridge.isSameRegistrableSite(currentPageUrl, normalized)
            ) {
                runCatching { extractPageLinks(10) }
            }
            val firstExtracted = lastExtractedVideos.firstOrNull {
                YtDlpBridge.isSameRegistrableSite(it.url, normalized)
            }
            if (firstExtracted != null) {
                val detail = withTimeoutOrNull(12_000L) {
                    YtDlpBridge.previewSinglePublicVideo(
                        context = context,
                        videoUrl = firstExtracted.url,
                        userAgent = currentUa,
                        expectedSameSiteUrl = currentPageUrl.takeIf { it.isNotBlank() },
                    ).getOrNull()
                }
                if (detail != null) {
                    val displayTitle = if (!YtDlpBridge.isBareVideoIdTitle(detail.title, detail.id)) {
                        detail.title
                    } else {
                        firstExtracted.title
                    }
                    return@withContext JSONObject()
                        .put("ok", true)
                        .put("status", "ok")
                        .put("title", displayTitle)
                        .put("duration", formatDurationSec(detail.durationSec ?: firstExtracted.durationSec))
                        .put("url", sanitizeUrlForAi(detail.url.ifBlank { firstExtracted.url }))
                        .apply {
                            val cover = detail.coverUrl ?: firstExtracted.coverUrl
                            if (!cover.isNullOrBlank()) put("cover_url", cover)
                        }
                        .toString()
                }
                return@withContext buildExtractedFallbackPreviewJson(firstExtracted)
            }
        }

        val res = withTimeoutOrNull(20_000L) {
            YtDlpBridge.previewLatestPublicVideo(
                context = context,
                pageUrl = normalized,
                userAgent = currentUa,
                expectedSameSiteUrl = currentPageUrl.takeIf { it.isNotBlank() },
            )
        }
        if (res == null) {
            val fallback = lastExtractedVideos.firstOrNull { YtDlpBridge.isSameRegistrableSite(it.url, normalized) }
            if (fallback != null && !YtDlpBridge.isBareVideoIdTitle(fallback.title, fallback.id)) {
                return@withContext buildExtractedFallbackPreviewJson(fallback)
            }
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
                val fallback = lastExtractedVideos.firstOrNull { YtDlpBridge.isSameRegistrableSite(it.url, normalized) }
                if (fallback != null && !YtDlpBridge.isBareVideoIdTitle(fallback.title, fallback.id)) {
                    buildExtractedFallbackPreviewJson(fallback)
                } else {
                    JSONObject()
                        .put("ok", false)
                        .put("status", "restricted_or_empty")
                        .put("error", err.message ?: "该页面暂无公开可访问视频或需要登录")
                        .toString()
                }
            },
        )
    }

    /** 仅在用户明确确认后，将单条公开视频加入现有本地保存队列（若标题为空或裸 BV 号则交由 yt-dlp 真实标题覆盖） */
    private suspend fun enqueueMediaUrl(url: String, title: String?, tags: String? = null): String {
        val effectiveTitle = title?.takeIf { !YtDlpBridge.isBareVideoIdTitle(it) }
        val res = downloadUrl(rawUrl = url, title = effectiveTitle, audioOnly = false)
        if (!tags.isNullOrBlank()) {
            val taskId = runCatching { JSONObject(res).optLong("task_id", -1L) }.getOrDefault(-1L)
            if (taskId > 0L) {
                runCatching { container.downloads.setTag(listOf(taskId), tags.take(60)) }
            }
        }
        return res
    }

    /** 提取当前内置浏览器（或指定公开 URL）的长文正文（去导航/页脚/广告杂边，供阅读或存为 Markdown 笔记） */
    private suspend fun extractPageArticle(targetUrl: String): String {
        if (targetUrl.startsWith("http://") || targetUrl.startsWith("https://")) {
            val cur = controller.state.value.url
            if (!cur.equals(targetUrl, ignoreCase = true)) {
                withContext(Dispatchers.Main) { controller.load(targetUrl) }
                delay(1_200L)
            }
        }
        val currentUrl = controller.state.value.url
        if (currentUrl.isBlank()) {
            return JSONObject().put("ok", false).put("error", "当前浏览器尚未打开网页").toString()
        }
        val rawJson = withContext(Dispatchers.Main) {
            withTimeoutOrNull(2_500L) {
                suspendCancellableCoroutine<String?> { cont ->
                    controller.webView.evaluateJavascript(EXTRACT_ARTICLE_JS) { raw ->
                        if (cont.isActive) cont.resume(raw)
                    }
                }
            }
        }
        val parsed = rawJson?.let { raw ->
            runCatching {
                val unwrapped = org.json.JSONTokener(raw).nextValue()
                when (unwrapped) {
                    is JSONObject -> unwrapped
                    is String -> JSONObject(unwrapped)
                    else -> null
                }
            }.getOrNull()
        }
        val title = parsed?.optString("title").orEmpty().ifBlank { controller.state.value.title }
        val body = parsed?.optString("text").orEmpty().trim()
        if (body.length < 30) {
            return JSONObject()
                .put("ok", false)
                .put("url", sanitizeUrlForAi(currentUrl))
                .put("error", "当前页面未检测到可读正文（可能仍在加载或为纯视频页）")
                .toString()
        }
        return JSONObject()
            .put("ok", true)
            .put("url", sanitizeUrlForAi(currentUrl))
            .put("title", title.take(120))
            .put("char_count", body.length)
            .put("content", body.take(8_000))
            .toString()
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
                    val sessionUa = withContext(Dispatchers.Main) { controller.currentUserAgent() }
                    container.downloads.enqueue(
                        DownloadRequest(
                            url = samePageSniffed.url,
                            fileName = directName,
                            mimeType = samePageSniffed.mimeType,
                            kind = MediaKind.VIDEO,
                            referer = currentPage,
                            isHls = samePageSniffed.isHls,
                            coverUrl = samePageSniffed.coverUrl,
                            headers = container.webHeaders.forUrl(samePageSniffed.url, currentPage, sessionUa),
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
        val baseFiltered = completed.filter { item ->
            val matchType = when (mediaType?.lowercase()) {
                "audio", "音频" -> item.mimeType.startsWith("audio/") || item.fileName.endsWith(".m4a", true) || item.fileName.endsWith(".mp3", true)
                "video", "视频" -> item.mimeType.startsWith("video/") || item.fileName.endsWith(".mp4", true) || item.fileName.endsWith(".ts", true)
                "note", "doc", "document", "pdf", "笔记", "文档" -> LibraryDocumentReader.isReadableDocument(item)
                "image", "图片" -> item.kind == "IMAGE" || item.mimeType.startsWith("image/")
                else -> true
            }
            val matchTag = tag.isNullOrBlank() || item.tag.contains(tag, ignoreCase = true)
            val matchFav = favorite == null || item.isFavorite == favorite
            matchType && matchTag && matchFav
        }
        val knowledgeMap = container.database.mediaKnowledgeDao().observeAll().first().associateBy { it.downloadId }

        // 轻量补建普通可读文档的全文索引（最多最近 8 份，绝不触碰保险箱）
        baseFiltered.filter { LibraryDocumentReader.isReadableDocument(it) }.take(8).forEach { doc ->
            runCatching { com.bx.xiutanmu.core.database.LibraryFtsIndex.indexDocumentIfApplicable(context, container.database, doc) }
        }

        val itemById = baseFiltered.associateBy { it.id }
        val hits = if (!query.isNullOrBlank()) {
            val primary = com.bx.xiutanmu.core.database.LibraryFtsIndex.search(
                db = container.database,
                items = baseFiltered,
                knowledgeMap = knowledgeMap,
                rawQuery = query,
                limit = limit,
            )
            if (primary.isNotEmpty()) {
                primary
            } else {
                val cleaned = cleanSearchKeyword(query)
                if (cleaned.isNotBlank() && cleaned != query) {
                    com.bx.xiutanmu.core.database.LibraryFtsIndex.search(
                        db = container.database,
                        items = baseFiltered,
                        knowledgeMap = knowledgeMap,
                        rawQuery = cleaned,
                        limit = limit,
                    )
                } else {
                    emptyList()
                }
            }
        } else {
            baseFiltered.take(limit).map {
                com.bx.xiutanmu.core.database.LibraryFtsHit(
                    downloadId = it.id,
                    title = it.fileName,
                    tag = it.tag,
                    snippet = it.fileName,
                    location = null,
                    score = 1,
                )
            }
        }

        val arr = JSONArray()
        hits.forEach { hit ->
            val item = itemById[hit.downloadId] ?: return@forEach
            val hasCover = container.thumbnails.hasCachedCover(item.id)
            arr.put(
                JSONObject()
                    .put("item_id", item.id)
                    .put("file_name", item.fileName)
                    .put("kind", item.kind)
                    .put("mime_type", item.mimeType)
                    .put("size_bytes", item.totalBytes.takeIf { it > 0 } ?: item.downloadedBytes)
                    .put("duration_ms", item.durationMs)
                    .put("favorite", item.isFavorite)
                    .put("tag", item.tag)
                    .put("is_document", LibraryDocumentReader.isReadableDocument(item))
                    .put("has_transcript", knowledgeMap[item.id]?.transcript?.isNotBlank() == true)
                    .put("snippet", hit.snippet.take(180))
                    .apply { if (!hit.location.isNullOrBlank()) put("location", hit.location) }
                    .put("hasCover", hasCover),
            )
        }
        val recentFallback = if (arr.length() == 0) {
            JSONArray().apply {
                baseFiltered.take(8).forEach { item ->
                    put(
                        JSONObject()
                            .put("item_id", item.id)
                            .put("file_name", item.fileName)
                            .put("kind", item.kind)
                            .put("tag", item.tag)
                            .put("is_document", LibraryDocumentReader.isReadableDocument(item)),
                    )
                }
            }
        } else {
            null
        }
        JSONObject()
            .put("ok", true)
            .put("filter_type", mediaType ?: "all")
            .put("matched", arr.length())
            .put("total_items_in_library", completed.size)
            .put("items", arr)
            .apply {
                if (recentFallback != null) {
                    put("recent_candidates", recentFallback)
                    put("hint", "未直接命中，已附上最近库内候选，请结合相近标题自动调用 read_library_document 或 read_library_transcript。")
                }
            }
            .toString()
    }

    /**
     * 跨条目联合对比分析（双重过滤 `/vault/` 加密保险箱，仅读取库内公开条目正文/逐字稿/笔记片段，
     * 并返回可供聊天气泡渲染的 `sources` 可点击来源引用数组）。
     */
    private suspend fun compareLibraryItems(
        itemIdsJson: JSONArray?,
        query: String?,
        focus: String?,
    ): String = withContext(Dispatchers.IO) {
        val allDone = container.downloads.records.first()
            .filter { it.status == DownloadStatus.DONE }
            .filter { rec ->
                val u = rec.contentUri.orEmpty()
                !u.contains("/vault/", ignoreCase = true) && !rec.fileName.contains("/vault/", ignoreCase = true)
            }
        val knowledgeMap = container.database.mediaKnowledgeDao().observeAll().first().associateBy { it.downloadId }

        val requestedIds = mutableListOf<Long>()
        if (itemIdsJson != null) {
            for (i in 0 until itemIdsJson.length()) {
                val id = itemIdsJson.optLong(i, -1L)
                if (id > 0L) requestedIds += id
            }
        }
        val selected = when {
            requestedIds.isNotEmpty() -> allDone.filter { it.id in requestedIds }.take(5)
            !query.isNullOrBlank() -> {
                val q = query.lowercase()
                val direct = allDone.filter { rec ->
                    rec.fileName.lowercase().contains(q) ||
                        rec.tag.lowercase().contains(q) ||
                        knowledgeMap[rec.id]?.transcript?.lowercase()?.contains(q) == true
                }
                if (direct.size >= 2) direct.take(5) else allDone.sortedByDescending { it.createdAt }.take(4)
            }
            else -> allDone.sortedByDescending { it.createdAt }.take(4)
        }
        if (selected.isEmpty()) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("error", "库中暂无可供对比的条目（加密保险箱内容不参与对比）。")
                .toString()
        }
        val itemsArr = JSONArray()
        val sourcesArr = JSONArray()
        selected.forEach { rec ->
            val knowledge = knowledgeMap[rec.id]
            val snippet = when {
                !knowledge?.transcript.isNullOrBlank() -> knowledge!!.transcript.take(600)
                !knowledge?.summaryJson.isNullOrBlank() -> knowledge!!.summaryJson.take(500)
                rec.kind.equals("NOTE", true) || rec.mimeType.startsWith("text/") -> {
                    val uriStr = rec.contentUri.orEmpty()
                    if (uriStr.isNotBlank() && !uriStr.contains("/vault/", true)) {
                        runCatching {
                            context.contentResolver.openInputStream(Uri.parse(uriStr))?.bufferedReader()?.use { it.readText().take(600) }
                        }.getOrNull().orEmpty()
                    } else ""
                }
                else -> "类型：${rec.kind}，标签：${rec.tag.ifBlank { "无" }}，时长：${formatDurationSec(rec.durationMs / 1000L)}"
            }
            val cleanTitle = rec.fileName.substringBeforeLast('.')
            itemsArr.put(
                JSONObject()
                    .put("item_id", rec.id)
                    .put("title", cleanTitle)
                    .put("kind", rec.kind)
                    .put("tag", rec.tag)
                    .put("excerpt", snippet.ifBlank { "（暂无正文或逐字稿）" }),
            )
            sourcesArr.put(
                JSONObject()
                    .put("item_id", rec.id)
                    .put("title", cleanTitle.take(28))
                    .put("locator", rec.tag.ifBlank { rec.kind }),
            )
        }
        JSONObject()
            .put("ok", true)
            .put("count", selected.size)
            .put("focus", focus.orEmpty())
            .put("items", itemsArr)
            .put("sources", sourcesArr)
            .toString()
    }

    /** 列出最近入库的普通媒体/文档/笔记（严格排除保险箱） */
    private suspend fun listRecentLibrary(limit: Int): String = withContext(Dispatchers.IO) {
        val completed = container.downloads.records.first().filter { it.status == DownloadStatus.DONE }.take(limit)
        val knowledgeMap = container.database.mediaKnowledgeDao().observeAll().first().associateBy { it.downloadId }
        val arr = JSONArray()
        completed.forEach { item ->
            arr.put(
                JSONObject()
                    .put("item_id", item.id)
                    .put("file_name", item.fileName)
                    .put("kind", item.kind)
                    .put("mime_type", item.mimeType)
                    .put("tag", item.tag)
                    .put("favorite", item.isFavorite)
                    .put("duration_sec", item.durationMs / 1000L)
                    .put("has_transcript", knowledgeMap[item.id]?.transcript?.isNotBlank() == true)
                    .put("is_document", LibraryDocumentReader.isReadableDocument(item)),
            )
        }
        JSONObject().put("ok", true).put("count", arr.length()).put("items", arr).toString()
    }

    /** 查看单条库记录的脱敏元数据详情 */
    private suspend fun getItemDetail(itemId: Long): String = withContext(Dispatchers.IO) {
        val item = container.downloads.records.first().firstOrNull { it.id == itemId && it.status == DownloadStatus.DONE }
            ?: return@withContext JSONObject().put("ok", false).put("error", "未找到库内条目 #$itemId").toString()
        val knowledge = container.database.mediaKnowledgeDao().getByDownloadId(itemId)
        JSONObject()
            .put("ok", true)
            .put("item_id", item.id)
            .put("file_name", item.fileName)
            .put("kind", item.kind)
            .put("mime_type", item.mimeType)
            .put("tag", item.tag)
            .put("favorite", item.isFavorite)
            .put("size_bytes", item.totalBytes.coerceAtLeast(item.downloadedBytes))
            .put("duration_sec", item.durationMs / 1000L)
            .put("is_document", LibraryDocumentReader.isReadableDocument(item))
            .put("has_transcript", knowledge?.transcript?.isNotBlank() == true)
            .put("has_summary", knowledge?.summaryJson?.isNotBlank() == true)
            .toString()
    }

    /** 直接读取已缓存的音视频逐字稿与摘要（带时间戳） */
    private suspend fun readLibraryTranscript(itemId: Long): String = withContext(Dispatchers.IO) {
        val item = container.downloads.records.first().firstOrNull { it.id == itemId && it.status == DownloadStatus.DONE }
            ?: return@withContext JSONObject().put("ok", false).put("error", "未找到库内条目 #$itemId").toString()
        if (LibraryDocumentReader.isReadableDocument(item)) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("error", "该条目是文档/笔记，请改用 read_library_document 读取正文。")
                .toString()
        }
        val knowledge = container.database.mediaKnowledgeDao().getByDownloadId(itemId)
        if (knowledge == null || knowledge.transcript.isBlank()) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("item_id", item.id)
                .put("file_name", item.fileName)
                .put("error", "该音视频暂无已缓存逐字稿，可调用 extract_and_summarize_media 进行转写提炼。")
                .toString()
        }
        JSONObject()
            .put("ok", true)
            .put("item_id", item.id)
            .put("file_name", item.fileName)
            .put("source_type", knowledge.sourceType)
            .put("transcript", knowledge.transcript.take(12_000))
            .put("summary_json", knowledge.summaryJson.take(3_000))
            .toString()
    }

    /** 读取库内全格式文档（PDF/TXT/MD/笔记/DOCX），扫描件支持在用户授权后调用云端 VLM 逐页识图 */
    private suspend fun readLibraryDocument(
        itemId: Long,
        pageStart: Int,
        pageEnd: Int,
        useVisionOcr: Boolean,
    ): String = withContext(Dispatchers.IO) {
        val item = container.downloads.records.first().firstOrNull { it.id == itemId && it.status == DownloadStatus.DONE }
            ?: return@withContext JSONObject().put("ok", false).put("error", "未找到库内文档 #$itemId").toString()
        val res = LibraryDocumentReader.readDocument(context, item, pageStart, pageEnd)
        if (res.ok && !res.isScannedPdf && res.text.isNotBlank()) {
            runCatching {
                com.bx.xiutanmu.core.database.LibraryFtsIndex.upsert(
                    container.database,
                    item.id,
                    item.fileName,
                    item.tag,
                    res.text,
                )
            }
            return@withContext JSONObject()
                .put("ok", true)
                .put("item_id", item.id)
                .put("title", item.fileName)
                .put("format", res.format)
                .put("total_pages", res.totalPages)
                .put("page_start", res.pageStart)
                .put("page_end", res.pageEnd)
                .put("content", res.text)
                .toString()
        }
        if (res.isScannedPdf) {
            if (useVisionOcr && item.contentUri != null) {
                val reuseLlm = container.settings.vlmReuseLlm.first()
                val vlmBase = if (reuseLlm) container.settings.aiBaseUrl.first() else container.settings.vlmBaseUrl.first()
                val vlmModel = container.settings.vlmModel.first()
                val vlmKey = if (reuseLlm) container.aiKeyStore.loadApiKey().orEmpty() else container.aiKeyStore.loadVlmApiKey().orEmpty()
                if (vlmKey.isNotBlank() && vlmModel.isNotBlank()) {
                    val framesRes = LibraryDocumentReader.renderPdfPagesForVision(
                        context = context,
                        uri = android.net.Uri.parse(item.contentUri),
                        startPage = pageStart,
                        maxPages = (pageEnd - pageStart + 1).coerceIn(1, 3),
                    )
                    if (framesRes.isSuccess) {
                        val frames = framesRes.getOrThrow()
                        val ocrAns = container.aiClient.askVisionFrames(
                            baseUrl = vlmBase,
                            model = vlmModel,
                            apiKey = vlmKey,
                            title = item.fileName,
                            frames = frames,
                            question = "请逐页准确提取图片中的文字内容并按「[第 N 页]」标注整理核心要点。",
                        )
                        if (ocrAns.isSuccess) {
                            val ocrText = ocrAns.getOrThrow()
                            runCatching {
                                com.bx.xiutanmu.core.database.LibraryFtsIndex.upsert(
                                    container.database,
                                    item.id,
                                    item.fileName,
                                    item.tag,
                                    ocrText,
                                )
                            }
                            return@withContext JSONObject()
                                .put("ok", true)
                                .put("item_id", item.id)
                                .put("title", item.fileName)
                                .put("format", "pdf_scanned_vlm")
                                .put("total_pages", res.totalPages)
                                .put("page_start", pageStart)
                                .put("page_end", (pageStart + frames.size - 1).coerceAtMost(res.totalPages))
                                .put("content", ocrText)
                                .toString()
                        }
                    }
                }
            }
            return@withContext JSONObject()
                .put("ok", false)
                .put("item_id", item.id)
                .put("title", item.fileName)
                .put("total_pages", res.totalPages)
                .put("is_scanned_pdf", true)
                .put("error", "该 PDF 无文字层（扫描件），请先外部 OCR 或等待离线 OCR 插件支持")
                .toString()
        }
        JSONObject()
            .put("ok", false)
            .put("item_id", item.id)
            .put("title", item.fileName)
            .put("error", res.error ?: "未能读取文档正文")
            .toString()
    }

    /** 新建本地库 Markdown 笔记并同步写入全文索引 */
    private suspend fun createLibraryNote(title: String, markdownContent: String, tags: String): String =
        withContext(Dispatchers.IO) {
            if (markdownContent.isBlank()) {
                return@withContext JSONObject().put("ok", false).put("error", "笔记内容不能为空").toString()
            }
            val safeTitle = title.ifBlank { "AI 整理笔记" }
            val saved = container.downloads.saveQuickNote(
                title = safeTitle,
                body = markdownContent,
                tag = tags.ifBlank { "笔记" },
            )
            val createdId = saved.id
            if (createdId <= 0L) {
                return@withContext JSONObject().put("ok", false).put("error", "创建笔记失败").toString()
            }
            runCatching {
                com.bx.xiutanmu.core.database.LibraryFtsIndex.upsert(
                    container.database,
                    createdId,
                    safeTitle,
                    tags.ifBlank { "笔记" },
                    markdownContent,
                )
            }
            container.dailyEcho.recordActivity(
                itemId = createdId,
                itemType = "note",
                title = safeTitle,
                action = "note_created",
            )
            JSONObject().put("ok", true).put("item_id", createdId).put("title", safeTitle).toString()
        }

    /** 向已有笔记末尾追加内容（绝不覆盖原文），并刷新全文索引 */
    private suspend fun appendLibraryNote(itemId: Long, content: String): String = withContext(Dispatchers.IO) {
        if (content.isBlank()) return@withContext JSONObject().put("ok", false).put("error", "追加内容不能为空").toString()
        val item = container.downloads.records.first().firstOrNull { it.id == itemId && it.status == DownloadStatus.DONE }
            ?: return@withContext JSONObject().put("ok", false).put("error", "未找到笔记 #$itemId").toString()
        val uriStr = item.contentUri
            ?: return@withContext JSONObject().put("ok", false).put("error", "该笔记无有效文件链接").toString()
        val uri = android.net.Uri.parse(uriStr)
        val existing = runCatching {
            context.contentResolver.openInputStream(uri)?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }
        }.getOrNull().orEmpty()
        val updated = if (existing.isBlank()) content else "$existing\n\n$content"
        val wrote = runCatching {
            context.contentResolver.openOutputStream(uri, "wt")?.bufferedWriter(Charsets.UTF_8)?.use { it.write(updated) }
            true
        }.getOrDefault(false)
        if (!wrote) {
            return@withContext JSONObject().put("ok", false).put("error", "无法写入该笔记文件，请改用 create_library_note 新建").toString()
        }
        runCatching {
            com.bx.xiutanmu.core.database.LibraryFtsIndex.upsert(
                container.database,
                item.id,
                item.fileName,
                item.tag,
                updated,
            )
        }
        JSONObject().put("ok", true).put("item_id", item.id).put("title", item.fileName).toString()
    }

    /** 播单管理：list / create / add_item */
    private suspend fun managePlaylist(action: String, name: String, playlistId: Long, itemId: Long): String =
        withContext(Dispatchers.IO) {
            val dao = container.database.playlistDao()
            when (action) {
                "list" -> {
                    val lists = dao.observePlaylists().first()
                    val arr = JSONArray()
                    lists.forEach { pl -> arr.put(JSONObject().put("playlist_id", pl.id).put("name", pl.name)) }
                    JSONObject().put("ok", true).put("playlists", arr).toString()
                }
                "create" -> {
                    if (name.isBlank()) return@withContext JSONObject().put("ok", false).put("error", "请提供播单名称").toString()
                    val now = System.currentTimeMillis()
                    val id = dao.insertPlaylist(com.bx.xiutanmu.core.database.PlaylistEntity(name = name, createdAt = now, updatedAt = now))
                    JSONObject().put("ok", true).put("playlist_id", id).put("name", name).toString()
                }
                "add_item" -> {
                    if (playlistId <= 0L || itemId <= 0L) {
                        return@withContext JSONObject().put("ok", false).put("error", "需要有效的 playlist_id 与 item_id").toString()
                    }
                    val existing = dao.getItems(playlistId).map { it.downloadId }
                    if (itemId !in existing) {
                        dao.insertItem(
                            com.bx.xiutanmu.core.database.PlaylistItemEntity(
                                playlistId = playlistId,
                                downloadId = itemId,
                                position = existing.size,
                                addedAt = System.currentTimeMillis(),
                            ),
                        )
                    }
                    JSONObject().put("ok", true).put("playlist_id", playlistId).put("item_id", itemId).toString()
                }
                else -> JSONObject().put("ok", false).put("error", "不支持的播单操作：$action").toString()
            }
        }

    /** 移出库索引（高危动作需用户明确确认，绝不删除相册或磁盘原文件） */
    private suspend fun removeLibraryItem(itemId: Long, confirmed: Boolean): String = withContext(Dispatchers.IO) {
        val item = container.downloads.records.first().firstOrNull { it.id == itemId }
            ?: return@withContext JSONObject().put("ok", false).put("error", "未找到库内条目 #$itemId").toString()
        if (!confirmed) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("requires_confirmation", true)
                .put("item_id", item.id)
                .put("title", item.fileName)
                .put("message", "移出库索引需要用户明确确认（仅删应用内索引，不删相册原文件）。请先向用户确认后再传 confirmed=true。")
                .toString()
        }
        container.downloads.deleteRecord(item.id)
        com.bx.xiutanmu.core.database.LibraryFtsIndex.delete(container.database, item.id)
        JSONObject().put("ok", true).put("removed_item_id", item.id).put("title", item.fileName).toString()
    }

    /** 检索本地 AI 记忆（严格排除保险箱与凭证） */
    private suspend fun searchAiMemory(query: String): String = withContext(Dispatchers.IO) {
        val all = container.aiMemories.memories.first()
        val matched = if (query.isBlank()) all else all.filter {
            it.title.contains(query, true) || it.content.contains(query, true) || it.category.contains(query, true)
        }
        val arr = JSONArray()
        matched.take(20).forEach { m ->
            arr.put(
                JSONObject()
                    .put("id", m.id)
                    .put("category", m.category)
                    .put("title", m.title)
                    .put("content", m.content)
                    .put("enabled", m.enabled),
            )
        }
        JSONObject().put("ok", true).put("count", arr.length()).put("memories", arr).toString()
    }

    /** 保存本地 AI 记忆（自动拦截疑似 Key/密码/保险箱内容） */
    private suspend fun saveAiMemory(category: String, title: String, content: String): String =
        withContext(Dispatchers.IO) {
            if (content.isBlank()) return@withContext JSONObject().put("ok", false).put("error", "记忆内容不能为空").toString()
            val low = content.lowercase()
            if (low.contains("sk-") || low.contains("bearer ") || low.contains("password") || low.contains("保险箱")) {
                return@withContext JSONObject().put("ok", false).put("error", "出于安全隔离原则，禁止将密钥、密码或保险箱内容写入 AI 记忆").toString()
            }
            val cat = MemoryCategory.fromCode(category)
            val res = container.aiMemories.upsert(category = cat, title = title.ifBlank { content.take(18) }, content = content)
            res.fold(
                onSuccess = { id -> JSONObject().put("ok", true).put("memory_id", id).toString() },
                onFailure = { err -> JSONObject().put("ok", false).put("error", err.message ?: "保存记忆失败").toString() },
            )
        }

    /** 对库内视频无损提取纯音频 .m4a */
    private suspend fun ffmpegExtractAudio(itemId: Long): String = withContext(Dispatchers.IO) {
        val item = container.downloads.records.first().firstOrNull { it.id == itemId && it.status == DownloadStatus.DONE }
            ?: return@withContext JSONObject().put("ok", false).put("error", "未找到库内条目 #$itemId").toString()
        val uriStr = item.contentUri
            ?: return@withContext JSONObject().put("ok", false).put("error", "该条目无本地文件").toString()
        val extracted = runCatching {
            container.audioExtractor.extractToM4a(android.net.Uri.parse(uriStr), item.fileName)
        }
        extracted.fold(
            onSuccess = { out -> JSONObject().put("ok", true).put("item_id", item.id).put("output_name", out.displayPath.substringAfterLast('/')).toString() },
            onFailure = { err -> JSONObject().put("ok", false).put("error", err.message ?: "提取音频失败").toString() },
        )
    }

    /** 抽取库内视频关键帧时间点 */
    private suspend fun ffmpegCaptureKeyframes(itemId: Long, count: Int): String = withContext(Dispatchers.IO) {
        val item = container.downloads.records.first().firstOrNull { it.id == itemId && it.status == DownloadStatus.DONE }
            ?: return@withContext JSONObject().put("ok", false).put("error", "未找到库内视频 #$itemId").toString()
        val uriStr = item.contentUri
            ?: return@withContext JSONObject().put("ok", false).put("error", "该视频无本地文件").toString()
        val framesRes = VideoFrameExtractor.extractKeyFrames(context, android.net.Uri.parse(uriStr), item.durationMs)
        framesRes.fold(
            onSuccess = { frames ->
                val limited = frames.take(count)
                JSONObject()
                    .put("ok", true)
                    .put("item_id", item.id)
                    .put("frame_count", limited.size)
                    .put("timestamps", JSONArray(limited.map { it.timestamp }))
                    .toString()
            },
            onFailure = { err -> JSONObject().put("ok", false).put("error", err.message ?: "抽帧失败").toString() },
        )
    }

    /** 贴数据一键成表：生成合法 `.xlsx` 或 `.csv` 文件（支持可选公式）并自动入库供分享 */
    private suspend fun exportTableFile(args: JSONObject): String = withContext(Dispatchers.IO) {
        val rawName = args.optString("file_name").ifBlank { args.optString("fileName") }.trim()
        val format = args.optString("format", "xlsx").trim().lowercase().let { if (it == "csv") "csv" else "xlsx" }
        val headersArr = args.optJSONArray("headers")
        val rowsArr = args.optJSONArray("rows")
        val formulasArr = args.optJSONArray("formulas")

        val headers = buildList {
            if (headersArr != null) {
                for (i in 0 until headersArr.length()) add(headersArr.optString(i).trim())
            }
        }
        val rows = buildList {
            if (rowsArr != null) {
                for (r in 0 until rowsArr.length()) {
                    val rArr = rowsArr.optJSONArray(r) ?: continue
                    val rowVals = buildList {
                        for (c in 0 until rArr.length()) add(rArr.optString(c))
                    }
                    add(rowVals)
                }
            }
        }
        if (headers.isEmpty() && rows.isEmpty()) {
            return@withContext JSONObject().put("ok", false).put("error", "请提供至少表头或一行表格数据").toString()
        }
        val formulas = buildList {
            if (formulasArr != null) {
                for (i in 0 until formulasArr.length()) {
                    val o = formulasArr.optJSONObject(i) ?: continue
                    val cell = o.optString("cell").trim()
                    val formula = o.optString("formula").trim()
                    if (cell.isNotEmpty() && formula.isNotEmpty()) add(CellFormula(cell, formula))
                }
            }
        }
        val baseName = rawName.removeSuffix(".xlsx").removeSuffix(".csv").ifBlank { "AI整理表格" }
        val finalName = com.bx.xiutanmu.core.sniffer.TitleCleaner.toFileName(baseName, format, "table.$format")
        val mime = if (format == "csv") "text/csv" else "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"
        val bytes = if (format == "csv") {
            SpreadsheetEngine.generateCsvBytes(headers, rows)
        } else {
            SpreadsheetEngine.generateXlsxBytes(headers, rows, sheetName = baseName.take(20), formulas = formulas)
        }
        val saved = container.downloads.saveExportedDocument(
            fileName = finalName,
            mimeType = mime,
            bytes = bytes,
            tag = "表格",
        )
        runCatching {
            val idxText = buildString {
                append(headers.joinToString(" | ")).append('\n')
                rows.take(50).forEach { append(it.joinToString(" | ")).append('\n') }
            }
            com.bx.xiutanmu.core.database.LibraryFtsIndex.upsert(
                container.database,
                saved.id,
                saved.fileName,
                saved.tag,
                idxText,
                sourceType = format,
            )
        }
        val previewRows = JSONArray().apply {
            rows.take(6).forEach { r -> put(JSONArray(r)) }
        }
        val allRowsJson = JSONArray().apply {
            rows.take(200).forEach { r -> put(JSONArray(r)) }
        }
        JSONObject()
            .put("ok", true)
            .put("item_id", saved.id)
            .put("file_name", saved.fileName)
            .put("format", format)
            .put("mime_type", mime)
            .put("content_uri", saved.contentUri.orEmpty())
            .put("row_count", rows.size)
            .put("headers", JSONArray(headers))
            .put("preview_rows", previewRows)
            .put("all_rows", allRowsJson)
            .toString()
    }

    /** 触发 WebDAV 增量归档（串行上传、HTTP 423 自动退避重试、严格跳过保险箱、透传真实脱敏状态） */
    private suspend fun triggerWebDavArchive(): String = withContext(Dispatchers.IO) {
        val proto = container.settings.nasProtocol.first()
        val ep = container.settings.nasEndpoint.first()
        val user = container.settings.nasWebDavUsername.first()
        val wifiOnly = container.settings.nasWifiOnly.first()
        if (proto != com.bx.xiutanmu.core.settings.NasProtocol.WEBDAV || ep.isBlank()) {
            return@withContext JSONObject().put("ok", false).put("error", "尚未配置 WebDAV，请先在「设置 → 5. NAS 与远程推送」填写 WebDAV 信息").toString()
        }
        val latest = container.downloads.records.first()
            .filter { it.status == DownloadStatus.DONE && it.contentUri != null }
            .take(3)
        if (latest.isEmpty()) {
            return@withContext JSONObject().put("ok", true).put("uploaded", 0).put("total", 0).put("note", "库内暂无可归档文件（保险箱已自动硬隔离跳过）").toString()
        }
        var ok = 0
        var firstFailure: String? = null
        for (rec in latest) {
            val r = container.nasPusher.pushLocalFile(
                protocol = com.bx.xiutanmu.core.settings.NasProtocol.WEBDAV,
                endpoint = ep,
                fileUri = android.net.Uri.parse(rec.contentUri!!),
                fileName = rec.fileName,
                mimeType = rec.mimeType,
                sourceUrl = rec.url,
                wifiOnly = wifiOnly,
                webDavUsername = user,
            )
            if (r.isSuccess) ok++ else if (firstFailure == null) {
                firstFailure = com.bx.xiutanmu.ui.mine.sanitizeArchiveError(r.exceptionOrNull()?.message.orEmpty())
            }
        }
        JSONObject()
            .put("ok", ok > 0 || firstFailure == null)
            .put("uploaded", ok)
            .put("total", latest.size)
            .apply { if (firstFailure != null) put("error", firstFailure) }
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
            detectedMediaArray = sniffArr,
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
            val kindUpper = rec.kind.uppercase()
            val isVideo = kindUpper == "VIDEO" || rec.mimeType.startsWith("video/")
            val isAudio = kindUpper == "AUDIO" || rec.mimeType.startsWith("audio/")
            val isPdf = rec.mimeType == "application/pdf" || rec.fileName.endsWith(".pdf", true)
            // 仅对音视频统计未知时长，仅对视频与 PDF 统计缺封面，不误报短笔记/文档/图片/纯音频
            if ((isVideo || isAudio) && rec.durationMs <= 0L) unknownDuration++
            if ((isVideo || isPdf) && !java.io.File(thumbDir, "${rec.id}.jpg").exists()) missingCover++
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

        // 体检顺手补齐缺失时长（durationMs <= 0）的本地视频与缺封面的 PDF 首页缩略图
        done.forEach { rec ->
            val u = rec.contentUri ?: return@forEach
            val isMedia = rec.mimeType.startsWith("video/") || rec.mimeType.startsWith("audio/") ||
                rec.fileName.endsWith(".mp4", true) || rec.fileName.endsWith(".m4a", true) ||
                rec.fileName.endsWith(".mp3", true) || rec.fileName.endsWith(".wav", true) ||
                rec.fileName.endsWith(".aac", true) || rec.fileName.endsWith(".ogg", true) ||
                rec.fileName.endsWith(".flac", true)
            if (isMedia && rec.durationMs <= 0L) {
                val fixedDur = container.thumbnails.backfillDurationIfMissing(rec.id, u)
                if (fixedDur > 0L && unknownDuration > 0) unknownDuration--
            }
            val isPdf = rec.mimeType == "application/pdf" || rec.fileName.endsWith(".pdf", true)
            if (isPdf && !container.thumbnails.hasCachedCover(rec.id)) {
                val bmp = container.thumbnails.load(rec.id, u, isAudio = false, isPdf = true)
                if (bmp != null && missingCover > 0) missingCover--
            }
        }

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
            .put("已设置自选存储目录", safConfigured)
            .put("自选存储目录可写", safWritable)
            .put("library_total", done.size)
            .put("library_missing_cover", missingCover)
            .put("library_unknown_duration", unknownDuration)
            .put("索引异常", brokenIndex)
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

        if (LibraryDocumentReader.isReadableDocument(target)) {
            return@withContext JSONObject()
                .put("ok", false)
                .put("item_id", target.id)
                .put("title", target.fileName)
                .put("error", "该条目是文档/PDF/笔记，严禁调用音视频转写工具，请改用 read_library_document(item_id=${target.id}) 读取正文。")
                .toString()
        }

        MediaKnowledgeEngine.getOrDistill(context, container, target, forceRefresh = false).fold(
            onSuccess = { sum ->
                container.dailyEcho.recordActivity(
                    itemId = target.id,
                    itemType = if (target.mimeType.startsWith("audio/") || target.kind == "AUDIO") "audio" else "video",
                    title = target.fileName,
                    action = "summary",
                    durationSeconds = (target.durationMs / 1000L).toInt().coerceAtLeast(0),
                )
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
            detectedMediaArray: JSONArray,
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
                .put("detected_media_items", detectedMediaArray)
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
                    "open_author_profile",
                    "在当前搜索结果页（如抖音/B站搜索页）自动匹配目标作者卡片并派发真实点击进入作者主页，自动等待页面渲染就绪；仅遇真实滑块验证码时才提示用户处理",
                    JSONObject()
                        .put("author_name", prop("string", "必填：目标作者昵称或关键词"))
                        .put("fallback_switch_user_tab", prop("boolean", "可选：首次点击未跳转时是否自动切换「用户」Tab 后重试，默认 true")),
                    listOf("author_name"),
                ),
            )
            put(
                toolDef(
                    "click_element_by_text",
                    "在内置浏览器当前页面按可见文本查找并真实点击对应卡片/标签，等待 SPA 页面跳转与渲染完成",
                    JSONObject()
                        .put("text", prop("string", "必填：要点击的可见文本")),
                    listOf("text"),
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
                    "compare_library_items",
                    "跨条目联合对比分析库内 2–5 条相关资料（自动双重排除加密保险箱），并返回带可点击来源胶囊的对比素材",
                    JSONObject()
                        .put("item_ids", JSONObject().put("type", "array").put("items", JSONObject().put("type", "integer")).put("description", "可选：指定要对比的库条目 ID 列表"))
                        .put("query", prop("string", "可选：按关键词匹配多条相关资料"))
                        .put("focus", prop("string", "可选：对比关注点，如观点差异/行动清单/时间线")),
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
            put(
                toolDef(
                    "extract_page_article",
                    "提取内置浏览器当前（或指定公开 URL）网页长文正文（去广告杂边），可供总结或存为 Markdown 笔记",
                    JSONObject().put("url", prop("string", "可选：公开网页 URL，留空读当前页")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "list_recent_library",
                    "列出最近入库的普通媒体/文档/笔记（严格排除保险箱），在搜索零命中时必调此工具比对候选",
                    JSONObject().put("limit", prop("integer", "返回条数，默认 15")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "get_item_detail",
                    "查看单条库内条目的类型、标签、大小、时长、是否可读文档与是否已转写",
                    JSONObject().put("item_id", prop("integer", "库条目 item_id")),
                    listOf("item_id"),
                ),
            )
            put(
                toolDef(
                    "read_library_transcript",
                    "直接读取库内音视频已缓存的带时间戳逐字稿与摘要",
                    JSONObject().put("item_id", prop("integer", "库条目 item_id")),
                    listOf("item_id"),
                ),
            )
            put(
                toolDef(
                    "read_library_document",
                    "读取库内 PDF/TXT/MD/DOCX/笔记正文（按页返回并注明总页数）；严禁对文档调用音视频转写工具",
                    JSONObject()
                        .put("item_id", prop("integer", "文档条目 item_id"))
                        .put("page_start", prop("integer", "起始页码，默认 1"))
                        .put("page_end", prop("integer", "结束页码，默认 5"))
                        .put("use_vision_ocr", prop("boolean", "仅当 PDF 为扫描件且用户明确授权云端识图时传 true")),
                    listOf("item_id"),
                ),
            )
            put(
                toolDef(
                    "create_library_note",
                    "将整理好的要点、对比报告或长文保存为库内 Markdown 笔记并建立全文索引",
                    JSONObject()
                        .put("title", prop("string", "笔记标题"))
                        .put("markdown_content", prop("string", "Markdown 正文"))
                        .put("tags", prop("string", "可选：标签")),
                    listOf("title", "markdown_content"),
                ),
            )
            put(
                toolDef(
                    "append_library_note",
                    "向库内已有笔记末尾追加内容（绝不覆盖原文）",
                    JSONObject()
                        .put("item_id", prop("integer", "笔记 item_id"))
                        .put("content", prop("string", "要追加的内容")),
                    listOf("item_id", "content"),
                ),
            )
            put(
                toolDef(
                    "manage_playlist",
                    "管理本地播单（list 列出 / create 新建 / add_item 加入条目）",
                    JSONObject()
                        .put("action", prop("string", "list | create | add_item"))
                        .put("name", prop("string", "新建播单名称"))
                        .put("playlist_id", prop("integer", "播单 ID"))
                        .put("item_id", prop("integer", "媒体 item_id")),
                    listOf("action"),
                ),
            )
            put(
                toolDef(
                    "remove_library_item",
                    "高危：移出库索引（绝不删相册原文件），必须先向用户确认后再传 confirmed=true",
                    JSONObject()
                        .put("item_id", prop("integer", "库条目 item_id"))
                        .put("confirmed", prop("boolean", "用户已明确确认时传 true")),
                    listOf("item_id"),
                ),
            )
            put(toolDef("check_library_health", "只读诊断本地库健康状况（失效索引、缺封面、配置与权限状态）", JSONObject(), emptyList()))
            put(
                toolDef(
                    "search_ai_memory",
                    "检索本地 AI 长期记忆（偏好/规则/纠错）",
                    JSONObject().put("query", prop("string", "可选：关键词")),
                    emptyList(),
                ),
            )
            put(
                toolDef(
                    "save_ai_memory",
                    "记录用户的长期偏好或纠错规则到本地 AI 记忆（严禁存密钥/密码/保险箱信息）",
                    JSONObject()
                        .put("category", prop("string", "偏好 | 规则 | 纠错"))
                        .put("title", prop("string", "简短标题"))
                        .put("content", prop("string", "记忆内容")),
                    listOf("content"),
                ),
            )
            put(
                toolDef(
                    "ffmpeg_extract_audio",
                    "无损提取库内视频的纯音频为 .m4a",
                    JSONObject().put("item_id", prop("integer", "视频 item_id")),
                    listOf("item_id"),
                ),
            )
            put(
                toolDef(
                    "ffmpeg_capture_keyframes",
                    "抽取库内视频均匀关键帧并返回时间戳列表",
                    JSONObject()
                        .put("item_id", prop("integer", "视频 item_id"))
                        .put("count", prop("integer", "抽帧数 1-8，默认 4")),
                    listOf("item_id"),
                ),
            )
            put(
                toolDef(
                    "export_table_file",
                    "将用户粘贴的文字或结构化数据一键生成合法 .xlsx 或 .csv 表格文件并自动入库，支持可选公式（如 SUM），同时在聊天中渲染预览表与一键导出/分享按钮",
                    JSONObject()
                        .put("file_name", prop("string", "导出文件名（不含后缀亦可）"))
                        .put("format", prop("string", "xlsx 或 csv，默认 xlsx"))
                        .put("headers", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string")).put("description", "表头列名数组"))
                        .put("rows", JSONObject().put("type", "array").put("items", JSONObject().put("type", "array").put("items", JSONObject().put("type", "string"))).put("description", "二维行数据数组"))
                        .put("formulas", JSONObject().put("type", "array").put("items", JSONObject().put("type", "object").put("properties", JSONObject().put("cell", prop("string", "单元格坐标如 B5")).put("formula", prop("string", "公式如 SUM(B2:B4)")))).put("description", "可选公式数组")),
                    listOf("file_name", "headers", "rows"),
                ),
            )
            put(toolDef("trigger_webdav_archive", "执行 WebDAV 增量归档（串行防 423、自动跳过保险箱）", JSONObject(), emptyList()))
        }

        /**
         * 仅在验证码/滑块弹窗真实可见时返回 true，彻底避免抖音常驻隐藏 secsdk 容器触发假阳性误判。
         */
        private const val VISIBLE_CAPTCHA_FN_JS = """
            function isVisibleCaptcha() {
              try {
                var nodes = document.querySelectorAll('[class*="captcha"],[id*="captcha"],[class*="secsdk"],[id*="secsdk"],iframe[src*="captcha"],iframe[src*="verify"],[class*="verify-bar"]');
                for (var i = 0; i < nodes.length; i++) {
                  var el = nodes[i];
                  var cs = window.getComputedStyle(el);
                  if (!cs || cs.display === 'none' || cs.visibility === 'hidden' || parseFloat(cs.opacity || '1') < 0.08) continue;
                  var r = el.getBoundingClientRect();
                  if (r.width >= 140 && r.height >= 90 && r.bottom > 0 && r.top < window.innerHeight && r.right > 0 && r.left < window.innerWidth) {
                    return true;
                  }
                }
                var txt = (document.body && document.body.innerText || '').trim();
                if (txt.length > 0 && txt.length < 400 && /请完成安全验证|拖动下方滑块|请拖动滑块|旋转图片完成验证/.test(txt)) {
                  return true;
                }
              } catch(e) {}
              return false;
            }
        """

        private const val EXTRACT_ARTICLE_JS = """
            (function(){try{
              var root=document.querySelector('article,main,[role="main"],.article-content,.post-content,#content')||document.body;
              var clone=root.cloneNode(true);
              clone.querySelectorAll('script,style,nav,header,footer,aside,iframe,form,.ad,.ads,[class*="advert"],[class*="banner"]').forEach(function(n){n.remove();});
              var txt=(clone.innerText||'').replace(/\n{3,}/g,'\n\n').trim();
              return JSON.stringify({title:document.title||'',text:txt.slice(0,9000)});
            }catch(e){return JSON.stringify({title:'',text:''});}})();
        """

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
