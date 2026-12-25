package com.bx.xiutanmu.ui.mine

import android.content.Intent
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.components.XiuIcon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.core.echo.DailyEchoRepository
import com.bx.xiutanmu.core.echo.EchoRange
import com.bx.xiutanmu.core.echo.EchoStats
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.launch
import java.time.LocalDate

/**
 * 澄镜足迹 · 昨日回响详情页：
 * - 支持切换「昨日 | 本周 | 本月 | 年度」；
 * - 100% 本地 SQLite 实时统计（零 Token）；
 * - 按日缓存 AI 走心短评（每日最多 1 次，提供「生成昨日短评」手动按钮与可选自动开关）；
 * - 支持一键生成并保存冷雾风竖屏分享长图。
 */
@Composable
fun DailyEchoOverlay(
    container: AppContainer,
    companionDays: Long,
    onClose: () -> Unit,
) {
    val palette = Xiu.palette
    val context = LocalContext.current
    val scope = rememberCoroutineScope()

    var selectedRange by remember { mutableStateOf(EchoRange.YESTERDAY) }
    val statsFlow = remember(selectedRange) { container.dailyEcho.observeStats(selectedRange) }
    val stats by statsFlow.collectAsState(
        initial = EchoStats(
            range = selectedRange,
            startDate = "",
            endDate = "",
            totalDurationSeconds = 0L,
            totalEvents = 0,
            videoCount = 0,
            audioCount = 0,
            documentCount = 0,
            noteCount = 0,
            aiActionCount = 0,
            mutedPopupsCount = 0,
            topReplayedTitle = null,
            topReplayedCount = 0,
            latestActiveTime = null,
            activeDaysCount = 0,
        ),
    )

    val yesterdayDate = remember { DailyEchoRepository.dateBoundsFor(EchoRange.YESTERDAY, LocalDate.now()).first }
    val commentKeyDate = if (selectedRange == EchoRange.YESTERDAY) yesterdayDate else "${selectedRange.name.lowercase()}_${stats.endDate}"
    val cachedComment by remember(commentKeyDate) {
        container.dailyEcho.observeCachedComment(commentKeyDate)
    }.collectAsState(initial = null)

    val aiEnabled by container.settings.aiEnabled.collectAsState(initial = false)
    val aiBaseUrl by container.settings.aiBaseUrl.collectAsState(initial = "")
    val aiModel by container.settings.aiModel.collectAsState(initial = "")
    val autoAiComment by container.settings.echoAutoAiComment.collectAsState(initial = false)
    val morningNotify by container.settings.echoMorningNotify.collectAsState(initial = false)

    var generatingAi by remember { mutableStateOf(false) }
    var aiErrorHint by remember { mutableStateOf<String?>(null) }
    var exportingCard by remember { mutableStateOf(false) }

    // 若用户主动开启了「次日早上自动生成 AI 短评」且昨日尚无缓存且有记录，自动生成一次（每日至多 1 次）
    LaunchedEffect(selectedRange, autoAiComment, stats.isQuiet, cachedComment?.comment, aiEnabled) {
        if (selectedRange == EchoRange.YESTERDAY && autoAiComment && !stats.isQuiet && cachedComment == null && aiEnabled && !generatingAi) {
            generatingAi = true
            aiErrorHint = null
            val res = container.dailyEcho.generateOrLoadAiComment(
                date = commentKeyDate,
                stats = stats,
                aiEnabled = aiEnabled,
                baseUrl = aiBaseUrl,
                model = aiModel,
            )
            res.onFailure { aiErrorHint = it.message }
            generatingAi = false
        }
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(palette.background)
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .verticalScroll(rememberScrollState())
                .padding(horizontal = 20.dp, vertical = 14.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            // 顶栏
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    CircleIconButton(
                        icon = R.drawable.ic_back,
                        contentDescription = "返回",
                        onClick = onClose,
                    )
                    Column {
                        Text(
                            text = "澄镜足迹",
                            color = palette.ink,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "已守护第 $companionDays 天 · 本地零追踪统计",
                            color = palette.inkSecondary,
                            fontSize = 12.sp,
                        )
                    }
                }
                PillButton(
                    text = if (exportingCard) "生成中…" else "分享长图",
                    filled = true,
                    enabled = !exportingCard,
                    onClick = {
                        if (exportingCard) return@PillButton
                        scope.launch {
                            exportingCard = true
                            val result = container.dailyEcho.exportShareCard(
                                stats = stats,
                                comment = cachedComment?.comment,
                                companionDays = companionDays,
                                darkTheme = palette.isDark,
                            )
                            exportingCard = false
                            result.onSuccess { uri ->
                                Toast.makeText(context, "已保存竖屏长图至相册", Toast.LENGTH_SHORT).show()
                                runCatching {
                                    val shareIntent = Intent(Intent.ACTION_SEND).apply {
                                        type = "image/png"
                                        putExtra(Intent.EXTRA_STREAM, uri)
                                        addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                                    }
                                    context.startActivity(Intent.createChooser(shareIntent, "分享澄镜足迹"))
                                }
                            }.onFailure { e ->
                                Toast.makeText(context, "保存长图失败：${e.message}", Toast.LENGTH_SHORT).show()
                            }
                        }
                    },
                )
            }

            // 周期切换胶囊：昨日 | 本周 | 本月 | 年度
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(16.dp))
                    .background(palette.surfaceMuted)
                    .padding(4.dp),
                horizontalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                EchoRange.entries.forEach { range ->
                    val active = range == selectedRange
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(12.dp))
                            .background(if (active) palette.surface else palette.surfaceMuted)
                            .clickable {
                                selectedRange = range
                                aiErrorHint = null
                            }
                            .padding(vertical = 8.dp),
                        contentAlignment = Alignment.Center,
                    ) {
                        Text(
                            text = range.label,
                            color = if (active) palette.ink else palette.inkSecondary,
                            fontSize = 13.sp,
                            fontWeight = if (active) FontWeight.SemiBold else FontWeight.Normal,
                        )
                    }
                }
            }

            // 主统计卡（100% 本地 SQLite 实时计算）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.surface)
                    .border(0.5.dp, palette.hairline, RoundedCornerShape(20.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        text = if (stats.startDate == stats.endDate) stats.startDate else "${stats.startDate} ~ ${stats.endDate}",
                        color = palette.inkSecondary,
                        fontSize = 12.sp,
                        fontFamily = FontFamily.Monospace,
                    )
                    Text(
                        text = if (stats.isQuiet) "安静留白" else "活跃 ${stats.activeDaysCount} 天",
                        color = palette.inkSecondary,
                        fontSize = 12.sp,
                    )
                }

                if (stats.isQuiet) {
                    Column(
                        modifier = Modifier.padding(vertical = 12.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = if (selectedRange == EchoRange.YESTERDAY) "昨天很安静" else "${selectedRange.label}暂无足迹",
                            color = palette.ink,
                            fontSize = 20.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                        Text(
                            text = "听音、观影、阅读文档或 AI 提炼都会在本地轻轻记下一笔，加密保险箱内容始终完全隔离。",
                            color = palette.inkSecondary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                    }
                } else {
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text(
                            text = "沉浸听 / 看 / 读时长",
                            color = palette.inkSecondary,
                            fontSize = 12.sp,
                        )
                        Text(
                            text = DailyEchoRepository.formatDurationCompact(stats.totalDurationSeconds),
                            color = palette.ink,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            fontFamily = FontFamily.Monospace,
                        )
                    }

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        EchoMetricCell(
                            label = "视频 / 音频",
                            value = "${stats.videoCount} / ${stats.audioCount}",
                            modifier = Modifier.weight(1f),
                        )
                        EchoMetricCell(
                            label = "文档 / 笔记",
                            value = "${stats.documentCount} / ${stats.noteCount}",
                            modifier = Modifier.weight(1f),
                        )
                    }
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        EchoMetricCell(
                            label = "AI 提炼",
                            value = "${stats.aiActionCount} 次",
                            modifier = Modifier.weight(1f),
                        )
                        EchoMetricCell(
                            label = "静音弹窗与跳转",
                            value = "${stats.mutedPopupsCount} 次",
                            modifier = Modifier.weight(1f),
                        )
                    }

                    if (!stats.topReplayedTitle.isNullOrBlank() || !stats.latestActiveTime.isNullOrBlank()) {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(palette.surfaceMuted)
                                .padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            if (!stats.topReplayedTitle.isNullOrBlank()) {
                                Text(
                                    text = "最常回放：《${stats.topReplayedTitle}》（${stats.topReplayedCount} 次）",
                                    color = palette.ink,
                                    fontSize = 13.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            if (!stats.latestActiveTime.isNullOrBlank()) {
                                Text(
                                    text = "最晚陪伴时刻：${stats.latestActiveTime}",
                                    color = palette.inkSecondary,
                                    fontSize = 12.sp,
                                    fontFamily = FontFamily.Monospace,
                                )
                            }
                        }
                    }
                }
            }

            // AI 走心短评卡片（按日缓存，每日至多 1 次）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.surface)
                    .border(0.5.dp, palette.hairline, RoundedCornerShape(20.dp))
                    .padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        XiuIcon(
                            res = R.drawable.ic_sparkles,
                            size = 16.dp,
                            tint = palette.ink,
                            contentDescription = null,
                        )
                        Text(
                            text = "AI 晨间短评",
                            color = palette.ink,
                            fontSize = 15.sp,
                            fontWeight = FontWeight.SemiBold,
                        )
                    }
                    Text(
                        text = if (cachedComment != null) "已按日缓存" else "每日至多 1 次",
                        color = palette.inkMuted,
                        fontSize = 11.sp,
                    )
                }

                when {
                    cachedComment != null -> {
                        Text(
                            text = cachedComment!!.comment,
                            color = palette.ink,
                            fontSize = 14.sp,
                            lineHeight = 22.sp,
                        )
                    }
                    generatingAi -> {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            modifier = Modifier.padding(vertical = 8.dp),
                        ) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                strokeWidth = 2.dp,
                                color = palette.ink,
                            )
                            Text("正在为你整理两三句短评…", color = palette.inkSecondary, fontSize = 13.sp)
                        }
                    }
                    else -> {
                        Text(
                            text = aiErrorHint
                                ?: if (stats.isQuiet) {
                                    "当前周期暂无活动记录，待有听读足迹后可生成短评。"
                                } else {
                                    "默认不自动消耗额度，需要时点击下方按钮生成 2–3 句短评并永久缓存到本地。"
                                },
                            color = palette.inkSecondary,
                            fontSize = 13.sp,
                            lineHeight = 19.sp,
                        )
                        if (!stats.isQuiet) {
                            PillButton(
                                text = "生成${selectedRange.label}短评",
                                filled = false,
                                onClick = {
                                    scope.launch {
                                        generatingAi = true
                                        aiErrorHint = null
                                        val res = container.dailyEcho.generateOrLoadAiComment(
                                            date = commentKeyDate,
                                            stats = stats,
                                            aiEnabled = aiEnabled,
                                            baseUrl = aiBaseUrl,
                                            model = aiModel,
                                        )
                                        res.onFailure { aiErrorHint = it.message }
                                        generatingAi = false
                                    }
                                },
                            )
                        }
                    }
                }
            }

            // 偏好开关（全部默认关闭，零打扰、零偷扣额度）
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(20.dp))
                    .background(palette.surface)
                    .border(0.5.dp, palette.hairline, RoundedCornerShape(20.dp))
                    .padding(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 12.dp)) {
                        Text("次日早上自动生成 AI 短评", color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text("默认关闭，开启后有昨日记录时每日至多调用 1 次", color = palette.inkSecondary, fontSize = 12.sp)
                    }
                    Switch(
                        checked = autoAiComment,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settings.setEchoAutoAiComment(enabled) }
                        },
                    )
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Row(
                        modifier = Modifier.weight(1f).padding(end = 12.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        XiuIcon(
                            res = R.drawable.ic_shield,
                            size = 18.dp,
                            tint = palette.inkSecondary,
                            contentDescription = null,
                        )
                        Column {
                            Text("次日早上推送昨日回响", color = palette.ink, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                            Text("有记录时次日 08:30 本地轻提醒", color = palette.inkSecondary, fontSize = 12.sp, maxLines = 1)
                        }
                    }
                    Switch(
                        checked = morningNotify,
                        onCheckedChange = { enabled ->
                            scope.launch { container.settings.setEchoMorningNotify(enabled) }
                        },
                    )
                }
            }

            // 隐私隔离说明
            Text(
                text = "隐私承诺：加密保险箱内的音视频、文档与笔记绝不写入足迹表，不参与统计、短评或分享长图。",
                color = palette.inkMuted,
                fontSize = 11.sp,
                lineHeight = 16.sp,
                modifier = Modifier.padding(horizontal = 4.dp),
            )
            Spacer(Modifier.height(16.dp))
        }
    }
}

@Composable
private fun EchoMetricCell(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    val palette = Xiu.palette
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(palette.surfaceMuted)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(text = label, color = palette.inkSecondary, fontSize = 11.sp)
        Text(
            text = value,
            color = palette.ink,
            fontSize = 16.sp,
            fontWeight = FontWeight.SemiBold,
            fontFamily = FontFamily.Monospace,
        )
    }
}
