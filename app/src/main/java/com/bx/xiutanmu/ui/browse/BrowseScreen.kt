package com.bx.xiutanmu.ui.browse

import android.view.ViewGroup
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.TextRange
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.TextFieldValue
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.bookmarks.BookmarkRepository
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.browser.BrowserEvent
import com.bx.xiutanmu.core.browser.BrowserState
import com.bx.xiutanmu.core.browser.ImageHit
import com.bx.xiutanmu.core.database.BookmarkEntity
import com.bx.xiutanmu.core.download.DownloadRequest
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.core.resolver.AuthorFeedFetcher
import com.bx.xiutanmu.core.resolver.LinkResolver
import com.bx.xiutanmu.core.resolver.YtDlpBridge
import com.bx.xiutanmu.core.sniffer.MediaKind
import com.bx.xiutanmu.core.sniffer.TitleCleaner
import com.bx.xiutanmu.ui.common.BatchWorksDialog
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SheetAction
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.common.hostOf
import com.bx.xiutanmu.ui.library.ProcessBadgeButton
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
    processBadge: Int = 0,
    taskBadge: Int = 0,
    onOpenProcess: () -> Unit = {},
    onOpenTasks: () -> Unit = onOpenProcess,
) {
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val state by controller.state.collectAsStateWithLifecycle()
    val scope = rememberCoroutineScope()
    val gate = rememberStorageGate()

    var imageHit by remember { mutableStateOf<ImageHit?>(null) }
    var menuTarget by remember { mutableStateOf<BookmarkEntity?>(null) }
    var editTarget by remember { mutableStateOf<EditTarget?>(null) }

    LaunchedEffect(controller) {
        controller.onFaviconReceived = { pageUrl, icon ->
            container.favicons.saveBitmap(pageUrl, icon, incognito = controller.state.value.incognito)
        }
        controller.onPageVisited = { pageUrl, pageTitle, isIncognito ->
            if (!isIncognito) {
                container.appScope.launch {
                    container.resourceNav.recordVisit(pageUrl, pageTitle, incognito = false)
                }
            }
        }
        controller.events.collect { e ->
            when (e) {
                is BrowserEvent.Image -> imageHit = e.hit
                is BrowserEvent.DownloadOffered -> context.toast(context.getString(R.string.coreui_browse_added_media_list, e.fileName))
                is BrowserEvent.DirectFileDownloadOffered -> {
                    val mime = com.bx.xiutanmu.core.download.DownloadAutoClassifier.canonicalMime(e.fileName, e.mimeType)
                    container.downloads.enqueue(
                        com.bx.xiutanmu.core.download.DownloadRequest(
                            url = e.url,
                            fileName = e.fileName,
                            mimeType = mime,
                            kind = com.bx.xiutanmu.core.sniffer.MediaKind.FILE,
                            referer = e.pageUrl,
                            headers = container.webHeaders.forUrl(e.url, e.pageUrl),
                        ),
                    )
                    context.toast(context.getString(R.string.nav_direct_file_queued, e.fileName))
                }
                is BrowserEvent.BookDownloadOffered -> {
                    context.toast(context.getString(R.string.coreui_browse_book_downloading, e.fileName))
                    container.appScope.launch {
                        val res = com.bx.xiutanmu.core.storage.BrowserSaveBridge.downloadDirectBookToSaf(
                            context = context,
                            http = container.http,
                            fileUrl = e.url,
                            fileName = e.fileName,
                            mimeType = e.mimeType,
                            pageUrl = e.pageUrl,
                            downloadDao = container.database.downloadDao(),
                            smartFolders = container.smartFolders,
                            knowledgeDao = container.database.mediaKnowledgeDao(),
                            isEnglish = com.bx.xiutanmu.core.ai.AiLocale.isEnglish(),
                        )
                        context.toastOnMain(res.message)
                    }
                }
            }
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
                processBadge = processBadge,
                onOpenProcess = onOpenProcess,
                onAddBookmark = { editTarget = EditTarget(0, BookmarkRepository.cleanBookmarkTitle(state.title, state.url), state.url) },
            )
        } else {
            BrowseStartPage(
                container = container,
                controller = controller,
                bottomReserve = bottomReserve,
                onOpenUrl = controller::load,
            )
        }
    }

    // 书签写入统一走应用级作用域：界面离开组合（切 Tab、关闭页面）不会取消写入
    val appScope = container.appScope

    menuTarget?.let { item ->
        BookmarkMenuDialog(
            item = item,
            onDismiss = { menuTarget = null },
            onTogglePin = { appScope.launch { container.bookmarks.togglePin(item.id) } },
            onEdit = {
                menuTarget = null
                editTarget = EditTarget(item.id, item.title, item.url)
            },
            onDelete = { appScope.launch { container.bookmarks.delete(item.id) } },
        )
    }

    editTarget?.let { t ->
        BookmarkEditDialog(
            initialTitle = t.title,
            initialUrl = t.url,
            isNew = t.id == 0L,
            onDismiss = { editTarget = null },
            onSave = { title, url ->
                appScope.launch {
                    if (t.id == 0L) container.bookmarks.add(title, url) else container.bookmarks.edit(t.id, title, url)
                    context.toastOnMain(context.getString(if (t.id == 0L) R.string.coreui_browse_bookmark_added else R.string.coreui_browse_bookmark_saved))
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
                                onSuccess = { context.getString(R.string.coreui_browse_image_saved) },
                                onFailure = { context.getString(R.string.coreui_browse_save_failed, it.message ?: it.javaClass.simpleName) },
                            ),
                        )
                    }
                }
            },
            onCopy = {
                clipboard.setText(AnnotatedString(hit.imageUrl))
                context.toast(context.getString(R.string.coreui_toast_copied))
            },
            onShare = { ExternalShare.shareLink(context, hit.imageUrl) },
        )
    }
}

/** 剪贴板横幅状态：link 为 null 表示尚未读取内容 */
private data class ClipHint(val link: String?, val stamp: Long?)

