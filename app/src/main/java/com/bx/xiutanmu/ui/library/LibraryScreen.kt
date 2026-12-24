package com.bx.xiutanmu.ui.library

import android.net.Uri
import android.os.Build
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Switch
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.platform.LocalClipboardManager
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.font.FontFamily
import com.bx.xiutanmu.core.diagnostics.DiagnosticsLog
import com.bx.xiutanmu.core.diagnostics.DiagnosticsReport
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.toast
import kotlinx.coroutines.withContext
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.BuildConfig
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.download.DownloadProgress
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.formatBytes
import com.bx.xiutanmu.ui.common.rememberNotificationGate
import com.bx.xiutanmu.ui.common.rememberStorageGate
import com.bx.xiutanmu.ui.common.toastOnMain
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「库」Tab：下载任务（支持暂停/断点续传/HLS 合并进度）与书签 JSON 导入导出。
 */
@Composable
fun LibraryScreen(container: AppContainer, bottomReserve: Dp) {
    val p = Xiu.palette
    val context = LocalContext.current
    val clipboard = LocalClipboardManager.current
    val records by container.downloads.records.collectAsStateWithLifecycle(initialValue = emptyList())
    val progress by container.downloads.progress.collectAsStateWithLifecycle()
    val storageGate = rememberStorageGate()
    val notifyGate = rememberNotificationGate()
    var extractingId by remember { mutableStateOf<Long?>(null) }
    var missingRecord by remember { mutableStateOf<DownloadEntity?>(null) }
    var diagPreview by remember { mutableStateOf<String?>(null) }
    val clipAutoPreview by container.clipboardSettings.autoPreview.collectAsStateWithLifecycle(initialValue = false)
    val uiScope = rememberCoroutineScope()

    /** 打开/分享/提取前先在 IO 线程校验文件是否仍存在；不存在则弹出移除记录对话框 */
    fun withExistingFile(rec: DownloadEntity, action: (Uri) -> Unit) {
        val uriStr = rec.contentUri
        if (uriStr == null) {
            missingRecord = rec
            return
        }
        uiScope.launch {
            val uri = Uri.parse(uriStr)
            val exists = withContext(Dispatchers.IO) { ExternalShare.fileExists(context, uri) }
            if (exists) {
                runCatching { action(uri) }.onFailure { context.toast("操作失败：${it.javaClass.simpleName}") }
            } else {
                missingRecord = rec
            }
        }
    }

    val exportLauncher = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("application/json")) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val json = container.bookmarks.exportJson()
                context.contentResolver.openOutputStream(uri, "wt")?.use { it.write(json.toByteArray()) }
                    ?: error("无法写入文件")
            }.fold({ "书签已导出" }, { "导出失败：${it.message}" })
            context.toastOnMain(msg)
        }
    }
    val importRulesLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error("无法读取文件")
                container.adBlocker.importCustomRules(text)
            }.fold(
                { "已导入 ${it.domains.size} 条域名、${it.cssSelectors.size} 条隐藏规则" + if (it.rejectedUnsafeLines > 0) "（已拒绝 ${it.rejectedUnsafeLines} 条不安全行）" else "" },
                { "规则导入失败：${it.message}" },
            )
            context.toastOnMain(msg)
        }
    }
    val importLauncher = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri == null) return@rememberLauncherForActivityResult
        container.appScope.launch(Dispatchers.IO) {
            val msg = runCatching {
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }
                    ?: error("无法读取文件")
                container.bookmarks.importJson(text)
            }.fold({ "已导入 $it 个书签（重复网址已跳过）" }, { "导入失败：${it.message}" })
            context.toastOnMain(msg)
        }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize().statusBarsPadding(),
        contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 22.dp, bottom = bottomReserve + 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Text("库", color = p.ink, fontSize = 23.sp, fontWeight = FontWeight.Bold, modifier = Modifier.padding(start = 4.dp))
        }
        item { SectionTitle("书签数据") }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("导出 JSON", icon = R.drawable.ic_share) {
                    val date = SimpleDateFormat("yyyyMMdd", Locale.US).format(Date())
                    exportLauncher.launch("xiutanmu-bookmarks-$date.json")
                }
                PillButton("导入 JSON", icon = R.drawable.ic_download) {
                    importLauncher.launch(arrayOf("application/json", "text/plain", "application/octet-stream"))
                }
            }
        }
        item { SectionTitle("下载  ${records.size}") }
        if (records.isEmpty()) {
            item {
                Text(
                    "在「嗅探」中点击下载，文件会保存到系统 Movies / Music / Download 下的 Xiutanmu 目录。",
                    color = p.inkSecondary,
                    fontSize = 12.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier.padding(horizontal = 4.dp),
                )
            }
        }
        items(records, key = { it.id }) { rec ->
            DownloadCard(
                rec = rec,
                progress = progress[rec.id],
                extracting = extractingId == rec.id,
                onPause = { container.downloads.pause(rec.id) },
                onResume = {
                    storageGate {
                        notifyGate { container.downloads.resume(rec.id) }
                    }
                },
                onCancel = { container.downloads.cancel(rec.id) },
                onDelete = { container.downloads.deleteRecord(rec.id) },
                onOpen = { withExistingFile(rec) { ExternalShare.openFile(context, it, rec.mimeType) } },
                onShare = { withExistingFile(rec) { ExternalShare.shareFile(context, it, rec.mimeType) } },
                onExtractAudio = {
                    withExistingFile(rec) { uri ->
                        storageGate {
                            extractingId = rec.id
                            container.appScope.launch {
                                val msg = runCatching {
                                    container.audioExtractor.extractToM4a(uri, rec.fileName)
                                }.fold(
                                    onSuccess = { "已无损提取至 Music/Xiutanmu" },
                                    onFailure = { "提取失败：${it.message ?: it.javaClass.simpleName}" },
                                )
                                extractingId = null
                                context.toastOnMain(msg)
                            }
                        }
                    }
                },
            )
        }
        item { SectionTitle("隐私与诊断") }
        item {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("自动预览剪贴板链接", color = p.ink, fontSize = 14.sp)
                    Text("默认关闭；开启后聚焦地址栏时在本地读取，不上传", color = p.inkSecondary, fontSize = 11.sp)
                }
                Switch(
                    checked = clipAutoPreview,
                    onCheckedChange = { v -> container.appScope.launch { container.clipboardSettings.setAutoPreview(v) } },
                )
            }
        }
        item {
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("复制脱敏诊断信息", icon = R.drawable.ic_copy) {
                    val entries = DiagnosticsLog.snapshot() + records
                        .filter { it.status == DownloadStatus.FAILED }
                        .mapNotNull { DiagnosticsReport.fromDownloadError(it.url, it.error, it.createdAt) }
                    diagPreview = DiagnosticsReport.build(
                        appVersion = "${BuildConfig.VERSION_NAME} (${BuildConfig.VERSION_CODE})",
                        androidRelease = Build.VERSION.RELEASE ?: "?",
                        sdkInt = Build.VERSION.SDK_INT,
                        entries = entries,
                    )
                }
                PillButton("导入广告规则", icon = R.drawable.ic_shield) {
                    importRulesLauncher.launch(arrayOf("text/plain", "application/octet-stream"))
                }
            }
        }
        item {
            Text(
                "嗅探目 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}） · 无统计 · 无广告",
                color = p.inkSecondary,
                fontSize = 11.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                textAlign = TextAlign.Center,
            )
        }
    }

    missingRecord?.let { rec ->
        XiuDialog(onDismiss = { missingRecord = null }, title = "文件已删除或移动") {
            Text(
                "「${rec.fileName}」在本机已找不到，可能已被相册或文件管理器删除、移动。",
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                PillButton("保留", onClick = { missingRecord = null })
                PillButton("移除记录", filled = true) {
                    container.downloads.deleteRecord(rec.id)
                    missingRecord = null
                }
            }
        }
    }

    diagPreview?.let { text ->
        XiuDialog(onDismiss = { diagPreview = null }, title = "诊断信息预览") {
            Text("仅包含版本、Android 版本、出错域名与 HTTP 状态码，不含 Cookie、Token 或本地路径。", color = p.inkSecondary, fontSize = 11.sp, lineHeight = 16.sp)
            Spacer(Modifier.height(10.dp))
            Text(
                text,
                color = p.ink,
                fontSize = 12.sp,
                lineHeight = 18.sp,
                fontFamily = FontFamily.Monospace,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 280.dp)
                    .verticalScroll(rememberScrollState())
                    .background(p.background, RoundedCornerShape(12.dp))
                    .padding(12.dp),
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                PillButton("取消", onClick = { diagPreview = null })
                PillButton("复制", filled = true) {
                    clipboard.setText(AnnotatedString(text))
                    diagPreview = null
                    context.toast("已复制诊断信息")
                }
            }
        }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        color = Xiu.palette.inkSecondary,
        fontSize = 13.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(start = 4.dp, top = 10.dp),
    )
}

