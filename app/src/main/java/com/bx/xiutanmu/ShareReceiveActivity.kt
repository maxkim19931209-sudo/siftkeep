package com.bx.xiutanmu

import android.content.Intent
import android.os.Bundle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.appcompat.app.AppCompatActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.core.diagnostics.ErrorFormatter
import com.bx.xiutanmu.core.download.DownloadRequest
import com.bx.xiutanmu.core.resolver.AuthorFeedFetcher
import com.bx.xiutanmu.core.resolver.YtDlpBridge
import com.bx.xiutanmu.core.resolver.YtDlpDirectMedia
import com.bx.xiutanmu.core.settings.ThemeMode
import com.bx.xiutanmu.core.sniffer.MediaKind
import com.bx.xiutanmu.core.sniffer.TitleCleaner
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.RemoteCoverImage
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.SkeletonBox
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.hostOf
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.XiutanmuTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 系统分享面板（Share Sheet）透明半屏入口：
 * 接收来自 B站 / 抖音 / YouTube 等 App 的 `ACTION_SEND (text/plain)`，
 * 自动剥离中文口令提取纯 URL，在半屏 `ModalBottomSheet` 展示真封面/标题与视频/纯音频切换，
 * 点击「收进库」静默后台入队并关闭，不打断原 App 全屏上下文。
 */
class ShareReceiveActivity : AppCompatActivity() {

    private val container get() = (application as XiutanmuApp).container

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)

        val action = intent?.action
        val mime = intent?.type.orEmpty()
        val mediaUris = mutableListOf<android.net.Uri>()
        val isSupportedFileMime = mime.startsWith("audio/", true) ||
            mime.startsWith("video/", true) ||
            mime.equals("application/pdf", true) ||
            mime.equals("application/vnd.openxmlformats-officedocument.wordprocessingml.document", true) ||
            mime.equals("application/vnd.openxmlformats-officedocument.spreadsheetml.sheet", true) ||
            mime.equals("text/csv", true) ||
            mime.equals("text/comma-separated-values", true)
        if (isSupportedFileMime) {
            if (action == Intent.ACTION_SEND) {
                @Suppress("DEPRECATION")
                intent.getParcelableExtra<android.net.Uri>(Intent.EXTRA_STREAM)?.let { mediaUris += it }
            } else if (action == Intent.ACTION_SEND_MULTIPLE) {
                @Suppress("DEPRECATION")
                intent.getParcelableArrayListExtra<android.net.Uri>(Intent.EXTRA_STREAM)?.let { mediaUris += it }
            }
        }

        if (mediaUris.isNotEmpty()) {
            setContent {
                val themeMode by container.settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
                val dark = when (themeMode) {
                    ThemeMode.SYSTEM -> isSystemInDarkTheme()
                    ThemeMode.PAPER -> false
                    ThemeMode.DARKROOM -> true
                }
                XiutanmuTheme(darkTheme = dark) {
                    LocalMediaShareSheet(
                        container = container,
                        uris = mediaUris,
                        onOpenForDistill = { imported ->
                            val first = imported.firstOrNull()
                            if (first != null) {
                                val isDoc = first.kind == "DOCUMENT" ||
                                    first.fileName.endsWith(".pdf", true) ||
                                    first.fileName.endsWith(".docx", true) ||
                                    first.fileName.endsWith(".xlsx", true) ||
                                    first.fileName.endsWith(".csv", true)
                                container.pendingAiPrompt.value = if (isDoc) {
                                    "请帮我读取并总结刚刚导入的本地文档「${first.fileName}」（item_id=${first.id}），调用 read_library_document 输出核心结论与要点。"
                                } else {
                                    "请帮我提取并整理我刚刚导入的本地媒体「${first.fileName}」（item_id=${first.id}），调用 extract_and_summarize_media 输出核心要点与可执行步骤。"
                                }
                            }
                            startActivity(
                                Intent(this, MainActivity::class.java).apply {
                                    flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                                },
                            )
                            finish()
                        },
                        onDismiss = { finish() },
                    )
                }
            }
            return
        }

        val sharedText = intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty().trim()
        val extractedUrl = AuthorFeedFetcher.cleanSharedUrl(sharedText)
        if (extractedUrl == null) {
            if (sharedText.isNotEmpty()) {
                setContent {
                    val themeMode by container.settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
                    val dark = when (themeMode) {
                        ThemeMode.SYSTEM -> isSystemInDarkTheme()
                        ThemeMode.PAPER -> false
                        ThemeMode.DARKROOM -> true
                    }
                    XiutanmuTheme(darkTheme = dark) {
                        PlainTextNoteShareSheet(
                            container = container,
                            rawText = sharedText,
                            onDismiss = { finish() },
                        )
                    }
                }
                return
            }
            toast("未识别到有效链接、文本或支持的文件")
            finish()
            return
        }

        setContent {
            val themeMode by container.settings.themeMode.collectAsStateWithLifecycle(initialValue = ThemeMode.SYSTEM)
            val dark = when (themeMode) {
                ThemeMode.SYSTEM -> isSystemInDarkTheme()
                ThemeMode.PAPER -> false
                ThemeMode.DARKROOM -> true
            }
            XiutanmuTheme(darkTheme = dark) {
                ShareReceiveSheet(
                    container = container,
                    rawUrl = extractedUrl,
                    onOpenInBrowser = { targetUrl ->
                        container.pendingLink.value = targetUrl
                        startActivity(
                            Intent(this, MainActivity::class.java).apply {
                                flags = Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP
                            },
                        )
                        finish()
                    },
                    onDismiss = { finish() },
                )
            }
        }
    }
}

