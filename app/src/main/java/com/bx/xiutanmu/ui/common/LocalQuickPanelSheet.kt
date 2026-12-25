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
import androidx.compose.ui.res.stringResource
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
                com.bx.xiutanmu.ui.components.SiftkeepMascot(
                    state = if (playerState.isPlaying) {
                        com.bx.xiutanmu.ui.components.MascotState.SPEAKING
                    } else {
                        com.bx.xiutanmu.ui.components.MascotState.IDLE
                    },
                    size = 36.dp,
                    enableTouchLook = false,
                    compact = true,
                )
                Text(
                    text = stringResource(R.string.aim_local_panel_title),
                    color = p.ink,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.weight(1f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                CircleIconButton(R.drawable.ic_close, stringResource(R.string.aim_close), size = 32.dp, iconSize = 16.dp, onClick = onDismiss)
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
                            text = stringResource(if (playerState.isPlaying) R.string.aim_now_playing else R.string.aim_paused),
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
                    PillButton(stringResource(if (playerState.isPlaying) R.string.aim_pause else R.string.aim_resume), filled = true) {
                        SiftkeepHaptics.tick(view)
                        container.player.togglePlayPause()
                    }
                    PillButton(stringResource(R.string.aim_forward_15s)) {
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
                        text = stringResource(R.string.aim_detect_save_page),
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
                        title = stringResource(R.string.aim_tile_echo),
                        subtitle = stringResource(R.string.aim_tile_echo_sub),
                        modifier = Modifier.weight(1f),
                    ) {
                        onDismiss()
                        onOpenEcho()
                    }
                    QuickGridTile(
                        icon = R.drawable.ic_search,
                        title = stringResource(R.string.aim_tile_search),
                        subtitle = stringResource(R.string.aim_tile_search_sub),
                        modifier = Modifier.weight(1f),
                    ) {
                        onDismiss()
                        onJumpLibrarySearch()
                    }
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    QuickGridTile(
                        icon = R.drawable.ic_book,
                        title = stringResource(R.string.aim_tile_note),
                        subtitle = stringResource(R.string.aim_tile_note_sub),
                        modifier = Modifier.weight(1f),
                    ) {
                        showSleepPicker = false
                        showQuickNote = !showQuickNote
                    }
                    QuickGridTile(
                        icon = R.drawable.ic_volume,
                        title = stringResource(R.string.aim_tile_sleep),
                        subtitle = if (playerState.sleepRemainingMin > 0) {
                            stringResource(R.string.aim_sleep_remaining_min, playerState.sleepRemainingMin)
                        } else {
                            stringResource(R.string.aim_tile_sleep_sub)
                        },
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
                        title = stringResource(R.string.aim_tile_clean),
                        subtitle = if (orphanBytes > 0L) {
                            stringResource(R.string.aim_clean_orphan_mb, orphanMb.coerceAtLeast(1))
                        } else {
                            stringResource(R.string.aim_tile_clean_sub)
                        },
                        modifier = Modifier.weight(1f),
                    ) {
                        onDismiss()
                        onOpenPluginClean()
                    }
                    QuickGridTile(
                        icon = R.drawable.ic_settings,
                        title = stringResource(R.string.aim_tile_connect_ai),
                        subtitle = stringResource(R.string.aim_tile_connect_ai_sub),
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
                            Text(stringResource(R.string.aim_quick_note_placeholder), color = p.inkMuted, fontSize = 13.sp)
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
                        PillButton(stringResource(R.string.aim_save_to_library), filled = true, enabled = noteDraft.isNotBlank()) {
                            val body = noteDraft.trim()
                            if (body.isEmpty()) return@PillButton
                            noteDraft = ""
                            showQuickNote = false
                            onDismiss()
                            scope.launch(Dispatchers.IO) {
                                val defaultTitle = context.getString(R.string.aim_quick_note_default_title)
                                val noteTag = context.getString(R.string.aim_tag_note)
                                val title = body.lineSequence().firstOrNull { it.isNotBlank() }?.take(22) ?: defaultTitle
                                val saved = container.downloads.saveQuickNote(title = title, body = body, tag = noteTag)
                                runCatching { LibraryFtsIndex.upsert(container.database, saved.id, title, noteTag, body) }
                                container.dailyEcho.recordActivity(itemId = saved.id, itemType = "note", title = title, action = "note_created")
                                withContext(Dispatchers.Main) {
                                    context.toast(context.getString(R.string.aim_quick_note_saved, title))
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
                        PillButton(stringResource(R.string.aim_minutes_short, mins), modifier = Modifier.weight(1f)) {
                            SiftkeepHaptics.tick(view)
                            container.player.setSleepTimer(mins)
                            showSleepPicker = false
                            context.toast(context.getString(R.string.aim_sleep_set_minutes, mins))
                        }
                    }
                    PillButton(stringResource(R.string.aim_sleep_after_current_short), modifier = Modifier.weight(1.1f)) {
                        SiftkeepHaptics.tick(view)
                        container.player.setSleepAfterCurrent()
                        showSleepPicker = false
                        context.toast(context.getString(R.string.aim_sleep_after_current_toast))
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
                        text = stringResource(R.string.aim_local_panel_need_ai),
                        color = p.inkSecondary,
                        fontSize = 12.5.sp,
                        lineHeight = 18.sp,
                        modifier = Modifier.weight(1f),
                    )
                    PillButton(stringResource(R.string.aim_go_connect_ai), filled = true) {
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
                        Text(stringResource(R.string.aim_local_panel_input_hint), color = p.inkMuted, fontSize = 13.sp)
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
                PillButton(stringResource(R.string.aim_send), filled = inputText.isNotBlank(), enabled = inputText.isNotBlank()) {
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
