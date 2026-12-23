package com.bx.xiutanmu.ui.browse

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.browser.BrowserEvent
import com.bx.xiutanmu.core.browser.BrowserState
import com.bx.xiutanmu.core.browser.ImageHit
import com.bx.xiutanmu.core.database.BookmarkEntity
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.core.resolver.LinkResolver
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.hostOf
import com.bx.xiutanmu.ui.common.rememberStorageGate
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.common.toastOnMain
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** 书签编辑目标：id = 0 表示新增 */
private data class EditTarget(val id: Long, val title: String, val url: String)

/**
 * 「浏览」Tab：未打开网页时显示首页（Logo + 地址栏 + 书签宫格），打开后显示网页视图。
 */
@Composable
fun BrowseScreen(
    container: AppContainer,
    controller: BrowserController,
    bottomReserve: Dp,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val state by controller.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val gate = rememberStorageGate()

    var imageHit by remember { mutableStateOf<ImageHit?>(null) }
    var menuTarget by remember { mutableStateOf<BookmarkEntity?>(null) }
    var editTarget by remember { mutableStateOf<EditTarget?>(null) }
    var blockedBanner by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(controller) {
        controller.events.collect { e ->
            when (e) {
                is BrowserEvent.Image -> imageHit = e.hit
                is BrowserEvent.DownloadOffered -> context.toast("已加入嗅探列表：${e.fileName}")
                is BrowserEvent.BlockedNotice -> blockedBanner = e.message
            }
        }
    }

    // 底部轻提示条 2.6 秒自动淡出，不打断浏览
    LaunchedEffect(blockedBanner) {
        if (blockedBanner != null) {
            delay(2_600)
            blockedBanner = null
        }
    }

    BackHandler(enabled = state.active) {
        if (!controller.goBack()) controller.close()
    }

    Box(Modifier.fillMaxSize()) {
        if (state.active) {
            WebPane(
                controller = controller,
                state = state,
                container = container,
                bottomReserve = bottomReserve,
                onAddBookmark = { editTarget = EditTarget(0, state.title.take(20), state.url) },
            )
        } else {
            HomePane(
                container = container,
                bottomReserve = bottomReserve,
                onOpen = controller::load,
                onMenu = { menuTarget = it },
                onAdd = { prefill -> editTarget = EditTarget(0, "", prefill.orEmpty()) },
            )
        }

        // 拦截非手势弹窗/外跳时的底部轻提示条（位于悬浮胶囊导航上方）
        AnimatedVisibility(
            visible = blockedBanner != null,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier
                .align(Alignment.BottomCenter)
                .padding(start = 24.dp, end = 24.dp, bottom = bottomReserve + 8.dp),
        ) {
            blockedBanner?.let { msg ->
                BlockedNoticeBar(message = msg, onDismiss = { blockedBanner = null })
            }
        }
    }

    menuTarget?.let { item ->
        BookmarkMenuDialog(
            item = item,
            onDismiss = { menuTarget = null },
            onTogglePin = { scope.launch { container.bookmarks.togglePin(item.id) } },
            onEdit = {
                menuTarget = null
                editTarget = EditTarget(item.id, item.title, item.url)
            },
            onDelete = { scope.launch { container.bookmarks.delete(item.id) } },
        )
    }

    editTarget?.let { t ->
        BookmarkEditDialog(
            initialTitle = t.title,
            initialUrl = t.url,
            isNew = t.id == 0L,
            onDismiss = { editTarget = null },
            onSave = { title, url ->
                scope.launch {
                    if (t.id == 0L) container.bookmarks.add(title, url) else container.bookmarks.edit(t.id, title, url)
                    context.toastOnMain(if (t.id == 0L) "已添加到首页" else "已保存")
                }
            },
        )
    }

    imageHit?.let { hit ->
        ImageActionDialog(
            hit = hit,
            onDismiss = { imageHit = null },
            onSave = {
                gate {
                    container.appScope.launch {
                        val r = runCatching { container.imageSaver.save(hit.imageUrl, hit.pageUrl) }
                        context.toastOnMain(
                            r.fold(
                                onSuccess = { "已保存到 Pictures/Xiutanmu" },
                                onFailure = { "保存失败：${it.message ?: it.javaClass.simpleName}" },
                            ),
                        )
                    }
                }
            },
            onCopy = {
                clipboard.setText(AnnotatedString(hit.imageUrl))
                context.toast("已复制")
            },
            onShare = { ExternalShare.shareLink(context, hit.imageUrl) },
        )
    }
}

