package com.bx.xiutanmu.ui.library

import android.graphics.Bitmap
import android.hardware.biometrics.BiometricManager
import android.hardware.biometrics.BiometricPrompt
import android.net.Uri
import android.os.Build
import android.os.CancellationSignal
import androidx.compose.ui.draw.alpha
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.lazy.grid.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SheetAction
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.common.formatBytes
import com.bx.xiutanmu.ui.common.formatDuration
import com.bx.xiutanmu.ui.common.rememberStorageGate
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.common.toastOnMain
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LibraryFilter(val label: String) {
    ALL("全部"),
    VIDEO("视频"),
    AUDIO("音频"),
    FAVORITE("收藏"),
}

enum class LibrarySort(val label: String) {
    TIME("最新"),
    NAME("名称"),
    SIZE("大小"),
}

/**
 * 「库」Tab（0.4.0 资产视图）：
 * 缩略图网格（原生异步抽帧 + 等宽时长角标）+ 顶部搜索 + 胶囊筛选 + 自建分类标签 + 排序 + 长按多选批量操作。
 */
@OptIn(ExperimentalFoundationApi::class)
@Composable
fun LibraryScreen(
    container: AppContainer,
    bottomReserve: Dp,
    initialFilter: LibraryFilter = LibraryFilter.ALL,
    processBadge: Int = 0,
    onOpenProcess: () -> Unit = {},
    onPlayItem: (DownloadEntity) -> Unit = {},
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val uiScope = rememberCoroutineScope()
    val storageGate = rememberStorageGate()

    val records by container.downloads.records.collectAsStateWithLifecycle(initialValue = emptyList())
    val doneItems = remember(records) { records.filter { it.status == DownloadStatus.DONE } }
    val allTags = remember(doneItems) { doneItems.map { it.tag }.filter { it.isNotBlank() }.distinct().sorted() }

    var query by rememberSaveable { mutableStateOf("") }
    var filter by rememberSaveable(initialFilter) { mutableStateOf(initialFilter) }
    var selectedTag by rememberSaveable { mutableStateOf<String?>(null) }
    var sort by rememberSaveable { mutableStateOf(LibrarySort.TIME) }

    var selectedIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    val multiSelect = selectedIds.isNotEmpty()

    var actionItem by remember { mutableStateOf<DownloadEntity?>(null) }
    var tagDialogIds by remember { mutableStateOf<List<Long>?>(null) }
    var missingRecord by remember { mutableStateOf<DownloadEntity?>(null) }
    var extractingId by remember { mutableStateOf<Long?>(null) }
    var missingIds by remember { mutableStateOf<Set<Long>>(emptySet()) }
    var scanningMissing by remember { mutableStateOf(false) }

    val lockEnabled by container.settings.libraryBiometricLock.collectAsStateWithLifecycle(initialValue = false)
    var unlocked by rememberSaveable { mutableStateOf(false) }

    // 可选生物识别 / 锁屏保护「库」（默认关）
    if (lockEnabled && !unlocked) {
        Box(Modifier.fillMaxSize().statusBarsPadding(), contentAlignment = Alignment.Center) {
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Text("库已锁定", color = p.ink, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                Spacer(Modifier.height(8.dp))
                Text("验证生物识别或设备锁屏后访问", color = p.inkSecondary, fontSize = 12.sp)
                Spacer(Modifier.height(16.dp))
                PillButton("验证解锁", filled = true) {
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
                        val builder = BiometricPrompt.Builder(context)
                            .setTitle("解锁嗅探目「库」")
                            .setSubtitle("验证身份以查看已存媒体")
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                            builder.setAllowedAuthenticators(
                                BiometricManager.Authenticators.BIOMETRIC_WEAK or
                                    BiometricManager.Authenticators.DEVICE_CREDENTIAL,
                            )
                        } else {
                            @Suppress("DEPRECATION")
                            builder.setDeviceCredentialAllowed(true)
                        }
                        runCatching {
                            builder.build().authenticate(
                                CancellationSignal(),
                                context.mainExecutor,
                                object : BiometricPrompt.AuthenticationCallback() {
                                    override fun onAuthenticationSucceeded(result: BiometricPrompt.AuthenticationResult?) {
                                        unlocked = true
                                    }
                                    override fun onAuthenticationError(errorCode: Int, errString: CharSequence?) {
                                        context.toast(errString?.toString() ?: "验证取消")
                                    }
                                },
                            )
                        }.onFailure { unlocked = true }
                    } else {
                        unlocked = true
                    }
                }
            }
        }
        return
    }

    val filtered = remember(doneItems, query, filter, selectedTag, sort) {
        val q = query.trim().lowercase()
        val list = doneItems.filter { rec ->
            val matchFilter = when (filter) {
                LibraryFilter.ALL -> true
                LibraryFilter.VIDEO -> rec.kind == "VIDEO" || rec.mimeType.startsWith("video/")
                LibraryFilter.AUDIO -> rec.kind == "AUDIO" || rec.mimeType.startsWith("audio/")
                LibraryFilter.FAVORITE -> rec.isFavorite
            }
            val matchTag = selectedTag == null || rec.tag == selectedTag
            val matchQuery = q.isEmpty() || rec.fileName.lowercase().contains(q) || rec.tag.lowercase().contains(q)
            matchFilter && matchTag && matchQuery
        }
        when (sort) {
            LibrarySort.TIME -> list.sortedByDescending { it.createdAt }
            LibrarySort.NAME -> list.sortedBy { it.fileName.lowercase() }
            LibrarySort.SIZE -> list.sortedByDescending { it.totalBytes }
        }
    }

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

    Column(Modifier.fillMaxSize().statusBarsPadding()) {
        // 顶栏（多选模式 vs 正常模式）
        if (multiSelect) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 14.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(R.drawable.ic_close, "退出多选") { selectedIds = emptySet() }
                Spacer(Modifier.width(8.dp))
                Text("已选 ${selectedIds.size}", color = p.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                PillButton("加标签") { tagDialogIds = selectedIds.toList() }
                Spacer(Modifier.width(6.dp))
                PillButton("分享") {
                    val first = doneItems.firstOrNull { it.id in selectedIds }
                    if (first != null) withExistingFile(first) { ExternalShare.shareFile(context, it, first.mimeType) }
                    selectedIds = emptySet()
                }
                Spacer(Modifier.width(6.dp))
                PillButton("移出库", filled = true) {
                    container.downloads.removeRecords(selectedIds.toList())
                    selectedIds = emptySet()
                    context.toast("已移出库（相册原文件保留）")
                }
            }
        } else {
            Row(
                Modifier.fillMaxWidth().padding(start = 24.dp, end = 14.dp, top = 20.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("库", color = p.ink, fontSize = 23.sp, fontWeight = FontWeight.Bold)
                Spacer(Modifier.width(8.dp))
                Text("${doneItems.size}", color = p.inkSecondary, fontSize = 15.sp)
                Spacer(Modifier.weight(1f))
                PillButton(if (scanningMissing) "扫描中…" else "自检") {
                    if (scanningMissing) return@PillButton
                    scanningMissing = true
                    uiScope.launch {
                        val broken = withContext(Dispatchers.IO) {
                            doneItems.filter { rec ->
                                val u = rec.contentUri ?: return@filter true
                                !ExternalShare.fileExists(context, Uri.parse(u))
                            }.map { it.id }.toSet()
                        }
                        missingIds = broken
                        scanningMissing = false
                        context.toast(if (broken.isEmpty()) "全部文件完好" else "发现 ${broken.size} 条失效记录（已标灰）")
                    }
                }
                Spacer(Modifier.width(6.dp))
                PillButton("排序:${sort.label}") {
                    val entries = LibrarySort.entries
                    sort = entries[(entries.indexOf(sort) + 1) % entries.size]
                }
                Spacer(Modifier.width(6.dp))
                ProcessBadgeButton(count = processBadge, onClick = onOpenProcess)
            }
            if (missingIds.isNotEmpty()) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("已标灰 ${missingIds.size} 条失效记录", color = p.inkSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f))
                    PillButton("一键清理失效记录", filled = true) {
                        container.downloads.removeRecords(missingIds.toList())
                        missingIds = emptySet()
                        context.toast("已清理失效记录（相册原文件未动）")
                    }
                }
            }
        }

        // 顶部搜索框
        Row(
            Modifier
                .padding(horizontal = 20.dp, vertical = 10.dp)
                .fillMaxWidth()
                .height(42.dp)
                .xiuSurface(p, CircleShape, elevation = 3.dp)
                .padding(horizontal = 14.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            XiuIcon(R.drawable.ic_search, size = 18.dp, tint = p.inkSecondary)
            Spacer(Modifier.width(8.dp))
            BasicTextField(
                value = query,
                onValueChange = { query = it },
                singleLine = true,
                textStyle = TextStyle(color = p.ink, fontSize = 14.sp),
                cursorBrush = SolidColor(p.ink),
                modifier = Modifier.weight(1f),
                decorationBox = { inner ->
                    if (query.isEmpty()) Text("搜索文件名或标签", color = p.inkSecondary, fontSize = 14.sp)
                    inner()
                },
            )
            if (query.isNotEmpty()) {
                CircleIconButton(R.drawable.ic_close, "清空", size = 28.dp, iconSize = 14.dp) { query = "" }
            }
        }

        // 胶囊筛选 + 自建分类标签
        Row(
            Modifier
                .fillMaxWidth()
                .horizontalScroll(rememberScrollState())
                .padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            LibraryFilter.entries.forEach { f ->
                val active = filter == f && selectedTag == null
                FilterChipPill(f.label, active) {
                    filter = f
                    selectedTag = null
                }
            }
            allTags.forEach { tag ->
                FilterChipPill("#$tag", selectedTag == tag) {
                    selectedTag = if (selectedTag == tag) null else tag
                }
            }
        }

        Spacer(Modifier.height(10.dp))

        if (filtered.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(bottom = bottomReserve), contentAlignment = Alignment.Center) {
                Text(
                    if (doneItems.isEmpty()) "尚未保存媒体，点右上角「下载/嗅探」开始" else "没有匹配的条目",
                    color = p.inkSecondary,
                    fontSize = 13.sp,
                )
            }
        } else {
            LazyVerticalGrid(
                columns = GridCells.Fixed(2),
                contentPadding = PaddingValues(start = 20.dp, end = 20.dp, top = 4.dp, bottom = bottomReserve + 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                items(filtered, key = { it.id }) { rec ->
                    val checked = rec.id in selectedIds
                    AssetGridCard(
                        rec = rec,
                        container = container,
                        selected = checked,
                        missing = rec.id in missingIds,
                        onClick = {
                            if (multiSelect) {
                                selectedIds = if (checked) selectedIds - rec.id else selectedIds + rec.id
                            } else {
                                withExistingFile(rec) { onPlayItem(rec) }
                            }
                        },
                        onLongClick = {
                            selectedIds = if (checked) selectedIds - rec.id else selectedIds + rec.id
                        },
                        onMore = { actionItem = rec },
                    )
                }
            }
        }
    }

    // 单条操作菜单
    actionItem?.let { rec ->
        val isMp4 = rec.fileName.endsWith(".mp4", ignoreCase = true) || rec.mimeType.equals("video/mp4", ignoreCase = true)
        XiuDialog(onDismiss = { actionItem = null }, title = rec.fileName) {
            Text("${formatBytes(rec.totalBytes)}" + if (rec.tag.isNotBlank()) " · #${rec.tag}" else "", color = p.inkSecondary, fontSize = 12.sp)
            Spacer(Modifier.height(6.dp))
            SheetAction("内置播放") { actionItem = null; withExistingFile(rec) { onPlayItem(rec) } }
            SheetAction(if (rec.isFavorite) "取消收藏" else "收藏") {
                container.downloads.toggleFavorite(rec.id, !rec.isFavorite)
                actionItem = null
            }
            SheetAction("设置分类标签") {
                actionItem = null
                tagDialogIds = listOf(rec.id)
            }
            SheetAction("用外部应用打开") {
                actionItem = null
                withExistingFile(rec) { ExternalShare.openFile(context, it, rec.mimeType) }
            }
            SheetAction("分享文件") {
                actionItem = null
                withExistingFile(rec) { ExternalShare.shareFile(context, it, rec.mimeType) }
            }
            if (isMp4) {
                SheetAction(if (extractingId == rec.id) "正在提取音频…" else "提取无损音频 (.m4a)") {
                    actionItem = null
                    withExistingFile(rec) { uri ->
                        storageGate {
                            extractingId = rec.id
                            container.appScope.launch {
                                val msg = runCatching { container.audioExtractor.extractToM4a(uri, rec.fileName) }.fold(
                                    { "已无损提取至 Music/Xiutanmu" },
                                    { "提取失败：${it.message ?: it.javaClass.simpleName}" },
                                )
                                extractingId = null
                                context.toastOnMain(msg)
                            }
                        }
                    }
                }
            }
            SheetAction("移出库（保留相册原文件）") {
                container.downloads.deleteRecord(rec.id)
                actionItem = null
            }
            SheetAction("取消", secondary = true) { actionItem = null }
        }
    }

    // 自建分类标签弹窗
    tagDialogIds?.let { ids ->
        var tagText by remember { mutableStateOf("") }
        XiuDialog(onDismiss = { tagDialogIds = null }, title = "设置分类标签") {
            XiuTextField(tagText, { tagText = it }, "输入标签名（留空则清除）")
            Spacer(Modifier.height(12.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                PillButton("取消") { tagDialogIds = null }
                PillButton("保存", filled = true) {
                    container.downloads.setTag(ids, tagText)
                    tagDialogIds = null
                    selectedIds = emptySet()
                }
            }
        }
    }

    // 文件缺失提示
    missingRecord?.let { rec ->
        XiuDialog(onDismiss = { missingRecord = null }, title = "文件已删除或移动") {
            Text("「${rec.fileName}」在本机已找不到，可能已被相册或文件管理器删除、移动。", color = p.inkSecondary, fontSize = 13.sp)
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp, Alignment.End)) {
                PillButton("保留") { missingRecord = null }
                PillButton("移除记录", filled = true) {
                    container.downloads.deleteRecord(rec.id)
                    missingRecord = null
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun AssetGridCard(
    rec: DownloadEntity,
    container: AppContainer,
    selected: Boolean,
    missing: Boolean = false,
    onClick: () -> Unit,
    onLongClick: () -> Unit,
    onMore: () -> Unit,
) {
    val p = Xiu.palette
    val isAudio = rec.kind == "AUDIO" || rec.mimeType.startsWith("audio/")
    var thumb by remember(rec.id) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(rec.id, rec.contentUri) {
        val uri = rec.contentUri ?: return@LaunchedEffect
        thumb = container.thumbnails.load(rec.id, uri, isAudio)
    }

    Column(
        Modifier
            .fillMaxWidth()
            .alpha(if (missing) 0.45f else 1f)
            .then(if (selected) Modifier.border(2.dp, p.ink, RoundedCornerShape(18.dp)) else Modifier)
            .xiuSurface(p, RoundedCornerShape(18.dp), elevation = 3.dp)
            .combinedClickable(onClick = onClick, onLongClick = onLongClick),
    ) {
        Box(
            Modifier
                .fillMaxWidth()
                .aspectRatio(16f / 10f)
                .background(p.background),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = thumb
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                XiuIcon(if (isAudio) R.drawable.ic_audio else R.drawable.ic_video, size = 28.dp, tint = p.inkSecondary)
            }
            // 右下角等宽时长角标
            val durLabel = formatDuration(rec.durationMs / 1000.0)
            if (durLabel != null) {
                Text(
                    durLabel,
                    color = Color(0xFFEDEDEB),
                    fontSize = 10.sp,
                    modifier = Modifier
                        .align(Alignment.BottomEnd)
                        .padding(6.dp)
                        .background(Color(0xB3111110), RoundedCornerShape(6.dp))
                        .padding(horizontal = 5.dp, vertical = 2.dp),
                )
            }
            if (rec.isFavorite) {
                Text(
                    "★",
                    color = Color(0xFFEDEDEB),
                    fontSize = 11.sp,
                    modifier = Modifier
                        .align(Alignment.TopStart)
                        .padding(6.dp)
                        .background(Color(0x99111110), CircleShape)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                )
            }
        }
        Row(
            Modifier.fillMaxWidth().padding(start = 10.dp, end = 4.dp, top = 8.dp, bottom = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(Modifier.weight(1f)) {
                Text(rec.fileName, color = p.ink, fontSize = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                val sub = listOfNotNull(formatBytes(rec.totalBytes), rec.tag.takeIf { it.isNotBlank() }?.let { "#$it" }).joinToString(" · ")
                Text(sub, color = p.inkSecondary, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
            Text(
                "⋯",
                color = p.inkSecondary,
                fontSize = 16.sp,
                modifier = Modifier.clip(CircleShape).clickable(onClick = onMore).padding(horizontal = 8.dp, vertical = 4.dp),
            )
        }
    }
}

@Composable
private fun FilterChipPill(label: String, active: Boolean, onClick: () -> Unit) {
    val p = Xiu.palette
    Box(
        Modifier
            .height(30.dp)
            .clip(CircleShape)
            .background(if (active) p.ink else p.surface)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(label, color = if (active) p.onInk else p.inkSecondary, fontSize = 12.sp, fontWeight = if (active) FontWeight.Medium else FontWeight.Normal)
    }
}

/** 右上角「下载/嗅探」图标（带数字角标） */
@Composable
fun ProcessBadgeButton(count: Int, onClick: () -> Unit) {
    val p = Xiu.palette
    Box(
        Modifier.size(40.dp).clip(CircleShape).clickable(onClick = onClick),
        contentAlignment = Alignment.Center,
    ) {
        XiuIcon(R.drawable.ic_nav_sniff, size = 21.dp, contentDescription = "下载与嗅探")
        if (count > 0) {
            Box(
                Modifier
                    .align(Alignment.TopEnd)
                    .padding(top = 3.dp, end = 2.dp)
                    .background(p.ink, CircleShape)
                    .padding(horizontal = 4.dp, vertical = 1.dp),
                contentAlignment = Alignment.Center,
            ) {
                Text(if (count > 99) "99+" else "$count", color = p.onInk, fontSize = 9.sp, lineHeight = 10.sp, fontWeight = FontWeight.Medium)
            }
        }
    }
}
