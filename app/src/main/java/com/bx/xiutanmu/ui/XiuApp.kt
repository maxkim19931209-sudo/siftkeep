package com.bx.xiutanmu.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.ui.browse.BrowseScreen
import com.bx.xiutanmu.ui.library.LibraryScreen
import com.bx.xiutanmu.ui.sniff.SniffScreen
import com.bx.xiutanmu.ui.theme.Xiu

/**
 * 极简三栏主框架：内容区 + 底部悬浮胶囊导航。
 * WebView 由 Activity 作用域的 [BrowserController] 持有，切换 Tab 不会丢失网页状态。
 */
@Composable
fun XiuApp(container: AppContainer) {
    val p = Xiu.palette
    val context = LocalContext.current
    val controller = remember { BrowserController(context, container.adBlocker, container.sniffer) }
    DisposableEffect(controller) { onDispose { controller.destroy() } }

    var tab by rememberSaveable { mutableStateOf(XiuTab.Browse) }
    val sniffed by container.sniffer.items.collectAsStateWithLifecycle()
    val browserState by controller.state.collectAsStateWithLifecycle()
    val pending by container.pendingLink.collectAsStateWithLifecycle()

    // 处理来自分享 / 外部打开的链接
    LaunchedEffect(pending) {
        pending?.let {
            tab = XiuTab.Browse
            controller.load(it)
            container.pendingLink.value = null
        }
    }

    BackHandler(enabled = tab != XiuTab.Browse) { tab = XiuTab.Browse }

    val reserve = NavBarReserve + WindowInsets.navigationBars.asPaddingValues().calculateBottomPadding()

    Box(Modifier.fillMaxSize().background(p.background)) {
        when (tab) {
            XiuTab.Browse -> BrowseScreen(container, controller, reserve)
            XiuTab.Sniff -> SniffScreen(container, controller, reserve)
            XiuTab.Library -> LibraryScreen(container, reserve)
        }
        FloatingNavBar(
            selected = tab,
            onSelect = { t ->
                // 在「浏览」中再次点击「浏览」：关闭网页回到首页
                if (t == XiuTab.Browse && tab == XiuTab.Browse && browserState.active) controller.close()
                tab = t
            },
            sniffBadge = sniffed.isNotEmpty(),
            modifier = Modifier.align(Alignment.BottomCenter),
        )
    }
}
