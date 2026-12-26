package com.bx.xiutanmu.ui.components

import android.annotation.SuppressLint
import android.graphics.Color as AndroidColor
import android.util.Log
import android.view.MotionEvent
import android.view.ViewGroup
import android.webkit.ConsoleMessage
import android.webkit.RenderProcessGoneDetail
import android.webkit.WebChromeClient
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
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.util.Locale

private const val LIVE_MASCOT_TAG = "SiftkeepLiveMascot"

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
    enableTouchGaze: Boolean = true,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current

    var htmlContent by remember { mutableStateOf<String?>(null) }
    var loadFailed by remember { mutableStateOf(false) }
    var pageLoaded by remember { mutableStateOf(false) }
    var playerReady by remember { mutableStateOf(false) }
    var webViewRef by remember { mutableStateOf<WebView?>(null) }

    val stageDp = size.value.toInt().coerceAtLeast(48)
    // 异步从 assets 读取离线 HTML，将硬编码深蓝底替换为透明、用明确 CSS px 尺寸（避开 WebView WRAP_CONTENT 下 100vh=0 的坑）并修正帧步长
    LaunchedEffect(stageDp) {
        val loaded = withContext(Dispatchers.IO) {
            runCatching {
                val raw = context.assets.open("chengjing-live-fixed.html").bufferedReader(Charsets.UTF_8).use { it.readText() }
                raw.replace(
                    "<meta charset=\"utf-8\">",
                    "<meta charset=\"utf-8\"><meta name=\"viewport\" content=\"width=device-width,initial-scale=1.0,maximum-scale=1.0,user-scalable=no\">",
                )
                    .replace(
                        "<body style=\"margin:0;background:#0F172A;display:grid;place-items:center;height:100vh\">",
                        "<style>html,body{margin:0;padding:0;width:${stageDp}px;height:${stageDp}px;background:transparent!important;overflow:hidden;}canvas{position:fixed;left:0;top:0;width:${stageDp}px;height:${stageDp}px;object-fit:contain;display:block;background:transparent!important;}</style><body>",
                    )
                    .replace(
                        """style="max-height:100vh"""",
                        """style="position:fixed;left:0;top:0;width:${stageDp}px;height:${stageDp}px;object-fit:contain;display:block;background:transparent"""",
                    )
                    .replace(
                        "let t=0; (function loop(){ t+=16; player.frame(t); requestAnimationFrame(loop); })();",
                        "let __last=performance.now(); (function loop(now){ const dt=Math.min(0.05,Math.max(0.008,(now-__last)/1000)); __last=now; player.frame(dt); requestAnimationFrame(loop); })(__last);",
                    )
            }.getOrNull()
        }
        if (loaded.isNullOrBlank()) {
            loadFailed = true
        } else {
            htmlContent = loaded
        }
    }

    // 轮询确认 window.__player 真正完成纹理异步解码与首帧启动；超时 4 秒则平滑回落至 7 帧 PNG，杜绝空白
    LaunchedEffect(pageLoaded, loadFailed) {
        if (!pageLoaded || loadFailed || playerReady) return@LaunchedEffect
        val deadline = System.currentTimeMillis() + 4500L
        while (System.currentTimeMillis() < deadline && !playerReady && !loadFailed) {
            val wv = webViewRef ?: break
            wv.evaluateJavascript("(function(){if(!window.__player)return '';var c=document.getElementById('c');var r=c?c.getBoundingClientRect():{width:0,height:0};return window.__player.kind+'|'+Math.round(r.width)+'x'+Math.round(r.height);})()") { raw ->
                val info = raw?.trim()?.trim('"').orEmpty()
                val kind = info.substringBefore('|')
                if (kind == "webgl2" || kind == "canvas2d") {
                    Log.i(LIVE_MASCOT_TAG, "Live mascot ready: $info")
                    playerReady = true
                }
            }
            delay(150L)
        }
        if (!playerReady && !loadFailed) {
            Log.w(LIVE_MASCOT_TAG, "Live mascot init timeout, falling back to 7-frame PNG")
            loadFailed = true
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
    LaunchedEffect(playerReady, stateToken) {
        if (!playerReady) return@LaunchedEffect
        val wv = webViewRef ?: return@LaunchedEffect
        wv.evaluateJavascript("window.setSiftkeepState && window.setSiftkeepState('$stateToken');", null)
        if (state == MascotState.IDLE) {
            wv.evaluateJavascript("window.setSiftkeepSpeech && window.setSiftkeepSpeech(0);", null)
        }
    }

    // 实时同步口型/说话振幅（日常映射 0.2~0.65，非说话归零）
    LaunchedEffect(playerReady, mappedSpeech) {
        if (!playerReady) return@LaunchedEffect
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
                        layoutParams = ViewGroup.LayoutParams(
                            ViewGroup.LayoutParams.MATCH_PARENT,
                            ViewGroup.LayoutParams.MATCH_PARENT,
                        )
                        setBackgroundColor(AndroidColor.TRANSPARENT)
                        isVerticalScrollBarEnabled = false
                        isHorizontalScrollBarEnabled = false
                        overScrollMode = android.view.View.OVER_SCROLL_NEVER
                        isLongClickable = false
                        setOnLongClickListener { true }
                        // 显式关闭系统深色模式强制反色/暗化，确保人物肤色与冰蓝发色通透不发灰
                        if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                            isForceDarkAllowed = false
                        }

                        settings.apply {
                            javaScriptEnabled = true
                            domStorageEnabled = false
                            allowFileAccess = false
                            allowContentAccess = false
                            if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                                isAlgorithmicDarkeningAllowed = false
                            } else if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.Q) {
                                @Suppress("DEPRECATION")
                                forceDark = WebSettings.FORCE_DARK_OFF
                            }
                            // 允许内联 data:image/png;base64 纹理本地解码；所有 http/https 外网请求在 shouldInterceptRequest 物理阻断
                            blockNetworkLoads = false
                            cacheMode = WebSettings.LOAD_NO_CACHE
                            mediaPlaybackRequiresUserGesture = true
                            builtInZoomControls = false
                            displayZoomControls = false
                            setSupportZoom(false)
                        }

                        webChromeClient = object : WebChromeClient() {
                            override fun onConsoleMessage(consoleMessage: ConsoleMessage?): Boolean {
                                val msg = consoleMessage?.message().orEmpty()
                                val level = consoleMessage?.messageLevel()
                                if (level == ConsoleMessage.MessageLevel.ERROR) {
                                    Log.w(LIVE_MASCOT_TAG, "JS error: $msg")
                                    loadFailed = true
                                }
                                return true
                            }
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
                                pageLoaded = true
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

                        // 触控视线轻跟（悬浮球小尺寸模式下关闭，避免抢占拖动/点击手势）
                        if (enableTouchGaze) {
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
                        } else {
                            setOnTouchListener { _, _ -> false }
                        }

                        loadDataWithBaseURL(
                            null,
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
        if (loadFailed || !playerReady) {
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