@Composable
private fun BlockedNoticeBar(message: String, onDismiss: () -> Unit) {
    val p = Xiu.palette
    Row(
        Modifier
            .fillMaxWidth()
            .xiuSurface(p, RoundedCornerShape(18.dp), elevation = 8.dp)
            .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        XiuIcon(R.drawable.ic_shield, size = 16.dp, tint = p.inkSecondary)
        Spacer(Modifier.width(8.dp))
        Text(
            text = message,
            color = p.ink,
            fontSize = 13.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        CircleIconButton(R.drawable.ic_close, "关闭提示", size = 30.dp, iconSize = 14.dp, onClick = onDismiss)
    }
}

@Composable
private fun HomePane(
    container: AppContainer,
    bottomReserve: Dp,
    onOpen: (String) -> Unit,
    onMenu: (BookmarkEntity) -> Unit,
    onAdd: (prefillUrl: String?) -> Unit,
) {
    val p = Xiu.palette
    val clipboard = LocalClipboardManager.current
    val scope = rememberCoroutineScope()
    val bookmarks by container.bookmarks.bookmarks.collectAsStateWithLifecycle(initialValue = emptyList())
    var input by rememberSaveable { mutableStateOf("") }
    var clipLink by remember { mutableStateOf<String?>(null) }
    var dismissedClip by rememberSaveable { mutableStateOf<String?>(null) }

    fun submit() {
        val target = LinkResolver.resolveInput(input) ?: clipLink
        if (target != null) {
            input = ""
            clipLink = null
            onOpen(target)
        }
    }

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .statusBarsPadding()
            .padding(horizontal = 24.dp),
    ) {
        Spacer(Modifier.height(22.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            XiuIcon(R.drawable.ic_aperture, size = 34.dp, contentDescription = null)
            Spacer(Modifier.width(10.dp))
            Text("嗅探目", color = p.ink, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.weight(1f))
            ShieldButton(container.adBlocker)
        }
        Spacer(Modifier.height(30.dp))
        AddressBar(
            value = input,
            onValueChange = { input = it },
            onSubmit = ::submit,
            onFocused = {
                // 仅在用户聚焦地址栏时读取剪贴板，减少系统「已读取剪贴板」提示
                val link = LinkResolver.detectLink(clipboard.getText()?.text)
                clipLink = link?.takeIf { it != dismissedClip }
            },
        )
        AnimatedVisibility(visible = clipLink != null && input.isEmpty()) {
            clipLink?.let { link ->
                ClipboardHint(
                    link = link,
                    onOpen = {
                        clipLink = null
                        onOpen(link)
                    },
                    onDismiss = {
                        dismissedClip = link
                        clipLink = null
                    },
                )
            }
        }
        Spacer(Modifier.height(30.dp))
        BookmarkGrid(
            items = bookmarks,
            onOpen = { onOpen(it.url) },
            onAdd = { onAdd(clipLink) },
            onMenu = onMenu,
            onReorder = { list, movedId -> scope.launch { container.bookmarks.reorder(list, movedId) } },
        )
        if (bookmarks.isEmpty()) {
            Text(
                "点「添加」把常用网站放到首页。长按书签可拖动排序，或置顶、改名、删除；在「库」中可导入导出 JSON。",
                color = p.inkSecondary,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                modifier = Modifier.padding(top = 4.dp, start = 4.dp, end = 4.dp),
            )
        }
        Spacer(Modifier.height(bottomReserve))
    }
}

@Composable
private fun WebPane(
    controller: BrowserController,
    state: BrowserState,
    container: AppContainer,
    bottomReserve: Dp,
    onAddBookmark: () -> Unit,
) {
    val p = Xiu.palette
    var editing by remember { mutableStateOf(false) }
    var text by remember { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val loading = state.progress in 0..99
    val currentHost = hostOf(state.url).ifEmpty { null }

    LaunchedEffect(editing) { if (editing) focus.requestFocus() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(R.drawable.ic_back, "返回") {
                if (!controller.goBack()) controller.close()
            }
            Spacer(Modifier.width(4.dp))
            Box(
                Modifier
                    .weight(1f)
                    .height(42.dp)
                    .xiuSurface(p, RoundedCornerShape(21.dp), elevation = 4.dp)
                    .clickable {
                        text = state.url
                        editing = true
                    }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                if (editing) {
                    BasicTextField(
                        value = text,
                        onValueChange = { text = it },
                        singleLine = true,
                        textStyle = TextStyle(color = p.ink, fontSize = 14.sp),
                        cursorBrush = SolidColor(p.ink),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = {
                            LinkResolver.resolveInput(text)?.let(controller::load)
                            editing = false
                        }),
                        modifier = Modifier
                            .fillMaxWidth()
                            .focusRequester(focus)
                            .onFocusChanged { if (!it.isFocused && editing) editing = false },
                    )
                } else {
                    Text(
                        currentHost ?: state.url,
                        color = p.ink,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            Spacer(Modifier.width(4.dp))
            CircleIconButton(
                if (loading) R.drawable.ic_close else R.drawable.ic_refresh,
                if (loading) "停止" else "刷新",
            ) {
                if (loading) controller.stopLoading() else controller.reload()
            }
            CircleIconButton(R.drawable.ic_add, "添加到首页", onClick = onAddBookmark)
            ShieldButton(
                adBlocker = container.adBlocker,
                currentHost = currentHost,
                onReload = controller::reload,
            )
        }
        Box(Modifier.fillMaxWidth().height(2.dp)) {
            if (loading) {
                LinearProgressIndicator(
                    progress = { state.progress / 100f },
                    modifier = Modifier.fillMaxSize(),
                    color = p.ink,
                    trackColor = Color.Transparent,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            }
        }
        AndroidView(
            factory = {
                // 同一个 WebView 实例在切换 Tab 后重新挂载，先从旧父容器移除
                controller.webView.also { (it.parent as? ViewGroup)?.removeView(it) }
            },
            modifier = Modifier.weight(1f).fillMaxWidth(),
        )
        Spacer(Modifier.height(bottomReserve))
    }
}
