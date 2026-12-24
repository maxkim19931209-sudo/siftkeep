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

        val sharedText = intent?.getStringExtra(Intent.EXTRA_TEXT).orEmpty()
        val extractedUrl = AuthorFeedFetcher.cleanSharedUrl(sharedText)
        if (extractedUrl == null) {
            toast("未识别到有效链接")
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
