package com.bx.xiutanmu.ui.sniff

import androidx.activity.compose.BackHandler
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
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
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
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.download.DownloadProgress
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.formatBytes
import com.bx.xiutanmu.ui.common.rememberNotificationGate
import com.bx.xiutanmu.ui.common.rememberStorageGate
import com.bx.xiutanmu.ui.library.stripMediaExtension
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface

/**
 * 右上角「下载/嗅探」呼出的过程面板（与「库」资产解耦）：
 * - 0：嗅探（直链与 HLS 三段面板）
 * - 1：任务队列（进行中、暂停、失败重试、刚完成）
 */
@Composable
fun ProcessOverlay(
    container: AppContainer,
    controller: BrowserController,
    initialTab: Int = 0,
    onOpenInLibrary: (DownloadEntity) -> Unit,
    onClose: () -> Unit,
) {
    val p = Xiu.palette
    var tab by rememberSaveable(initialTab) { mutableIntStateOf(initialTab) }
    val records by container.downloads.records.collectAsStateWithLifecycle(initialValue = emptyList())
    val progress by container.downloads.progress.collectAsStateWithLifecycle()
    val sniffItems by container.sniffer.items.collectAsStateWithLifecycle()
    val storageGate = rememberStorageGate()
    val notifyGate = rememberNotificationGate()

    // 分区展示：进行中/已暂停、失败（可一键重试）、已完成（点击跳转库播放）
    val activeItems = records.filter {
        it.status == DownloadStatus.RUNNING || it.status == DownloadStatus.QUEUED || it.status == DownloadStatus.PAUSED
    }
    val failedItems = records.filter {
        it.status == DownloadStatus.FAILED || it.status == DownloadStatus.CANCELED
    }
    val doneItems = records.filter { it.status == DownloadStatus.DONE }.take(10)
    val pendingCount = activeItems.size + failedItems.size
    val hasAnyTask = activeItems.isNotEmpty() || failedItems.isNotEmpty() || doneItems.isNotEmpty()

    BackHandler { onClose() }

    Box(Modifier.fillMaxSize()) {
        MistBackdrop()
        Column(
            Modifier
                .fillMaxSize()
                .statusBarsPadding()
                .navigationBarsPadding(),
        ) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(R.drawable.ic_back, stringResource(R.string.coreui_cd_back), onClick = onClose)
                Spacer(Modifier.width(14.dp))
                Row(
                    Modifier
                        .weight(1f)
                        .xiuSurface(p, CircleShape, elevation = 2.dp)
                        .padding(4.dp),
                ) {
                listOf(
                    stringResource(R.string.coreui_process_tab_media, sniffItems.size),
                    stringResource(R.string.coreui_process_tab_tasks, pendingCount),
                ).forEachIndexed { idx, label ->
                    val active = tab == idx
                    Box(
                        Modifier
                            .weight(1f)
                            .height(34.dp)
                            .clip(CircleShape)
                            .background(if (active) p.ink else p.surface)
                            .clickable { tab = idx },
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            label,
                            color = if (active) p.onInk else p.inkSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.Medium else FontWeight.Normal,
                        )
                    }
                }
            }
        }

        if (tab == 0) {
            SniffScreen(container = container, controller = controller, bottomReserve = 16.dp)
        } else {
            if (!hasAnyTask) {
                Box(Modifier.fillMaxSize().padding(horizontal = 32.dp), contentAlignment = Alignment.Center) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        androidx.compose.foundation.Image(
                            painter = androidx.compose.ui.res.painterResource(R.drawable.mascot_play),
                            contentDescription = null,
                            modifier = Modifier.size(88.dp),
                            contentScale = androidx.compose.ui.layout.ContentScale.Fit,
                        )
                        Spacer(Modifier.height(12.dp))
                        Text(
                            stringResource(R.string.coreui_tasks_empty_title),
                            color = p.inkSecondary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Normal,
                        )
                    }
                }
            } else {
                LazyColumn(
                    contentPadding = PaddingValues(horizontal = 20.dp, vertical = 12.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    if (activeItems.isNotEmpty()) {
                        item(key = "hdr_active") {
                            TaskSectionHeader(stringResource(R.string.coreui_tasks_section_active, activeItems.size))
                        }
                        items(activeItems, key = { it.id }) { rec ->
                            QueueTaskCard(
                                rec = rec,
                                progress = progress[rec.id],
                                onPause = { container.downloads.pause(rec.id) },
                                onResume = { storageGate { notifyGate { container.downloads.resume(rec.id) } } },
                                onCancel = { container.downloads.cancel(rec.id) },
                                onDelete = { container.downloads.deleteRecord(rec.id) },
                                onOpen = { onOpenInLibrary(rec) },
                            )
                        }
                    }
                    if (failedItems.isNotEmpty()) {
                        item(key = "hdr_failed") {
                            TaskSectionHeader(stringResource(R.string.coreui_tasks_section_failed, failedItems.size))
                        }
                        items(failedItems, key = { it.id }) { rec ->
                            QueueTaskCard(
                                rec = rec,
                                progress = progress[rec.id],
                                onPause = { container.downloads.pause(rec.id) },
                                onResume = { storageGate { notifyGate { container.downloads.resume(rec.id) } } },
                                onCancel = { container.downloads.cancel(rec.id) },
                                onDelete = { container.downloads.deleteRecord(rec.id) },
                                onOpen = { onOpenInLibrary(rec) },
                            )
                        }
                    }
                    if (doneItems.isNotEmpty()) {
                        item(key = "hdr_done") {
                            TaskSectionHeader(stringResource(R.string.coreui_tasks_section_done, doneItems.size))
                        }
                        items(doneItems, key = { it.id }) { rec ->
                            QueueTaskCard(
                                rec = rec,
                                progress = progress[rec.id],
                                onPause = { container.downloads.pause(rec.id) },
                                onResume = { storageGate { notifyGate { container.downloads.resume(rec.id) } } },
                                onCancel = { container.downloads.cancel(rec.id) },
                                onDelete = { container.downloads.deleteRecord(rec.id) },
                                onOpen = { onOpenInLibrary(rec) },
                            )
                        }
                    }
                }
            }
        }
    }
    }
}

