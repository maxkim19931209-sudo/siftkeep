package com.bx.xiutanmu.core.browser

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Bitmap
import android.os.Handler
import android.os.Looper
import android.os.Message
import android.view.ViewGroup
import android.webkit.URLUtil
import android.webkit.WebChromeClient
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import com.bx.xiutanmu.core.adblock.AdBlocker
import com.bx.xiutanmu.core.sniffer.MediaSniffer
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import org.json.JSONArray
import org.json.JSONTokener
import java.io.ByteArrayInputStream

/** 浏览器界面状态 */
data class BrowserState(
    val active: Boolean = false,
    val url: String = "",
    val title: String = "",
    val progress: Int = 100,
    val canGoBack: Boolean = false,
)

/** 网页内长按命中的图片 */
data class ImageHit(val imageUrl: String, val pageUrl: String?)

/** 网页事件（一次性） */
sealed interface BrowserEvent {
    data class Image(val hit: ImageHit) : BrowserEvent
    data class DownloadOffered(val fileName: String) : BrowserEvent
}

/**
 * 单实例 WebView 控制器（Activity 作用域）。
 *
 * - 子资源请求先过 [AdBlocker]，再交给 [MediaSniffer] 只读观察；
 * - 非 http(s) 协议（intent://、第三方 App scheme）默认不跳转，避免网页静默拉起外部应用；
 * - SSL 错误沿用系统默认行为（取消加载），不提供「继续访问」；
 * - 不开放 file:// 访问，不注入 JS 接口对象，仅用 evaluateJavascript 只读扫描媒体元素。
 */
class BrowserController(
    context: Context,
    private val adBlocker: AdBlocker,
    private val sniffer: MediaSniffer,
) {
    private val _state = MutableStateFlow(BrowserState())
    val state: StateFlow<BrowserState> = _state.asStateFlow()

    private val _events = MutableSharedFlow<BrowserEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<BrowserEvent> = _events.asSharedFlow()

    @Volatile
    private var currentPageUrl: String? = null
    private val mainHandler = Handler(Looper.getMainLooper())

    /** 接收 requestImageRef 回传的图片地址 */
    private val imageRefHandler = Handler(Looper.getMainLooper()) { m: Message ->
        val src = m.data?.getString("url") ?: m.data?.getString("src")
        if (!src.isNullOrBlank()) _events.tryEmit(BrowserEvent.Image(ImageHit(src, currentPageUrl)))
        true
    }

    @SuppressLint("SetJavaScriptEnabled")
    val webView: WebView = WebView(context).apply {
        layoutParams = ViewGroup.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT)
        settings.apply {
            javaScriptEnabled = true
            domStorageEnabled = true
            loadWithOverviewMode = true
            useWideViewPort = true
            builtInZoomControls = true
            displayZoomControls = false
            mediaPlaybackRequiresUserGesture = true
            allowFileAccess = false
            allowContentAccess = false
            mixedContentMode = WebSettings.MIXED_CONTENT_NEVER_ALLOW
            setSupportMultipleWindows(false)
            javaScriptCanOpenWindowsAutomatically = false
        }
        webViewClient = Client()
        webChromeClient = Chrome()
        setDownloadListener { url, _, contentDisposition, mimeType, contentLength ->
            val name = URLUtil.guessFileName(url, contentDisposition, mimeType)
            sniffer.onDownloadOffered(url, name, mimeType, contentLength, currentPageUrl)
            _events.tryEmit(BrowserEvent.DownloadOffered(name))
        }
        setOnLongClickListener { handleLongPress() }
    }

    fun load(url: String) {
        _state.update { it.copy(active = true, url = url, progress = 0) }
        webView.loadUrl(url)
    }

    /** 返回上一页；无历史时返回 false */
    fun goBack(): Boolean {
        if (webView.canGoBack()) {
            webView.goBack()
            return true
        }
        return false
    }

    fun reload() = webView.reload()

    fun stopLoading() = webView.stopLoading()

    /** 关闭网页回到首页 */
    fun close() {
        webView.stopLoading()
        webView.loadUrl("about:blank")
        webView.clearHistory()
        currentPageUrl = null
        sniffer.clear()
        _state.value = BrowserState()
    }

    /** 重新扫描当前页面的媒体元素（切到「嗅探」时调用） */
    fun rescan() {
        if (!_state.value.active) return
        webView.evaluateJavascript(SCAN_JS) { result ->
            runCatching {
                val json = JSONTokener(result).nextValue() as? String ?: return@runCatching
                val arr = JSONArray(json)
                sniffer.onDomSources((0 until arr.length()).map { arr.getString(it) }, currentPageUrl)
            }
        }
    }

    fun destroy() {
        (webView.parent as? ViewGroup)?.removeView(webView)
        webView.destroy()
    }

    private fun handleLongPress(): Boolean {
        val hit = webView.hitTestResult
        return when (hit.type) {
            WebView.HitTestResult.IMAGE_TYPE -> {
                hit.extra?.let { _events.tryEmit(BrowserEvent.Image(ImageHit(it, currentPageUrl))) }
                hit.extra != null
            }
            WebView.HitTestResult.SRC_IMAGE_ANCHOR_TYPE -> {
                // 图片外包链接时，用 requestImageRef 取图片本身的 src
                webView.requestImageRef(imageRefHandler.obtainMessage())
                true
            }
            else -> false
        }
    }

    private inner class Client : WebViewClient() {
        override fun shouldInterceptRequest(view: WebView, request: WebResourceRequest): WebResourceResponse? {
            val url = request.url
            if (!request.isForMainFrame && adBlocker.shouldBlock(url.host)) {
                return WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
            }
            sniffer.onRequest(url.toString(), currentPageUrl)
            return null
        }

        override fun shouldOverrideUrlLoading(view: WebView, request: WebResourceRequest): Boolean {
            val scheme = request.url.scheme?.lowercase()
            return scheme != "http" && scheme != "https" && scheme != "about"
        }

        override fun onPageStarted(view: WebView, url: String, favicon: Bitmap?) {
            if (url == "about:blank") return
            currentPageUrl = url
            adBlocker.onNewPage()
            sniffer.onPageStarted(url)
            _state.update { it.copy(url = url, progress = 5, canGoBack = view.canGoBack()) }
        }

        override fun onPageFinished(view: WebView, url: String) {
            if (url == "about:blank") return
            _state.update { it.copy(url = url, canGoBack = view.canGoBack(), title = view.title ?: it.title) }
            rescan()
            // 很多播放器在首帧后才挂载 src，延迟再扫一次
            mainHandler.postDelayed({ rescan() }, 3000)
        }

        override fun doUpdateVisitedHistory(view: WebView, url: String, isReload: Boolean) {
            if (url == "about:blank") return
            currentPageUrl = url
            _state.update { it.copy(url = url, canGoBack = view.canGoBack()) }
        }
    }

    private inner class Chrome : WebChromeClient() {
        override fun onProgressChanged(view: WebView, newProgress: Int) {
            _state.update { it.copy(progress = newProgress) }
        }

        override fun onReceivedTitle(view: WebView, title: String?) {
            _state.update { it.copy(title = title.orEmpty()) }
        }
    }

    companion object {
        /** 只读扫描 video/audio/source 元素的地址，忽略 blob: */
        private const val SCAN_JS = """
            (function(){try{var o=[];document.querySelectorAll('video,audio,source').forEach(function(e){
            var s=e.currentSrc||e.src;if(s&&s.indexOf('blob:')!==0&&o.indexOf(s)<0)o.push(s);});
            return JSON.stringify(o);}catch(e){return '[]';}})();
        """
    }
}