@Composable
private fun DownloadCard(
    rec: DownloadEntity,
    progress: DownloadProgress?,
    extracting: Boolean,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
    onExtractAudio: () -> Unit,
) {
    val p = Xiu.palette
    val running = rec.status == DownloadStatus.RUNNING || rec.status == DownloadStatus.QUEUED
    val resumable = rec.status == DownloadStatus.PAUSED || rec.status == DownloadStatus.FAILED

    val status = when (rec.status) {
        DownloadStatus.QUEUED -> "准备中…"
        DownloadStatus.RUNNING -> progress?.let {
            if (it.isHls && it.totalSegments > 0) {
                "分片 ${it.completedSegments}/${it.totalSegments} · ${formatBytes(it.downloaded)} · ${formatBytes(it.bytesPerSecond)}/s"
            } else {
                val total = if (it.total > 0) " / ${formatBytes(it.total)}" else ""
                "${formatBytes(it.downloaded)}$total · ${formatBytes(it.bytesPerSecond)}/s · ${it.threads} 线程"
            }
        } ?: "下载中…"
        DownloadStatus.PAUSED -> {
            val detail = when {
                rec.isHls && rec.totalSegments > 0 -> "分片 ${rec.completedSegments}/${rec.totalSegments}"
                rec.totalBytes > 0 -> "${formatBytes(rec.downloadedBytes)} / ${formatBytes(rec.totalBytes)}"
                rec.downloadedBytes > 0 -> formatBytes(rec.downloadedBytes)
                else -> ""
            }
            val reason = rec.error ?: "已暂停"
            listOf(reason, detail).filter { it.isNotEmpty() }.joinToString(" · ")
        }
        DownloadStatus.DONE -> {
            val seg = if (rec.isHls && rec.totalSegments > 0) " · ${rec.totalSegments} 分片已合并" else ""
            "已保存 · ${formatBytes(rec.totalBytes)}$seg"
        }
        DownloadStatus.CANCELED -> "已取消"
        else -> "失败：${rec.error ?: "未知错误"}"
    }

    val fraction: Float? = when {
        running && progress != null -> when {
            progress.isHls && progress.totalSegments > 0 ->
                (progress.completedSegments.toFloat() / progress.totalSegments).coerceIn(0f, 1f)
            progress.total > 0 ->
                (progress.downloaded.toFloat() / progress.total).coerceIn(0f, 1f)
            else -> null
        }
        rec.status == DownloadStatus.PAUSED -> when {
            rec.isHls && rec.totalSegments > 0 ->
                (rec.completedSegments.toFloat() / rec.totalSegments).coerceIn(0f, 1f)
            rec.totalBytes > 0 ->
                (rec.downloadedBytes.toFloat() / rec.totalBytes).coerceIn(0f, 1f)
            else -> null
        }
        else -> null
    }

    Column(
        Modifier
            .fillMaxWidth()
            .xiuSurface(p, RoundedCornerShape(20.dp), elevation = 4.dp)
            .padding(16.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(
                    rec.fileName,
                    color = p.ink,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Spacer(Modifier.height(2.dp))
                Text(status, color = p.inkSecondary, fontSize = 12.sp, maxLines = 2)
            }
            if (running) {
                CircleIconButton(R.drawable.ic_pause, "暂停下载", size = 36.dp, iconSize = 16.dp, onClick = onPause)
                Spacer(Modifier.width(4.dp))
            }
            CircleIconButton(R.drawable.ic_close, if (running) "取消下载" else "删除记录", size = 36.dp, iconSize = 16.dp) {
                if (running) onCancel() else onDelete()
            }
        }
        if (running || (rec.status == DownloadStatus.PAUSED && fraction != null)) {
            Spacer(Modifier.height(10.dp))
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                    color = if (running) p.ink else p.inkSecondary,
                    trackColor = p.hairline,
                    gapSize = 0.dp,
                    drawStopIndicator = {},
                )
            } else {
                LinearProgressIndicator(
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                    color = p.ink,
                    trackColor = p.hairline,
                )
            }
        }
        if (resumable) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton(
                    text = if (rec.status == DownloadStatus.PAUSED) "继续下载" else "重试续传",
                    filled = true,
                    icon = R.drawable.ic_play,
                    onClick = onResume,
                )
                PillButton("取消", onClick = onCancel)
            }
        }
        if (rec.status == DownloadStatus.DONE && rec.contentUri != null) {
            val isMp4 = rec.fileName.endsWith(".mp4", ignoreCase = true) ||
                rec.mimeType.equals("video/mp4", ignoreCase = true)
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("打开", filled = true, icon = R.drawable.ic_open_external, onClick = onOpen)
                PillButton("分享", icon = R.drawable.ic_share, onClick = onShare)
                if (isMp4) {
                    PillButton(
                        text = if (extracting) "提取中…" else "提取音频",
                        enabled = !extracting,
                        icon = R.drawable.ic_audio,
                        onClick = onExtractAudio,
                    )
                }
            }
        }
    }
}