@Composable
private fun TaskSectionHeader(title: String) {
    val p = Xiu.palette
    Text(
        text = title,
        color = p.inkSecondary,
        fontSize = 12.sp,
        fontWeight = FontWeight.Medium,
        modifier = Modifier.padding(top = 4.dp, bottom = 2.dp),
    )
}

@Composable
private fun QueueTaskCard(
    rec: DownloadEntity,
    progress: DownloadProgress?,
    onPause: () -> Unit,
    onResume: () -> Unit,
    onCancel: () -> Unit,
    onDelete: () -> Unit,
    onOpen: () -> Unit,
) {
    val p = Xiu.palette
    val running = rec.status == DownloadStatus.RUNNING || rec.status == DownloadStatus.QUEUED
    val resumable = rec.status == DownloadStatus.PAUSED || rec.status == DownloadStatus.FAILED
    val status = when (rec.status) {
        DownloadStatus.QUEUED -> stringResource(R.string.coreui_task_status_queued)
        DownloadStatus.RUNNING -> progress?.let {
            if (it.isHls && it.totalSegments > 0) {
                stringResource(R.string.coreui_task_status_hls, it.completedSegments, it.totalSegments, formatBytes(it.downloaded), formatBytes(it.bytesPerSecond))
            } else {
                val total = if (it.total > 0) " / ${formatBytes(it.total)}" else ""
                stringResource(R.string.coreui_task_status_http, formatBytes(it.downloaded), total, formatBytes(it.bytesPerSecond), it.threads)
            }
        } ?: stringResource(R.string.coreui_task_status_running)
        DownloadStatus.PAUSED -> rec.error ?: stringResource(R.string.coreui_task_status_paused)
        DownloadStatus.DONE -> stringResource(R.string.coreui_task_status_done, formatBytes(rec.totalBytes))
        DownloadStatus.CANCELED -> stringResource(R.string.coreui_task_status_canceled)
        else -> stringResource(R.string.coreui_task_status_failed, com.bx.xiutanmu.core.diagnostics.ErrorFormatter.toUserMessage(rec.error))
    }
    val fraction: Float? = when {
        running && progress != null && progress.isHls && progress.totalSegments > 0 ->
            (progress.completedSegments.toFloat() / progress.totalSegments).coerceIn(0f, 1f)
        running && progress != null && progress.total > 0 ->
            (progress.downloaded.toFloat() / progress.total).coerceIn(0f, 1f)
        else -> null
    }

    Column(
        Modifier
            .fillMaxWidth()
            .xiuSurface(p, RoundedCornerShape(18.dp), elevation = 3.dp)
            .padding(14.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Column(Modifier.weight(1f)) {
                Text(stripMediaExtension(rec.fileName), color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Spacer(Modifier.height(2.dp))
                Text(status, color = p.inkSecondary, fontSize = 12.sp, maxLines = 2)
            }
            if (running) {
                CircleIconButton(R.drawable.ic_pause, stringResource(R.string.coreui_cd_pause), size = 34.dp, iconSize = 15.dp, onClick = onPause)
            }
            CircleIconButton(R.drawable.ic_close, stringResource(if (running) R.string.coreui_action_cancel else R.string.coreui_action_remove), size = 34.dp, iconSize = 15.dp) {
                if (running) onCancel() else onDelete()
            }
        }
        if (running) {
            Spacer(Modifier.height(8.dp))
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
        if (resumable) {
            Spacer(Modifier.height(10.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                val actionText = stringResource(if (rec.status == DownloadStatus.FAILED) R.string.coreui_task_btn_retry else R.string.coreui_task_btn_resume)
                PillButton(actionText, filled = true, icon = R.drawable.ic_play, onClick = onResume)
                PillButton(stringResource(R.string.coreui_action_remove), onClick = onDelete)
            }
        } else if (rec.status == DownloadStatus.DONE) {
            Spacer(Modifier.height(10.dp))
            PillButton(stringResource(R.string.coreui_task_btn_open_library), filled = true, icon = R.drawable.ic_play, onClick = onOpen)
        }
    }
}
