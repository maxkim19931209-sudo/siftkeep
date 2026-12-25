package com.bx.xiutanmu.ui.mine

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
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.ai.GeminiCapability
import com.bx.xiutanmu.core.download.DownloadStatus
import com.bx.xiutanmu.core.plugin.PluginCategory
import com.bx.xiutanmu.core.plugin.PluginSpec
import com.bx.xiutanmu.core.settings.NasProtocol
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SiftkeepHaptics
import com.bx.xiutanmu.ui.common.XiuBottomSheet
import com.bx.xiutanmu.ui.common.XiuSwitch
import com.bx.xiutanmu.ui.common.toast
import com.bx.xiutanmu.ui.theme.MistBackdrop
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch

/**
 * 零服务器成本插件中心（v1.0）：
 * - 硬件自检（RAM + 可用存储）自动推荐档位，超负荷项灰显但允许高级用户手动知情确认；
 * - 三大分类：确定性「双手」工具（内置零 Token）/ 端侧离线 AI（直连官方源或国内镜像 + SHA-256 校验）/ 云端生态（BYOK + Gemini 全模态扩展位）。
 */
@Composable
fun PluginCenterOverlay(
    container: AppContainer,
    onOpenStorageAudit: () -> Unit,
    onOpenSettings: () -> Unit,
    onClose: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    LaunchedEffect(Unit) { container.plugins.loadCatalog() }

    val specs by container.plugins.specs.collectAsStateWithLifecycle()
    val enabledHands by container.plugins.enabledHands.collectAsStateWithLifecycle()
    val installedIds by container.plugins.installedIds.collectAsStateWithLifecycle()
    val downloadProgress by container.plugins.downloadProgress.collectAsStateWithLifecycle()
    val downloadStates by container.plugins.downloadStates.collectAsStateWithLifecycle()
    val usedBytes by container.plugins.usedPluginBytes.collectAsStateWithLifecycle()
    val orphanBytes by container.plugins.orphanCacheBytes.collectAsStateWithLifecycle()
    val orphanEntries by container.plugins.orphanEntries.collectAsStateWithLifecycle()
    var hardware by remember { mutableStateOf(container.plugins.inspectHardware()) }

    var activeCat by remember { mutableStateOf(PluginCategory.HANDS) }
    var useMirror by remember { mutableStateOf(true) }
    var confirmOverloadPlugin by remember { mutableStateOf<PluginSpec?>(null) }
    var showCleanOrphanConfirm by remember { mutableStateOf(false) }
    var showGeminiSheet by remember { mutableStateOf(false) }

    val filtered = remember(specs, activeCat) { specs.filter { it.category == activeCat } }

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
                Modifier.fillMaxWidth().padding(horizontal = 14.dp, vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(R.drawable.ic_back, "返回", onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Column(Modifier.weight(1f)) {
                    Text("插件中心", color = p.ink, fontSize = 19.sp, fontWeight = FontWeight.SemiBold)
                    Text("零中心服务器 · 官方/镜像直连 · SHA-256 校验", color = p.inkSecondary, fontSize = 11.sp)
                }
            }

            // 本机硬件自检与动态可用空间信息卡（无固定 1 GB 硬上限）
            val usedMb = (usedBytes / (1024L * 1024L)).toInt()
            val orphanMb = ((orphanBytes + 524_288L) / (1024L * 1024L)).toInt()
            Column(
                Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp)
                    .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 2.dp)
                    .padding(14.dp),
            ) {
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("本机硬件自检", color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                    Text(
                        "${hardware.effectiveTierGb} GB 档（实测 %.1f GB）".format(hardware.totalRamGb),
                        color = p.inkSecondary,
                        fontSize = 11.5.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                    )
                }
                Spacer(Modifier.height(4.dp))
                Text(hardware.recommendedTierLabel, color = p.inkMuted, fontSize = 11.5.sp)
                Spacer(Modifier.height(8.dp))
                Text(
                    "已装插件占用 $usedMb MB · 手机可用 %.1f GB".format(hardware.freeStorageGb),
                    color = p.ink,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Medium,
                    style = TextStyle(fontFeatureSettings = "tnum"),
                )
                if (orphanBytes > 0L) {
                    Spacer(Modifier.height(8.dp))
                    Row(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(p.surfaceMuted)
                            .padding(horizontal = 10.dp, vertical = 7.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            "检测到旧版/未完成残留缓存约 ${orphanMb.coerceAtLeast(1)} MB",
                            color = p.inkSecondary,
                            fontSize = 11.5.sp,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.weight(1f),
                        )
                        Spacer(Modifier.width(8.dp))
                        PillButton("清理残留缓存") { showCleanOrphanConfirm = true }
                    }
                }
            }

            Spacer(Modifier.height(10.dp))

            // 三大分类切换胶囊
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                PluginCategory.entries.forEach { cat ->
                    val active = activeCat == cat
                    Box(
                        Modifier
                            .weight(1f)
                            .clip(CircleShape)
                            .background(if (active) p.ink else p.surface)
                            .clickable {
                                SiftkeepHaptics.tick(view)
                                activeCat = cat
                            }
                            .padding(vertical = 7.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(cat.label, color = if (active) p.onInk else p.inkSecondary, fontSize = 12.sp, maxLines = 1)
                    }
                }
            }

            if (activeCat == PluginCategory.LOCAL_AI) {
                Row(
                    Modifier.fillMaxWidth().padding(horizontal = 18.dp, vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text("下载源：", color = p.inkSecondary, fontSize = 12.sp)
                    PillButton("国内镜像", filled = useMirror) { useMirror = true }
                    Spacer(Modifier.width(6.dp))
                    PillButton("官方源", filled = !useMirror) { useMirror = false }
                }
            } else {
                Spacer(Modifier.height(8.dp))
            }
            Box(Modifier.fillMaxWidth().height(0.5.dp).background(p.glassBorder))

            Box(Modifier.weight(1f).fillMaxWidth().clipToBounds()) {
                val lightLocalAi = remember(filtered, activeCat) {
                    if (activeCat == PluginCategory.LOCAL_AI) filtered.filter { it.group.equals("LIGHT", true) } else emptyList()
                }
                val advancedLocalAi = remember(filtered, activeCat) {
                    if (activeCat == PluginCategory.LOCAL_AI) filtered.filter { !it.group.equals("LIGHT", true) } else emptyList()
                }
                val orderedItems = remember(filtered, activeCat, lightLocalAi, advancedLocalAi) {
                    if (activeCat == PluginCategory.LOCAL_AI) lightLocalAi + advancedLocalAi else filtered
                }
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // 只要 plugins/ 下存在未登记/旧版已下载目录，必须逐条透明展示并允许一键删除释放空间
                    if (activeCat == PluginCategory.LOCAL_AI && orphanEntries.isNotEmpty()) {
                        item(key = "header_orphans") {
                            Text(
                                "已下载的旧版 / 未完成插件文件（透明可删）",
                                color = p.inkSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 2.dp, bottom = 2.dp),
                            )
                        }
                        items(orphanEntries, key = { "orphan_${it.id}" }) { orphan ->
                            val sizeMb = ((orphan.sizeBytes + 524_288L) / (1024L * 1024L)).toInt().coerceAtLeast(1)
                            Row(
                                Modifier
                                    .fillMaxWidth()
                                    .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 1.dp)
                                    .padding(horizontal = 14.dp, vertical = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Column(Modifier.weight(1f)) {
                                    Text(orphan.id, color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    Text("占用约 $sizeMb MB · 未登记目录或中断下载残留", color = p.inkSecondary, fontSize = 11.5.sp, style = TextStyle(fontFeatureSettings = "tnum"))
                                }
                                Spacer(Modifier.width(8.dp))
                                PillButton("卸载清理") {
                                    scope.launch {
                                        val freed = container.plugins.deleteOrphanEntry(orphan.id)
                                        hardware = container.plugins.inspectHardware()
                                        val mb = ((freed + 524_288L) / (1024L * 1024L)).toInt().coerceAtLeast(1)
                                        context.toast("已清理 ${orphan.id}，释放约 $mb MB")
                                    }
                                }
                            }
                        }
                    }

                    items(orderedItems, key = { it.id }) { spec ->
                        if (activeCat == PluginCategory.LOCAL_AI && spec.id == lightLocalAi.firstOrNull()?.id) {
                            Text(
                                "轻量推荐（日常必装）",
                                color = p.inkSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 2.dp, bottom = 6.dp),
                            )
                        }
                        if (activeCat == PluginCategory.LOCAL_AI && spec.id == advancedLocalAi.firstOrNull()?.id) {
                            Text(
                                "进阶大模型（按本机内存与剩余空间选装）",
                                color = p.inkSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.padding(top = 8.dp, bottom = 6.dp),
                            )
                        }
                        val overloaded = !spec.builtin && spec.minRamGb > hardware.effectiveTierGb
                        val notReady = !spec.builtin && !spec.ready
                        val installed = spec.id in installedIds
                        val pct = downloadProgress[spec.id]
                        val handOn = spec.id in enabledHands

                        Column(
                            Modifier
                                .fillMaxWidth()
                                .alpha(if (notReady && !installed) 0.58f else 1f)
                                .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 1.5.dp)
                                .padding(14.dp),
                        ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                                    Text(spec.name, color = p.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                    val badge = when {
                                        spec.builtin -> "内置"
                                        overloaded -> "偏重（可能发热或较慢）"
                                        else -> "推荐"
                                    }
                                    Text(
                                        badge,
                                        color = p.inkSecondary,
                                        fontSize = 10.sp,
                                        style = TextStyle(fontFeatureSettings = "tnum"),
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(6.dp))
                                            .background(p.surfaceMuted)
                                            .padding(horizontal = 6.dp, vertical = 2.dp),
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(spec.description, color = p.inkSecondary, fontSize = 12.sp, lineHeight = 17.sp)
                            }
                            if (spec.category == PluginCategory.HANDS) {
                                Spacer(Modifier.width(8.dp))
                                XiuSwitch(
                                    checked = handOn,
                                    onCheckedChange = { on ->
                                        scope.launch { container.plugins.setHandEnabled(spec.id, on) }
                                    },
                                )
                            }
                        }

                        Spacer(Modifier.height(10.dp))

                        when (spec.category) {
                            PluginCategory.HANDS -> {
                                if (handOn) {
                                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                        when (spec.id) {
                                            "hands_playlist_dj" -> PillButton("一键编排最新连播") {
                                                scope.launch {
                                                    val playable = container.downloads.records.first()
                                                        .filter { it.status == DownloadStatus.DONE && (it.kind == "VIDEO" || it.kind == "AUDIO") }
                                                        .take(12)
                                                    if (playable.isEmpty()) {
                                                        context.toast("库内暂无可编排的音视频")
                                                    } else {
                                                        onClose()
                                                        container.player.openQueue(playable)
                                                        context.toast("播单 DJ 已编排 ${playable.size} 条媒体开始连播")
                                                    }
                                                }
                                            }
                                            "hands_dedup_auditor" -> PillButton("打开空间与坏件体检") {
                                                onClose()
                                                onOpenStorageAudit()
                                            }
                                            "hands_nas_archiver" -> {
                                                var archiving by remember { mutableStateOf(false) }
                                                PillButton(
                                                    text = if (archiving) "归档中..." else "执行 WebDAV 增量归档",
                                                    enabled = !archiving,
                                                ) {
                                                    if (archiving) return@PillButton
                                                    scope.launch {
                                                        archiving = true
                                                        try {
                                                            val proto = container.settings.nasProtocol.first()
                                                            val ep = container.settings.nasEndpoint.first()
                                                            val user = container.settings.nasWebDavUsername.first()
                                                            val wifiOnly = container.settings.nasWifiOnly.first()
                                                            if (proto != NasProtocol.WEBDAV || ep.isBlank()) {
                                                                context.toast("请先在「设置 → NAS 与远程推送」配置 WebDAV")
                                                                return@launch
                                                            }
                                                            val latest = container.downloads.records.first()
                                                                .filter { it.status == DownloadStatus.DONE && it.contentUri != null }
                                                                .take(3)
                                                            if (latest.isEmpty()) {
                                                                context.toast("库内暂无可归档文件（保险箱已自动硬隔离跳过）")
                                                                return@launch
                                                            }
                                                            var ok = 0
                                                            var firstFailureReason: String? = null
                                                            // 严格逐条串行上传，避免同目录并发 PUT 触发 HTTP 423 锁定
                                                            for (rec in latest) {
                                                                val r = container.nasPusher.pushLocalFile(
                                                                    protocol = NasProtocol.WEBDAV,
                                                                    endpoint = ep,
                                                                    fileUri = android.net.Uri.parse(rec.contentUri!!),
                                                                    fileName = rec.fileName,
                                                                    mimeType = rec.mimeType,
                                                                    sourceUrl = rec.url,
                                                                    wifiOnly = wifiOnly,
                                                                    webDavUsername = user,
                                                                )
                                                                if (r.isSuccess) {
                                                                    ok++
                                                                } else if (firstFailureReason == null) {
                                                                    val rawErr = r.exceptionOrNull()?.message.orEmpty()
                                                                    firstFailureReason = sanitizeArchiveError(rawErr)
                                                                }
                                                            }
                                                            val msg = if (firstFailureReason != null) {
                                                                "增量归档完成：$ok/${latest.size} 条（原因：$firstFailureReason）"
                                                            } else {
                                                                "增量归档完成：$ok/${latest.size} 条（已跳过保险箱）"
                                                            }
                                                            context.toast(msg)
                                                        } finally {
                                                            archiving = false
                                                        }
                                                    }
                                                }
                                            }
                                            else -> Text("已开启 · 在对应页面自动生效（${spec.license}）", color = p.inkMuted, fontSize = 11.sp)
                                        }
                                    }
                                }
                            }
                            PluginCategory.LOCAL_AI -> {
                                val dlState = downloadStates[spec.id]
                                if (dlState != null || pct != null) {
                                    val showPct = dlState?.percent ?: pct ?: 1
                                    LinearProgressIndicator(
                                        progress = { showPct / 100f },
                                        modifier = Modifier.fillMaxWidth().height(4.dp).clip(CircleShape),
                                        color = p.ink,
                                        trackColor = p.surfaceMuted,
                                    )
                                    Spacer(Modifier.height(6.dp))
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        val downMb = (dlState?.downloadedBytes ?: 0L) / (1024.0 * 1024.0)
                                        val totMb = if ((dlState?.totalBytes ?: -1L) > 0L) {
                                            dlState!!.totalBytes / (1024.0 * 1024.0)
                                        } else {
                                            spec.sizeMb.toDouble()
                                        }
                                        val speedText = when {
                                            dlState?.reconnecting == true -> "正在重连…"
                                            (dlState?.speedBytesPerSec ?: 0L) >= 1_048_576L -> "%.1f MB/s".format(dlState!!.speedBytesPerSec / 1_048_576.0)
                                            (dlState?.speedBytesPerSec ?: 0L) > 0L -> "%d KB/s".format(dlState!!.speedBytesPerSec / 1024L)
                                            else -> "连接中…"
                                        }
                                        Text(
                                            "$showPct% · %.1f / %.0f MB · $speedText".format(downMb, totMb),
                                            color = p.inkSecondary,
                                            fontSize = 11.sp,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                            modifier = Modifier.weight(1f),
                                        )
                                        Spacer(Modifier.width(8.dp))
                                        PillButton("取消并清理") {
                                            scope.launch {
                                                container.plugins.cancelAndCleanDownload(spec.id)
                                                hardware = container.plugins.inspectHardware()
                                                context.toast("已取消 ${spec.name} 并清理临时文件")
                                            }
                                        }
                                    }
                                } else {
                                    Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                                        Text(
                                            if (spec.builtin) "已内置 · 免下载 · ${spec.license}" else "约 ${spec.sizeMb} MB · ${spec.license}",
                                            color = p.inkMuted,
                                            fontSize = 11.sp,
                                            style = TextStyle(fontFeatureSettings = "tnum"),
                                            modifier = Modifier.weight(1f),
                                        )
                                        if (spec.builtin) {
                                            Text("零等待可用", color = p.inkSecondary, fontSize = 11.5.sp, fontWeight = FontWeight.Medium)
                                        } else if (installed) {
                                            PillButton("卸载释放空间") {
                                                scope.launch {
                                                    container.plugins.uninstallPlugin(spec.id)
                                                    hardware = container.plugins.inspectHardware()
                                                    context.toast("已卸载 ${spec.name} 并清理磁盘")
                                                }
                                            }
                                        } else if (notReady) {
                                            PillButton("即将支持", enabled = false) {}
                                        } else {
                                            PillButton("按需下载", filled = true) {
                                                if (overloaded) {
                                                    confirmOverloadPlugin = spec
                                                } else {
                                                    container.plugins.startDownload(spec, useMirror) { res ->
                                                        hardware = container.plugins.inspectHardware()
                                                        res.fold(
                                                            onSuccess = { context.toast("${spec.name} 下载并校验通过") },
                                                            onFailure = { context.toast("下载失败：${it.message}") },
                                                        )
                                                    }
                                                }
                                            }
                                        }
                                    }
                                }
                            }
                            PluginCategory.CLOUD -> {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                                    if (spec.id == "cloud_gemini_native") {
                                        PillButton("查看全模态扩展位") { showGeminiSheet = true }
                                    } else {
                                        PillButton("前往 AI 配置") {
                                            onClose()
                                            onOpenSettings()
                                        }
                                    }
                                }
                            }
                        }
                    }
                }
            }
            }
        }
    }

    confirmOverloadPlugin?.let { spec ->
        XiuBottomSheet(onDismiss = { confirmOverloadPlugin = null }, title = "内存档位轻提示") {
            Text(
                "「${spec.name}」建议 ${spec.minRamGb} GB RAM 以上（当前设备为 ${hardware.effectiveTierGb} GB 档，实测 %.1f GB），运行时可能略有发热或较慢。体积约 ${spec.sizeMb} MB，是否继续下载？".format(hardware.totalRamGb),
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("取消", modifier = Modifier.weight(1f)) { confirmOverloadPlugin = null }
                PillButton("确认继续", filled = true, modifier = Modifier.weight(1f)) {
                    val target = spec
                    confirmOverloadPlugin = null
                    container.plugins.startDownload(target, useMirror) { res ->
                        hardware = container.plugins.inspectHardware()
                        res.fold(
                            onSuccess = { context.toast("${target.name} 下载并校验通过") },
                            onFailure = { context.toast("下载失败：${it.message}") },
                        )
                    }
                }
            }
        }
    }

    if (showCleanOrphanConfirm) {
        val orphanMb = ((orphanBytes + 524_288L) / (1024L * 1024L)).toInt().coerceAtLeast(1)
        XiuBottomSheet(onDismiss = { showCleanOrphanConfirm = false }, title = "清理残留缓存") {
            Text(
                "将清理插件目录中旧版未登记模型与未完成下载的 .part 临时文件（约 $orphanMb MB），不会影响当前已安装插件与媒体库文件。确认清理吗？",
                color = p.inkSecondary,
                fontSize = 13.sp,
                lineHeight = 19.sp,
            )
            Spacer(Modifier.height(14.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PillButton("取消", modifier = Modifier.weight(1f)) { showCleanOrphanConfirm = false }
                PillButton("确认清理", filled = true, modifier = Modifier.weight(1f)) {
                    showCleanOrphanConfirm = false
                    scope.launch {
                        val freed = container.plugins.clearOrphanPluginCache()
                        hardware = container.plugins.inspectHardware()
                        val freedMb = (freed / (1024L * 1024L)).toInt()
                        context.toast("已清理残留缓存，释放约 ${freedMb.coerceAtLeast(1)} MB")
                    }
                }
            }
        }
    }

    if (showGeminiSheet) {
        XiuBottomSheet(onDismiss = { showGeminiSheet = false }, title = "Gemini 原生全模态扩展位") {
            Text(
                "v1.0 已在核心层预留标准 BYOK 热插拔接口（零额外 SDK 体积），计划支持以下 5 项全模态能力：",
                color = p.inkSecondary,
                fontSize = 12.sp,
            )
            Spacer(Modifier.height(10.dp))
            GeminiCapability.entries.forEach { cap ->
                Column(Modifier.fillMaxWidth().padding(vertical = 5.dp)) {
                    Text("· ${cap.title}", color = p.ink, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                    Text(cap.description, color = p.inkMuted, fontSize = 11.5.sp)
                }
            }
        }
    }
}

/** 脱敏 WebDAV 增量归档失败原因（绝不泄露密码或完整凭证） */
internal fun sanitizeArchiveError(raw: String): String {
    val clean = raw
        .replace(Regex("""(?i)(basic|bearer)\s+\S+"""), "***")
        .replace(Regex("""[\r\n]+"""), " ")
        .trim()
    return when {
        clean.contains("已按设置跳过（仅 Wi-Fi）") || clean.contains("仅 Wi-Fi") -> "已按设置跳过（仅 Wi-Fi）"
        clean.contains("423") -> "远端文件暂时被锁定（HTTP 423），请稍后重试或确认 NAS 未占用该文件"
        clean.contains("401") || clean.contains("403") -> "HTTP 401/403 鉴权失败，请核对 WebDAV 用户名密码"
        clean.contains("404") || clean.contains("409") -> "HTTP 404/409 目标目录不存在"
        clean.contains("405") -> "HTTP 405 目标端点不支持 PUT 写入"
        clean.contains("timeout", ignoreCase = true) || clean.contains("超时") -> "连接超时，请检查 NAS 网络"
        clean.isBlank() -> "网络或服务端异常"
        else -> clean.take(64)
    }
}
