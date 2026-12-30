package com.bx.xiutanmu

import android.content.Intent
import android.content.res.Configuration
import android.graphics.Color
import android.os.Bundle
import android.webkit.WebView
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.core.ai.ContentOnlySummaryEngine
import com.bx.xiutanmu.core.resolver.LinkResolver
import com.bx.xiutanmu.core.settings.ThemeMode
import com.bx.xiutanmu.ui.XiuApp
import com.bx.xiutanmu.ui.theme.XiutanmuTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch

class MainActivity : AppCompatActivity() {

    private val container get() = (application as XiutanmuApp).container
    private val inPipFlow = MutableStateFlow(false)

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Release 构建下严格关闭 WebView 远程调试
        WebView.setWebContentsDebuggingEnabled(BuildConfig.DEBUG)
        container.appScope.launch(Dispatchers.IO) {
            runCatching { ContentOnlySummaryEngine.cleanupStaleTempDirs(cacheDir) }
        }
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val themeMode by container.settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val inPip by inPipFlow.collectAsStateWithLifecycle()
            val systemDark = isSystemInDarkTheme()
            val dark = when (themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.PAPER -> false
                ThemeMode.DARKROOM -> true
            }
            LaunchedEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            XiutanmuTheme(darkTheme = dark) {
                XiuApp(container = container, inPip = inPip)
            }
        }
    }

    override fun onPictureInPictureModeChanged(isInPictureInPictureMode: Boolean, newConfig: Configuration) {
        super.onPictureInPictureModeChanged(isInPictureInPictureMode, newConfig)
        inPipFlow.value = isInPictureInPictureMode
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    private fun handleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        LinkResolver.extractFirstUrl(text)?.let { container.pendingLink.value = it }
    }
}