@Composable
private fun LocalMediaShareSheet(
    container: AppContainer,
    uris: List<android.net.Uri>,
    onOpenForDistill: (List<com.bx.xiutanmu.core.database.DownloadEntity>) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Xiu.palette
    val scope = androidx.compose.runtime.rememberCoroutineScope()
    var importing by remember { mutableStateOf(true) }
    var unknownSources by remember { mutableStateOf<List<com.bx.xiutanmu.core.storage.DetectedSource>>(emptyList()) }
    var imported by remember { mutableStateOf<List<com.bx.xiutanmu.core.database.DownloadEntity>>(emptyList()) }

    LaunchedEffect(uris) {
        val unknown = container.smartFolders.findUnknownSources(uris, fromSystemShare = true)
        if (unknown.isNotEmpty()) {
            unknownSources = unknown
            importing = false
        } else {
            imported = container.downloads.importLocalMedia(uris, fromSystemShare = true)
            importing = false
        }
    }

    unknownSources.firstOrNull()?.let { nextSource ->
        com.bx.xiutanmu.ui.common.SmartFolderAskSourceSheet(
            source = nextSource,
            remainingCount = unknownSources.size,
            onSelect = { strategy ->
                val rest = unknownSources.drop(1)
                unknownSources = rest
                scope.launch {
                    container.smartFolders.saveRule(
                        source = nextSource,
                        strategy = strategy,
                        isEnglish = com.bx.xiutanmu.core.ai.AiLocale.isEnglish(),
                    )
                    if (rest.isEmpty()) {
                        importing = true
                        imported = container.downloads.importLocalMedia(uris, fromSystemShare = true)
                        importing = false
                    }
                }
            },
            onDismiss = onDismiss,
        )
        return
    }

    XiuBottomSheet(onDismiss = onDismiss, title = "已导入本地媒体") {
        if (importing) {
            Text("正在导入并读取时长与元数据…", color = p.inkSecondary, fontSize = 13.sp)
        } else if (imported.isEmpty()) {
            Text("未能读取分享的音视频文件，请稍后重试。", color = p.inkSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                PillButton("关闭", filled = true, onClick = onDismiss)
            }
        } else {
            Text(
                "已将 ${imported.size} 个本地文件存入「库」（流式复制到私有库，未扫描其他目录），是否立即 AI 整理？",
                color = p.ink,
                fontSize = 14.sp,
                lineHeight = 20.sp,
            )
            Spacer(Modifier.height(6.dp))
            Text(
                imported.joinToString("、") { it.fileName },
                color = p.inkSecondary,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Spacer(Modifier.height(16.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("稍后查看", modifier = Modifier.weight(1f), onClick = onDismiss)
                PillButton("立即 AI 整理", filled = true, modifier = Modifier.weight(1f)) {
                    onOpenForDistill(imported)
                }
            }
        }
    }
}

@Composable
private fun PlainTextNoteShareSheet(
    container: AppContainer,
    rawText: String,
    onDismiss: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    var saving by remember { mutableStateOf(false) }

    XiuBottomSheet(onDismiss = onDismiss, title = "保存为本地短笔记") {
        Text(
            rawText.take(240),
            color = p.inkSecondary,
            fontSize = 13.sp,
            lineHeight = 19.sp,
            maxLines = 6,
            overflow = TextOverflow.Ellipsis,
        )
        Spacer(Modifier.height(14.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            PillButton("取消", modifier = Modifier.weight(1f), onClick = onDismiss)
            PillButton(
                text = if (saving) "保存中…" else "存进库笔记",
                filled = true,
                enabled = !saving,
                modifier = Modifier.weight(1f),
            ) {
                if (saving) return@PillButton
                saving = true
                val title = rawText.lineSequence().firstOrNull { it.isNotBlank() }?.trim()?.take(24) ?: "分享摘录"
                container.appScope.launch(Dispatchers.IO) {
                    val saved = container.downloads.saveQuickNote(title = title, body = rawText, tag = "摘录")
                    runCatching {
                        com.bx.xiutanmu.core.database.LibraryFtsIndex.upsert(
                            container.database,
                            saved.id,
                            title,
                            "摘录",
                            rawText,
                        )
                    }
                    container.dailyEcho.recordActivity(
                        itemId = saved.id,
                        itemType = "note",
                        title = title,
                        action = "note_created",
                    )
                    withContext(Dispatchers.Main) {
                        context.toast("已存为库内短笔记")
                        onDismiss()
                    }
                }
            }
        }
    }
}

@Composable
private fun ShareReceiveSheet(
    container: AppContainer,
    rawUrl: String,
    onOpenInBrowser: (String) -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current

    var audioOnly by remember { mutableStateOf(false) }
    var retryTick by remember { mutableIntStateOf(0) }
    var loading by remember { mutableStateOf(true) }
    var finalUrl by remember { mutableStateOf(rawUrl) }
    var media by remember { mutableStateOf<YtDlpDirectMedia?>(null) }
    var errorMsg by remember { mutableStateOf<String?>(null) }

    LaunchedEffect(rawUrl, audioOnly, retryTick) {
        loading = true
        errorMsg = null
        media = null
        val resolved = withContext(Dispatchers.IO) {
            AuthorFeedFetcher.resolveShortUrlWithInfo(container.http, rawUrl)
        }
        val normalized = AuthorFeedFetcher.normalizeAuthorUrl(resolved.finalUrl)
        finalUrl = normalized
        val res = withContext(Dispatchers.IO) {
            YtDlpBridge.resolveDirectMedia(context, normalized, audioOnly = audioOnly)
        }
        res.fold(
            onSuccess = { m -> media = m },
            onFailure = { e -> errorMsg = ErrorFormatter.toUserMessage(e) },
        )
        loading = false
    }

    XiuBottomSheet(
        onDismiss = onDismiss,
        title = stringResource(R.string.share_sheet_title),
    ) {
        // 视频 / 纯音频二段切换
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(XiuRadius.Control))
                .background(p.surfaceMuted)
                .padding(3.dp),
        ) {
            listOf(false to R.string.share_sheet_video, true to R.string.share_sheet_audio).forEach { (isAudio, labelRes) ->
                val active = audioOnly == isAudio
                Box(
                    Modifier
                        .weight(1f)
                        .height(34.dp)
                        .clip(RoundedCornerShape(11.dp))
                        .background(if (active) p.surface else p.surfaceMuted)
                        .clickable {
                            if (!active) {
                                SiftkeepHaptics.tick(view)
                                audioOnly = isAudio
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        stringResource(labelRes),
                        color = if (active) p.ink else p.inkSecondary,
                        fontSize = 13.sp,
                        fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                    )
                }
            }
        }

        Spacer(Modifier.height(14.dp))

        when {
            loading -> {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    SkeletonBox(Modifier.size(width = 88.dp, height = 58.dp), cornerRadius = XiuRadius.Cover)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        SkeletonBox(Modifier.fillMaxWidth().height(16.dp), cornerRadius = 6.dp)
                        SkeletonBox(Modifier.fillMaxWidth(0.65f).height(12.dp), cornerRadius = 6.dp)
                    }
                }
                Spacer(Modifier.height(8.dp))
                Text(
                    stringResource(R.string.share_sheet_parsing),
                    color = p.inkSecondary,
                    fontSize = 12.sp,
                )
            }

            media != null -> {
                val m = media!!
                val cleanTitle = TitleCleaner.pickAndClean(m.title, null, null) ?: m.title
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    RemoteCoverImage(
                        url = m.coverUrl,
                        referer = finalUrl,
                        http = container.http,
                        modifier = Modifier.size(width = 88.dp, height = 58.dp),
                        cornerRadius = XiuRadius.Cover,
                    ) {
                        Text(
                            if (audioOnly) "M4A" else "MP4",
                            color = p.inkSecondary,
                            fontSize = 11.sp,
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f)) {
                        Text(
                            cleanTitle,
                            color = p.ink,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                            lineHeight = 19.sp,
                        )
                        Spacer(Modifier.height(3.dp))
                        Text(
                            hostOf(finalUrl).ifEmpty { finalUrl.take(40) },
                            color = p.inkSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }

            else -> {
                Column(
                    Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(XiuRadius.Control))
                        .background(p.surfaceMuted)
                        .padding(14.dp),
                ) {
                    Text(
                        errorMsg ?: "解析未完成，可一键重试",
                        color = p.ink,
                        fontSize = 13.sp,
                        lineHeight = 19.sp,
                    )
                    Spacer(Modifier.height(4.dp))
                    Text(
                        hostOf(finalUrl).ifEmpty { finalUrl.take(48) },
                        color = p.inkSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }

        Spacer(Modifier.height(18.dp))

        // 底部唯一主实心按钮 + 次级纯文字按钮
        Row(
            Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            PillButton(stringResource(R.string.share_sheet_open_browser), textOnly = true) {
                onOpenInBrowser(finalUrl)
            }
            Spacer(Modifier.weight(1f))
            if (media != null) {
                val m = media!!
                val savedToast = stringResource(R.string.share_sheet_saved_toast)
                PillButton(stringResource(R.string.share_sheet_save), filled = true) {
                    SiftkeepHaptics.confirm(view)
                    val ext = if (m.isAudio) "m4a" else "mp4"
                    val fileName = TitleCleaner.toFileName(m.title, ext, "siftkeep.$ext")
                    container.downloads.enqueue(
                        DownloadRequest(
                            url = m.directUrl,
                            fileName = fileName,
                            mimeType = m.mimeType,
                            kind = if (m.isAudio) MediaKind.AUDIO else MediaKind.VIDEO,
                            referer = finalUrl,
                            coverUrl = m.coverUrl,
                            headers = container.webHeaders.forUrl(m.directUrl, finalUrl),
                        ),
                    )
                    context.toast(savedToast)
                    onDismiss()
                }
            } else if (!loading) {
                PillButton(stringResource(R.string.share_sheet_retry), filled = true) {
                    SiftkeepHaptics.tick(view)
                    retryTick++
                }
            }
        }
    }
}
