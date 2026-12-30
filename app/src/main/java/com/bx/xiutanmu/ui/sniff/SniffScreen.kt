package com.bx.xiutanmu.ui.sniff

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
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
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.core.download.DownloadRequest
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.core.resolver.YtDlpBridge
import com.bx.xiutanmu.core.sniffer.M3u8Variant
import com.bx.xiutanmu.core.sniffer.MediaKind
import com.bx.xiutanmu.core.sniffer.SniffBucket
import com.bx.xiutanmu.core.sniffer.SniffBuckets
import com.bx.xiutanmu.core.sniffer.SniffedMedia
import com.bx.xiutanmu.core.sniffer.TitleCleaner
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.RemoteCoverImage
import com.bx.xiutanmu.ui.common.SheetAction
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.formatBytes
import com.bx.xiutanmu.ui.common.formatDuration
import com.bx.xiutanmu.ui.common.hostOf
import com.bx.xiutanmu.ui.common.rememberNotificationGate
import com.bx.xiutanmu.ui.common.rememberStorageGate
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.common.toastOnMain
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import com.bx.xiutanmu.core.ai.ContentOnlySummaryEngine
import com.bx.xiutanmu.core.ai.ContentOnlySummaryResult
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient

/**
 * 「嗅探」Tab：三段切换（视频 | 音频 | 其他/短片段(N)）。
 *
 * - `<60s` 视频在「视频」页默认折叠不删，也可在「其他/短片段」中查看；
 * - 音频自动绕过 60s 规则，全部展示在「音频」页；
 * - 分片兜底条目降透明灰显警示；
 * - Master `.m3u8` 多清晰度支持弹窗选择画质后下载合并。
 */
