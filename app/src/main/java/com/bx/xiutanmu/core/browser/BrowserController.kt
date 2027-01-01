package com.bx.xiutanmu.core.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.os.SystemClock
import android.util.Log
import android.view.ViewGroup
import com.bx.xiutanmu.BuildConfig
import android.webkit.CookieManager
import android.webkit.URLUtil
import android.webkit.WebStorage
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bx.xiutanmu.core.adblock.AdBlocker
import com.bx.xiutanmu.core.diagnostics.DiagnosticsLog
import com.bx.xiutanmu.core.sniffer.MediaClassifier
import com.bx.xiutanmu.core.sniffer.MediaSniffer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONObject
import org.json.JSONTokener
import java.io.ByteArrayInputStream

/** 浏览器标签项 */
data class BrowserTab(
    val id: Long,
    val title: String = "新标签页",
    val url: String = "",
    val incognito: Boolean = false,
)

/** 浏览器界面状态 */
data class BrowserState(
    val active: Boolean = false,
    val url: String = "",
    val title: String = "",
    val progress: Int = 100,
    val canGoBack: Boolean = false,
    val incognito: Boolean = false,
    val tabCount: Int = 1,
    val findActive: Boolean = false,
    val findMatches: Int = 0,
    val findIndex: Int = 0,
    val barsHidden: Boolean = false,
    val desktopUa: Boolean = false,
    val spaChangeSeq: Long = 0L,
)

/** 网页内长按命中的图片 */
data class ImageHit(val imageUrl: String, val pageUrl: String?)

/** 网页事件（一次性） */
sealed interface BrowserEvent {
    data class Image(val hit: ImageHit) : BrowserEvent
    data class DownloadOffered(val fileName: String) : BrowserEvent
    /** 免费书直链下载（仅限站方直接提供的 .txt / .epub / .md） */
    data class BookDownloadOffered(
        val url: String,
        val fileName: String,
        val mimeType: String,
        val pageUrl: String?,
    ) : BrowserEvent
    /** 普通文件/安装包直链归档下载（.apk 仅作为普通文件保存，不做一键安装） */
    data class DirectFileDownloadOffered(
        val url: String,
        val fileName: String,
        val mimeType: String,
        val pageUrl: String?,
    ) : BrowserEvent
}

/** 页面提取到的作者/UP主账号信息 */
data class PageCreatorItem(
    val name: String,
    val profileUrl: String,
)

/** extract_page_links 结构化结果：拆分为账号主页与真实作品列表 */
data class PageLinksResult(
    val creators: List<PageCreatorItem> = emptyList(),
    val videos: List<com.bx.xiutanmu.core.resolver.AuthorWorkItem> = emptyList(),
)

/**
 * 单实例 WebView 控制器（Activity 作用域）。
 *
 * - 子资源请求先过 [AdBlocker]（支持按当前页面域名放行），再交给 [MediaSniffer] 只读观察；
 * - 非 http(s) 协议外跳、非手势弹窗、公网→内网重定向默认静默拦截，仅更新盾牌角标计数；
 * - 盾牌开启时注入纯声明式 CSS 隐藏唤端悬浮条；
 * - JS 媒体元素扫描内置节流（最小间隔 1500ms）与切页自动取消；
 * - SSL 错误沿用系统默认行为（取消加载），不提供「继续访问」；
 * - 不开放 file:// 访问（allowFileAccessFromFileURLs / allowUniversalAccessFromFileURLs 保持系统默认关闭），
 *   不注入 JS 接口对象，仅用 evaluateJavascript 只读扫描。
 */
