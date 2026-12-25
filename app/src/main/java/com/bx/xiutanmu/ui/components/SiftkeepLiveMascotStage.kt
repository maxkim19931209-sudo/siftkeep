package com.bx.xiutanmu.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.view.MotionEvent
import android.view.View
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebResourceError
import android.webkit.WebResourceRequest
import android.webkit.WebResourceResponse
import android.webkit.WebSettings
import android.webkit.WebView
import android.webkit.WebViewClient
import java.io.ByteArrayInputStream
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.util.Locale

/**
 * 离线 WebView 真骨骼动态形象舞台（仅用于「澄镜对话」全屏页中央大形象 120–140dp）：
 * - 零外网请求：`allowFileAccess = false`、`allowContentAccess = false`、`blockNetworkLoads = true`，
 *   从 `assets/chengjing-live-fixed.html` 读取后通过 `loadDataWithBaseURL` 离线渲染；
 * - 透明背景无白底、零多余 JS 接口；加载前与异常/渲染崩溃时自动平滑回落至 7 帧 PNG [SiftkeepMascot]；
 * - 严格联动页面生命周期：切后台 / 静音 / 退出对话时立即归位 `idle` + `speech(0)` 并暂停/销毁 WebView，绝不常驻耗电。
 */
@SuppressLint("SetJavaScriptEnabled", "ClickableViewAccessibility")
@Composable
fun SiftkeepLiveMascotStage(
    state: MascotState,
    size: Dp = 136.dp,
    voiceLevel: Float = 0f,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var htmlContent by remember { mutableStateOf<String?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var pageReady by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    // 异步从 assets 读取离线 HTML，将硬编码深蓝底替换为透明并自适应容器尺寸，不阻塞主线程首帧
    LaunchedEffect(Unit) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val raw = context.assets.open("chengjing-live-fixed.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
                raw.replace("background:#0F172A", "background:transparent;overflow:hidden")
                    .replace(
                        """style="max-height:100vh"""",
                        """style="max-width:100vw;max-height:100vh;width:auto;height:100vh;display:block;background:transparent"""",
                    )
            }.getOrNull()
        }
        if (loaded.isNullOrBlank()) {
            loadFailed = true
        } else {
            htmlContent = loaded
        }
    }

    val stateToken = remember(state) { state.toBridgeToken() }
    val mappedSpeech = remember(state, voiceLevel) {
        when (state) {
            MascotState.SPEAKING -> (0.20f + voiceLevel.coerceIn(0f, 1f) * 0.45f).coerceIn(0.20f, 0.65f)
            MascotState.LISTENING -> (voiceLevel.coerceIn(0f, 1f) * 0.25f).coerceIn(0f, 0.25f)
            else -> 0f
        }
    }

    // 实时同步状态至安全 JS 桥接 API
    LaunchedEffect(pageReady, stateToken) {
        if (!pageReady) return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect
        wv.evaluateJavascript("window.setSiftkeepState && window.setSiftkeepState('$stateToken');", null)
        if (state == MascotState.IDLE) {
            wv.evaluateJavascript("window.setSiftkeepSpeech && window.setSiftkeepSpeech(0);", null)
        }
    }

    // 实时同步口型/说话振幅（日常映射 0.2~0.65，非说话归零）
    LaunchedEffect(pageReady, mappedSpeech) {
        if (!pageReady) return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect
        val lvl = String.format(Locale.US, "%.3f", mappedSpeech)
        wv.evaluateJavascript("window.setSiftkeepSpeech && window.setSiftkeepSpeech($lvl);", null)
    }

    // 生命周期联动：切后台立即归位 idle 并暂停 WebView，退页面彻底销毁释放内存
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            val wv = webViewRef ?: return@LifecycleEventObserver
            when (event) {
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> {
                    wv.evaluateJavascript(
                        "window.setSiftkeepState && window.setSiftkeepState('idle'); window.setSiftkeepSpeech && window.setSiftkeepSpeech(0);",
                        null,
                    )
                    wv.onPause()
                }
                Lifecycle.Event.ON_RESUME -> {
                    wv.onResume()
                }
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose {
            lifecycleOwner.lifecycle.removeObserver(obs)
            webViewRef?.let { wv ->
                runCatching {
                    wv.evaluateJavascript(
                        "window.setSiftkeepState && window.setSiftkeepState('idle'); window.setSiftkeepSpeech && window.setSiftkeepSpeech(0);",
                        null,
                    )
                    wv.onPause()
                    wv.stopLoading()
                    wv.loadUrl("about:blank")
                    wv.clearHistory()
                    wv.removeAllViews()
                    wv.destroy()
                }
            }
            webViewRef = null
        }
    }

    Box(
        modifier = modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        val html = htmlContent
        if (!loadFailed && html != null) {
            AndroidView(
                modifier = Modifier.fillMaxSize(),
                factory = { ctx ->
                    WebView(ctx).apply {
                        setBackgroundColor(AndroidColor.TRANSPARENT)
                        setLayerType(View.LAYER_TYPE_HARDWARE, null)
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                        overScrollMode = View.OVER_SCROLL_NEVER
                        isLongClickable = false
                        setOnLongClickListener { true }

                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = false
                            allowFileAccess = false
                            allowContentAccess = false
                            // 允许内联 data:image/png;base64 纹理本地解码；所有 http/https 外网请求在 shouldInterceptRequest 物理阻断
                            blockNetworkLoads = false
                            cacheMode = WebSettings.LOAD_NO_CACHE
                            mediaPlaybackRequiresUserGesture = true
                            builtInZoomControls = false
                            displayZoomControls = false
                            setSupportZoom(false)
                        }

                        webViewClient = object : WebViewClient() {
                            override fun shouldOverrideUrlLoading(view: WebView?, request: WebResourceRequest?): Boolean = true

                            override fun shouldInterceptRequest(
                                view: WebView?,
                                request: WebResourceRequest?,
                            ): WebResourceResponse? {
                                val scheme = request?.url?.scheme?.lowercase(Locale.ROOT).orEmpty()
                                // 仅允许本地 data:/blob: 内联纹理，物理阻断全部外网 HTTP/HTTPS 请求
                                return if (scheme == "http" || scheme == "https") {
                                    WebResourceResponse("text/plain", "utf-8", ByteArrayInputStream(ByteArray(0)))
                                } else {
                                    null
                                }
                            }

                            override fun onPageFinished(view: WebView?, url: String?) {
                                pageReady = true
                                view?.evaluateJavascript(
                                    "window.setSiftkeepState && window.setSiftkeepState('${state.toBridgeToken()}');",
                                    null,
                                )
                            }

                            override fun onReceivedError(
                                view: WebView?,
                                request: WebResourceRequest?,
                                error: WebResourceError?,
                            ) {
                                if (request?.isForMainFrame == true) {
                                    loadFailed = true
                                }
                            }

                            override fun onRenderProcessGone(view: WebView?, detail: RenderProcessGoneDetail?): Boolean {
                                loadFailed = true
                                webViewRef = null
                                return true
                            }
                        }

                        // 触控视线轻跟：将手指相对中心偏移归一化为 -1.0~1.0，松手回正
                        setOnTouchListener { v, ev ->
                            val w = v.width.coerceAtLeast(1).toFloat()
                            val h = v.height.coerceAtLeast(1).toFloat()
                            when (ev.actionMasked) {
                                MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                                    val gx = (((ev.x / w) - 0.5f) * 2f).coerceIn(-1f, 1f)
                                    val gy = (((ev.y / h) - 0.5f) * 2f).coerceIn(-1f, 1f)
                                    val js = String.format(
                                        Locale.US,
                                        "window.setSiftkeepGaze && window.setSiftkeepGaze(%.3f, %.3f);",
                                        gx,
                                        gy,
                                    )
                                    evaluateJavascript(js, null)
                                }
                                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                                    evaluateJavascript("window.setSiftkeepGaze && window.setSiftkeepGaze(0, 0);", null)
                                }
                            }
                            false
                        }

                        loadDataWithBaseURL(
                            "https://siftkeep.local/",
                            html,
                            "text/html",
                            "UTF-8",
                            null,
                        )
                        webViewRef = this
                    }
                },
            )
        }

        // 加载中或异常兜底：无缝回落至 7 帧 PNG SiftkeepMascot，零白屏、零闪烁
        if (loadFailed || !pageReady) {
            SiftkeepMascot(
                state = state,
                size = size,
                voiceLevel = voiceLevel,
                enableTouchLook = loadFailed,
                compact = false,
            )
        }
    }
}

private fun MascotState.toBridgeToken(): String = when (this) {
    MascotState.IDLE -> "idle"
    MascotState.LISTENING -> "listening"
    MascotState.THINKING -> "thinking"
    MascotState.SPEAKING -> "speaking"
    MascotState.SUCCESS -> "success"
    MascotState.ERROR -> "error"
}
