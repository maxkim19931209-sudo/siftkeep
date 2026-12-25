package com.bx.xiutanmu.ui.common

import androidx.annotation.DrawableRes
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.SolidColor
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
import com.bx.xiutanmu.core.browser.BrowserController
import com.bx.xiutanmu.core.database.LibraryFtsIndex
import com.bx.xiutanmu.core.spirit.LocalSpiritEngine
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.XiuRadius
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/**
 * 零 AI「盲点即用」本地快捷面板（未配置 API Key 时点击小灵直接呼出）：
 * - 顶部极简招呼：「本地模式 · 点一下直接用」；
 * - 智能置顶 1 条当前场景最顺手动作（播放中：续播/暂停 · 快进 15s；浏览页：识别并保存当前页）；
 * - 2 列 × 3 行 6 个大圆角功能瓷砖（昨日回响 / 找资料 / 记一句 / 睡眠定时 / 清理检查 / 接上 AI）；
 * - 底部保留输入框：命中本地确定性指令直接执行，仅当确需大模型时温柔弹出「去接 AI」卡片。
 */
@Composable
fun LocalQuickPanelSheet(
    container: AppContainer,
    controller: BrowserController,
    isBrowseTabActive: Boolean,
    onOpenEcho: () -> Unit,
    onJumpLibrarySearch: () -> Unit,
    onOpenPluginClean: () -> Unit,
    onOpenAiSettings: () -> Unit,
    onOpenProcessDetect: () -> Unit,
    onSwitchToBrowse: () -> Unit,
    onDismiss: () -> Unit,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val scope = rememberCoroutineScope()

    val playerState by container.player.state.collectAsStateWithLifecycle()
    val browserState by controller.state.collectAsStateWithLifecycle()
    val orphanBytes by container.plugins.orphanCacheBytes.collectAsStateWithLifecycle()

    var showQuickNote by remember { mutableStateOf(false) }
    var noteDraft by remember { mutableStateOf("") }
    var showSleepPicker by remember { mutableStateOf(false) }
    var inputText by remember { mutableStateOf("") }
    var inlineFeedback by remember { mutableStateOf<String?>(null) }
    var showConnectAiCard by remember { mutableStateOf(false) }

    XiuBottomSheet(onDismiss = onDismiss) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .imePadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            // 顶部极简招呼行
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                MirrorSpiritOrb(
                    mood = if (playerState.isPlaying) MirrorSpiritMood.PLAYING else MirrorSpiritMood.IDLE,
                    size = 34.dp,
                )
                Text(
                    text = "本地模式 · 点一下直接用",
                    color = p.ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                CircleIconButton(R.drawable.ic_close, "关闭", size = 32.dp, iconSize = 16.dp, onClick = onDismiss)
            }

            // 场景智能置顶 1 条最顺手按钮（播放中 / 网页浏览页）
            val activeMedia = playerState.activeItem
            if (activeMedia != null) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .xiuSurface(p, RoundedCornerShape(16.dp), elevation = 1.dp)
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(
                            text = if (playerState.isPlaying) "正在播放" else "已暂停",
                            color = p.inkSecondary,
                            fontSize = 11.sp,
                        )
                        Text(
                            text = activeMedia.fileName,
                            color = p.ink,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    PillButton(if (playerState.isPlaying) "暂停" else "续播", filled = true) {
                        SiftkeepHaptics.tick(view)
                        container.player.togglePlayPause()
                    }
                    PillButton("快进 15s") {
                        SiftkeepHaptics.tick(view)
                        container.player.seekBy(15_000L)
                    }
                }
            } else if (isBrowseTabActive && browserState.active) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .xiuSurface(p, RoundedCornerShape(16.dp), elevation = 1.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            SiftkeepHaptics.tick(view)
                            onDismiss()
                            onOpenProcessDetect()
                        }
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    XiuIcon(R.drawable.ic_download, size = 18.dp, tint = p.ink, contentDescription = null)
                    Spacer(Modifier.width(10.dp))
                    Text(
                        text = "识别并保存当前页",
                        color = p.ink,
                        fontSize = 13.5.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.weight(1f),
                    )
                    Text("›", color = p.inkSecondary, fontSize = 15.sp)
                }
            }

            // 2 列 × 3 行 6 个大圆角盲点即用按钮
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickGridTile(
                        icon = R.drawable.ic_sparkles,
                        title = "昨日回响",
                        subtitle = "本地足迹",
                        modifier = Modifier.weight(1f),
                    ) {
                        onDismiss()
                        onOpenEcho()
                    }
                    QuickGridTile(
                        icon = R.drawable.ic_search,
                        title = "找资料",
                        subtitle = "搜库定位",
                        modifier = Modifier.weight(1f),
                    ) {
                        onDismiss()
                        onJumpLibrarySearch()
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickGridTile(
                        icon = R.drawable.ic_book,
                        title = "记一句",
                        subtitle = "随手入库",
                        modifier = Modifier.weight(1f),
                    ) {
                        showSleepPicker = false
                        showQuickNote = !showQuickNote
                    }
                    QuickGridTile(
                        icon = R.drawable.ic_volume,
                        title = "睡眠定时",
                        subtitle = if (playerState.sleepRemainingMin > 0) "剩 ${playerState.sleepRemainingMin} 分钟" else "定时停播",
                        modifier = Modifier.weight(1f),
                    ) {
                        showQuickNote = false
                        showSleepPicker = !showSleepPicker
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    val orphanMb = ((orphanBytes + 524_288L) / (1024L * 1024L)).toInt()
                    QuickGridTile(
                        icon = R.drawable.ic_trash,
                        title = "清理检查",
                        subtitle = if (orphanBytes > 0L) "含残留 ${orphanMb.coerceAtLeast(1)} MB" else "体检与插件",
                        modifier = Modifier.weight(1f),
                    ) {
                        onDismiss()
                        onOpenPluginClean()
                    }
                    QuickGridTile(
                        icon = R.drawable.ic_settings,
                        title = "接上 AI",
                        subtitle = "可选填 Key",
                        modifier = Modifier.weight(1f),
                    ) {
                        onDismiss()
                        onOpenAiSettings()
                    }
                }
            }

            // 原地极简速记框（「记一句」）
            if (showQuickNote) {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(p.surfaceMuted)
                        .padding(12.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(12.dp))
                            .background(p.surface)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                    ) {
                        if (noteDraft.isEmpty()) {
                            Text("写一句灵感或备忘，点保存直接入库…", color = p.inkMuted, fontSize = 13.sp)
                        }
                        BasicTextField(
                            value = noteDraft,
                            onValueChange = { noteDraft = it },
                            textStyle = TextStyle(color = p.ink, fontSize = 13.sp, lineHeight = 19.sp),
                            cursorBrush = SolidColor(p.ink),
                            modifier = Modifier.fillMaxWidth(),
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                        PillButton("保存入库", filled = true, enabled = noteDraft.isNotBlank()) {
                            val body = noteDraft.trim()
                            if (body.isEmpty()) return@PillButton
                            noteDraft = ""
                            showQuickNote = false
                            onDismiss()
                            scope.launch(Dispatchers.IO) {
                                val title = body.lineSequence().firstOrNull { it.isNotBlank() }?.take(22) ?: "随手速记"
                                val saved = container.downloads.saveQuickNote(title = title, body = body, tag = "笔记")
                                runCatching { LibraryFtsIndex.upsert(container.database, saved.id, title, "笔记", body) }
                                container.dailyEcho.recordActivity(itemId = saved.id, itemType = "note", title = title, action = "note_created")
                                withContext(Dispatchers.Main) {
                                    context.toast("已存进库笔记「$title」")
                                }
                            }
                        }
                    }
                }
            }

            // 原地睡眠定时选择器（15 / 30 / 60 分钟 / 播完停止）
            if (showSleepPicker) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    listOf(15, 30, 60).forEach { mins ->
                        PillButton("${mins}分", modifier = Modifier.weight(1f)) {
                            SiftkeepHaptics.tick(view)
                            container.player.setSleepTimer(mins)
                            showSleepPicker = false
                            context.toast("已设好睡眠定时：$mins 分钟后停止")
                        }
                    }
                    PillButton("播完停", modifier = Modifier.weight(1.1f)) {
                        SiftkeepHaptics.tick(view)
                        container.player.setSleepAfterCurrent()
                        showSleepPicker = false
                        context.toast("已设为播完当前一条后停止")
                    }
                }
            }

            // 本地指令即时反馈
            inlineFeedback?.let { msg ->
                Text(
                    text = msg,
                    color = p.ink,
                    fontSize = 12.5.sp,
                    lineHeight = 18.sp,
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(p.surfaceMuted)
                        .padding(12.dp),
                )
            }

            // 仅当用户主动发话且确实需要大模型时，温柔弹出「去接 AI」卡片
            if (showConnectAiCard) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(16.dp))
                        .background(p.surfaceMuted)
                        .padding(horizontal = 14.dp, vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    Text(
                        text = "这句需要接上 AI 才能回答，随时可去填个 Key。",
                        color = p.inkSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.weight(1f),
                    )
                    PillButton("去接 AI", filled = true) {
                        onDismiss()
                        onOpenAiSettings()
                    }
                }
            }

            // 底部输入框（照常保留，零压力对话）
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(p.surfaceMuted)
                    .padding(start = 14.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(Modifier.weight(1f).padding(vertical = 6.dp)) {
                    if (inputText.isEmpty()) {
                        Text("或者直接说一句想做的事…", color = p.inkMuted, fontSize = 13.sp)
                    }
                    BasicTextField(
                        value = inputText,
                        onValueChange = { inputText = it },
                        singleLine = true,
                        textStyle = TextStyle(color = p.ink, fontSize = 13.5.sp),
                        cursorBrush = SolidColor(p.ink),
                        modifier = Modifier.fillMaxWidth(),
                    )
                }
                Spacer(Modifier.width(6.dp))
                PillButton("发送", filled = inputText.isNotBlank(), enabled = inputText.isNotBlank()) {
                    val q = inputText.trim()
                    if (q.isEmpty()) return@PillButton
                    inputText = ""
                    val intent = LocalSpiritEngine.parseQuickIntent(q)
                    if (intent != null) {
                        showConnectAiCard = false
                        scope.launch {
                            val res = LocalSpiritEngine.tryHandleQuickAction(container, controller, q)
                            inlineFeedback = res.replyText
                            if (res.openUrlInBrowser != null) {
                                onDismiss()
                                onSwitchToBrowse()
                            }
                        }
                    } else {
                        inlineFeedback = null
                        showConnectAiCard = true
                    }
                }
            }
        }
    }
}

@Composable
private fun QuickGridTile(
    @DrawableRes icon: Int,
    title: String,
    subtitle: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
) {
    val p = Xiu.palette
    val view = LocalView.current
    Row(
        modifier = modifier
            .xiuSurface(p, RoundedCornerShape(XiuRadius.Card), elevation = 1.dp)
            .border(0.5.dp, p.hairline, RoundedCornerShape(XiuRadius.Card))
            .clip(RoundedCornerShape(XiuRadius.Card))
            .clickable {
                SiftkeepHaptics.tick(view)
                onClick()
            }
            .padding(horizontal = 13.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Box(
            Modifier
                .clip(CircleShape)
                .background(p.surfaceMuted)
                .padding(8.dp),
            contentAlignment = Alignment.Center,
        ) {
            XiuIcon(icon, size = 18.dp, tint = p.ink, contentDescription = null)
        }
        Column(Modifier.weight(1f)) {
            Text(title, color = p.ink, fontSize = 13.5.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(subtitle, color = p.inkSecondary, fontSize = 11.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}