class BrowserController(
    context: Context,
    private val adBlocker: AdBlocker,
    private val sniffer: MediaSniffer,
) {
    private val _state = MutableStateFlow(BrowserState())
    val state: StateFlow<BrowserState> = _state.asStateFlow()

    private val _tabs = MutableStateFlow(listOf(BrowserTab(id = 1L)))
    val tabs: StateFlow<List<BrowserTab>> = _tabs.asStateFlow()

    private val _activeTabId = MutableStateFlow(1L)
    val activeTabId: StateFlow<Long> = _activeTabId.asStateFlow()

    private var nextTabId = 2L

    private val _events = MutableSharedFlow<BrowserEvent>(extraBufferCapacity = 8)
    val events: SharedFlow<BrowserEvent> = _events.asSharedFlow()

    /** WebView 捕获网站图标时的回调，用于写入 FaviconCache（无痕会话不触发） */
    var onFaviconReceived: ((String, Bitmap) -> Unit)? = null

    /** 页面加载完成时的最近访问回调（由调用方结合 incognito 标志决定是否记录） */
    var onPageVisited: ((url: String, title: String, incognito: Boolean) -> Unit)? = null

    @Volatile
    private var currentPageUrl: String? = null

    @Volatile
    private var currentPageHost: String? = null

    private val mainHandler = Handler(Looper.getMainLooper())
    private var lastScanUptimeMs = 0L
    private var lastNavKey: String? = null
    private var lastNavUptimeMs = 0L
    private var lastUserLoadUptimeMs = 0L
    private val navLogWindow = ArrayDeque<Pair<Long, String>>()

    /** 返回最近 10 秒的脱敏导航日志，供 AI 助手诊断工具使用 */
    fun dumpRecentNavLog(): String = synchronized(navLogWindow) {
        navLogWindow.takeLast(12).joinToString("\n") { it.second }
    }
    private val delayedScanRunnable = Runnable { rescan(force = false) }

    /** 接收 requestImageRef 回传的图片地址 */
    private val imageRefHandler = Handler(Looper.getMainLooper()) { m: Message ->
        val src = m.data?.getString("url") ?: m.data?.getString("src")
        if (!src.isNullOrBlank()) _events.tryEmit(BrowserEvent.Image(ImageHit(src, currentPageUrl)))
        true
    }

    @SuppressLint("SetJavaScriptEnabled")
    val webView: WebView = WebView(context).apply {
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            // 允许移动端网页播放器（如抖音/B站 H5 自定义点击层）直接起播
            mediaPlaybackRequiresUserGesture = false
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            // 开启多窗回调以便在 onCreateWindow 中显式区分「非手势弹窗」并给出轻提示
            setSupportMultipleWindows(true)
            javaScriptCanOpenWindowsAutomatically = false
        }
        webViewClient = Client()
        webChromeClient = Chrome()
        setDownloadListener { url, _, contentDisposition, mimeType, contentLength ->
            val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
            // .apk 仅作为普通文件下载归档，不触发一键安装、不申请安装权限
            if (MediaClassifier.isExcludedPackage(url, mimeType, name)) {
                _events.tryEmit(
                    BrowserEvent.DirectFileDownloadOffered(
                        url = url,
                        fileName = name,
                        mimeType = mimeType.orEmpty().ifBlank { com.bx.xiutanmu.core.download.DownloadAutoClassifier.APK_MIME },
                        pageUrl = currentPageUrl,
                    ),
                )
                return@setDownloadListener
            }
            // 站方直接提供的 .txt / .epub / .md 电子书下载直通 SafFolderWriter，不散落系统 Download/
            if (com.bx.xiutanmu.core.storage.BrowserSaveBridge.isDirectBookDownload(url, mimeType, name)) {
                _events.tryEmit(
                    BrowserEvent.BookDownloadOffered(
                        url = url,
                        fileName = name,
                        mimeType = mimeType.orEmpty(),
                        pageUrl = currentPageUrl,
                    ),
                )
                return@setDownloadListener
            }
            sniffer.onDownloadOffered(url, name, mimeType, contentLength, currentPageUrl)
            _events.tryEmit(BrowserEvent.DownloadOffered(name))
        }
        setOnLongClickListener { handleLongPress() }
        setFindListener { activeMatchOrdinal, numberOfMatches, _ ->
            _state.update { it.copy(findIndex = activeMatchOrdinal, findMatches = numberOfMatches) }
        }
        setOnScrollChangeListener { _, _, scrollY, _, oldScrollY ->
            val dy = scrollY - oldScrollY
            if (dy > 24 && scrollY > 120) {
                if (!_state.value.barsHidden) _state.update { it.copy(barsHidden = true) }
            } else if (dy < -16 || scrollY <= 40) {
                if (_state.value.barsHidden) _state.update { it.copy(barsHidden = false) }
            }
        }
    }

    private val defaultUa: String = webView.settings.userAgentString

    private var globalDesktopUa: Boolean = false
    private val desktopUaHosts = HashSet<String>()

    /** 切换全局默认桌面版 UA */
    fun setDesktopUa(enabled: Boolean) {
        globalDesktopUa = enabled
        applyUaForHost(currentPageHost)
    }

    /** 按站点域名隔离记忆桌面 UA（如仅对 douyin.com 启用桌面版，不影响 YouTube 移动版） */
    fun setDesktopUaForHost(host: String?, enabled: Boolean) {
        val root = host?.let { MediaSniffer.rootDomainOf("https://$it/") } ?: return
        if (enabled) desktopUaHosts.add(root) else desktopUaHosts.remove(root)
        applyUaForHost(host)
    }

    fun isDesktopUaActive(): Boolean {
        val root = currentPageHost?.let { MediaSniffer.rootDomainOf("https://$it/") }
        return globalDesktopUa || (root != null && root in desktopUaHosts)
    }

    private fun applyUaForHost(host: String?) {
        val root = host?.let { MediaSniffer.rootDomainOf("https://$it/") }
        val useDesktop = globalDesktopUa || (root != null && root in desktopUaHosts)
        webView.settings.apply {
            userAgentString = if (useDesktop) DESKTOP_UA else defaultUa
            useWideViewPort = true
            loadWithOverviewMode = true
        }
        _state.update { it.copy(desktopUa = useDesktop) }
    }

    /** 一键切换当前站点的桌面版 / 移动版 UA，清空旧加载态后延迟 50ms 重新 loadUrl 避免首屏无画/无声 */
    fun toggleDesktopUaAndReload(): Boolean {
        val targetDesktop = !isDesktopUaActive()
        val host = currentPageHost
        val targetUrl = currentPageUrl
        webView.stopLoading()
        if (!host.isNullOrBlank()) {
            // 若当前受全局桌面 UA 控制而用户想切回移动版，则同步关闭全局桌面 UA 以立即生效
            if (!targetDesktop && globalDesktopUa) globalDesktopUa = false
            setDesktopUaForHost(host, targetDesktop)
        } else {
            setDesktopUa(targetDesktop)
        }
        webView.settings.mediaPlaybackRequiresUserGesture = false
        if (_state.value.active && !targetUrl.isNullOrBlank()) {
            mainHandler.postDelayed({
                if (currentPageUrl == targetUrl && _state.value.active) {
                    webView.loadUrl(targetUrl)
                }
            }, 50L)
        }
        return targetDesktop
    }

    fun goForward(): Boolean {
        if (webView.canGoForward()) {
            webView.goForward()
            return true
        }
        return false
    }

    /** 新建普通或无痕标签页 */
    fun newTab(incognito: Boolean = false) {
        val id = nextTabId++
        val tab = BrowserTab(id = id, title = if (incognito) "无痕标签" else "新标签页", incognito = incognito)
        _tabs.update { it + tab }
        switchTab(id)
    }

    /** 切换标签页（极简复用单 WebView，切页时保存旧标签 URL 并加载目标标签） */
    fun switchTab(id: Long) {
        val target = _tabs.value.firstOrNull { it.id == id } ?: return
        _activeTabId.value = id
        applyIncognitoMode(target.incognito)
        if (target.url.isBlank()) {
            webView.stopLoading()
            webView.loadUrl("about:blank")
            currentPageUrl = null
            currentPageHost = null
            sniffer.clear()
            _state.value = BrowserState(active = false, incognito = target.incognito, tabCount = _tabs.value.size)
        } else {
            updatePageMeta(target.url)
            _state.value = BrowserState(
                active = true,
                url = target.url,
                title = target.title,
                progress = 10,
                incognito = target.incognito,
                tabCount = _tabs.value.size,
            )
            webView.loadUrl(target.url)
        }
    }

    /** 关闭指定标签页；若关闭的是无痕标签则彻底清空本次会话数据 */
    fun closeTab(id: Long) {
        val closing = _tabs.value.firstOrNull { it.id == id }
        if (closing?.incognito == true) {
            clearIncognitoSessionData()
        }
        val remaining = _tabs.value.filterNot { it.id == id }
        if (remaining.isEmpty()) {
            val fresh = BrowserTab(id = nextTabId++)
            _tabs.value = listOf(fresh)
            switchTab(fresh.id)
        } else {
            _tabs.value = remaining
            if (_activeTabId.value == id) {
                switchTab(remaining.last().id)
            } else {
                _state.update { it.copy(tabCount = remaining.size) }
            }
        }
    }

    /**
     * 切换内置浏览器可选「无痕会话」开关（默认关闭）：
     * - 开启：进入无痕标签、禁用第三方 Cookie 与缓存、并禁止静默跳转外部浏览器；
     * - 关闭：清空本次无痕会话产生的缓存、Cookie、WebStorage 与浏览历史，并切回常规标签。
     */
    fun setIncognitoSession(enabled: Boolean) {
        val currentlyIncognito = _state.value.incognito
        if (enabled == currentlyIncognito) return
        if (enabled) {
            val existingIncognito = _tabs.value.firstOrNull { it.incognito }
            if (existingIncognito != null) {
                switchTab(existingIncognito.id)
            } else {
                newTab(incognito = true)
            }
        } else {
            clearIncognitoSessionData()
            val normalTabs = _tabs.value.filterNot { it.incognito }
            if (normalTabs.isEmpty()) {
                val fresh = BrowserTab(id = nextTabId++)
                _tabs.value = listOf(fresh)
                switchTab(fresh.id)
            } else {
                _tabs.value = normalTabs
                switchTab(normalTabs.last().id)
            }
        }
    }

    /** 彻底清空无痕会话产生的缓存、Cookie、WebStorage、表单数据与浏览历史 */
    fun clearIncognitoSessionData() {
        runCatching {
            webView.stopLoading()
            webView.clearHistory()
            webView.clearCache(true)
            webView.clearFormData()
            val cm = CookieManager.getInstance()
            cm.removeSessionCookies(null)
            cm.removeAllCookies(null)
            cm.flush()
            WebStorage.getInstance().deleteAllData()
        }
    }

    /** 按单站一键清数据（Cookie + WebStorage），不影响其他站点 */
    fun clearCookiesForHost(host: String): Boolean = runCatching {
        val cm = CookieManager.getInstance()
        val ws = WebStorage.getInstance()
        val urls = listOf("https://$host/", "http://$host/", "https://www.$host/")
        var cleared = false
        for (u in urls) {
            ws.deleteOrigin(u)
            val raw = cm.getCookie(u) ?: continue
            raw.split(';').forEach { part ->
                val name = part.substringBefore('=').trim()
                if (name.isNotEmpty()) {
                    cm.setCookie(u, "$name=; Max-Age=0; Path=/")
                    cleared = true
                }
            }
        }
        cm.flush()
        cleared
    }.getOrDefault(false)

    /** 页面内查找 */
    fun setFindActive(active: Boolean) {
        if (!active) webView.clearMatches()
        _state.update { it.copy(findActive = active, findMatches = 0, findIndex = 0) }
    }

    fun findInPage(query: String) {
        if (query.isBlank()) {
            webView.clearMatches()
            _state.update { it.copy(findMatches = 0, findIndex = 0) }
        } else {
            webView.findAllAsync(query)
        }
    }

    fun findNext(forward: Boolean) = webView.findNext(forward)

    private fun applyIncognitoMode(incognito: Boolean) {
        adBlocker.setIncognitoSession(incognito)
        webView.settings.apply {
            cacheMode = if (incognito) WebSettings.LOAD_NO_CACHE else WebSettings.LOAD_DEFAULT
            // 保留运行时 DOM Storage（退出无痕时 WebStorage.deleteAllData 会彻底清空），避免站点因 localStorage 异常中断拦截脚本
            domStorageEnabled = true
            @Suppress("DEPRECATION")
            saveFormData = !incognito
        }
        val cm = CookieManager.getInstance()
        cm.setAcceptCookie(!incognito)
        cm.setAcceptThirdPartyCookies(webView, !incognito)
        if (!incognito) {
            // 退出无痕会话时同步确保本次无痕临时痕迹已清空
            runCatching { cm.flush() }
        }
    }

    private fun syncActiveTab(url: String? = null, title: String? = null) {
        val activeId = _activeTabId.value
        _tabs.update { list ->
            list.map { t ->
                if (t.id != activeId) t
                else t.copy(
                    url = url ?: t.url,
                    title = title?.takeIf { it.isNotBlank() } ?: t.title,
                )
            }
        }
    }

    fun load(url: String) {
        if (_state.value.findActive) webView.clearMatches()
        val normalized = com.bx.xiutanmu.core.resolver.AuthorFeedFetcher.normalizeAuthorUrl(url)
        webView.stopLoading()
        webView.onResume()
        if (com.bx.xiutanmu.core.resolver.AuthorFeedFetcher.isBilibiliSpacePage(normalized)) {
            setDesktopUaForHost("bilibili.com", true)
        } else if (com.bx.xiutanmu.core.resolver.AuthorFeedFetcher.isDouyinUserPage(normalized)) {
            setDesktopUaForHost("douyin.com", true)
        }
        updatePageMeta(normalized)
        applyUaForHost(currentPageHost)
        syncActiveTab(url = normalized)
        lastUserLoadUptimeMs = SystemClock.uptimeMillis()
        _state.update { it.copy(active = true, url = normalized, progress = 0, tabCount = _tabs.value.size, findActive = false, findMatches = 0, findIndex = 0) }
        webView.loadUrl(normalized)
        // 若 WebView 刚从后台切回前台导致首帧吞掉 loadUrl，150ms 后检测到仍停在旧页则补发一次
        mainHandler.postDelayed({
            val cur = webView.url.orEmpty()
            if (currentPageUrl == normalized && cur.isNotBlank() && !cur.equals(normalized, ignoreCase = true) && _state.value.progress == 0) {
                webView.loadUrl(normalized)
            }
        }, 150L)
    }

    fun currentUserAgent(): String = webView.settings.userAgentString

    /**
     * 已登录 WebView 会话内自动兜底识别作品真实播放流（用于抖音等强登录态站点）：
     * 在当前 WebView 加载目标页，最多等待 [timeoutMs] 毫秒监听响应拦截或 `<video>` src，
     * 命中真实 mp4 直链（排除 bytednsdoc 宣传片）即刻返回（url, coverUrl）。
     */
    suspend fun resolvePlayableStreamInSession(
        workUrl: String,
        timeoutMs: Long = 10_000L,
    ): Pair<String, String?>? {
        val target = com.bx.xiutanmu.core.resolver.AuthorFeedFetcher.normalizeAuthorUrl(workUrl)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
            if (target.contains("douyin.com", true)) setDesktopUaForHost("douyin.com", true)
            sniffer.clear()
            load(target)
        }
        val deadline = System.currentTimeMillis() + timeoutMs
        while (System.currentTimeMillis() < deadline) {
            val found = sniffer.items.value.firstOrNull { m ->
                !m.isSegmentFallback && !m.isEncrypted && m.source != "ytdlp" &&
                    !MediaSniffer.isBlacklistedMediaHost(m.url) &&
                    (m.kind == com.bx.xiutanmu.core.sniffer.MediaKind.VIDEO || m.url.contains("douyinvod.com", true))
            }
            if (found != null) return found.url to found.coverUrl
            kotlinx.coroutines.delay(500L)
        }
        return null
    }

    /** 返回上一页；无历史时返回 false */
    fun goBack(): Boolean {
        if (webView.canGoBack()) {
            webView.goBack()
            return true
        }
        return false
    }

    /**
     * 只读提取当前视口内活跃章节的正文、页面标题、章节标题与滚动阅读进度（0..100）。
     * 针对 m.zongheng.com 等单页滑屏/缓存多章 DOM 站点：
     * - 优先用 document.elementFromPoint(视口中心点) 定位正在看的活跃章节容器；
     * - 其次按与当前视口重叠面积最大排序，跳过隐藏或已滑出视口的历史章节容器；
     * - 章节标题优先从活跃容器自身（或其紧邻上方的可见标题栏）提取。
     */
    fun extractArticleForSave(
        onResult: (pageTitle: String, headingH1: String, body: String, scrollPercent: Int) -> Unit,
    ) {
        val script = """
            (function(){try{
              var vw = window.innerWidth || 360;
              var vh = window.innerHeight || 640;
              var pureSites = /^(七猫中文网|七猫免费小说|纵横中文网|17k小说网|起点中文网|晋江文学城|番茄小说|笔趣阁)$/i;
              var metaBook = (document.querySelector('meta[property="og:novel:book_name"]')?.content || '').trim();
              var metaOgTitle = (document.querySelector('meta[property="og:title"]')?.content || '').trim();
              var crumbBook = '';
              var crumbNodes = document.querySelectorAll('.breadcrumb a, .crumb a, [class*="book-name"], [class*="bookName"]');
              for(var ci=0;ci<crumbNodes.length;ci++){
                var ct = (crumbNodes[ci].innerText || '').replace(/\s+/g, ' ').trim();
                if(ct.length >= 2 && ct.length <= 36 && !pureSites.test(ct) && !/首页|书库|分类|排行榜/.test(ct)){
                  crumbBook = ct;
                  break;
                }
              }
              var pageTitle = [metaBook, metaOgTitle, crumbBook, (document.title || '').trim()]
                .filter(function(x){ return x && !pureSites.test(x); })[0] || (document.title || '').trim();
              var chapterRx = /^(?:第.{1,10}[章节回卷集部篇](?:[\s　：:、.-].*)?|Chapter\s+\d+.*|序章.*|楔子.*|尾声.*)$/i;
              var noiseSel = 'script,style,noscript,nav,header,footer,aside,iframe,button,form,select,input,[class*="advert"],[id*="advert"],[class*="banner"],[class*="comment"],[class*="recommend"],[class*="download"],[class*="app-tip"],[class*="intro"],[class*="catalog"],[class*="directory"],[class*="chapter-list"],[class*="book-info"],[class*="book-detail"],[class*="guide"],[class*="popup"],[class*="modal"],[class*="dialog"]';
              var blockTags = {P:1,DIV:1,SECTION:1,ARTICLE:1,LI:1,BLOCKQUOTE:1,H1:1,H2:1,H3:1,H4:1,H5:1,H6:1,TR:1,PRE:1};
              function isVisible(el){
                if(!el || el.nodeType !== 1) return false;
                var st = window.getComputedStyle(el);
                if(!st || st.display === 'none' || st.visibility === 'hidden' || parseFloat(st.opacity || '1') <= 0.05) return false;
                var r = el.getBoundingClientRect();
                return r.width >= 40 && r.height >= 40;
              }
              function viewportOverlap(el){
                var r = el.getBoundingClientRect();
                var top = Math.max(0, r.top);
                var bottom = Math.min(vh, r.bottom);
                var ovH = Math.max(0, bottom - top);
                var ovW = Math.max(0, Math.min(vw, r.right) - Math.max(0, r.left));
                return { h: ovH, area: ovH * ovW, rect: r };
              }
              function extractStructured(node){
                if(!node) return '';
                if(node.nodeType === 3) return (node.nodeValue || '').replace(/\r\n?/g, '\n');
                if(node.nodeType !== 1) return '';
                var tag = (node.tagName || '').toUpperCase();
                if(tag === 'BR') return '\n\n';
                var out = '';
                var child = node.firstChild;
                while(child){
                  out += extractStructured(child);
                  child = child.nextSibling;
                }
                if(blockTags[tag]) return '\n\n' + out.trim() + '\n\n';
                return out;
              }
              function cleanTextOf(node){
                if(!node) return '';
                var clone = node.cloneNode(true);
                clone.querySelectorAll(noiseSel).forEach(function(n){ n.remove(); });
                return extractStructured(clone)
                  .replace(/\r\n?/g, '\n')
                  .replace(/[ \t]+\n/g, '\n')
                  .replace(/\n[ \t]+/g, '\n')
                  .replace(/\n{3,}/g, '\n\n')
                  .trim();
              }
              function findHeadingIn(scope){
                if(!scope) return '';
                var nodes = scope.querySelectorAll('h1, h2, h3, .chapter-title, .chapter_title, .read-title, [class*="chapterName"], [class*="chapter-name"], [class*="chapTitle"], [class*="title"]');
                for(var i=0;i<nodes.length;i++){
                  if(!isVisible(nodes[i])) continue;
                  var t = (nodes[i].innerText || nodes[i].textContent || '').replace(/\s+/g, ' ').trim();
                  if(t.length >= 2 && t.length <= 48 && chapterRx.test(t)) return t;
                }
                return '';
              }
              function countChapterHeadings(scope){
                if(!scope) return 0;
                var hs = scope.querySelectorAll('h1, h2, h3, .chapter-title, .chapter_title, .read-title, [class*="chapterName"], [class*="chapter-name"], [class*="chapTitle"]');
                var cnt = 0;
                for(var m=0;m<hs.length;m++){
                  var t = (hs[m].innerText || '').replace(/\s+/g, ' ').trim();
                  if(t.length >= 2 && t.length <= 48 && chapterRx.test(t)) cnt++;
                }
                return cnt;
              }
              var activeContainer = null;
              // 优先从视口真实阅读中心线（水平居中、距顶 40% 与 50%）锁定最内层单章正文容器，绝不抓多章外层父容器
              var probeYs = [Math.floor(vh * 0.42), Math.floor(vh * 0.55), Math.floor(vh * 0.28)];
              for(var pi=0;pi<probeYs.length && !activeContainer;pi++){
                var centerEl = document.elementFromPoint(Math.floor(vw / 2), probeYs[pi]);
                var cur = centerEl;
                while(cur && cur !== document.body && cur !== document.documentElement){
                  if(isVisible(cur)){
                    var cls = ((cur.className || '') + ' ' + (cur.id || '')).toLowerCase();
                    var isIntroOrToc = /intro|catalog|directory|chapter-list|book-info|book-detail|popup|modal/.test(cls);
                    var isChapNode = !isIntroOrToc && (/chapter|read|content|article|section|txt|book/.test(cls) || cur.tagName === 'ARTICLE' || cur.tagName === 'MAIN' || cur.tagName === 'SECTION');
                    if(isChapNode){
                      var txtLen = (cur.innerText || '').trim().length;
                      // 若包含 >= 2 个章节头，说明是外层多章合集父容器，跳过继续找单章容器
                      if(txtLen >= 120 && txtLen <= 80000 && countChapterHeadings(cur) <= 1){
                        activeContainer = cur;
                        break;
                      }
                    }
                  }
                  cur = cur.parentElement;
                }
              }
              if(!activeContainer){
                var sel = 'article, main, [role="main"], #chapterContent, .chapter-content, .read-content, .readAreaBox, .content-body, .article-content, .post-content, [class*="chapter"], .txt, .content';
                var list = document.querySelectorAll(sel);
                var bestArea = 0;
                for(var k=0;k<list.length;k++){
                  var nd = list[k];
                  if(!isVisible(nd)) continue;
                  var ov = viewportOverlap(nd);
                  if(ov.h <= 0) continue;
                  var rawL = (nd.innerText || '').trim().length;
                  if(rawL < 80 || rawL > 150000) continue;
                  if(ov.area > bestArea){
                    bestArea = ov.area;
                    activeContainer = nd;
                  }
                }
              }
              var body = activeContainer ? cleanTextOf(activeContainer) : '';
              if(body.length < 80){
                var bestScore = 0;
                var candidates = document.querySelectorAll('div, section');
                for(var j=0;j<candidates.length && j<400;j++){
                  var el = candidates[j];
                  if(!isVisible(el)) continue;
                  var ov2 = viewportOverlap(el);
                  if(ov2.h <= 0) continue;
                  var pCount = el.querySelectorAll('p').length;
                  var rawLen = (el.innerText || '').trim().length;
                  if(rawLen < 80 || rawLen > 150000) continue;
                  var links = el.querySelectorAll('a').length;
                  var score = ov2.area * 0.01 + rawLen + pCount * 40 - links * 35;
                  if(score > bestScore){
                    var cleaned = cleanTextOf(el);
                    if(cleaned.length >= 80){
                      bestScore = score;
                      body = cleaned;
                      activeContainer = el;
                    }
                  }
                }
              }
              if(body.length < 40){
                body = cleanTextOf(document.body);
              }
              var headingH1 = findHeadingIn(activeContainer);
              if(!headingH1 && activeContainer && activeContainer.parentElement){
                headingH1 = findHeadingIn(activeContainer.parentElement);
              }
              if(!headingH1){
                var visibleHeadings = document.querySelectorAll('h1, h2, h3, .chapter-title, .chapter_title, .read-title, [class*="chapterName"], [class*="chapter-name"], [class*="chapTitle"]');
                var bestTopDist = 99999;
                for(var vhIdx=0;vhIdx<visibleHeadings.length;vhIdx++){
                  var hNode = visibleHeadings[vhIdx];
                  if(!isVisible(hNode)) continue;
                  var hr = hNode.getBoundingClientRect();
                  if(hr.bottom < -120 || hr.top > vh) continue;
                  var hTxt = (hNode.innerText || hNode.textContent || '').replace(/\s+/g, ' ').trim();
                  if(hTxt.length >= 2 && hTxt.length <= 48 && chapterRx.test(hTxt)){
                    var dist = Math.abs(hr.top);
                    if(dist < bestTopDist){ bestTopDist = dist; headingH1 = hTxt; }
                  }
                }
              }
              var scrollH = Math.max(1, (document.documentElement.scrollHeight || document.body.scrollHeight || 1) - vh);
              var pct = Math.max(0, Math.min(100, Math.round(((window.scrollY || 0) / scrollH) * 100)));
              return JSON.stringify({ pageTitle: pageTitle, headingH1: headingH1, body: body, pct: pct });
            }catch(e){ return JSON.stringify({ pageTitle: document.title || '', headingH1: '', body: '', pct: 0 }); }})();
        """.trimIndent()
        mainHandler.post {
            runCatching {
                webView.evaluateJavascript(script) { raw ->
                    val parsed = runCatching {
                        val unquoted = if (raw != null && raw.startsWith("\"") && raw.endsWith("\"")) {
                            org.json.JSONTokener(raw).nextValue() as? String ?: raw
                        } else {
                            raw.orEmpty()
                        }
                        val obj = JSONObject(unquoted)
                        arrayOf(
                            obj.optString("pageTitle", ""),
                            obj.optString("headingH1", ""),
                            obj.optString("body", ""),
                            obj.optInt("pct", 0).coerceIn(0, 100).toString(),
                        )
                    }.getOrElse { arrayOf(webView.title.orEmpty(), "", "", "0") }
                    onResult(parsed[0], parsed[1], parsed[2], parsed[3].toIntOrNull() ?: 0)
                }
            }.onFailure {
                onResult(webView.title.orEmpty(), "", "", 0)
            }
        }
    }

    /**
     * 全站无关通用翻章监听器（仅在当前站点开启「边读边收」时注入，零外部依赖、零网络请求）：
     * 1. Hook history.pushState / replaceState + popstate / hashchange（source = "url"）；
     * 2. 注册 capture 阶段滚动监听 document.addEventListener('scroll', handler, true)，兼容所有内层 div 滚动容器（source = "scroll"）；
     * 3. 挂轻量 MutationObserver（节流 500ms）捕获 SPA DOM 替换（source = "mutation"）；
     * 返回格式：`seq|source|signature`（包含当前 URL + 可视最内层章节标题 + 中心正文片段）。
     */
    fun pollUniversalChapterObserver(onResult: (rawTick: String) -> Unit) {
        val script = """
            (function(){try{
              if(!window.__xiuUniversalObs){
                window.__xiuUniversalObs = 1;
                window.__xiuObsSeq = 1;
                window.__xiuObsSource = 'url';
                var lastScrollTs = 0;
                var mutTimer = null;
                function mark(src){
                  window.__xiuObsSource = src;
                  window.__xiuObsSeq = (window.__xiuObsSeq || 0) + 1;
                }
                var origPush = history.pushState;
                if(typeof origPush === 'function'){
                  history.pushState = function(){ mark('url'); return origPush.apply(this, arguments); };
                }
                var origReplace = history.replaceState;
                if(typeof origReplace === 'function'){
                  history.replaceState = function(){ mark('url'); return origReplace.apply(this, arguments); };
                }
                window.addEventListener('popstate', function(){ mark('url'); });
                window.addEventListener('hashchange', function(){ mark('url'); });
                document.addEventListener('scroll', function(){
                  var now = Date.now();
                  if(now - lastScrollTs >= 500){
                    lastScrollTs = now;
                    mark('scroll');
                  }
                }, true);
                if(typeof MutationObserver === 'function' && document.body){
                  var obs = new MutationObserver(function(){
                    if(mutTimer) return;
                    mutTimer = setTimeout(function(){
                      mutTimer = null;
                      mark('mutation');
                    }, 500);
                  });
                  obs.observe(document.body, { childList: true, subtree: true, characterData: true });
                }
              }
              var vw = window.innerWidth || 360;
              var vh = window.innerHeight || 640;
              var chapterRx = /^(?:第.{1,10}[章节回卷集部篇]|Chapter\s+\d+|序章|楔子|尾声)/i;
              var visTitle = '';
              var hs = document.querySelectorAll('h1, h2, h3, .chapter-title, .chapter_title, .read-title, [class*="chapterName"], [class*="chapTitle"], [class*="title"]');
              for(var i=0;i<hs.length;i++){
                var r = hs[i].getBoundingClientRect();
                if(r.width < 20 || r.height < 12 || r.bottom < 0 || r.top > vh) continue;
                var t = (hs[i].innerText || '').replace(/\s+/g, ' ').trim();
                if(t.length >= 2 && t.length <= 48 && chapterRx.test(t)){ visTitle = t; break; }
              }
              var centerEl = document.elementFromPoint(Math.floor(vw / 2), Math.floor(vh * 0.45));
              var snippet = (centerEl && (centerEl.innerText || centerEl.textContent) || '').replace(/\s+/g, '').slice(0, 48);
              var sig = (location.href || '') + '#' + visTitle + '#' + snippet;
              return String(window.__xiuObsSeq || 0) + '|' + String(window.__xiuObsSource || 'url') + '|' + sig;
            }catch(e){ return ''; }})();
        """.trimIndent()
        mainHandler.post {
            runCatching {
                webView.evaluateJavascript(script) { raw ->
                    val tick = runCatching {
                        if (raw != null && raw.startsWith("\"") && raw.endsWith("\"")) {
                            org.json.JSONTokener(raw).nextValue() as? String ?: ""
                        } else {
                            raw.orEmpty()
                        }
                    }.getOrDefault("")
                    onResult(tick)
                }
            }.onFailure { onResult("") }
        }
    }

    fun reload() = webView.reload()

    fun stopLoading() = webView.stopLoading()

    /** 关闭网页回到首页（保留当前无痕会话状态，避免状态与拦截器脱节） */
    fun close() {
        mainHandler.removeCallbacks(delayedScanRunnable)
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.clearHistory()
        currentPageUrl = null
        currentPageHost = null
        sniffer.clear()
        val keepIncognito = _state.value.incognito
        _state.value = BrowserState(incognito = keepIncognito, tabCount = _tabs.value.size)
        syncActiveTab(url = "", title = if (keepIncognito) "无痕标签" else "新标签页")
    }

    /**
     * 重新扫描当前页面的媒体元素。
     * @param force 为 false 时受 [MIN_SCAN_INTERVAL_MS] 降频保护；用户手动点刷新时传 true。
     */
    fun rescan(force: Boolean = false) {
        if (!_state.value.active) return
        val now = SystemClock.uptimeMillis()
        if (!force && now - lastScanUptimeMs < MIN_SCAN_INTERVAL_MS) return
        lastScanUptimeMs = now
        val pageAtScan = currentPageUrl
        webView.evaluateJavascript(SCAN_JS) { result ->
            if (pageAtScan != currentPageUrl) return@evaluateJavascript
            runCatching {
                val json = JSONTokener(result).nextValue() as? String ?: return@runCatching
                val obj = JSONObject(json)
                sniffer.onPageTitle(
                    ogTitle = obj.optString("og").takeIf { it.isNotBlank() },
                    h1Title = obj.optString("h1").takeIf { it.isNotBlank() },
                    docTitle = obj.optString("doc").takeIf { it.isNotBlank() },
                    descFallback = obj.optString("desc").takeIf { it.isNotBlank() },
                    coverUrl = obj.optString("cover").takeIf { it.isNotBlank() },
                )
                val arr = obj.optJSONArray("urls") ?: JSONArray()
                if (arr.length() > 0) {
                    sniffer.onDomSources((0 until arr.length()).map { arr.getString(it) }, pageAtScan)
                }
            }
        }
    }

    fun destroy() {
        mainHandler.removeCallbacks(delayedScanRunnable)
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    private fun updatePageMeta(url: String) {
        currentPageUrl = url
        currentPageHost = runCatching { Uri.parse(url).host }.getOrNull()
    }

    /** 静默拦截：不弹底部提示条，只让右上角盾牌角标计数并闪烁 */
    private fun noteIntercepted() {
        adBlocker.onIntercepted()
    }

    /** 注入纯声明式 CSS 隐藏规则 + 静音护盾启发式 DOM 遮罩清理 + 抖音节流 MutationObserver */
    private fun injectCosmeticCss(view: WebView) {
        val css = adBlocker.cosmeticCssFor(currentPageHost)
        if (css != null) {
            val js = "(function(){try{if(!document.getElementById('xiu-cosmetic')){" +
                "var s=document.createElement('style');s.id='xiu-cosmetic';s.textContent=" + JSONObject.quote(css) + ";" +
                "(document.head||document.documentElement).appendChild(s);}}catch(e){}})();"
            view.evaluateJavascript(js, null)
        }
        if (adBlocker.isOverlayBlockingActive(currentPageHost)) {
            view.evaluateJavascript(SILENT_SHIELD_OBSERVER_JS, null)
        }
        if (AdBlocker.isDouyinHost(currentPageHost) && adBlocker.douyinClean.value) {
            view.evaluateJavascript(DOUYIN_OBSERVER_JS, null)
        }
    }

    /** 仅在 Debug 构建输出近 10 秒导航事件，便于排查重定向死循环 */
    private fun logNav(event: String, isMainFrame: Boolean, url: String, action: String) {
        if (!BuildConfig.DEBUG) return
        val now = SystemClock.uptimeMillis()
        while (navLogWindow.isNotEmpty() && now - navLogWindow.first().first > 10_000L) {
            navLogWindow.removeFirst()
        }
        val msg = "$event main=$isMainFrame action=$action url=${url.take(120)}"
        navLogWindow.addLast(now to msg)
        Log.d("XiuNav", msg)
    }

        /** 在当前 WebView 执行通道 B DOM 抓取，返回可见作品列表 */
    fun extractVisibleWorks(onResult: (List<com.bx.xiutanmu.core.resolver.AuthorWorkItem>) -> Unit) {
        webView.evaluateJavascript(com.bx.xiutanmu.core.resolver.AuthorFeedFetcher.CHANNEL_B_DOM_JS) { raw ->
            val list = runCatching {
                val json = JSONTokener(raw).nextValue() as? String ?: return@runCatching emptyList()
                val arr = JSONArray(json)
                (0 until arr.length()).mapNotNull { i ->
                    val o = arr.optJSONObject(i) ?: return@mapNotNull null
                    val u = o.optString("url").trim()
                    if (u.isEmpty()) return@mapNotNull null
                    com.bx.xiutanmu.core.resolver.AuthorWorkItem(
                        id = "${i + 1}",
                        title = o.optString("title").ifBlank { u },
                        url = u,
                        coverUrl = o.optString("cover").takeIf { it.startsWith("http") },
                    )
                }
            }.getOrDefault(emptyList())
            onResult(list)
        }
    }

    /**
     * 结构化页面提取（供 AI extract_page_links 工具使用）：
     * - creators：UP 主/作者卡片（name + profile_url，如 https://space.bilibili.com/<mid>）
     * - videos：真实作品列表（仅从主结果容器提取，跳过广告卡、顶部导航/教程链接与重复项）
     */
    fun extractPageLinksStructured(onResult: (PageLinksResult) -> Unit) {
        webView.evaluateJavascript(EXTRACT_PAGE_LINKS_JS) { raw ->
            val res = runCatching {
                val json = JSONTokener(raw).nextValue() as? String ?: return@runCatching PageLinksResult()
                parsePageLinksJson(json)
            }.getOrDefault(PageLinksResult())
            onResult(res)
        }
    }

    private fun handleLongPress(): Boolean {
        val hit = webView.hitTestResult
        return when (hit.type) {
            WebView.HitTestResult.IMAGE_TYPE -> {
                hit.extra?.let { _events.tryEmit(BrowserEvent.Image(ImageHit(it, currentPageUrl))) }
                hit.extra != null
            }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                webView.requestImageRef(imageRefHandler.obtainMessage())
                true
            }
            else -> false
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url
            val urlStr = url.toString()
            if (!request.isForMainFrame && adBlocker.shouldBlock(url.host, currentPageHost, urlStr)) {
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
            sniffer.onRequest(urlStr, currentPageUrl)
            return null
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val rawUrl = request.url.toString()
            val scheme = request.url.scheme?.lowercase()
            if (scheme != "http" && scheme != "https" && scheme != "about") {
                // 抖音/通用唤端 scheme（snssdk1128://、aweme://、douyin://、intent://）直接静默拦截，绝不 loadUrl 触发死循环
                val isDirectAppLaunch = scheme == "snssdk1128" || scheme == "aweme" || scheme == "douyin" || scheme == "bytedance"
                if (isDirectAppLaunch) {
                    logNav("override", request.isForMainFrame, rawUrl, "block_app_launch_silent")
                    if (adBlocker.shouldBlockAppJump(currentPageHost)) noteIntercepted()
                    return true
                }
                // B站等视频卡片 scheme：仅当映射后的网页 URL 与当前页不同时才在当前 WebView 加载
                val webFallback = mapAppSchemeToWebUrl(rawUrl)
                if (webFallback != null && normalizeNavKey(webFallback) != normalizeNavKey(currentPageUrl)) {
                    logNav("override", request.isForMainFrame, rawUrl, "fallback_web")
                    view.loadUrl(webFallback)
                    return true
                }
                logNav("override", request.isForMainFrame, rawUrl, "block_scheme")
                if (adBlocker.shouldBlockAppJump(currentPageHost)) noteIntercepted()
                return true
            }
            // 拦截 z.douyin.com 下载页劫持：提取视频 ID 改写回当前页打开，不跳走
            val targetHost = request.url.host?.lowercase()
            if (targetHost == "z.douyin.com" || targetHost == "d.douyin.com") {
                val rewritten = rewriteDouyinHijackUrl(rawUrl, isDesktopUaActive())
                if (rewritten != null && normalizeNavKey(rewritten) != normalizeNavKey(currentPageUrl)) {
                    logNav("override", request.isForMainFrame, rawUrl, "rewrite_z_douyin")
                    view.loadUrl(rewritten)
                } else {
                    logNav("override", request.isForMainFrame, rawUrl, "block_z_douyin_hijack")
                    if (adBlocker.shouldBlockAppJump(currentPageHost)) noteIntercepted()
                }
                return true
            }
            // SSRF 防护：公网页面通过服务端重定向把主框架跳到内网字面地址时拦截
            if (request.isRedirect && request.isForMainFrame &&
                NetworkGuard.isPrivateLiteralHost(request.url.host) &&
                !NetworkGuard.isPrivateLiteralHost(currentPageHost)
            ) {
                logNav("override", true, rawUrl, "block_ssrf_redirect")
                noteIntercepted()
                return true
            }
            // 静音护盾：无真实点击手势（hasGesture=false）且非服务端 302 重定向的跨域名自动跳转，默认拦截并计数；
            // 无痕会话下无论护盾是否开启，均严格阻止静默外跳
            if (request.isForMainFrame && !request.hasGesture() && !request.isRedirect &&
                (_state.value.incognito || adBlocker.shouldBlockAppJump(currentPageHost))
            ) {
                val now = SystemClock.uptimeMillis()
                val curRoot = currentPageHost?.let { MediaSniffer.rootDomainOf("https://$it/") }
                val tgtRoot = targetHost?.let { MediaSniffer.rootDomainOf("https://$it/") }
                val isAuthHost = targetHost != null &&
                    (targetHost.contains("passport") || targetHost.contains("login") || targetHost.contains("oauth") || targetHost.contains("accounts"))
                if (!curRoot.isNullOrBlank() && !tgtRoot.isNullOrBlank() && curRoot != tgtRoot &&
                    !isAuthHost && now - lastUserLoadUptimeMs > 2_500L
                ) {
                    logNav("override", true, rawUrl, "block_no_gesture_cross_domain")
                    noteIntercepted()
                    return true
                }
            }
            // 2 秒内对同一 URL（忽略锚点/重复唤端参数）连续主框架跳转直接熔断，防止死循环刷新
            if (request.isForMainFrame) {
                val navKey = normalizeNavKey(rawUrl)
                val now = SystemClock.uptimeMillis()
                if (navKey != null && navKey == lastNavKey && now - lastNavUptimeMs < 2_000L) {
                    logNav("override", true, rawUrl, "circuit_breaker_same_url")
                    return true
                }
                lastNavKey = navKey
                lastNavUptimeMs = now
            }
            logNav("override", request.isForMainFrame, rawUrl, "allow")
            return false
        }

        override fun onReceivedHttpError(view: WebView, request: WebResourceRequest, errorResponse: WebResourceResponse) {
            // 仅记录主框架错误的域名与状态码，用于脱敏诊断信息
            if (request.isForMainFrame) DiagnosticsLog.recordWebError(request.url.toString(), errorResponse.statusCode)
        }

        override fun onPageCommitVisible(view: WebView, url: String) {
            if (url == "about:blank") return
            injectCosmeticCss(view)
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (url == "about:blank") return
            logNav("onPageStarted", true, url, "start")
            if (_state.value.findActive) view.clearMatches()
            mainHandler.removeCallbacks(delayedScanRunnable)
            updatePageMeta(url)
            adBlocker.onNewPage(currentPageHost)
            sniffer.onPageStarted(url)
            _state.update { it.copy(url = url, progress = 5, canGoBack = view.canGoBack(), findActive = false, findMatches = 0, findIndex = 0) }
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (url == "about:blank") return
            logNav("onPageFinished", true, url, "finish")
            updatePageMeta(url)
            syncActiveTab(url = url, title = view.title)
            injectCosmeticCss(view)
            val resolvedTitle = view.title?.takeIf { it.isNotBlank() } ?: _state.value.title
            _state.update { it.copy(url = url, canGoBack = view.canGoBack(), title = resolvedTitle) }
            onPageVisited?.invoke(url, resolvedTitle, _state.value.incognito)
            rescan(force = false)
            // 播放器常在首帧后挂载 src，延迟再扫一次（可被切页取消）
            mainHandler.removeCallbacks(delayedScanRunnable)
            mainHandler.postDelayed(delayedScanRunnable, DELAYED_SCAN_MS)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (url == "about:blank") return
            val prev = currentPageUrl
            updatePageMeta(url)
            syncActiveTab(url = url, title = view.title)
            _state.update {
                it.copy(
                    url = url,
                    canGoBack = view.canGoBack(),
                    title = view.title ?: it.title,
                    spaChangeSeq = it.spaChangeSeq + 1L,
                )
            }
            // SPA 切页（如抖音/B站/小红书前端路由跳转）自动刷新当前嗅探结果
            if (prev != null && prev.substringBefore('#') != url.substringBefore('#')) {
                injectCosmeticCss(view)
                sniffer.onPageStarted(url)
                rescan(force = true)
            }
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            _state.update { it.copy(progress = newProgress) }
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            _state.update { it.copy(title = title.orEmpty()) }
        }

        override fun onReceivedIcon(view: WebView?, icon: Bitmap?) {
            if (_state.value.incognito) return
            val u = view?.url ?: currentPageUrl
            if (icon != null && !u.isNullOrBlank()) {
                onFaviconReceived?.invoke(u, icon)
            }
        }

        override fun onCreateWindow(
            view: WebView?,
            isDialog: Boolean,
            isUserGesture: Boolean,
            resultMsg: Message?,
        ): Boolean {
            if (!isUserGesture) {
                noteIntercepted()
                return false
            }
            // 用户主动点击新窗口链接：在当前标签页内打开，不弹出多余窗口
            val target = view?.hitTestResult?.extra
            if (!target.isNullOrBlank() && (target.startsWith("http://", true) || target.startsWith("https://", true))) {
                view.loadUrl(target)
            } else {
                noteIntercepted()
            }
            return false
        }
    }

    companion object {
        /**
         * 将常见视频 App Scheme 映射回对应 HTTPS 网页播放页，避免拦截外跳时误把视频卡片点击吞掉。
         */
        internal fun mapAppSchemeToWebUrl(raw: String): String? {
            val lower = raw.lowercase()
            // 1. intent:// 中的 S.browser_fallback_url
            if (lower.startsWith("intent://")) {
                val m = Regex("""S\.browser_fallback_url=([^;]+)""").find(raw)
                val decoded = m?.groupValues?.get(1)?.let { runCatching { java.net.URLDecoder.decode(it, "UTF-8") }.getOrNull() }
                if (decoded != null && (decoded.startsWith("http://", true) || decoded.startsWith("https://", true))) {
                    return decoded
                }
            }
            // 2. bilibili://video/{aid|BVid} / bilibili://space/{mid}
            if (lower.startsWith("bilibili://")) {
                val bv = Regex("""(?i)\b(BV[0-9A-Za-z]{8,14})\b""").find(raw)?.groupValues?.get(1)
                if (bv != null) return "https://m.bilibili.com/video/$bv"
                val av = Regex("""(?i)bilibili://video/(\d+)""").find(raw)?.groupValues?.get(1)
                if (av != null) return "https://m.bilibili.com/video/av$av"
                val mid = Regex("""(?i)bilibili://space/(\d+)""").find(raw)?.groupValues?.get(1)
                if (mid != null) return "https://m.bilibili.com/space/$mid"
            }
            // 3. 抖音 snssdk1128:// / douyin://
            if (lower.startsWith("snssdk1128://") || lower.startsWith("douyin://")) {
                val vid = Regex("""(?i)(?:detail|video)/(\d+)""").find(raw)?.groupValues?.get(1)
                if (vid != null) return "https://www.iesdouyin.com/share/video/$vid/"
            }
            return null
        }

        /**
         * 拦截 z.douyin.com 下载页劫持：从参数或路径提取 aweme_id / item_id / video / note，
         * 改写为网页播放页（桌面 UA 时直开 douyin.com/video/<id>，否则 iesdouyin.com/share/video/<id>/）。
         */
        internal fun rewriteDouyinHijackUrl(raw: String, desktopMode: Boolean): String? {
            val id = Regex("""(?i)(?:aweme_id|item_id|modal_id)=(\d{8,22})""").find(raw)?.groupValues?.get(1)
                ?: Regex("""(?i)/(?:video|note)/(\d{8,22})""").find(raw)?.groupValues?.get(1)
                ?: return null
            return if (desktopMode) {
                "https://www.douyin.com/video/$id"
            } else {
                "https://www.iesdouyin.com/share/video/$id/"
            }
        }

        /** 规范化导航 Key：忽略锚点与常见重复唤端参数，供 2 秒熔断判断 */
        internal fun normalizeNavKey(url: String?): String? {
            if (url.isNullOrBlank()) return null
            return url.substringBefore('#').substringBefore('?').trimEnd('/').lowercase()
        }

        /**
         * 静音护盾通用启发式 DOM 遮罩清理（节流 MutationObserver）：
         * - 隐藏 position:fixed/sticky 且 z-index>=999 的全屏推广遮罩、贴底横幅与贴边小浮窗；
         * - 严格避开播放器、导航栏、主搜索框与正常登录窗（含 password/tel/email/form）；
         * - 清理遮罩后自动恢复 html/body 的 overflow:auto，防页面锁死无法上下滑动。
         */
        internal const val SILENT_SHIELD_OBSERVER_JS = """
            (function(){try{
            if(window.__xiuShieldObs)return;window.__xiuShieldObs=1;
            var promoKw=/打开App|下载App|打开看看|立即下载|App内打开|广告|推广|领红包|去App|Open in App|Download App|继续浏览请下载/i;
            var timer=null;
            function isProtected(el){
              if(!el)return true;
              if(el.querySelector('video,audio,form,input[type="password"],input[type="tel"],input[type="email"],input[type="search"],.xgplayer,.bpx-player-container,[role="navigation"],nav'))return true;
              var tag=(el.tagName||'').toLowerCase();
              if(tag==='nav'||tag==='header'||tag==='video'||tag==='main')return true;
              return false;
            }
            function unlockScroll(){
              var html=document.documentElement,body=document.body;
              if(html&&window.getComputedStyle(html).overflow==='hidden')html.style.setProperty('overflow','auto','important');
              if(body&&window.getComputedStyle(body).overflow==='hidden')body.style.setProperty('overflow','auto','important');
              if(body&&window.getComputedStyle(body).position==='fixed'&&!document.querySelector('input[type="password"]')){
                body.style.setProperty('position','static','important');
              }
            }
            function sweep(){
              var vw=window.innerWidth||360,vh=window.innerHeight||640;
              var hidAny=false;
              var nodes=document.querySelectorAll('div,section,aside,a');
              for(var i=0;i<nodes.length;i++){
                var el=nodes[i];
                if(!el||el.dataset.xiuShieldHid)continue;
                var st=window.getComputedStyle(el);
                if(st.display==='none'||st.visibility==='hidden')continue;
                if(st.position!=='fixed'&&st.position!=='sticky')continue;
                var z=parseInt(st.zIndex,10)||0;
                if(z<999)continue;
                if(isProtected(el))continue;
                var r=el.getBoundingClientRect();
                var txt=((el.innerText||'')+' '+(el.getAttribute('aria-label')||'')).trim();
                var isFullscreenMask=(r.width>=vw*0.65&&r.height>=vh*0.65);
                var isBottomBanner=(r.bottom>=vh-24&&r.height>=36&&r.height<=140&&promoKw.test(txt));
                var isSideFloat=(r.width<=140&&r.height<=140&&(r.right>=vw-16||r.left<=16)&&promoKw.test(txt));
                if((isFullscreenMask&&(txt.length===0||promoKw.test(txt)))||isBottomBanner||isSideFloat){
                  el.style.setProperty('display','none','important');
                  el.dataset.xiuShieldHid='1';
                  hidAny=true;
                }
              }
              if(hidAny)unlockScroll();
            }
            sweep();
            var ob=new MutationObserver(function(){if(timer)return;timer=setTimeout(function(){timer=null;sweep();},450);});
            ob.observe(document.documentElement||document.body,{childList:true,subtree:true});
            }catch(e){}})();
        """

        /**
         * 抖音（iesdouyin / douyin / m.douyin / webcast.amemv.com / live.douyin.com）节流 MutationObserver：
         * 仅针对 fixed/sticky 浮层且文本/aria-label 命中唤端关键词的条幅与红胶囊做隐藏，
         * 严格跳过含 <video>、轮播图、xgplayer、直播评论区与作者栏的容器。
         */
        private const val DOUYIN_OBSERVER_JS = """
            (function(){try{
            if(window.__xiuDyObs)return;window.__xiuDyObs=1;
            var kw=/打开抖音|打开APP|打开看看|去App查看|立即打开|下载抖音|下载直播伴侣|体验高清直播/i;
            var timer=null;
            function sweep(){
              var nodes=document.querySelectorAll('div,a,button,section,header,footer');
              for(var i=0;i<nodes.length;i++){
                var el=nodes[i];
                if(!el||el.dataset.xiuHid)continue;
                if(el.querySelector('video,.xgplayer,[class*="swiper"],[class*="carousel"],[class*="comment"]'))continue;
                var st=window.getComputedStyle(el);
                if(st.position!=='fixed'&&st.position!=='sticky')continue;
                var txt=((el.innerText||'')+' '+(el.getAttribute('aria-label')||'')).trim();
                if(txt.length>0&&txt.length<=44&&kw.test(txt)&&txt.indexOf('评论')<0){
                  el.style.setProperty('display','none','important');
                  el.dataset.xiuHid='1';
                }
              }
            }
            sweep();
            var ob=new MutationObserver(function(){if(timer)return;timer=setTimeout(function(){timer=null;sweep();},400);});
            ob.observe(document.documentElement||document.body,{childList:true,subtree:true});
            }catch(e){}})();
        """

        private const val MIN_SCAN_INTERVAL_MS = 1_500L
        private const val DELAYED_SCAN_MS = 3_000L
        private const val DESKTOP_UA =
            "Mozilla/5.0 (X11; Linux x86_64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

        /**
         * 只读扫描：
         * 1. video/audio/source 元素；
         * 2. 页面源码/初始化 HTML 中轻量正则提取 .m3u8 / .mp4 直链（上限 20 条，减少干等贴片广告）；
         * 3. 候选标题（og:title → h1 → document.title → 抖音/页面正文描述兜底）。
         */
        private const val SCAN_JS = """
            (function(){try{
            var o=[];document.querySelectorAll('video,audio,source').forEach(function(e){
            var s=e.currentSrc||e.src;if(s&&s.indexOf('blob:')!==0&&o.indexOf(s)<0)o.push(s);});
            var html=(document.documentElement&&document.documentElement.innerHTML)||'';
            var rx=/https?:\\?\/\\?\/[^"'\s<>\\]+\.(?:m3u8|mp4)(?:\?[^"'\s<>\\]*)?/gi;
            var m2;while(o.length<20&&(m2=rx.exec(html))!==null){
            var u=m2[0].replace(/\\\//g,'/');if(o.indexOf(u)<0)o.push(u);}
            var m=document.querySelector('meta[property="og:title"],meta[name="og:title"]');
            var og=m&&m.content?m.content:'';
            var h=document.querySelector('h1');
            var h1=h&&h.innerText?h.innerText.trim():'';
            var doc=document.title||'';
            var dEl=document.querySelector('[data-e2e="video-desc"],[class*="video-info-detail"],[class*="desc"],[class*="caption"]');
            var desc=dEl?(dEl.innerText||'').trim():'';
            var cover='';
            var badCover=/license|beian|badge|icon|logo|avatar|favicon|gongshang|zhizhao|cert|footer|icp|police|营业执照|备案/i;
            function okCover(u,el){
              if(!u||u.indexOf('http')!==0||badCover.test(u))return false;
              if(el){
                if(el.closest&&el.closest('footer,header,nav,aside'))return false;
                var meta=(el.className||'')+' '+(el.alt||'')+' '+(el.id||'');
                if(badCover.test(meta))return false;
              }
              return true;
            }
            var isMusic=location.hostname.indexOf('music.douyin.com')>=0||location.hostname.indexOf('music.')>=0;
            if(isMusic){
              var bestArea=0;var imgs=document.querySelectorAll('img');
              for(var i=0;i<imgs.length;i++){
                var im=imgs[i];var src=im.currentSrc||im.src||'';
                if(!okCover(src,im))continue;
                var r=im.getBoundingClientRect();
                if(r.width>=100&&r.height>=100){
                  var ratio=r.width/r.height;
                  if(ratio>=0.7&&ratio<=1.4&&r.width*r.height>bestArea){bestArea=r.width*r.height;cover=src;}
                }
              }
            }
            if(!cover){var v=document.querySelector('video[poster]');if(v&&okCover(v.poster,v))cover=v.poster||'';}
            if(!cover){var cm=document.querySelector('meta[property="og:image"],meta[name="twitter:image"]');if(cm&&okCover(cm.content,null))cover=cm.content||'';}
            if(!cover){var imgs2=document.querySelectorAll('img');for(var j=0;j<imgs2.length;j++){var im2=imgs2[j];var s2=im2.currentSrc||im2.src||'';if(!okCover(s2,im2))continue;var r2=im2.getBoundingClientRect();if(im2.naturalWidth>=240&&im2.naturalHeight>=180&&r2.width>=160&&r2.height>=120){cover=s2;break;}}}
            return JSON.stringify({urls:o,og:og,h1:h1,doc:doc,desc:desc,cover:cover});
            }catch(e){return '{"urls":[]}';}})();
        """

        /** 将页面卡片角落的时长标签（如 "00:10"、"10:53"、"1:02:15"）解析为秒数；无效或越界返回 null */
        internal fun parseDurationLabelToSec(label: String?): Long? {
            if (label.isNullOrBlank()) return null
            val m = Regex("""\b(\d{1,2}):(\d{2})(?::(\d{2}))?\b""").find(label) ?: return null
            val a = m.groupValues[1].toLongOrNull() ?: return null
            val b = m.groupValues[2].toLongOrNull() ?: return null
            val cStr = m.groupValues[3]
            val sec = if (cStr.isNotEmpty()) {
                val c = cStr.toLongOrNull() ?: return null
                if (b >= 60L || c >= 60L) return null
                a * 3600L + b * 60L + c
            } else {
                if (b >= 60L) return null
                a * 60L + b
            }
            return sec.takeIf { it in 1L..43_200L }
        }

        internal fun parsePageLinksJson(json: String): PageLinksResult {
            val root = JSONObject(json)
            val creatorsArr = root.optJSONArray("creators") ?: JSONArray()
            val videosArr = root.optJSONArray("videos") ?: JSONArray()
            val creators = (0 until creatorsArr.length()).mapNotNull { i ->
                val o = creatorsArr.optJSONObject(i) ?: return@mapNotNull null
                val u = o.optString("profile_url").trim()
                val n = o.optString("name").trim()
                if (u.isEmpty()) null else PageCreatorItem(name = n.ifEmpty { u }, profileUrl = u)
            }
            val videos = (0 until videosArr.length()).mapNotNull { i ->
                val o = videosArr.optJSONObject(i) ?: return@mapNotNull null
                val u = o.optString("url").trim()
                if (u.isEmpty()) return@mapNotNull null
                val durSec = parseDurationLabelToSec(o.optString("duration"))
                com.bx.xiutanmu.core.resolver.AuthorWorkItem(
                    id = "${i + 1}",
                    title = o.optString("title").ifBlank { u },
                    url = u,
                    durationSec = durSec,
                    coverUrl = o.optString("cover").takeIf { it.startsWith("http") },
                )
            }
            return PageLinksResult(creators = creators, videos = videos)
        }

        /**
         * 结构化提取脚本（严格区分 creators 与 videos）：
         * - search.bilibili.com：优先识别 UP 主卡片 space.bilibili.com/<mid>；视频仅从 .bili-video-card / .video-list 主容器提取，
         *   跳过广告卡、顶部导航/教程链接（如「高级弹幕」）与重复项。
         */
        private const val EXTRACT_PAGE_LINKS_JS = """
            (function(){try{
            var host=(location.hostname||'').toLowerCase();
            var creators=[], seenC={}, videos=[], seenV={};
            function normUrl(u){if(!u)return '';if(u.indexOf('//')===0)return 'https:'+u;return u;}
            function inChrome(el){
              return !!(el&&el.closest&&el.closest('header,nav,footer,#biliMainHeader,.bili-header,.mini-header,.search-header'));
            }
            function isAdCard(el){
              if(!el)return false;
              if(el.querySelector&&el.querySelector('.bili-video-card__info--ad,.ad-report,[class*="ad-tag"],[data-ad]'))return true;
              var cls=(el.className||'')+'';
              if(/\bad[-_]|advert|sponsor/i.test(cls))return true;
              var t=(el.innerText||'').trim();
              if(/(^|\s)(广告|商业推广|推广|豆包工作)(\s|$)/.test(t))return true;
              return false;
            }
            function isNoiseTitle(t){
              if(!t)return true;
              return /^(高级弹幕|弹幕礼仪|创作中心|投稿|大会员|下载客户端|登录|注册|首页|番剧|直播|游戏中心|会员购|漫画|赛事)$/.test(t.trim());
            }
            function addCreator(name,url){
              url=normUrl(url);
              if(!url||seenC[url])return;
              name=(name||'').replace(/\s+/g,' ').replace(/查看TA的所有稿件|关注|粉丝.*$/g,'').trim();
              if(!name||name.length>48)name=url.replace(/^https?:\/\/[^\/]+\//,'');
              seenC[url]=1;
              creators.push({name:name,profile_url:url});
            }
            function extractDuration(el){
              if(!el)return '';
              var dEl=el.querySelector&&el.querySelector('.bili-video-card__stats__duration,.duration,.length,[class*="duration"],[class*="time"],time');
              var dt=dEl?(dEl.innerText||'').trim():'';
              var dm=dt.match(/\b\d{1,2}:\d{2}(?::\d{2})?\b/);
              if(dm)return dm[0];
              var raw=(el.innerText||'').slice(0,240);
              var dm2=raw.match(/\b\d{1,2}:\d{2}(?::\d{2})?\b/);
              return dm2?dm2[0]:'';
            }
            function addVideo(title,url,cover,duration){
              url=normUrl(url);
              if(!url||seenV[url])return;
              title=(title||'').replace(/\b\d{1,2}:\d{2}(?::\d{2})?\b/g,' ').replace(/\s+/g,' ').trim();
              if(!title||title.length<2||isNoiseTitle(title))return;
              seenV[url]=1;
              videos.push({title:title.slice(0,90),url:url,cover:normUrl(cover||''),duration:(duration||'')});
            }

            if(host.indexOf('search.bilibili.com')>=0){
              // 1. UP 主卡片（含「查看TA的所有稿件」与 space.bilibili.com/<mid>）
              document.querySelectorAll('a[href*="space.bilibili.com/"]').forEach(function(a){
                if(inChrome(a))return;
                var m=(a.href||'').match(/space\.bilibili\.com\/(\d+)/i);
                if(!m)return;
                var profile='https://space.bilibili.com/'+m[1];
                var card=a.closest('.bili-user-card,.user-card,.up-info,.media-card,.search-user-item')||a.parentElement;
                var nameEl=card&&card.querySelector('.bili-user-card__name,.user-name,.up-name,h2,h3,a[title]');
                var name=(nameEl&&(nameEl.getAttribute('title')||nameEl.innerText))||a.getAttribute('title')||a.innerText||'';
                if(/查看TA的所有稿件|主页|关注/.test(name.trim())&&card){
                  var alt=card.querySelector('img[alt]');
                  if(alt&&alt.alt)name=alt.alt;
                }
                addCreator(name,profile);
              });
              // 2. 仅从主视频结果容器提取，跳过广告与导航噪音
              var cards=document.querySelectorAll('.bili-video-card,.video-list .video-item,.search-all-list .bili-video-card');
              for(var i=0;i<cards.length&&videos.length<30;i++){
                var c=cards[i];
                if(inChrome(c)||isAdCard(c))continue;
                var a=c.querySelector('a[href*="/video/BV"],a[href*="/video/av"]');
                if(!a)continue;
                var href=a.href||'';
                if(/cm\.bilibili\.com|ad\.bilibili/i.test(href))continue;
                var bv=href.match(/\/video\/(BV[0-9A-Za-z]+|av\d+)/i);
                if(!bv)continue;
                var cleanUrl='https://www.bilibili.com/video/'+bv[1];
                var tEl=c.querySelector('.bili-video-card__info--tit,h3[title],h3,.title,a[title]');
                var title=(tEl&&(tEl.getAttribute('title')||tEl.innerText))||a.getAttribute('title')||a.innerText||'';
                var img=c.querySelector('img');
                var cover=img?(img.currentSrc||img.src||''):'';
                addVideo(title,cleanUrl,cover,extractDuration(c));
              }
            } else if(host.indexOf('bilibili.com')>=0){
              var spaceCards=document.querySelectorAll('.bili-video-card,.small-item,.cube-list li,.video-list-item,a[href*="/video/BV"]');
              for(var j=0;j<spaceCards.length&&videos.length<30;j++){
                var node=spaceCards[j];
                if(inChrome(node)||isAdCard(node))continue;
                var link=node.tagName==='A'?node:node.querySelector('a[href*="/video/BV"],a[href*="/video/av"]');
                if(!link)continue;
                var bv2=(link.href||'').match(/\/video\/(BV[0-9A-Za-z]+|av\d+)/i);
                if(!bv2)continue;
                var u2='https://www.bilibili.com/video/'+bv2[1];
                var box=link.closest('.bili-video-card,.small-item,li,.video-list-item')||node;
                var t2El=box.querySelector('.bili-video-card__info--tit,.title,a[title]');
                var t2=(t2El&&(t2El.getAttribute('title')||t2El.innerText))||link.getAttribute('title')||link.innerText||'';
                var img2=box.querySelector('img');
                addVideo(t2,u2,img2?(img2.currentSrc||img2.src||''):'',extractDuration(box));
              }
            } else {
              // 抖音 / YouTube / 通用站点（严格过滤抖音侧边栏自己主页 /user/self）
              document.querySelectorAll('a[href*="/user/"],a[href*="/@"],a[href*="/channel/"]').forEach(function(a){
                if(inChrome(a))return;
                var h=a.href||'';
                if(/\/user\/self\b/i.test(h))return;
                if(/douyin\.com\/user\/|youtube\.com\/(@|channel\/)/i.test(h)){
                  addCreator(a.getAttribute('title')||a.innerText||'',h.split('?')[0]);
                }
              });
              document.querySelectorAll('a[href*="/video/"],a[href*="/note/"],a[href*="watch?v="],a[href*="/shorts/"]').forEach(function(a){
                if(videos.length>=30||inChrome(a))return;
                var h=(a.href||'').split('#')[0];
                if(!h||h.indexOf('http')!==0)return;
                var clean=h.indexOf('watch?v=')>=0?h:h.split('?')[0];
                var card=a.closest('li,article,section')||a.parentElement||a;
                var dur=extractDuration(a)||extractDuration(card);
                var t=(a.getAttribute('title')||a.innerText||'').replace(/\b\d{1,2}:\d{2}(?::\d{2})?\b/g,' ').replace(/置顶|\b\d+(?:\.\d+)?[万wW]?\b/g,'').trim();
                var img=a.querySelector('img')||(a.parentElement&&a.parentElement.querySelector('img'));
                if(!t&&img&&img.alt)t=img.alt;
                addVideo(t,clean,img?(img.currentSrc||img.src||''):'',dur);
              });
            }
            return JSON.stringify({creators:creators.slice(0,10),videos:videos.slice(0,30)});
            }catch(e){return '{"creators":[],"videos":[]}';}})();
        """
    }
}