@Composable
private fun HomePane(
    container: AppContainer,
    controller: BrowserController,
    bottomReserve: Dp,
    taskBadge: Int,
    onOpenTasks: () -> Unit,
    onOpen: (String) -> Unit,
    onMenu: (BookmarkEntity) -> Unit,
    onAdd: (prefillUrl: String?) -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val browserState by controller.state.collectAsStateWithLifecycle()
    val bookmarks by container.bookmarks.bookmarks.collectAsStateWithLifecycle(initialValue = emptyList())
    val autoPreview by container.clipboardSettings.autoPreview.collectAsStateWithLifecycle(initialValue = false)
    val searchEngine by container.settings.searchEngine.collectAsStateWithLifecycle(
        initialValue = com.bx.xiutanmu.core.settings.SearchEngine.BING,
    )
    var input by rememberSaveable { mutableStateOf("") }
    var clipHint by remember { mutableStateOf<ClipHint?>(null) }
    var dismissedClip by rememberSaveable { mutableStateOf<String?>(null) }
    var dismissedStamp by rememberSaveable { mutableStateOf<Long?>(null) }

    fun submit() {
        val target = LinkResolver.resolveInput(input, searchEngine.template) ?: clipHint?.link
        if (target != null) {
            input = ""
            clipHint = null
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
        Spacer(Modifier.height(18.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            if (browserState.incognito) {
                Text(
                    stringResource(R.string.browse_incognito_title),
                    color = p.ink,
                    fontSize = 24.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = (-0.4).sp,
                )
            } else {
                // 坐姿简约高级组合标：上方透明底坐姿猫耳角色 + 下方锐利矢量 Siftkeep（k 小写，留足纵向呼吸间距不压 f/t）
                Column(
                    horizontalAlignment = Alignment.CenterHorizontally,
                ) {
                    androidx.compose.foundation.Image(
                        painter = androidx.compose.ui.res.painterResource(R.drawable.mascot_chat_hero_seamless),
                        contentDescription = null,
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        modifier = Modifier.size(36.dp),
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        text = "Siftkeep",
                        color = p.ink,
                        fontSize = 18.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.4).sp,
                        lineHeight = 20.sp,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
            }
            Spacer(Modifier.weight(1f))
            PillButton(
                text = stringResource(
                    if (browserState.incognito) R.string.coreui_browse_incognito_exit else R.string.coreui_browse_incognito_toggle,
                ),
                filled = browserState.incognito,
                outlined = !browserState.incognito,
                onClick = {
                    val turningOn = !browserState.incognito
                    controller.setIncognitoSession(turningOn)
                    context.toast(
                        context.getString(
                            if (turningOn) R.string.coreui_browse_incognito_on_toast else R.string.coreui_browse_incognito_cleared_toast,
                        ),
                    )
                },
            )
        }
        Spacer(Modifier.height(30.dp))
        AddressBar(
            value = input,
            onValueChange = { input = it },
            onSubmit = ::submit,
            onFocused = {
                clipHint = if (autoPreview) {
                    // 用户已开启自动预览：读取内容并在本地识别链接
                    LinkResolver.detectLink(clipboard.getText()?.text)
                        ?.takeIf { it != dismissedClip }
                        ?.let { ClipHint(it, null) }
                } else {
                    // 默认：只看描述信息，不读取内容，不触发系统剪贴板提示
                    container.clipboardSettings.peekTextStamp()
                        ?.takeIf { it != dismissedStamp }
                        ?.let { ClipHint(null, it) }
                }
            },
        )
        AnimatedVisibility(visible = clipHint != null && input.isEmpty()) {
            clipHint?.let { hint ->
                ClipboardHint(
                    link = hint.link,
                    onOpen = {
                        val target = hint.link ?: LinkResolver.detectLink(clipboard.getText()?.text)
                        clipHint = null
                        if (target != null) onOpen(target) else context.toast(context.getString(R.string.coreui_browse_no_clipboard_link))
                    },
                    onDismiss = {
                        hint.link?.let { dismissedClip = it }
                        hint.stamp?.let { dismissedStamp = it }
                        clipHint = null
                    },
                )
            }
        }
        Spacer(Modifier.height(30.dp))
        BookmarkGrid(
            items = bookmarks,
            onOpen = { onOpen(it.url) },
            onAdd = { onAdd(clipHint?.link) },
            onMenu = onMenu,
            // 排序写入走应用级作用域：拖完立刻点开网页也不会中断写入
            onReorder = { list, movedId -> container.appScope.launch { container.bookmarks.reorder(list, movedId) } },
            favicons = container.favicons,
        )
        Spacer(Modifier.height(bottomReserve))
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun WebPane(
    controller: BrowserController,
    state: BrowserState,
    container: AppContainer,
    bottomReserve: Dp,
    processBadge: Int,
    onOpenProcess: () -> Unit,
    onAddBookmark: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val tabs by controller.tabs.collectAsStateWithLifecycle()
    val activeTabId by controller.activeTabId.collectAsStateWithLifecycle()
    val webSearchEngine by container.settings.searchEngine.collectAsStateWithLifecycle(
        initialValue = com.bx.xiutanmu.core.settings.SearchEngine.BING,
    )
    var showAddressDialog by remember { mutableStateOf(false) }
    var showTabsDialog by remember { mutableStateOf(false) }
    var dismissDouyinShareBar by remember(state.url) { mutableStateOf(false) }
    var channelBWorks by remember { mutableStateOf<List<com.bx.xiutanmu.core.resolver.AuthorWorkItem>?>(null) }
    var revisitHint by remember(state.url) { mutableStateOf<com.bx.xiutanmu.core.storage.WebRevisitHint?>(null) }
    var dismissRevisitHint by remember(state.url) { mutableStateOf(false) }
    var pendingSaveWebSource by remember { mutableStateOf<com.bx.xiutanmu.core.storage.DetectedSource?>(null) }
    var pendingSavePayload by remember { mutableStateOf<Array<String>?>(null) }
    var pendingMergeBook by remember { mutableStateOf<com.bx.xiutanmu.core.storage.BookIdentity?>(null) }
    var pendingMergePayload by remember { mutableStateOf<Array<String>?>(null) }
    var saveReceipt by remember { mutableStateOf<com.bx.xiutanmu.core.storage.BrowserSaveResult?>(null) }
    var previewSavedRecord by remember { mutableStateOf<com.bx.xiutanmu.core.database.DownloadEntity?>(null) }
    var previewSavedText by remember { mutableStateOf("") }
    var savingArticle by remember { mutableStateOf(false) }
    val webScope = androidx.compose.runtime.rememberCoroutineScope()
    var text by remember { mutableStateOf("") }
    var findQuery by remember { mutableStateOf("") }
    val loading = state.progress in 0..99
    val currentHost = hostOf(state.url).ifEmpty { null }
    val isDouyinUserPage = state.url.contains("iesdouyin.com/share/user/", ignoreCase = true)
    val isDouyinSharePage = state.url.contains("iesdouyin.com/share/", ignoreCase = true)
    val latestState by androidx.compose.runtime.rememberUpdatedState(state)
    val liveChapterEvent by com.bx.xiutanmu.core.storage.BrowserSaveBridge.chapterCountUpdates.collectAsStateWithLifecycle()
    var autoAppendUiTick by remember { mutableStateOf(0) }
    var lastAutoAttemptUrl by remember { mutableStateOf("") }
    val currentBookIdentity = remember(state.url, state.title) {
        if (state.url.startsWith("http://", true) || state.url.startsWith("https://", true)) {
            com.bx.xiutanmu.core.storage.BrowserSaveBridge.detectBookIdentity(state.url, state.title, "")
        } else {
            null
        }
    }
    val activeHostAutoBook = remember(state.url, autoAppendUiTick) {
        if (state.url.startsWith("http://", true) || state.url.startsWith("https://", true)) {
            com.bx.xiutanmu.core.storage.BrowserSaveBridge.getActiveAutoAppendBookForHost(context, state.url)
        } else {
            null
        }
    }
    val activeAutoBookKey = currentBookIdentity?.bookKey ?: activeHostAutoBook?.first
    val currentBookAutoAppend = remember(activeAutoBookKey, activeHostAutoBook, autoAppendUiTick) {
        (currentBookIdentity?.let {
            com.bx.xiutanmu.core.storage.BrowserSaveBridge.isAutoAppendEnabled(context, it.bookKey)
        } == true) || activeHostAutoBook != null
    }

    LaunchedEffect(state.url, state.title, liveChapterEvent?.updatedAtMs) {
        val url = state.url
        if (url.startsWith("http://", true) || url.startsWith("https://", true)) {
            revisitHint = com.bx.xiutanmu.core.storage.BrowserSaveBridge.inspectRevisit(
                rawUrl = url,
                dao = container.database.downloadDao(),
                knowledgeDao = container.database.mediaKnowledgeDao(),
                pageTitle = state.title,
            )
        } else {
            revisitHint = null
        }
    }

    // 第 1 档：全站无关「边读边收」静默追加器（1500ms 防抖 + AutoAppend 日志 + 按站保活不熄火）
    val silentAppender = remember(container, controller) {
        com.bx.xiutanmu.core.storage.SilentChapterAutoAppender(
            scope = webScope,
            minBodyChars = com.bx.xiutanmu.core.storage.BrowserSaveBridge.MIN_AUTO_APPEND_CHARS,
            settleDelayMs = 1500L,
            isAutoAppendEnabled = { key ->
                com.bx.xiutanmu.core.storage.BrowserSaveBridge.isAutoAppendEnabled(context, key) ||
                    com.bx.xiutanmu.core.storage.BrowserSaveBridge.getActiveAutoAppendBookForHost(context, latestState.url) != null
            },
            hasBodyFingerprint = { _, fp ->
                val curUrl = latestState.url.trim()
                val curTitle = latestState.title
                val detected = com.bx.xiutanmu.core.storage.BrowserSaveBridge.detectBookIdentity(curUrl, curTitle, "")
                val hostActive = com.bx.xiutanmu.core.storage.BrowserSaveBridge.getActiveAutoAppendBookForHost(context, curUrl)
                val bookTitle = detected?.bookTitle ?: hostActive?.second.orEmpty()
                if (bookTitle.isBlank()) false
                else com.bx.xiutanmu.core.storage.BrowserSaveBridge.hasBookBodyFingerprint(
                    context = context,
                    sourceUrl = curUrl,
                    bookTitle = bookTitle,
                    urlPrefix = detected?.urlPrefix.orEmpty(),
                    bodyFingerprint = fp,
                    downloadDao = container.database.downloadDao(),
                    knowledgeDao = container.database.mediaKnowledgeDao(),
                )
            },
            appendChapter = { snap ->
                com.bx.xiutanmu.core.storage.BrowserSaveBridge.appendChapterSnapshotSilently(
                    context = context,
                    snapshot = snap,
                    pageTitle = latestState.title,
                    readProgressPercent = 0,
                    downloadDao = container.database.downloadDao(),
                    smartFolders = container.smartFolders,
                    knowledgeDao = container.database.mediaKnowledgeDao(),
                    isEnglish = com.bx.xiutanmu.core.ai.AiLocale.isEnglish(),
                    triggerSource = snap.triggerSource,
                )
            },
            onSilentCountUpdated = { newCount ->
                val curUrl = latestState.url.trim()
                revisitHint = revisitHint?.copy(bookChapterCount = newCount, currentPageOffline = true)
                    ?: com.bx.xiutanmu.core.storage.WebRevisitHint(
                        sourceKey = com.bx.xiutanmu.core.storage.BrowserSaveBridge.normalizeWebSourceKey(curUrl),
                        hostLabel = com.bx.xiutanmu.core.storage.BrowserSaveBridge.extractNormalizedHost(curUrl).orEmpty(),
                        savedCountForHost = 1,
                        currentPageOffline = true,
                        lastReadPercent = 0,
                        latestRecordId = null,
                        bookChapterCount = newCount,
                    )
            },
        )
    }
    androidx.compose.runtime.DisposableEffect(silentAppender) {
        onDispose { silentAppender.cancel() }
    }

    fun triggerSilentChapterCheck(targetUrl: String, contentKey: String = targetUrl, source: String = "url") {
        if (savingArticle) return
        silentAppender.onActiveContentChanged(contentKey = contentKey) {
            val extracted = kotlinx.coroutines.suspendCancellableCoroutine<Array<String>> { cont ->
                controller.extractArticleForSave { pageTitle, headingH1, pageBody, pct ->
                    if (cont.isActive) cont.resumeWith(Result.success(arrayOf(pageTitle, headingH1, pageBody, pct.toString())))
                }
            }
            val liveUrl = latestState.url.trim().ifBlank { targetUrl }
            val pageTitle = extracted[0]
            val headingH1 = extracted[1]
            val pageBody = extracted[2]
            val detected = com.bx.xiutanmu.core.storage.BrowserSaveBridge.detectBookIdentity(
                rawUrl = liveUrl,
                pageTitle = pageTitle,
                headingH1 = headingH1,
                bodyText = pageBody,
            )
            val hostActive = com.bx.xiutanmu.core.storage.BrowserSaveBridge.getActiveAutoAppendBookForHost(context, liveUrl)
            val bookKey = detected?.bookKey ?: hostActive?.first ?: return@onActiveContentChanged null
            val bookTitle = detected?.bookTitle ?: hostActive?.second.orEmpty()
            val chapterTitle = detected?.chapterTitle
                ?: com.bx.xiutanmu.core.storage.BrowserSaveBridge.resolveChapterTitle(pageTitle, headingH1, pageBody, bookTitle)
            val cleanedBody = com.bx.xiutanmu.core.storage.MarkdownAutoFormatter.stripDuplicateLeadingTitle(
                chapterTitle,
                com.bx.xiutanmu.core.storage.MarkdownAutoFormatter.cleanBodyParagraphs(pageBody),
            )
            com.bx.xiutanmu.core.storage.ChapterSnapshot(
                url = liveUrl,
                bookKey = bookKey,
                chapterTitle = chapterTitle,
                bodyText = pageBody,
                bodyFingerprint = com.bx.xiutanmu.core.storage.MarkdownAutoFormatter.bodyFingerprint(cleanedBody),
                triggerSource = source,
            )
        }
    }

    // 1. 监听独立章节 URL 变化与页面就绪/SPA 导航（source = "url"）
    LaunchedEffect(state.url, state.progress >= 90, state.spaChangeSeq, currentBookAutoAppend) {
        val url = state.url.trim()
        if (!currentBookAutoAppend) return@LaunchedEffect
        if (!(url.startsWith("http://", true) || url.startsWith("https://", true))) return@LaunchedEffect
        if (state.progress < 90) return@LaunchedEffect
        val key = "$url#${state.spaChangeSeq}"
        if (key == lastAutoAttemptUrl || savingArticle) return@LaunchedEffect
        lastAutoAttemptUrl = key
        triggerSilentChapterCheck(url, contentKey = url, source = "url")
    }

    // 2. 全站通用监听器（仅在 signature 实际变化时触发正文提取，避免倒计时/动画导致 MutationObserver 无效空转）
    LaunchedEffect(currentBookAutoAppend, activeAutoBookKey) {
        if (!currentBookAutoAppend) return@LaunchedEffect
        var lastSig = ""
        while (true) {
            kotlinx.coroutines.delay(900L)
            val url = latestState.url.trim()
            if (!(url.startsWith("http://", true) || url.startsWith("https://", true))) continue
            val rawTick = kotlinx.coroutines.suspendCancellableCoroutine<String> { cont ->
                controller.pollUniversalChapterObserver { s ->
                    if (cont.isActive) cont.resumeWith(Result.success(s))
                }
            }
            val tick = com.bx.xiutanmu.core.storage.BrowserSaveBridge.parseUniversalObserverTick(rawTick) ?: continue
            if (com.bx.xiutanmu.core.storage.BrowserSaveBridge.shouldTriggerSpaAutoAppend(lastSig, tick.signature, true)) {
                lastSig = tick.signature
                triggerSilentChapterCheck(url, contentKey = tick.signature, source = tick.source)
            }
        }
    }

    fun executeWebArticleSave(
        pageTitle: String,
        headingH1: String,
        body: String,
        pct: Int,
        overwriteDuplicate: Boolean = false,
        mergeBookDecision: Boolean? = null,
    ) {
        if (savingArticle) return
        savingArticle = true
        val isEn = com.bx.xiutanmu.core.ai.AiLocale.isEnglish()
        val targetUrl = state.url
        // 第 2 档：单页/主动收存接入 OneTapBackgroundSaver，后台异步排版归位，不锁浏览并轻提示「收好了」
        com.bx.xiutanmu.core.storage.OneTapBackgroundSaver(
            ioScope = container.appScope,
            extractFormatAndSave = {
                val res = com.bx.xiutanmu.core.storage.BrowserSaveBridge.saveWebArticle(
                    context = context,
                    sourceUrl = targetUrl,
                    title = pageTitle,
                    headingH1 = headingH1,
                    bodyText = body,
                    readProgressPercent = pct,
                    downloadDao = container.database.downloadDao(),
                    smartFolders = container.smartFolders,
                    isEnglish = isEn,
                    knowledgeDao = container.database.mediaKnowledgeDao(),
                    overwriteDuplicate = overwriteDuplicate,
                    mergeBookDecision = mergeBookDecision,
                )
                kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                    savingArticle = false
                    if (res.needsMergeConfirm && res.mergeCandidateBook != null) {
                        pendingMergePayload = arrayOf(pageTitle, headingH1, body, pct.toString())
                        pendingMergeBook = res.mergeCandidateBook
                    } else {
                        saveReceipt = res
                        if (res.ok) {
                            revisitHint = com.bx.xiutanmu.core.storage.BrowserSaveBridge.inspectRevisit(
                                rawUrl = targetUrl,
                                dao = container.database.downloadDao(),
                                knowledgeDao = container.database.mediaKnowledgeDao(),
                                pageTitle = pageTitle,
                            )
                        }
                    }
                }
                when {
                    res.needsMergeConfirm -> com.bx.xiutanmu.core.storage.OneTapBackgroundSaver.SaveOutcome.Duplicate("")
                    res.ok -> com.bx.xiutanmu.core.storage.OneTapBackgroundSaver.SaveOutcome.Saved(res.record?.fileName.orEmpty())
                    res.isDuplicate -> com.bx.xiutanmu.core.storage.OneTapBackgroundSaver.SaveOutcome.Duplicate(res.message)
                    else -> com.bx.xiutanmu.core.storage.OneTapBackgroundSaver.SaveOutcome.Failed(res.message)
                }
            },
            onQuietToast = { msg ->
                if (msg.isNotBlank()) {
                    webScope.launch(kotlinx.coroutines.Dispatchers.Main) { context.toast(msg) }
                }
            },
        ).saveAndKeepBrowsing(
            savedShortLabel = if (isEn) "Saved" else "收好了",
            fallbackError = if (isEn) "Couldn't save right now, try again later" else "这一页暂时没存下来，稍后再试试",
        )
    }

    fun triggerSaveCurrentWebPage(overwriteDuplicate: Boolean = false) {
        controller.extractArticleForSave { pageTitle, headingH1, pageBody, pct ->
            webScope.launch {
                val detected = com.bx.xiutanmu.core.storage.BrowserSaveBridge.detectWebSource(state.url)
                val hasSaf = container.smartFolders.getActiveSafTreeUri() != null
                val existingRule = container.smartFolders.getRule(detected.sourceKey)
                if (!overwriteDuplicate && hasSaf && existingRule == null) {
                    pendingSavePayload = arrayOf(pageTitle, headingH1, pageBody, pct.toString())
                    pendingSaveWebSource = detected
                } else {
                    executeWebArticleSave(pageTitle, headingH1, pageBody, pct, overwriteDuplicate)
                }
            }
        }
    }

    LaunchedEffect(state.findActive) {
        if (!state.findActive) findQuery = ""
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().height(58.dp).padding(horizontal = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            CircleIconButton(R.drawable.ic_back, stringResource(R.string.coreui_cd_back)) {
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
                        showAddressDialog = true
                    }
                    .padding(horizontal = 16.dp),
                contentAlignment = Alignment.CenterStart,
            ) {
                Text(
                    currentHost ?: state.url,
                    color = p.ink,
                    fontSize = 14.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            Spacer(Modifier.width(4.dp))
            val isNormalTopWebPage = state.url.startsWith("http://", ignoreCase = true) ||
                state.url.startsWith("https://", ignoreCase = true)
            if (isNormalTopWebPage) {
                Box(
                    Modifier
                        .height(30.dp)
                        .xiuSurface(p, RoundedCornerShape(15.dp), elevation = 1.dp)
                        .clickable(enabled = !savingArticle) { triggerSaveCurrentWebPage() }
                        .padding(horizontal = 9.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(
                            if (savingArticle) R.string.coreui_browse_saving_short else R.string.coreui_browse_save_short,
                        ),
                        color = p.ink,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                        softWrap = false,
                    )
                }
                Spacer(Modifier.width(4.dp))
            }
            Box(
                Modifier
                    .height(30.dp)
                    .xiuSurface(p, RoundedCornerShape(15.dp), elevation = 1.dp)
                    .clickable {
                        val nowDesktop = controller.toggleDesktopUaAndReload()
                        context.toast(context.getString(if (nowDesktop) R.string.coreui_browse_ua_desktop_toast else R.string.coreui_browse_ua_mobile_toast))
                    }
                    .padding(horizontal = 8.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    stringResource(if (state.desktopUa) R.string.coreui_browse_ua_desktop else R.string.coreui_browse_ua_mobile),
                    color = p.ink,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }
        if (state.findActive) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                BasicTextField(
                    value = findQuery,
                    onValueChange = {
                        findQuery = it
                        controller.findInPage(it)
                    },
                    singleLine = true,
                    textStyle = TextStyle(color = p.ink, fontSize = 14.sp),
                    cursorBrush = SolidColor(p.ink),
                    modifier = Modifier
                        .weight(1f)
                        .height(36.dp)
                        .xiuSurface(p, RoundedCornerShape(18.dp), elevation = 2.dp)
                        .padding(horizontal = 12.dp, vertical = 8.dp),
                    decorationBox = { inner ->
                        if (findQuery.isEmpty()) Text(stringResource(R.string.coreui_browse_find_in_page), color = p.inkSecondary, fontSize = 13.sp)
                        inner()
                    },
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    if (state.findMatches > 0) "${state.findIndex + 1}/${state.findMatches}" else "0/0",
                    color = p.inkSecondary,
                    fontSize = 12.sp,
                )
                PillButton(stringResource(R.string.coreui_browse_find_prev)) { controller.findNext(false) }
                PillButton(stringResource(R.string.coreui_browse_find_next)) { controller.findNext(true) }
                CircleIconButton(R.drawable.ic_close, stringResource(R.string.coreui_browse_find_close), size = 32.dp, iconSize = 14.dp) {
                    findQuery = ""
                    controller.setFindActive(false)
                }
            }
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
        // 无痕会话窗口安全保护：设置 FLAG_SECURE 防止截图/录屏与最近任务预览泄露，退出时恢复
        androidx.compose.runtime.DisposableEffect(state.incognito) {
            val activity = context as? android.app.Activity
            if (state.incognito && activity != null) {
                activity.window?.addFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                    runCatching { activity.setRecentsScreenshotEnabled(false) }
                }
            }
            onDispose {
                if (state.incognito && activity != null) {
                    activity.window?.clearFlags(android.view.WindowManager.LayoutParams.FLAG_SECURE)
                    if (android.os.Build.VERSION.SDK_INT >= android.os.Build.VERSION_CODES.TIRAMISU) {
                        runCatching { activity.setRecentsScreenshotEnabled(true) }
                    }
                }
            }
        }
        if (state.incognito) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .xiuSurface(p, RoundedCornerShape(12.dp), elevation = 1.dp)
                    .padding(start = 12.dp, end = 6.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = stringResource(R.string.coreui_browse_incognito_banner),
                    color = p.inkSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                Spacer(Modifier.width(8.dp))
                PillButton(stringResource(R.string.coreui_browse_incognito_exit), textOnly = true) {
                    controller.setIncognitoSession(false)
                    context.toast(context.getString(R.string.coreui_browse_incognito_cleared_toast))
                }
            }
        }
        // 重访微提示：实时合并 chapterCountUpdates 广播，确保落盘后顶部胶囊立即显示最新「已收 X 章」
        val activeRevisit = revisitHint
        val liveChapterCountForPage = remember(activeRevisit, liveChapterEvent, currentBookIdentity?.bookKey) {
            val base = activeRevisit?.bookChapterCount ?: 0
            val ev = liveChapterEvent
            val matches = ev != null && (
                (currentBookIdentity != null && ev.bookKey == currentBookIdentity.bookKey) ||
                    (activeRevisit != null && ev.sourceKey == activeRevisit.sourceKey)
                )
            if (matches) maxOf(base, ev!!.chapterCount) else base
        }
        if (activeRevisit != null && !dismissRevisitHint) {
            val parts = buildList {
                if (liveChapterCountForPage > 0) {
                    add(stringResource(R.string.coreui_book_chapters_count, liveChapterCountForPage))
                } else {
                    add(stringResource(R.string.coreui_browse_revisit_saved_count, activeRevisit.savedCountForHost))
                }
                if (activeRevisit.currentPageOffline) {
                    add(stringResource(R.string.coreui_browse_revisit_offline))
                }
                if (activeRevisit.lastReadPercent > 0) {
                    add(stringResource(R.string.coreui_browse_revisit_progress, activeRevisit.lastReadPercent))
                }
            }
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .xiuSurface(p, RoundedCornerShape(12.dp), elevation = 1.dp)
                    .padding(start = 12.dp, end = 4.dp, top = 4.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = parts.joinToString(" · "),
                    color = p.inkSecondary,
                    fontSize = 11.5.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (activeAutoBookKey != null) {
                    Spacer(Modifier.width(4.dp))
                    PillButton(
                        text = stringResource(
                            if (currentBookAutoAppend) R.string.coreui_browse_auto_append_on else R.string.coreui_browse_auto_append_off,
                        ),
                        filled = currentBookAutoAppend,
                    ) {
                        val next = !currentBookAutoAppend
                        val normHost = com.bx.xiutanmu.core.storage.BrowserSaveBridge.extractNormalizedHost(state.url).orEmpty()
                        val bTitle = currentBookIdentity?.bookTitle ?: activeHostAutoBook?.second.orEmpty()
                        com.bx.xiutanmu.core.storage.BrowserSaveBridge.setAutoAppendEnabled(
                            context = context,
                            bookKey = activeAutoBookKey,
                            enabled = next,
                            host = normHost,
                            bookTitle = bTitle,
                        )
                        autoAppendUiTick++
                        context.toast(
                            context.getString(
                                if (next) R.string.coreui_browse_auto_append_enabled_toast else R.string.coreui_browse_auto_append_disabled_toast,
                            ),
                        )
                    }
                }
                CircleIconButton(R.drawable.ic_close, stringResource(R.string.coreui_browse_dismiss_tip), size = 28.dp, iconSize = 12.dp) {
                    dismissRevisitHint = true
                }
            }
        }
        // 浏览器存入回执条（家人语气 + 可撤销 / 失败人话说明）
        val activeReceipt = saveReceipt
        if (activeReceipt != null) {
            Row(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .xiuSurface(p, RoundedCornerShape(12.dp), elevation = 2.dp)
                    .padding(start = 12.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = activeReceipt.message,
                    color = p.ink,
                    fontSize = 12.sp,
                    lineHeight = 16.sp,
                    modifier = Modifier.weight(1f),
                )
                if (activeReceipt.ok && activeReceipt.isAutoAppended && activeReceipt.mergeCandidateBook != null) {
                    Spacer(Modifier.width(6.dp))
                    PillButton(stringResource(R.string.coreui_browse_auto_append_turn_off)) {
                        com.bx.xiutanmu.core.storage.BrowserSaveBridge.setAutoAppendEnabled(
                            context = context,
                            bookKey = activeReceipt.mergeCandidateBook.bookKey,
                            enabled = false,
                            host = com.bx.xiutanmu.core.storage.BrowserSaveBridge.extractNormalizedHost(state.url).orEmpty(),
                        )
                        autoAppendUiTick++
                        saveReceipt = null
                        context.toast(context.getString(R.string.coreui_browse_auto_append_disabled_toast))
                    }
                } else if (activeReceipt.ok) {
                    val receiptBook = activeReceipt.mergeCandidateBook
                    if (receiptBook != null && !com.bx.xiutanmu.core.storage.BrowserSaveBridge.isAutoAppendEnabled(context, receiptBook.bookKey)) {
                        Spacer(Modifier.width(6.dp))
                        PillButton(stringResource(R.string.coreui_browse_auto_append_short)) {
                            com.bx.xiutanmu.core.storage.BrowserSaveBridge.setAutoAppendEnabled(
                                context = context,
                                bookKey = receiptBook.bookKey,
                                enabled = true,
                                host = com.bx.xiutanmu.core.storage.BrowserSaveBridge.extractNormalizedHost(state.url).orEmpty(),
                                bookTitle = receiptBook.bookTitle,
                            )
                            autoAppendUiTick++
                            context.toast(context.getString(R.string.coreui_browse_auto_append_enabled_toast))
                        }
                    }
                    if (activeReceipt.canUndo) {
                        Spacer(Modifier.width(4.dp))
                        PillButton(stringResource(R.string.coreui_browse_save_undo)) {
                            val toUndo = activeReceipt
                            saveReceipt = null
                            webScope.launch {
                                com.bx.xiutanmu.core.storage.BrowserSaveBridge.undoSavedArticle(
                                    result = toUndo,
                                    downloadDao = container.database.downloadDao(),
                                    smartFolders = container.smartFolders,
                                )
                                context.toast(context.getString(R.string.coreui_browse_save_undone))
                                revisitHint = com.bx.xiutanmu.core.storage.BrowserSaveBridge.inspectRevisit(
                                    rawUrl = state.url,
                                    dao = container.database.downloadDao(),
                                )
                            }
                        }
                    }
                } else if (activeReceipt.isDuplicate && activeReceipt.record != null) {
                    Spacer(Modifier.width(6.dp))
                    PillButton(stringResource(R.string.coreui_browse_save_view)) {
                        val existing = activeReceipt.record
                        saveReceipt = null
                        webScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                            val cached = container.database.mediaKnowledgeDao().getByDownloadId(existing.id)?.transcript.orEmpty()
                            val textOut = cached.ifBlank {
                                runCatching {
                                    val u = android.net.Uri.parse(existing.contentUri.orEmpty())
                                    val inp = if (u.scheme.equals("file", true)) {
                                        u.path?.let { java.io.File(it).takeIf { f -> f.exists() }?.inputStream() }
                                    } else {
                                        context.contentResolver.openInputStream(u)
                                    }
                                    inp?.bufferedReader(Charsets.UTF_8)?.use { it.readText() }.orEmpty()
                                }.getOrDefault("")
                            }
                            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Main) {
                                previewSavedText = textOut
                                previewSavedRecord = existing
                            }
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                    PillButton(stringResource(R.string.coreui_browse_save_update), filled = true) {
                        saveReceipt = null
                        triggerSaveCurrentWebPage(overwriteDuplicate = true)
                    }
                } else if (!activeReceipt.ok) {
                    Spacer(Modifier.width(6.dp))
                    PillButton(stringResource(R.string.coreui_browse_save_retry)) {
                        saveReceipt = null
                        triggerSaveCurrentWebPage()
                    }
                }
                CircleIconButton(R.drawable.ic_close, stringResource(R.string.coreui_browse_dismiss_tip), size = 28.dp, iconSize = 12.dp) {
                    saveReceipt = null
                }
            }
        }
        if (isDouyinSharePage && !dismissDouyinShareBar) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 12.dp, vertical = 4.dp)
                    .xiuSurface(p, RoundedCornerShape(14.dp), elevation = 2.dp)
                    .padding(start = 12.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        stringResource(if (isDouyinUserPage) R.string.coreui_browse_douyin_profile else R.string.coreui_browse_douyin_single),
                        color = p.ink,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    PillButton(stringResource(R.string.coreui_browse_douyin_web)) {
                        controller.setDesktopUaForHost("douyin.com", true)
                        val target = AuthorFeedFetcher.normalizeAuthorUrl(state.url)
                            .takeIf { it.contains("douyin.com", true) && !it.contains("iesdouyin.com", true) }
                            ?: "https://www.douyin.com/"
                        controller.load(target)
                    }
                    CircleIconButton(R.drawable.ic_close, stringResource(R.string.coreui_browse_dismiss_tip), size = 30.dp, iconSize = 14.dp) {
                        dismissDouyinShareBar = true
                    }
                }
                Text(
                    stringResource(R.string.coreui_browse_douyin_tip),
                    color = p.inkSecondary,
                    fontSize = 10.sp,
                    lineHeight = 14.sp,
                    modifier = Modifier.padding(end = 8.dp),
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

    pendingSaveWebSource?.let { src ->
        com.bx.xiutanmu.ui.common.SmartFolderAskSourceSheet(
            source = src,
            remainingCount = 1,
            onSelect = { strategy ->
                val payload = pendingSavePayload
                pendingSaveWebSource = null
                pendingSavePayload = null
                webScope.launch {
                    container.smartFolders.saveRule(
                        source = src,
                        strategy = strategy,
                        isEnglish = com.bx.xiutanmu.core.ai.AiLocale.isEnglish(),
                    )
                    if (payload != null && payload.size >= 4) {
                        executeWebArticleSave(payload[0], payload[1], payload[2], payload[3].toIntOrNull() ?: 0)
                    }
                }
            },
            onDismiss = {
                pendingSaveWebSource = null
                pendingSavePayload = null
            },
        )
    }

    pendingMergeBook?.let { book ->
        var enableAutoAppendOnMerge by remember(book.bookKey) { mutableStateOf(false) }
        XiuBottomSheet(
            onDismiss = {
                pendingMergeBook = null
                pendingMergePayload = null
            },
            title = stringResource(R.string.coreui_browse_merge_book_title),
        ) {
            Text(
                text = stringResource(R.string.coreui_browse_merge_book_desc, book.bookTitle),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(10.dp))
            Row(
                Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(10.dp))
                    .background(p.surfaceMuted)
                    .clickable { enableAutoAppendOnMerge = !enableAutoAppendOnMerge }
                    .padding(horizontal = 12.dp, vertical = 9.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = if (enableAutoAppendOnMerge) "☑" else "☐",
                    color = p.ink,
                    fontSize = 14.sp,
                )
                Spacer(Modifier.width(8.dp))
                Text(
                    text = stringResource(R.string.coreui_browse_merge_auto_append_opt),
                    color = p.ink,
                    fontSize = 13.sp,
                    modifier = Modifier.weight(1f),
                )
            }
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    text = stringResource(R.string.coreui_browse_merge_separate),
                    modifier = Modifier.weight(1f),
                ) {
                    val payload = pendingMergePayload
                    pendingMergeBook = null
                    pendingMergePayload = null
                    if (payload != null && payload.size >= 4) {
                        executeWebArticleSave(payload[0], payload[1], payload[2], payload[3].toIntOrNull() ?: 0, mergeBookDecision = false)
                    }
                }
                PillButton(
                    text = stringResource(R.string.coreui_browse_merge_confirm),
                    filled = true,
                    modifier = Modifier.weight(1.2f),
                ) {
                    val payload = pendingMergePayload
                    if (enableAutoAppendOnMerge) {
                        com.bx.xiutanmu.core.storage.BrowserSaveBridge.setAutoAppendEnabled(
                            context = context,
                            bookKey = book.bookKey,
                            enabled = true,
                            host = com.bx.xiutanmu.core.storage.BrowserSaveBridge.extractNormalizedHost(state.url).orEmpty(),
                            bookTitle = book.bookTitle,
                        )
                        autoAppendUiTick++
                    }
                    pendingMergeBook = null
                    pendingMergePayload = null
                    if (payload != null && payload.size >= 4) {
                        executeWebArticleSave(payload[0], payload[1], payload[2], payload[3].toIntOrNull() ?: 0, mergeBookDecision = true)
                    }
                }
            }
        }
    }

    previewSavedRecord?.let { rec ->
        XiuBottomSheet(onDismiss = { previewSavedRecord = null }, title = rec.fileName.removeSuffix(".md")) {
            androidx.compose.foundation.text.selection.SelectionContainer {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .heightIn(max = 400.dp)
                        .verticalScroll(rememberScrollState()),
                ) {
                    Text(
                        previewSavedText.ifBlank { stringResource(R.string.fin_lib_empty_body) },
                        color = p.ink,
                        fontSize = 13.5.sp,
                        lineHeight = 21.sp,
                    )
                }
            }
            Spacer(Modifier.height(12.dp))
            PillButton(stringResource(R.string.fin_close), filled = true, modifier = Modifier.fillMaxWidth()) {
                previewSavedRecord = null
            }
        }
    }

    var confirmClearCookieHost by remember { mutableStateOf<String?>(null) }

    if (showAddressDialog) {
        var addrField by remember(showAddressDialog) {
            mutableStateOf(TextFieldValue(text, selection = TextRange(0, text.length)))
        }
        val submitAddress: () -> Unit = {
            LinkResolver.resolveInput(addrField.text, webSearchEngine.template)?.let {
                text = addrField.text
                showAddressDialog = false
                controller.load(it)
            }
        }
        XiuBottomSheet(onDismiss = { showAddressDialog = false }, title = stringResource(R.string.browse_address_sheet_title)) {
            // 1. 单行紧凑圆角输入框：点开默认全选，右侧内嵌「× 一键清空」与「复制」小图标
            Row(
                Modifier
                    .fillMaxWidth()
                    .height(46.dp)
                    .xiuSurface(p, RoundedCornerShape(14.dp), elevation = 0.dp)
                    .padding(start = 14.dp, end = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f), contentAlignment = Alignment.CenterStart) {
                    if (addrField.text.isEmpty()) {
                        Text(
                            stringResource(R.string.browse_address_placeholder),
                            color = p.inkMuted,
                            fontSize = 13.5.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    BasicTextField(
                        value = addrField,
                        onValueChange = {
                            addrField = it
                            text = it.text
                        },
                        singleLine = true,
                        textStyle = TextStyle(color = p.ink, fontSize = 13.5.sp),
                        cursorBrush = SolidColor(p.ink),
                        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Uri, imeAction = ImeAction.Go),
                        keyboardActions = KeyboardActions(onGo = { submitAddress() }),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                if (addrField.text.isNotEmpty()) {
                    CircleIconButton(R.drawable.ic_close, stringResource(R.string.coreui_browse_clear_url), size = 30.dp, iconSize = 14.dp, tint = p.inkMuted) {
                        addrField = TextFieldValue("")
                        text = ""
                    }
                    CircleIconButton(R.drawable.ic_copy, stringResource(R.string.coreui_browse_copy_url), size = 30.dp, iconSize = 15.dp, tint = p.inkSecondary) {
                        clipboard.setText(AnnotatedString(addrField.text))
                        context.toast(context.getString(R.string.coreui_toast_link_copied))
                    }
                }
            }

            Spacer(Modifier.height(12.dp))

            // 2. 主动作行（严格一行等高对齐：回首页 · 粘贴并前往 · 前往）
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(
                    text = stringResource(R.string.browse_home),
                    modifier = Modifier.weight(1f),
                ) {
                    showAddressDialog = false
                    controller.close()
                }
                PillButton(
                    text = stringResource(R.string.browse_paste_go),
                    modifier = Modifier.weight(1.25f),
                ) {
                    val clip = clipboard.getText()?.text
                    val target = LinkResolver.resolveInput(clip.orEmpty(), webSearchEngine.template)
                    if (target == null) {
                        context.toast(context.getString(R.string.coreui_browse_clipboard_empty))
                    } else {
                        showAddressDialog = false
                        controller.load(target)
                    }
                }
                PillButton(
                    text = stringResource(R.string.browse_go),
                    filled = true,
                    modifier = Modifier.weight(0.9f),
                ) {
                    submitAddress()
                }
            }

            Spacer(Modifier.height(14.dp))

            // 3. 常用操作：1 行 4 格等宽圆角图标磁贴（上图标 + 下 2-4 字短文案，零参差换行）
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AddressActionTile(
                    icon = R.drawable.ic_grid,
                    label = stringResource(R.string.coreui_browse_tile_tabs, state.tabCount),
                    modifier = Modifier.weight(1f),
                ) {
                    showAddressDialog = false
                    showTabsDialog = true
                }
                AddressActionTile(
                    icon = if (loading) R.drawable.ic_close else R.drawable.ic_refresh,
                    label = stringResource(if (loading) R.string.coreui_browse_tile_stop else R.string.coreui_browse_tile_refresh),
                    modifier = Modifier.weight(1f),
                ) {
                    showAddressDialog = false
                    if (loading) controller.stopLoading() else controller.reload()
                }
                AddressActionTile(
                    icon = R.drawable.ic_book,
                    label = stringResource(R.string.coreui_browse_tile_bookmark),
                    modifier = Modifier.weight(1f),
                ) {
                    showAddressDialog = false
                    onAddBookmark()
                }
                AddressActionTile(
                    icon = R.drawable.ic_search,
                    label = stringResource(R.string.coreui_browse_find_in_page),
                    modifier = Modifier.weight(1f),
                ) {
                    showAddressDialog = false
                    controller.setFindActive(true)
                }
            }

            // 4. 分隔线下方收底：低频与敏感操作（轻量列表项）
            val isNormalWebPage = state.url.startsWith("http://", ignoreCase = true) || state.url.startsWith("https://", ignoreCase = true)
            if (isNormalWebPage || currentHost != null) {
                Spacer(Modifier.height(12.dp))
                Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.glassBorder))
                Spacer(Modifier.height(6.dp))
                if (isNormalWebPage) {
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showAddressDialog = false
                                triggerSaveCurrentWebPage()
                            }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        XiuIcon(R.drawable.ic_article, size = 18.dp, tint = p.inkSecondary, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            stringResource(R.string.coreui_browse_save_article),
                            color = p.ink,
                            fontSize = 13.5.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        XiuIcon(R.drawable.ic_arrow_right, size = 14.dp, tint = p.inkMuted, contentDescription = null)
                    }
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showAddressDialog = false
                                controller.extractVisibleWorks { list ->
                                    if (list.isEmpty()) context.toast(context.getString(R.string.coreui_browse_no_visible_works))
                                    else channelBWorks = list
                                }
                            }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        XiuIcon(R.drawable.ic_stream, size = 18.dp, tint = p.inkSecondary, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            stringResource(R.string.coreui_browse_extract_works),
                            color = p.ink,
                            fontSize = 13.5.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        XiuIcon(R.drawable.ic_arrow_right, size = 14.dp, tint = p.inkMuted, contentDescription = null)
                    }
                }
                if (currentHost != null) {
                    val dangerColor = if (p.isDark) Color(0xFFE07A7A) else Color(0xFFB83A3A)
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .clickable {
                                showAddressDialog = false
                                confirmClearCookieHost = currentHost
                            }
                            .padding(horizontal = 8.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        XiuIcon(R.drawable.ic_trash, size = 17.dp, tint = dangerColor, contentDescription = null)
                        Spacer(Modifier.width(10.dp))
                        Text(
                            stringResource(R.string.coreui_browse_clear_site_cookie),
                            color = dangerColor,
                            fontSize = 13.5.sp,
                            modifier = Modifier.weight(1f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            currentHost,
                            color = p.inkMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }
    }

    confirmClearCookieHost?.let { host ->
        XiuBottomSheet(onDismiss = { confirmClearCookieHost = null }, title = stringResource(R.string.coreui_browse_clear_cookie_title)) {
            Text(
                stringResource(R.string.coreui_browse_clear_cookie_desc, host),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.coreui_action_cancel), modifier = Modifier.weight(1f)) { confirmClearCookieHost = null }
                PillButton(stringResource(R.string.coreui_browse_confirm_clear), filled = true, modifier = Modifier.weight(1f)) {
                    val ok = controller.clearCookiesForHost(host)
                    confirmClearCookieHost = null
                    context.toast(if (ok) context.getString(R.string.coreui_browse_cookie_cleared, host) else context.getString(R.string.coreui_browse_no_cookie))
                }
            }
        }
    }

    if (showTabsDialog) {
        XiuBottomSheet(onDismiss = { showTabsDialog = false }, title = stringResource(R.string.browse_tabs, tabs.size)) {
            tabs.forEach { t ->
                val mark = if (t.id == activeTabId) "● " else ""
                val inc = if (t.incognito) "${stringResource(R.string.coreui_browse_incognito_tag)} " else ""
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        "$mark$inc${t.title}",
                        color = p.ink,
                        fontSize = 14.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f).clickable {
                            showTabsDialog = false
                            controller.switchTab(t.id)
                        }.padding(vertical = 10.dp),
                    )
                    CircleIconButton(R.drawable.ic_close, stringResource(R.string.coreui_browse_close_tab), size = 32.dp, iconSize = 14.dp) {
                        controller.closeTab(t.id)
                    }
                }
            }
            Spacer(Modifier.height(10.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton(stringResource(R.string.coreui_browse_new_tab), filled = true) {
                    showTabsDialog = false
                    controller.newTab(incognito = false)
                }
                PillButton(stringResource(R.string.coreui_browse_new_incognito)) {
                    showTabsDialog = false
                    controller.newTab(incognito = true)
                }
            }
        }
    }

    // 通道 B：从当前 WebView DOM 提取的可见作品列表（共用可勾选批量下载弹窗）
    channelBWorks?.let { list ->
        BatchWorksDialog(
            title = stringResource(R.string.coreui_browse_visible_works_title, list.size),
            items = list,
            http = container.http,
            referer = state.url,
            onDismiss = { channelBWorks = null },
            onOpenItem = { w ->
                channelBWorks = null
                controller.load(w.url)
            },
            onDownloadSelected = { chosen ->
                channelBWorks = null
                context.toast(context.getString(R.string.coreui_browse_works_queuing, chosen.size))
                val ua = controller.currentUserAgent()
                container.appScope.launch(kotlinx.coroutines.Dispatchers.IO) {
                    var okCount = 0
                    chosen.forEachIndexed { idx, w ->
                        if (idx > 0) delay(1_000L)
                        // 1. 优先尝试 yt-dlp（附带完整 Netscape Cookies、WebView UA 与 Referer）
                        val direct = YtDlpBridge.resolveDirectMedia(context, w.url, audioOnly = false).getOrNull()
                        if (direct != null) {
                            val fileName = TitleCleaner.toFileName(w.title.ifBlank { direct.title }, "mp4", "${w.id}.mp4")
                            val ref = if (w.url.contains("douyin.com", true)) "https://www.douyin.com/" else w.url
                            val headers = container.webHeaders.forUrl(direct.directUrl, ref).toMutableMap().apply {
                                put("User-Agent", ua)
                            }
                            container.downloads.enqueue(
                                DownloadRequest(
                                    url = direct.directUrl,
                                    fileName = fileName,
                                    mimeType = direct.mimeType,
                                    kind = MediaKind.VIDEO,
                                    referer = ref,
                                    coverUrl = w.coverUrl ?: direct.coverUrl,
                                    headers = headers,
                                ),
                            )
                            okCount++
                        } else {
                            // 2. 自动队列化 WebView 会话兜底（复用已登录抖音 Cookie 与 Referer，每条最多等待 10s）
                            val fallback = controller.resolvePlayableStreamInSession(w.url, timeoutMs = 10_000L)
                            if (fallback != null) {
                                val (streamUrl, streamCover) = fallback
                                val isHls = streamUrl.contains(".m3u8", ignoreCase = true)
                                val fileName = TitleCleaner.toFileName(
                                    w.title,
                                    if (isHls) "m3u8" else "mp4",
                                    "${w.id}.mp4",
                                )
                                val ref = if (w.url.contains("douyin.com", true)) "https://www.douyin.com/" else w.url
                                val headers = container.webHeaders.forUrl(streamUrl, ref).toMutableMap().apply {
                                    put("User-Agent", ua)
                                }
                                container.downloads.enqueue(
                                    DownloadRequest(
                                        url = streamUrl,
                                        fileName = fileName,
                                        mimeType = if (isHls) "application/vnd.apple.mpegurl" else "video/mp4",
                                        kind = MediaKind.VIDEO,
                                        referer = ref,
                                        coverUrl = w.coverUrl ?: streamCover,
                                        headers = headers,
                                    ),
                                )
                                okCount++
                            }
                        }
                    }
                    context.toastOnMain(
                        if (okCount > 0) context.getString(R.string.coreui_browse_works_queued, okCount, chosen.size)
                        else context.getString(R.string.coreui_browse_works_none_found),
                    )
                }
            },
        )
    }
}