@Composable
fun SniffScreen(
    container: AppContainer,
    controller: BrowserController,
    bottomReserve: Dp,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val clipboard = LocalClipboardManager.current
    val items by container.sniffer.items.collectAsStateWithLifecycle()
    val page by container.sniffer.pageUrl.collectAsStateWithLifecycle()
    val browser by controller.state.collectAsStateWithLifecycle()
    val storageGate = rememberStorageGate()
    val notifyGate = rememberNotificationGate()

    var bucket by rememberSaveable { mutableStateOf(SniffBucket.VIDEO) }
    var expandShortVideos by rememberSaveable { mutableStateOf(false) }
    var expandEncryptedDups by rememberSaveable { mutableStateOf(false) }
    var variantTarget by remember { mutableStateOf<SniffedMedia?>(null) }
    var ytdlpTarget by remember { mutableStateOf<SniffedMedia?>(null) }
    var ytdlpBusy by remember { mutableStateOf(false) }
    var externalWarnTarget by remember { mutableStateOf<SniffedMedia?>(null) }
    var contentOnlyTarget by remember { mutableStateOf<SniffedMedia?>(null) }
    var contentOnlyJob by remember { mutableStateOf<Job?>(null) }
    var contentOnlyStatus by remember { mutableStateOf("") }
    var contentOnlyResult by remember { mutableStateOf<ContentOnlySummaryResult?>(null) }
    var contentOnlyError by remember { mutableStateOf<String?>(null) }
    val scope = rememberCoroutineScope()

    fun dismissContentOnly() {
        contentOnlyJob?.cancel()
        contentOnlyJob = null
        contentOnlyTarget = null
        contentOnlyResult = null
        contentOnlyError = null
        contentOnlyStatus = ""
    }

    fun startContentOnly(media: SniffedMedia) {
        contentOnlyJob?.cancel()
        contentOnlyTarget = media
        contentOnlyResult = null
        contentOnlyError = null
        contentOnlyStatus = context.getString(R.string.coreui_media_content_only_loading)
        val headers = container.webHeaders.forUrl(media.url, media.pageUrl)
        contentOnlyJob = scope.launch {
            val res = ContentOnlySummaryEngine.extractContentOnly(
                context = context,
                container = container,
                sourceUrl = media.url,
                titleHint = media.fileName,
                pageUrl = media.pageUrl,
                isAudioDirect = media.kind == MediaKind.AUDIO || media.mimeType.startsWith("audio/"),
                headers = headers,
                onProgress = { msg -> contentOnlyStatus = msg },
            )
            res.fold(
                onSuccess = { out -> contentOnlyResult = out },
                onFailure = { err ->
                    contentOnlyError = ErrorFormatter.toUserMessage(err)
                },
            )
        }
    }

    fun resolveWithYtDlp(media: SniffedMedia, audioOnly: Boolean) {
        if (ytdlpBusy) return
        ytdlpBusy = true
        context.toast(context.getString(if (audioOnly) R.string.coreui_media_ytdlp_resolving_audio else R.string.coreui_media_ytdlp_resolving_video))
        scope.launch(Dispatchers.IO) {
            val res = YtDlpBridge.resolveDirectMedia(context, media.url, audioOnly = audioOnly)
            ytdlpBusy = false
            res.fold(
                onSuccess = { direct ->
                    val ext = if (direct.isAudio) "m4a" else "mp4"
                    val fileName = TitleCleaner.toFileName(direct.title, ext, "youtube.$ext")
                    container.downloads.enqueue(
                        DownloadRequest(
                            url = direct.directUrl,
                            fileName = fileName,
                            mimeType = direct.mimeType,
                            kind = if (direct.isAudio) MediaKind.AUDIO else MediaKind.VIDEO,
                            referer = media.url,
                            coverUrl = direct.coverUrl ?: media.coverUrl,
                            headers = container.webHeaders.forUrl(direct.directUrl, media.url),
                        ),
                    )
                    context.toastOnMain(context.getString(R.string.coreui_media_ytdlp_queued, fileName))
                },
                onFailure = { err ->
                    context.toastOnMain(ErrorFormatter.toUserMessage(err))
                },
            )
        }
    }

    fun previewInApp(m: SniffedMedia) {
        // 若当前页存在分离的视频轨 + 音频轨，自动配对双轨同步预览，避免纯音频黑屏或无声
        val isAudioItem = m.kind == MediaKind.AUDIO || m.mimeType.startsWith("audio/")
        val companionAudio = if (!isAudioItem) {
            container.sniffer.findCompanionTrack(m.pageUrl, needAudio = true, excludeUrl = m.url)
        } else {
            null
        }
        val headers = LinkedHashMap<String, String>(container.webHeaders.forUrl(m.url, m.pageUrl))
        runCatching { android.webkit.CookieManager.getInstance().getCookie(m.url) }.getOrNull()
            ?.takeIf { it.isNotBlank() }
            ?.let { headers["Cookie"] = it }
        container.player.openRemoteStream(
            url = m.url,
            title = m.fileName,
            mimeType = m.mimeType,
            headers = headers,
            coverUrl = m.coverUrl,
            companionAudioUrl = companionAudio?.url,
        )
    }

    LaunchedEffect(Unit) { controller.rescan(force = false) }

    val mainVideos = remember(items) { SniffBuckets.mainVideos(items) }
    val encryptedDups = remember(items) { SniffBuckets.encryptedDuplicates(items) }
    val shortVideos = remember(items) { SniffBuckets.shortVideos(items) }
    val audios = remember(items) { SniffBuckets.audios(items) }
    val others = remember(items) { SniffBuckets.othersAndShort(items) }

    fun startDownload(media: SniffedMedia, variant: M3u8Variant? = null) {
        val targetUrl = variant?.url ?: media.url
        val name = if (variant != null) {
            val base = media.fileName.substringBeforeLast('.', media.fileName)
            "${base}_${variant.label}.ts"
        } else {
            media.fileName
        }
        storageGate {
            notifyGate {
                SiftkeepHaptics.confirm(view)
                container.downloads.enqueue(
                    DownloadRequest(
                        url = targetUrl,
                        fileName = name,
                        mimeType = media.mimeType,
                        kind = if (media.isHls) MediaKind.VIDEO else media.kind,
                        referer = media.pageUrl,
                        isHls = media.isHls,
                        coverUrl = media.coverUrl,
                        headers = container.webHeaders.forUrl(targetUrl, media.pageUrl),
                    ),
                )
                context.toast(context.getString(R.string.coreui_media_download_started))
            }
        }
    }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                stringResource(R.string.sniff_title),
                color = p.ink,
                fontSize = 26.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = (-0.4).sp,
            )
            Spacer(Modifier.weight(1f))
            CircleIconButton(R.drawable.ic_refresh, stringResource(R.string.coreui_media_cd_rescan), enabled = browser.active) {
                controller.rescan(force = true)
                context.toast(context.getString(R.string.coreui_media_rescanned_toast))
            }
            if (items.isNotEmpty()) {
                CircleIconButton(R.drawable.ic_trash, stringResource(R.string.coreui_cd_clear)) {
                    container.sniffer.clear()
                }
            }
        }
        Text(
            if (browser.active) hostOf(page).ifEmpty { stringResource(R.string.coreui_media_current_page) } else stringResource(R.string.coreui_media_no_page),
            color = p.inkSecondary,
            fontSize = 12.sp,
            modifier = Modifier.padding(horizontal = 24.dp),
        )

        Spacer(Modifier.height(14.dp))
        SniffSegmentBar(
            selected = bucket,
            videoCount = mainVideos.size,
            audioCount = audios.size,
            otherCount = others.size,
            onSelect = { bucket = it },
            modifier = Modifier.padding(horizontal = 20.dp),
        )

        val currentEmpty = when (bucket) {
            SniffBucket.VIDEO -> mainVideos.isEmpty() && shortVideos.isEmpty()
            SniffBucket.AUDIO -> audios.isEmpty()
            SniffBucket.OTHER_OR_SHORT -> others.isEmpty()
        }

        if (currentEmpty) {
            Box(Modifier.fillMaxSize().padding(horizontal = 32.dp).padding(bottom = bottomReserve), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    androidx.compose.foundation.Image(
                        painter = androidx.compose.ui.res.painterResource(R.drawable.mascot_play),
                        contentDescription = null,
                        modifier = Modifier.size(88.dp),
                        contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                    )
                    Spacer(Modifier.height(12.dp))
                    Text(
                        when (bucket) {
                            SniffBucket.VIDEO -> stringResource(R.string.media_detect_empty)
                            SniffBucket.AUDIO -> stringResource(R.string.coreui_media_empty_audio)
                            SniffBucket.OTHER_OR_SHORT -> stringResource(R.string.coreui_media_empty_other)
                        },
                        color = p.inkSecondary,
                        fontSize = 14.sp,
                        textAlign = TextAlign.Center,
                    )
                }
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = bottomReserve + 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                when (bucket) {
                    SniffBucket.VIDEO -> {
                        items(mainVideos, key = { it.url }) { m ->
                            SniffCard(
                                media = m,
                                http = container.http,
                                onDownload = {
                                    when {
                                        m.source == "ytdlp" -> ytdlpTarget = m
                                        m.variants.size > 1 -> variantTarget = m
                                        else -> startDownload(m)
                                    }
                                },
                                onShare = { ExternalShare.shareLink(context, m.url, m.fileName) },
                                onOpenExternal = { externalWarnTarget = m },
                                onPreview = if (m.source == "ytdlp") null else ({ previewInApp(m) }),
                                onContentOnly = if (m.isEncrypted || m.isLive || m.isSegmentFallback) null else ({ startContentOnly(m) }),
                                onCopy = {
                                    clipboard.setText(AnnotatedString(m.url))
                                    context.toast(context.getString(R.string.coreui_toast_link_copied))
                                },
                            )
                        }
                        if (shortVideos.isNotEmpty()) {
                            item(key = "short_fold_header") {
                                ShortVideoFoldBar(
                                    count = shortVideos.size,
                                    expanded = expandShortVideos,
                                    onToggle = { expandShortVideos = !expandShortVideos },
                                )
                            }
                            if (expandShortVideos) {
                                items(shortVideos, key = { "short_${it.url}" }) { m ->
                                    SniffCard(
                                        media = m,
                                        http = container.http,
                                        onDownload = {
                                            if (m.variants.size > 1) variantTarget = m else startDownload(m)
                                        },
                                        onShare = { ExternalShare.shareLink(context, m.url, m.fileName) },
                                        onOpenExternal = { externalWarnTarget = m },
                                        onPreview = { previewInApp(m) },
                                        onCopy = {
                                            clipboard.setText(AnnotatedString(m.url))
                                            context.toast(context.getString(R.string.coreui_toast_link_copied))
                                        },
                                    )
                                }
                            }
                        }
                        if (encryptedDups.isNotEmpty()) {
                            item(key = "enc_fold_header") {
                                FoldBar(
                                    label = stringResource(R.string.coreui_media_encrypted_dups, encryptedDups.size),
                                    expanded = expandEncryptedDups,
                                    onToggle = { expandEncryptedDups = !expandEncryptedDups },
                                )
                            }
                            if (expandEncryptedDups) {
                                items(encryptedDups, key = { "enc_${it.url}" }) { m ->
                                    SniffCard(
                                        media = m,
                                        http = container.http,
                                        onDownload = {},
                                        onShare = { ExternalShare.shareLink(context, m.url, m.fileName) },
                                        onOpenExternal = { externalWarnTarget = m },
                                        onPreview = { previewInApp(m) },
                                        onCopy = {
                                            clipboard.setText(AnnotatedString(m.url))
                                            context.toast(context.getString(R.string.coreui_toast_link_copied))
                                        },
                                    )
                                }
                            }
                        }
                    }

                    SniffBucket.AUDIO -> {
                        items(audios, key = { it.url }) { m ->
                            SniffCard(
                                media = m,
                                http = container.http,
                                onDownload = { startDownload(m) },
                                onShare = { ExternalShare.shareLink(context, m.url, m.fileName) },
                                onOpenExternal = { externalWarnTarget = m },
                                onPreview = { previewInApp(m) },
                                onCopy = {
                                    clipboard.setText(AnnotatedString(m.url))
                                    context.toast(context.getString(R.string.coreui_toast_link_copied))
                                },
                            )
                        }
                    }

                    SniffBucket.OTHER_OR_SHORT -> {
                        items(others, key = { it.url }) { m ->
                            SniffCard(
                                media = m,
                                http = container.http,
                                onDownload = {
                                    if (m.variants.size > 1) variantTarget = m else startDownload(m)
                                },
                                onShare = { ExternalShare.shareLink(context, m.url, m.fileName) },
                                onOpenExternal = { externalWarnTarget = m },
                                onPreview = { previewInApp(m) },
                                onCopy = {
                                    clipboard.setText(AnnotatedString(m.url))
                                    context.toast(context.getString(R.string.coreui_toast_link_copied))
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    variantTarget?.let { media ->
        XiuBottomSheet(onDismiss = { variantTarget = null }, title = stringResource(R.string.coreui_media_choose_quality)) {
            media.variants.forEach { v ->
                val detail = listOfNotNull(v.label, v.resolution?.takeIf { it != v.label }).joinToString(" · ")
                SheetAction(detail) {
                    variantTarget = null
                    startDownload(media, v)
                }
            }
            SheetAction(stringResource(R.string.action_cancel), secondary = true, onClick = { variantTarget = null })
        }
    }

    ytdlpTarget?.let { media ->
        XiuBottomSheet(onDismiss = { ytdlpTarget = null }, title = stringResource(R.string.coreui_media_ytdlp_title)) {
            Text(
                stringResource(R.string.coreui_media_ytdlp_desc),
                color = p.inkSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(10.dp))
            SheetAction(stringResource(R.string.coreui_media_ytdlp_video)) {
                ytdlpTarget = null
                storageGate { notifyGate { SiftkeepHaptics.confirm(view); resolveWithYtDlp(media, audioOnly = false) } }
            }
            SheetAction(stringResource(R.string.coreui_media_ytdlp_audio)) {
                ytdlpTarget = null
                storageGate { notifyGate { SiftkeepHaptics.confirm(view); resolveWithYtDlp(media, audioOnly = true) } }
            }
            SheetAction(stringResource(R.string.coreui_media_content_only_action)) {
                ytdlpTarget = null
                startContentOnly(media)
            }
            SheetAction(stringResource(R.string.action_cancel), secondary = true, onClick = { ytdlpTarget = null })
        }
    }

    externalWarnTarget?.let { media ->
        XiuBottomSheet(onDismiss = { externalWarnTarget = null }, title = stringResource(R.string.coreui_media_external_warn_title)) {
            Text(
                stringResource(R.string.coreui_media_external_warn_desc),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton(stringResource(R.string.coreui_media_external_try_anyway), textOnly = true) {
                    externalWarnTarget = null
                    ExternalShare.openLinkWith(
                        context,
                        media.url,
                        media.mimeType,
                        container.webHeaders.forUrl(media.url, media.pageUrl),
                    )
                }
                PillButton(stringResource(R.string.coreui_media_play_in_app), filled = true) {
                    externalWarnTarget = null
                    previewInApp(media)
                }
            }
        }
    }

    contentOnlyTarget?.let { media ->
        XiuBottomSheet(
            onDismiss = ::dismissContentOnly,
            title = stringResource(R.string.coreui_media_content_only_title),
        ) {
            Text(
                stringResource(R.string.coreui_media_content_only_hint),
                color = p.inkSecondary,
                fontSize = 12.sp,
                lineHeight = 17.sp,
            )
            Spacer(Modifier.height(10.dp))
            when {
                contentOnlyResult != null -> {
                    val out = contentOnlyResult!!
                    val fullText = buildString {
                        if (out.oneLiner.isNotBlank()) appendLine(out.oneLiner)
                        if (out.bullets.isNotEmpty()) {
                            appendLine()
                            out.bullets.forEach { appendLine("• $it") }
                        }
                        if (out.transcript.isNotBlank()) {
                            appendLine()
                            append(out.transcript)
                        }
                    }.trim()
                    Column(
                        Modifier
                            .fillMaxWidth()
                            .height(240.dp)
                            .verticalScroll(rememberScrollState())
                            .clip(RoundedCornerShape(14.dp))
                            .background(p.surfaceMuted)
                            .padding(12.dp),
                    ) {
                        Text(out.title, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Spacer(Modifier.height(6.dp))
                        Text(fullText, color = p.inkSecondary, fontSize = 12.5.sp, lineHeight = 19.sp)
                    }
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        PillButton(stringResource(R.string.aim_copy), textOnly = true) {
                            clipboard.setText(AnnotatedString(fullText))
                            context.toast(context.getString(R.string.coreui_media_content_only_copied))
                        }
                        PillButton(stringResource(R.string.coreui_media_content_only_save_note), filled = true) {
                            scope.launch(Dispatchers.IO) {
                                container.downloads.saveQuickNote(
                                    title = out.title,
                                    body = fullText,
                                    tag = context.getString(R.string.coreui_media_content_only_tag),
                                )
                                context.toastOnMain(context.getString(R.string.coreui_media_content_only_saved_note))
                            }
                            dismissContentOnly()
                        }
                    }
                }
                contentOnlyError != null -> {
                    Text(contentOnlyError!!, color = p.ink, fontSize = 13.sp, lineHeight = 19.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                        PillButton(stringResource(R.string.action_cancel), textOnly = true, onClick = ::dismissContentOnly)
                        PillButton(stringResource(R.string.coreui_browse_save_retry), filled = true) { startContentOnly(media) }
                    }
                }
                else -> {
                    Text(contentOnlyStatus, color = p.inkSecondary, fontSize = 13.sp, lineHeight = 19.sp)
                    Spacer(Modifier.height(12.dp))
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PillButton(stringResource(R.string.action_cancel), textOnly = true, onClick = ::dismissContentOnly)
                    }
                }
            }
        }
    }
}

/** 纯黑白灰三段胶囊切换：视频 | 音频 | 其他/短片段(N) */
@Composable
private fun SniffSegmentBar(
    selected: SniffBucket,
    videoCount: Int,
    audioCount: Int,
    otherCount: Int,
    onSelect: (SniffBucket) -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    val tabs = listOf(
        SniffBucket.VIDEO to if (videoCount > 0) stringResource(R.string.coreui_media_tab_video_count, videoCount) else stringResource(R.string.coreui_media_tab_video),
        SniffBucket.AUDIO to if (audioCount > 0) stringResource(R.string.coreui_media_tab_audio_count, audioCount) else stringResource(R.string.coreui_media_tab_audio),
        SniffBucket.OTHER_OR_SHORT to if (otherCount > 0) stringResource(R.string.coreui_media_tab_clips_count, otherCount) else stringResource(R.string.coreui_media_tab_clips),
    )
    Row(
        modifier = modifier
            .fillMaxWidth()
            .xiuSurface(p, CircleShape, elevation = 2.dp)
            .padding(4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        tabs.forEach { (bucket, label) ->
            val active = bucket == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(34.dp)
                    .clip(CircleShape)
                    .background(if (active) p.ink else p.surface)
                    .clickable { onSelect(bucket) },
                contentAlignment = Alignment.Center,
            ) {
                Text(
                    text = label,
                    color = if (active) p.onInk else p.inkSecondary,
                    fontSize = 12.sp,
                    fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** `<60s` 短视频折叠栏（默认折叠不删） */
@Composable
private fun ShortVideoFoldBar(count: Int, expanded: Boolean, onToggle: () -> Unit) =
    FoldBar(stringResource(R.string.coreui_media_short_videos, count), expanded, onToggle)

@Composable
private fun FoldBar(label: String, expanded: Boolean, onToggle: () -> Unit) {
    val p = Xiu.palette
    Row(
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(p.surface)
            .clickable(onClick = onToggle)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(
            label,
            color = p.inkSecondary,
            fontSize = 13.sp,
            modifier = Modifier.weight(1f),
        )
        Text(
            stringResource(if (expanded) R.string.coreui_action_collapse else R.string.coreui_action_expand),
            color = p.ink,
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
        )
    }
}

@Composable
private fun SniffCard(
    media: SniffedMedia,
    http: OkHttpClient,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onCopy: () -> Unit,
    onPreview: (() -> Unit)? = null,
    onContentOnly: (() -> Unit)? = null,
) {
    val p = Xiu.palette
    val icon = when (media.kind) {
        MediaKind.VIDEO -> R.drawable.ic_video
        MediaKind.AUDIO -> R.drawable.ic_audio
        MediaKind.STREAM, MediaKind.SEGMENT -> R.drawable.ic_stream
        MediaKind.IMAGE -> R.drawable.ic_image
        MediaKind.FILE -> R.drawable.ic_file
    }
    val ext = media.fileName.substringAfterLast('.', "").uppercase().take(5)
    val durationLabel = formatDuration(media.durationSeconds)
    val segLabel = media.segmentCount?.takeIf { it > 0 }?.let { stringResource(R.string.coreui_media_segments_count, it) }
    val meta = listOfNotNull(
        media.resolution ?: media.kind.label,
        durationLabel,
        segLabel,
        ext.takeIf { it.isNotEmpty() && !media.isHls },
        formatBytes(media.sizeBytes).takeIf { media.sizeBytes != null },
        hostOf(media.url).takeIf { it.isNotEmpty() },
    ).joinToString(" · ")

    val notice = when {
        media.source == "ytdlp" -> stringResource(R.string.coreui_media_notice_ytdlp)
        media.isEncrypted -> stringResource(R.string.coreui_media_notice_encrypted)
        media.isLive -> stringResource(R.string.coreui_media_notice_live)
        media.isSegmentFallback -> stringResource(R.string.coreui_media_notice_segment)
        media.kind == MediaKind.STREAM && !media.isHls -> stringResource(R.string.coreui_media_notice_stream)
        ExternalShare.requiresHeadersForPlayback(media.url, media.pageUrl) -> stringResource(R.string.coreui_media_notice_headers)
        media.variants.size > 1 -> stringResource(R.string.coreui_media_notice_variants, media.variants.size)
        else -> null
    }

    Column(
        Modifier
            .fillMaxWidth()
            .alpha(if (media.isSegmentFallback) 0.55f else 1f)
            .xiuSurface(p, RoundedCornerShape(20.dp), elevation = if (media.isSegmentFallback) 1.dp else 4.dp)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            RemoteCoverImage(
                url = if (media.isSegmentFallback) null else media.coverUrl,
                referer = media.pageUrl ?: media.url,
                http = http,
                modifier = Modifier.size(44.dp),
                cornerRadius = 12.dp,
            ) {
                XiuIcon(icon, size = 20.dp, tint = if (media.isSegmentFallback) p.inkSecondary else p.ink)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (media.isLive) {
                        Text(
                            "LIVE",
                            color = p.onInk,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier
                                .padding(end = 6.dp)
                                .background(p.ink, RoundedCornerShape(4.dp))
                                .padding(horizontal = 5.dp, vertical = 1.dp),
                        )
                    }
                    Text(
                        media.fileName,
                        color = p.ink,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Spacer(Modifier.height(2.dp))
                Text(meta, color = p.inkSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (notice != null) {
            Text(
                notice,
                color = p.inkSecondary,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton(
                text = when {
                    media.source == "ytdlp" -> stringResource(R.string.coreui_media_ytdlp_title)
                    media.isLive -> stringResource(R.string.coreui_media_btn_record_live)
                    media.isHls && media.canDownload -> stringResource(R.string.coreui_media_btn_download_merge)
                    else -> stringResource(R.string.coreui_media_btn_download)
                },
                filled = !media.isSegmentFallback,
                enabled = media.canDownload,
                icon = R.drawable.ic_download,
                onClick = onDownload,
            )
            if (onPreview != null && !media.isSegmentFallback && !media.isEncrypted) {
                Spacer(Modifier.width(6.dp))
                PillButton(stringResource(R.string.coreui_media_btn_preview), icon = R.drawable.ic_play, onClick = onPreview)
            }
            if (onContentOnly != null) {
                Spacer(Modifier.width(6.dp))
                PillButton(stringResource(R.string.coreui_media_content_only_short), onClick = onContentOnly)
            }
            Spacer(Modifier.weight(1f))
            CircleIconButton(R.drawable.ic_share, stringResource(R.string.coreui_cd_share_link), size = 38.dp, iconSize = 18.dp, filledBackground = true, onClick = onShare)
            Spacer(Modifier.width(8.dp))
            CircleIconButton(R.drawable.ic_open_external, stringResource(R.string.coreui_cd_open_external), size = 38.dp, iconSize = 18.dp, filledBackground = true, onClick = onOpenExternal)
            Spacer(Modifier.width(8.dp))
            CircleIconButton(R.drawable.ic_copy, stringResource(R.string.coreui_cd_copy_link), size = 38.dp, iconSize = 18.dp, filledBackground = true, onClick = onCopy)
        }
    }
}
