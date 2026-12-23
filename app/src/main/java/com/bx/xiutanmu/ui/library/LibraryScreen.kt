package com.bx.xiutanmu.ui.library

import android.net.Uri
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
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
import com.bx.xiutanmu.ui.common.toastOnMain
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * 「库」Tab：下载任务与记录、书签 JSON 导入导出。
 */
@Composable
fun LibraryScreen(container: AppContainer, bottomReserve: Dp) {
    val p = Xiu.palette
    val context = LocalContext.current
    val records by container.downloads.records.collectAsStateWithLifecycle(initialValue = emptyList())
    val progress by container.downloads.progress.collectAsStateWithLifecycle()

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
                onCancel = { container.downloads.cancel(rec.id) },
                onDelete = { container.downloads.deleteRecord(rec.id) },
                onOpen = { rec.contentUri?.let { ExternalShare.openFile(context, Uri.parse(it), rec.mimeType) } },
                onShare = { rec.contentUri?.let { ExternalShare.shareFile(context, Uri.parse(it), rec.mimeType) } },
            )
        }
        item {
            Text(
                "嗅探目 ${BuildConfig.VERSION_NAME}（${BuildConfig.VERSION_CODE}） · 无统计 · 无广告",
                color = p.inkSecondary,
                fontSize = 11.sp,
                modifier = Modifier.fillMaxWidth().padding(top = 16.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center,
            )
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
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onOpen: () -> Unit,
    onShare: () -> Unit,
) {
    val p = Xiu.palette
    val running = rec.status == DownloadStatus.RUNNING || rec.status == DownloadStatus.QUEUED
    val status = when (rec.status) {
        DownloadStatus.QUEUED -> "准备中…"
        DownloadStatus.RUNNING -> progress?.let {
            val total = if (it.total > 0) " / ${formatBytes(it.total)}" else ""
            "${formatBytes(it.downloaded)}$total · ${formatBytes(it.bytesPerSecond)}/s · ${it.threads} 线程"
        } ?: "下载中…"
        DownloadStatus.DONE -> "已保存 · ${formatBytes(rec.totalBytes)}"
        DownloadStatus.CANCELED -> "已取消"
        else -> "失败：${rec.error ?: "未知错误"}"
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
            CircleIconButton(R.drawable.ic_close, if (running) "取消下载" else "删除记录", size = 36.dp, iconSize = 16.dp) {
                if (running) onCancel() else onDelete()
            }
        }
        if (running) {
            Spacer(Modifier.height(10.dp))
            val fraction = progress?.takeIf { it.total > 0 }?.let { (it.downloaded.toFloat() / it.total).coerceIn(0f, 1f) }
            if (fraction != null) {
                LinearProgressIndicator(
                    progress = { fraction },
                    modifier = Modifier.fillMaxWidth().height(3.dp).clip(CircleShape),
                    color = p.ink,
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
        if (rec.status == DownloadStatus.DONE && rec.contentUri != null) {
            Spacer(Modifier.height(12.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                PillButton("打开", filled = true, icon = R.drawable.ic_open_external, onClick = onOpen)
                PillButton("分享", icon = R.drawable.ic_share, onClick = onShare)
                Spacer(Modifier.width(0.dp))
            }
        }
    }
}
