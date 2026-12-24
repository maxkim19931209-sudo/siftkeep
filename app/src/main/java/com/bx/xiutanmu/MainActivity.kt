package com.bx.xiutanmu

import android.content.Intent
import android.graphics.Color
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.core.resolver.LinkResolver
import com.bx.xiutanmu.core.settings.ThemeMode
import com.bx.xiutanmu.ui.XiuApp
import com.bx.xiutanmu.ui.theme.XiutanmuTheme

class MainActivity : ComponentActivity() {

    private val container get() = (application as XiutanmuApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        if (savedInstanceState == null) handleIntent(intent)
        setContent {
            val themeMode by container.settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val systemDark = isSystemInDarkTheme()
            val dark = when (themeMode) {
                ThemeMode.SYSTEM -> systemDark
                ThemeMode.PAPER -> false
                ThemeMode.DARKROOM -> true
            }
            // 主题切换时同步系统栏图标深浅（Activity 声明了 uiMode configChanges，不会重建）
            LaunchedEffect(dark) {
                val style = if (dark) {
                    SystemBarStyle.dark(Color.TRANSPARENT)
                } else {
                    SystemBarStyle.light(Color.TRANSPARENT, Color.TRANSPARENT)
                }
                enableEdgeToEdge(statusBarStyle = style, navigationBarStyle = style)
            }
            XiutanmuTheme(darkTheme = dark) {
                XiuApp(container)
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleIntent(intent)
    }

    /** 接收其他 App 分享的文本（含分享文案）并提取链接 */
    private fun handleIntent(intent: Intent?) {
        if (intent?.action != Intent.ACTION_SEND) return
        val text = intent.getStringExtra(Intent.EXTRA_TEXT) ?: return
        LinkResolver.extractFirstUrl(text)?.let { container.pendingLink.value = it }
    }
}