/** 浏览器「地址」面板 1 行 4 格等宽圆角图标磁贴（上图标 + 下短文案，绝不换行） */
@Composable
private fun AddressActionTile(
    icon: Int,
    label: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    Column(
        modifier = modifier
            .height(62.dp)
            .xiuSurface(p, RoundedCornerShape(14.dp), elevation = 0.dp)
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick)
            .padding(horizontal = 4.dp, vertical = 8.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center,
    ) {
        XiuIcon(res = icon, size = 19.dp, tint = p.ink, contentDescription = label)
        Spacer(Modifier.height(5.dp))
        Text(
            text = label,
            color = p.inkSecondary,
            fontSize = 11.sp,
            maxLines = 1,
            softWrap = false,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

/** 浏览首页右上角定制播放/媒体入口图标（icon_video_save.png，有可存媒体/任务时亮小冰蓝圆点） */
@Composable
private fun BrowseGlassMediaButton(
    hasDot: Boolean,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    val accentBlue = Color(0xFF60B6FF)
    Box(
        modifier = Modifier
            .size(34.dp)
            .clip(RoundedCornerShape(10.dp))
            .background(if (p.isDark) Color(0xFF1F2735).copy(alpha = 0.78f) else Color.Transparent)
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        androidx.compose.foundation.Image(
            painter = androidx.compose.ui.res.painterResource(R.drawable.icon_video_save),
            contentDescription = stringResource(R.string.sniff_title),
            modifier = Modifier.size(28.dp),
            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
        )
        if (hasDot) {
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 3.dp, end = 3.dp)
                    .size(7.dp)
                    .clip(androidx.compose.foundation.shape.CircleShape)
                    .background(accentBlue),
            )
        }
    }
}
