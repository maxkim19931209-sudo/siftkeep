package com.bx.xiutanmu.ui.sniff

import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.download.DownloadRequest
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.core.sniffer.MediaKind
import com.bx.xiutanmu.core.sniffer.SniffedMedia
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.formatBytes
import com.bx.xiutanmu.ui.common.hostOf
import com.bx.xiutanmu.ui.common.rememberStorageGate
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface

/**
 * 「嗅探」Tab：当前网页中发现的音视频直链列表。
 */
@Composable
fun SniffScreen(
    container: AppContainer,
    controller: BrowserController,
    bottomReserve: Dp,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val items by container.sniffer.items.collectAsStateWithLifecycle()
    val page by container.sniffer.pageUrl.collectAsStateWithLifecycle()
    val browser by controller.state.collectAsStateWithLifecycle()
    val gate = rememberStorageGate()

    LaunchedEffect(Unit) { controller.rescan() }

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        Row(
            Modifier.fillMaxWidth().padding(start = 24.dp, end = 12.dp, top = 22.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text("嗅探", color = p.ink, fontSize = 23.sp, fontWeight = FontWeight.Bold)
            Spacer(Modifier.width(8.dp))
            Text("${items.size}", color = p.inkSecondary, fontSize = 16.sp)
            Spacer(Modifier.weight(1f))
            CircleIconButton(R.drawable.ic_refresh, "重新扫描", enabled = browser.active) {
                controller.rescan()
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

        if (items.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(bottom = bottomReserve), contentAlignment = Alignment.Center) {
                Text(
                    "在「浏览」中打开网页并开始播放，\n这里会列出可下载的音视频直链。",
                    color = p.inkSecondary,
                    fontSize = 13.sp,
                    lineHeight = 20.sp,
                    textAlign = androidx.compose.ui.text.style.TextAlign.Center,
                )
            }
        } else {
            LazyColumn(
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 14.dp, bottom = bottomReserve + 12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(items, key = { it.url }) { m ->
                    SniffCard(
                        media = m,
                        onDownload = {
                            gate {
                                container.downloads.enqueue(
                                    DownloadRequest(
                                        url = m.url,
                                        fileName = m.fileName,
                                        mimeType = m.mimeType,
                                        kind = m.kind,
                                        headers = container.webHeaders.forUrl(m.url, m.pageUrl),
                                    ),
                                )
                                context.toast("已开始下载，可在「库」查看进度")
                            }
                        },
                        onShare = { ExternalShare.shareLink(context, m.url, m.fileName) },
                        onOpenExternal = { ExternalShare.openLinkWith(context, m.url, m.mimeType) },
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

@Composable
private fun SniffCard(
    media: SniffedMedia,
    onDownload: () -> Unit,
    onShare: () -> Unit,
    onOpenExternal: () -> Unit,
    onCopy: () -> Unit,
) {
    val p = Xiu.palette
    val icon = when (media.kind) {
        MediaKind.VIDEO -> R.drawable.ic_video
        MediaKind.AUDIO -> R.drawable.ic_audio
        MediaKind.STREAM -> R.drawable.ic_stream
        MediaKind.IMAGE -> R.drawable.ic_image
        MediaKind.FILE -> R.drawable.ic_file
    }
    val ext = media.fileName.substringAfterLast('.', "").uppercase().take(5)
    val meta = listOf(media.kind.label, ext, formatBytes(media.sizeBytes).takeIf { media.sizeBytes != null }, hostOf(media.url))
        .filter { !it.isNullOrEmpty() }
        .joinToString(" · ")

    Column(
        Modifier
            .fillMaxWidth()
            .xiuSurface(p, RoundedCornerShape(20.dp), elevation = 4.dp)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                Modifier.size(40.dp).background(p.background, RoundedCornerShape(12.dp)),
                contentAlignment = Alignment.Center,
            ) {
                XiuIcon(icon, size = 20.dp)
            }
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(
                    media.fileName,
                    color = p.ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(meta, color = p.inkSecondary, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
        if (media.kind == MediaKind.STREAM) {
            Text(
                "流媒体清单：本版本不做分片合并，可分享或用外部工具打开。",
                color = p.inkSecondary,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 8.dp),
            )
        }
        Spacer(Modifier.height(12.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            PillButton(
                "下载",
                filled = true,
                enabled = media.kind != MediaKind.STREAM,
                icon = R.drawable.ic_download,
                onClick = onDownload,
            )
            Spacer(Modifier.weight(1f))
            CircleIconButton(R.drawable.ic_share, "分享到外部工具", size = 38.dp, iconSize = 18.dp, filledBackground = true, onClick = onShare)
            Spacer(Modifier.width(8.dp))
            CircleIconButton(R.drawable.ic_open_external, "用外部应用打开", size = 38.dp, iconSize = 18.dp, filledBackground = true, onClick = onOpenExternal)
            Spacer(Modifier.width(8.dp))
            CircleIconButton(R.drawable.ic_copy, "复制链接", size = 38.dp, iconSize = 18.dp, filledBackground = true, onClick = onCopy)
        }
    }
}
