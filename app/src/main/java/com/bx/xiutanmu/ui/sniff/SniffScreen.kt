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
    val scope = rememberCoroutineScope()

    fun resolveWithYtDlp(media: SniffedMedia, audioOnly: Boolean) {
        if (ytdlpBusy) return
        ytdlpBusy = true
        context.toast(if (audioOnly) "正在用 yt-dlp 解析纯音频..." else "正在用 yt-dlp 解析视频...")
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
                    context.toastOnMain("已解析并加入下载队列：$fileName")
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
                context.toast("已开始下载，可在「库」查看进度")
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
            Spacer(Modifier.width(8.dp))
            Text("${items.size}", color = p.inkSecondary, fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            CircleIconButton(R.drawable.ic_refresh, "重新扫描", enabled = browser.active) {
                controller.rescan(force = true)
                context.toast("已重新扫描页面")
            }
            CircleIconButton(R.drawable.ic_close, "清空", enabled = items.isNotEmpty()) {
                container.sniffer.clear()
            }
        }
        Text(
            if (browser.active) hostOf(page).ifEmpty { "当前网页" } else "尚未打开网页",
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
                    Image(
                        painter = painterResource(
                            if (p.isDark) R.drawable.empty_obsidian_prism else R.drawable.empty_chalk_prism,
                        ),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.size(104.dp).clip(RoundedCornerShape(24.dp)),
                    )
                    Spacer(Modifier.height(14.dp))
                    Text(
                        when (bucket) {
                            SniffBucket.VIDEO -> stringResource(R.string.media_detect_empty)
                            SniffBucket.AUDIO -> "当前页面暂未识别到音频直链\n（音频不受 60 秒时长限制）。"
                            SniffBucket.OTHER_OR_SHORT -> "暂无短片段、分片或其他文件。"
                        },
                        color = p.inkSecondary,
                        fontSize = 13.sp,
                        lineHeight = 20.sp,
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
                                onCopy = {
                                    clipboard.setText(AnnotatedString(m.url))
                                    context.toast("已复制链接")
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
                                            context.toast("已复制链接")
                                        },
                                    )
                                }
                            }
                        }
                        if (encryptedDups.isNotEmpty()) {
                            item(key = "enc_fold_header") {
                                FoldBar(
                                    label = "同源加密重复流 (${encryptedDups.size})",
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
                                            context.toast("已复制链接")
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
                                    context.toast("已复制链接")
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
                                    context.toast("已复制链接")
                                },
                            )
                        }
                    }
                }
            }
        }
    }

    variantTarget?.let { media ->
        XiuBottomSheet(onDismiss = { variantTarget = null }, title = "选择清晰度") {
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
        XiuBottomSheet(onDismiss = { ytdlpTarget = null }, title = "yt-dlp 解析") {
            Text(
                "选择要解析并入库的媒体格式（YouTube 公开视频/音频）",
                color = p.inkSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(10.dp))
            SheetAction("下载视频（最优 MP4）") {
                ytdlpTarget = null
                storageGate { notifyGate { SiftkeepHaptics.confirm(view); resolveWithYtDlp(media, audioOnly = false) } }
            }
            SheetAction("仅下载纯音频（最优 M4A）") {
                ytdlpTarget = null
                storageGate { notifyGate { SiftkeepHaptics.confirm(view); resolveWithYtDlp(media, audioOnly = true) } }
            }
            SheetAction(stringResource(R.string.action_cancel), secondary = true, onClick = { ytdlpTarget = null })
        }
    }

    externalWarnTarget?.let { media ->
        XiuBottomSheet(onDismiss = { externalWarnTarget = null }, title = "用外部播放器打开") {
            Text(
                "此站点校验请求头，外部播放器可能无法直接播放，建议用内置预览或下载后播放。",
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton("仍尝试外部打开", textOnly = true) {
                    externalWarnTarget = null
                    ExternalShare.openLinkWith(
                        context,
                        media.url,
                        media.mimeType,
                        container.webHeaders.forUrl(media.url, media.pageUrl),
                    )
                }
                PillButton("内置播放", filled = true) {
                    externalWarnTarget = null
                    previewInApp(media)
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
        SniffBucket.VIDEO to if (videoCount > 0) "视频 $videoCount" else "视频",
        SniffBucket.AUDIO to if (audioCount > 0) "音频 $audioCount" else "音频",
        SniffBucket.OTHER_OR_SHORT to if (otherCount > 0) "短片段 $otherCount" else "短片段",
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
    FoldBar("短于 60 秒的视频 ($count)", expanded, onToggle)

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
            if (expanded) "收起" else "展开",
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
    val segLabel = media.segmentCount?.takeIf { it > 0 }?.let { "${it}分片" }
    val meta = listOfNotNull(
        media.resolution ?: media.kind.label,
        durationLabel,
        segLabel,
        ext.takeIf { it.isNotEmpty() && !media.isHls },
        formatBytes(media.sizeBytes).takeIf { media.sizeBytes != null },
        hostOf(media.url).takeIf { it.isNotEmpty() },
    ).joinToString(" · ")

    val notice = when {
        media.source == "ytdlp" -> "用 yt-dlp 解析（可选视频 MP4 或纯音频 M4A）"
        media.isEncrypted -> "含加密标记，不支持下载"
        media.isLive -> "直播流不支持离线合并，可复制或外部分享"
        media.isSegmentFallback -> "分片兜底条目：单个分片无法完整播放，建议播放完整视频后重新扫描"
        media.kind == MediaKind.STREAM && !media.isHls -> "流媒体清单：本版本不做分片合并，可分享到外部工具"
        ExternalShare.requiresHeadersForPlayback(media.url, media.pageUrl) -> "此站需带请求头播放，建议下载后在「库」里打开"
        media.variants.size > 1 -> "包含 ${media.variants.size} 个清晰度，点击下载选择画质"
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
                    media.source == "ytdlp" -> "yt-dlp 解析"
                    media.isLive -> "录制直播"
                    media.isHls && media.canDownload -> "下载合并"
                    else -> "下载"
                },
                filled = !media.isSegmentFallback,
                enabled = media.canDownload,
                icon = R.drawable.ic_download,
                onClick = onDownload,
            )
            if (onPreview != null && !media.isSegmentFallback && !media.isEncrypted) {
                Spacer(Modifier.width(6.dp))
                PillButton("预览", icon = R.drawable.ic_play, onClick = onPreview)
            }
            Spacer(Modifier.weight(1f))
            CircleIconButton(R.drawable.ic_share, "分享链接", size = 38.dp, iconSize = 18.dp, filledBackground = true, onClick = onShare)
            Spacer(Modifier.width(8.dp))
            CircleIconButton(R.drawable.ic_open_external, "用外部应用打开", size = 38.dp, iconSize = 18.dp, filledBackground = true, onClick = onOpenExternal)
            Spacer(Modifier.width(8.dp))
            CircleIconButton(R.drawable.ic_copy, "复制链接", size = 38.dp, iconSize = 18.dp, filledBackground = true, onClick = onCopy)
        }
    }
}
