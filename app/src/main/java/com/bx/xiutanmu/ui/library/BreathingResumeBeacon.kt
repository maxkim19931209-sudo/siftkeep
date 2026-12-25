package com.bx.xiutanmu.ui.library

import android.graphics.Bitmap
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.Image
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
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.core.settings.CompanionAppearance
import com.bx.xiutanmu.ui.common.MirrorSpiritMood
import com.bx.xiutanmu.ui.common.MirrorSpiritOrb
import com.bx.xiutanmu.ui.common.MirrorSpiritStateResolver
import com.bx.xiutanmu.ui.common.formatDuration
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import androidx.lifecycle.compose.collectAsStateWithLifecycle

/**
 * 与底部悬浮导航栏右侧并排一体的圆形呼吸律动微光浮标（直径 56dp，与底栏等高）：
 * - 浅色模式深曜黑高对比圆标 + 柔和封面主色径向光晕 + 4 根竖向错峰律动光带；
 * - 播放中 4 根光带波浪起伏（6dp ↔ 20dp），暂停时保持高低错落静帧（8/18/11/15dp）并柔和缓呼吸。
 */
@Composable
internal fun DockedGlowOrb(
    rec: DownloadEntity,
    container: AppContainer,
    isPlaying: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    val appearance by container.settings.companionAppearance.collectAsStateWithLifecycle(initialValue = CompanionAppearance.WATER_MIRROR)
    val inVault by container.inVaultSession.collectAsStateWithLifecycle()
    val listening by container.spiritListening.collectAsStateWithLifecycle()
    val thinking by container.spiritThinking.collectAsStateWithLifecycle()
    val happyPulse by container.spiritHappyPulse.collectAsStateWithLifecycle()
    val audioLevel by container.spiritAudioLevel.collectAsStateWithLifecycle()

    val isAudio = rec.kind == "AUDIO" || rec.mimeType.startsWith("audio/")
    var thumb by remember(rec.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(rec.id, rec.contentUri) {
        val uri = rec.contentUri ?: return@LaunchedEffect
        thumb = container.thumbnails.load(rec.id, uri, isAudio)
    }
    val glowBase = remember(thumb, p.isDark) { sampleMutedGlow(thumb, p.isDark) }

    // 默认外观：原创「澄镜小灵」（水镜光点风，纯 Canvas + Spring 物理弹性）
    if (appearance == CompanionAppearance.WATER_MIRROR) {
        val context = androidx.compose.ui.platform.LocalContext.current
        val isOnline = remember(isPlaying, inVault, listening, thinking) {
            com.bx.xiutanmu.core.ai.MediaKnowledgeEngine.isNetworkAvailable(context)
        }
        val isQuietHours = remember(isPlaying, inVault) {
            MirrorSpiritStateResolver.isQuietHour(java.time.LocalTime.now().hour)
        }
        val mood = MirrorSpiritStateResolver.resolve(
            inVault = inVault,
            listening = listening,
            thinking = thinking,
            happyPulse = happyPulse,
            offlineOrQuiet = !isOnline || isQuietHours,
            playing = isPlaying,
        )
        // 待机静置 3 秒后轻降透明度不挡视线，播放/交互时恢复清晰
        var idleDimmed by remember { mutableStateOf(false) }
        LaunchedEffect(mood) {
            if (mood == MirrorSpiritMood.IDLE) {
                kotlinx.coroutines.delay(3_000L)
                idleDimmed = true
            } else {
                idleDimmed = false
            }
        }
        val spiritAlpha by animateFloatAsState(
            targetValue = if (idleDimmed) 0.78f else 1f,
            animationSpec = tween(420),
            label = "spirit_idle_alpha",
        )
        MirrorSpiritOrb(
            mood = mood,
            size = 54.dp,
            glowTint = glowBase,
            audioLevel = audioLevel,
            enableDragSquish = true,
            onClick = {
                idleDimmed = false
                onClick()
            },
            modifier = modifier.alpha(spiritAlpha),
        )
        return
    }

    // 可选外观：极简光带（4 根竖条）
    val inf = rememberInfiniteTransition(label = "dock_orb_breath")
    val glowAlpha by inf.animateFloat(
        initialValue = 0.18f,
        targetValue = 0.42f,
        animationSpec = infiniteRepeatable(tween(1700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "dock_glow_alpha",
    )
    val pausedAlpha by inf.animateFloat(
        initialValue = 0.72f,
        targetValue = 0.92f,
        animationSpec = infiniteRepeatable(tween(2200, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "dock_paused_alpha",
    )
    val bar0 by inf.animateFloat(6f, 19f, infiniteRepeatable(tween(480, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "db0")
    val bar1 by inf.animateFloat(20f, 7f, infiniteRepeatable(tween(620, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "db1")
    val bar2 by inf.animateFloat(7f, 20f, infiniteRepeatable(tween(540, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "db2")
    val bar3 by inf.animateFloat(18f, 6f, infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse), label = "db3")

    val h0 by animateDpAsState(if (isPlaying) bar0.dp else 8.dp, tween(220), label = "dh0")
    val h1 by animateDpAsState(if (isPlaying) bar1.dp else 18.dp, tween(220), label = "dh1")
    val h2 by animateDpAsState(if (isPlaying) bar2.dp else 11.dp, tween(220), label = "dh2")
    val h3 by animateDpAsState(if (isPlaying) bar3.dp else 15.dp, tween(220), label = "dh3")

    val orbBg = if (p.isDark) Color(0xECECEEF2) else Color(0xEB1A1C20)
    val barColor = if (p.isDark) Color(0xFF14161A) else Color(0xFFF6F5F1)
    val borderColor = if (p.isDark) Color(0x40FFFFFF) else Color(0x28FFFFFF)

    Box(
        modifier = modifier
            .size(56.dp)
            .alpha(if (isPlaying) 1f else pausedAlpha),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(colors = listOf(glowBase.copy(alpha = glowAlpha), Color.Transparent)),
                    shape = CircleShape,
                ),
        )
        Box(
            Modifier
                .size(50.dp)
                .clip(CircleShape)
                .background(orbBg)
                .border(0.6.dp, borderColor, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(h0, h1, h2, h3).forEach { barH ->
                    Box(
                        Modifier
                            .width(2.8.dp)
                            .height(barH)
                            .clip(RoundedCornerShape(2.dp))
                            .background(barColor),
                    )
                }
            }
        }
    }
}

/** 点击底栏右侧呼吸圆标时就地向上弹出的轻量操作卡片（严格 `.clip` 裁切底边进度线不外溢） */
@Composable
internal fun ExpandedResumePopupCard(
    rec: DownloadEntity,
    container: AppContainer,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    showNext: Boolean,
    onOpenFullPlayer: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val isAudio = rec.kind == "AUDIO" || rec.mimeType.startsWith("audio/")
    var thumb by remember(rec.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(rec.id, rec.contentUri) {
        val uri = rec.contentUri ?: return@LaunchedEffect
        thumb = container.thumbnails.load(rec.id, uri, isAudio)
    }
    ExpandedResumeCard(
        rec = rec,
        thumb = thumb,
        isAudio = isAudio,
        positionMs = positionMs,
        durationMs = durationMs,
        isPlaying = isPlaying,
        showNext = showNext,
        onOpenFullPlayer = onOpenFullPlayer,
        onTogglePlay = onTogglePlay,
        onNext = onNext,
        onDismiss = onDismiss,
        modifier = modifier,
    )
}

/** 底部「呼吸律动微光光标」与弹簧展开续播卡片 */
@Composable
internal fun BreathingResumeBeacon(
    rec: DownloadEntity,
    container: AppContainer,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    showNext: Boolean,
    expanded: Boolean,
    onExpandChange: (Boolean) -> Unit,
    onInteract: () -> Unit,
    onOpenFullPlayer: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    val isAudio = rec.kind == "AUDIO" || rec.mimeType.startsWith("audio/")
    var thumb by remember(rec.id) { mutableStateOf<Bitmap?>(null) }
    LaunchedEffect(rec.id, rec.contentUri) {
        val uri = rec.contentUri ?: return@LaunchedEffect
        thumb = container.thumbnails.load(rec.id, uri, isAudio)
    }
    val glowBase = remember(thumb, p.isDark) { sampleMutedGlow(thumb, p.isDark) }

    Box(
        modifier = modifier.fillMaxWidth(),
        contentAlignment = Alignment.Center,
    ) {
        AnimatedContent(
            targetState = expanded,
            transitionSpec = {
                (fadeIn(tween(200)) + scaleIn(
                    initialScale = 0.92f,
                    animationSpec = spring(
                        dampingRatio = Spring.DampingRatioNoBouncy,
                        stiffness = Spring.StiffnessMediumLow,
                    ),
                )) togetherWith (fadeOut(tween(150)) + scaleOut(targetScale = 0.94f))
            },
            label = "resume_beacon_morph",
        ) { isExpanded ->
            if (!isExpanded) {
                CollapsedGlowOrb(
                    isPlaying = isPlaying,
                    glowBase = glowBase,
                    onClick = {
                        onInteract()
                        onExpandChange(true)
                    },
                )
            } else {
                ExpandedResumeCard(
                    rec = rec,
                    thumb = thumb,
                    isAudio = isAudio,
                    positionMs = positionMs,
                    durationMs = durationMs,
                    isPlaying = isPlaying,
                    showNext = showNext,
                    onOpenFullPlayer = {
                        onExpandChange(false)
                        onOpenFullPlayer()
                    },
                    onTogglePlay = {
                        onInteract()
                        onTogglePlay()
                    },
                    onNext = {
                        onInteract()
                        onNext()
                    },
                    onDismiss = {
                        onExpandChange(false)
                        onDismiss()
                    },
                    modifier = Modifier.padding(horizontal = 16.dp),
                )
            }
        }
    }
}

@Composable
private fun CollapsedGlowOrb(
    isPlaying: Boolean,
    glowBase: Color,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    val inf = rememberInfiniteTransition(label = "orb_breath")
    // 外层封面主色径向光晕缓慢呼吸（alpha 0.18 ↔ 0.42）
    val glowAlpha by inf.animateFloat(
        initialValue = 0.18f,
        targetValue = 0.42f,
        animationSpec = infiniteRepeatable(
            animation = tween(1700, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "glow_alpha",
    )
    // 暂停时整体透明度柔和缓呼吸（0.70 ↔ 0.90）
    val pausedAlpha by inf.animateFloat(
        initialValue = 0.70f,
        targetValue = 0.90f,
        animationSpec = infiniteRepeatable(
            animation = tween(2200, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "paused_alpha",
    )
    // 4 根竖向圆角光带（宽 3dp、间距 3.5dp）：不同周期错峰持续波浪起伏（6dp ↔ 20dp）
    val bar0 by inf.animateFloat(
        initialValue = 6f,
        targetValue = 19f,
        animationSpec = infiniteRepeatable(tween(480, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar0",
    )
    val bar1 by inf.animateFloat(
        initialValue = 20f,
        targetValue = 7f,
        animationSpec = infiniteRepeatable(tween(620, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar1",
    )
    val bar2 by inf.animateFloat(
        initialValue = 7f,
        targetValue = 20f,
        animationSpec = infiniteRepeatable(tween(540, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar2",
    )
    val bar3 by inf.animateFloat(
        initialValue = 18f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(tween(700, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar3",
    )

    // 暂停时保持高低错落的静帧光带（8dp / 18dp / 11dp / 15dp），绝不缩成 4 个圆点
    val h0 by animateDpAsState(if (isPlaying) bar0.dp else 8.dp, tween(220), label = "h0")
    val h1 by animateDpAsState(if (isPlaying) bar1.dp else 18.dp, tween(220), label = "h1")
    val h2 by animateDpAsState(if (isPlaying) bar2.dp else 11.dp, tween(220), label = "h2")
    val h3 by animateDpAsState(if (isPlaying) bar3.dp else 15.dp, tween(220), label = "h3")

    // 高反差材质：浅色模式用深曜黑微胶囊 + 暖白光带；暗色模式用浅雾白微胶囊 + 深炭光带
    val capsuleBg = if (p.isDark) Color(0xE8ECEEF2) else Color(0xE61A1C20)
    val barColor = if (p.isDark) Color(0xFF14161A) else Color(0xFFF6F5F1)
    val borderColor = if (p.isDark) Color(0x40FFFFFF) else Color(0x28FFFFFF)
    val effectiveContainerAlpha = if (isPlaying) 1f else pausedAlpha
    val capsuleShape = RoundedCornerShape(18.dp)

    // 外层比胶囊大 14dp 承载低饱和封面主色径向光晕，内层为 52x36dp 高对比微胶囊
    Box(
        modifier = modifier
            .size(width = 68.dp, height = 50.dp)
            .alpha(effectiveContainerAlpha),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(glowBase.copy(alpha = glowAlpha), Color.Transparent),
                    ),
                    shape = RoundedCornerShape(25.dp),
                ),
        )
        Box(
            Modifier
                .size(width = 52.dp, height = 36.dp)
                .clip(capsuleShape)
                .background(capsuleBg)
                .border(0.6.dp, borderColor, capsuleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(3.5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(h0, h1, h2, h3).forEach { barH ->
                    Box(
                        Modifier
                            .width(3.dp)
                            .height(barH)
                            .clip(RoundedCornerShape(2.dp))
                            .background(barColor),
                    )
                }
            }
        }
    }
}

@Composable
private fun ExpandedResumeCard(
    rec: DownloadEntity,
    thumb: Bitmap?,
    isAudio: Boolean,
    positionMs: Long,
    durationMs: Long,
    isPlaying: Boolean,
    showNext: Boolean,
    onOpenFullPlayer: () -> Unit,
    onTogglePlay: () -> Unit,
    onNext: () -> Unit,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    val progress = if (durationMs > 0L) (positionMs.toFloat() / durationMs).coerceIn(0f, 1f) else 0f
    val posStr = formatDuration(positionMs / 1000.0) ?: "00:00"
    val durStr = formatDuration(durationMs / 1000.0)
    val subText = if (durStr != null) "$posStr / $durStr" else posStr
    val cardShape = RoundedCornerShape(20.dp)

    Column(
        modifier = modifier
            .fillMaxWidth()
            .xiuSurface(p, cardShape, elevation = 6.dp, opaque = true)
            .clip(cardShape),
    ) {
        Row(
            Modifier
                .fillMaxWidth()
                .height(60.dp)
                .padding(start = 10.dp, end = 6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // 左侧 40x40dp 缩略图 + 中间标题区：点击直进全屏暗房播放器
            Row(
                Modifier
                    .weight(1f)
                    .clickable(onClick = onOpenFullPlayer),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Box(
                    Modifier
                        .size(40.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(p.surfaceMuted),
                    contentAlignment = Alignment.Center,
                ) {
                    if (thumb != null) {
                        Image(
                            bitmap = thumb.asImageBitmap(),
                            contentDescription = rec.fileName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else if (isAudio) {
                        Image(
                            painter = painterResource(R.drawable.cover_audio_disc),
                            contentDescription = rec.fileName,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.fillMaxSize(),
                        )
                    } else {
                        XiuIcon(R.drawable.ic_video, size = 18.dp, tint = p.inkMuted, contentDescription = null)
                    }
                }
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        rec.fileName.substringBeforeLast('.').ifBlank { rec.fileName },
                        color = p.ink,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Spacer(Modifier.height(2.dp))
                    Text(
                        subText,
                        color = p.inkMuted,
                        fontSize = 11.sp,
                        style = TextStyle(fontFeatureSettings = "tnum"),
                        maxLines = 1,
                    )
                }
            }
            Spacer(Modifier.width(6.dp))
            Box(
                Modifier
                    .size(34.dp)
                    .clip(CircleShape)
                    .background(p.ink)
                    .clickable(onClick = onTogglePlay),
                contentAlignment = Alignment.Center,
            ) {
                XiuIcon(
                    res = if (isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                    size = 16.dp,
                    tint = p.onInk,
                    contentDescription = stringResource(if (isPlaying) R.string.coreui_cd_pause else R.string.coreui_cd_resume_play),
                )
            }
            if (showNext) {
                Spacer(Modifier.width(2.dp))
                Box(
                    Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .clickable(onClick = onNext),
                    contentAlignment = Alignment.Center,
                ) {
                    XiuIcon(R.drawable.ic_skip_next, size = 17.dp, tint = p.ink, contentDescription = stringResource(R.string.coreui_cd_next_track))
                }
            }
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                XiuIcon(R.drawable.ic_close, size = 15.dp, tint = p.inkMuted, contentDescription = stringResource(R.string.coreui_cd_close_resume))
            }
        }
        // 底边 2dp 细进度线（由根 Column .clip(cardShape) 严丝合缝裁切，绝不外溢）
        Box(
            Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(p.surfaceMuted),
        ) {
            if (progress > 0f) {
                Box(
                    Modifier
                        .fillMaxWidth(progress)
                        .height(2.dp)
                        .background(p.ink),
                )
            }
        }
    }
}

/** 轻量采样封面低饱和主色，用于微光光标外圈极淡呼吸光晕（零额外依赖） */
private fun sampleMutedGlow(bmp: Bitmap?, isDark: Boolean): Color {
    if (bmp == null || bmp.width <= 0 || bmp.height <= 0) {
        return if (isDark) Color(0xFF7B93B8) else Color(0xFF5A6B82)
    }
    return runCatching {
        val stepX = (bmp.width / 4).coerceAtLeast(1)
        val stepY = (bmp.height / 4).coerceAtLeast(1)
        var r = 0L
        var g = 0L
        var b = 0L
        var n = 0
        for (x in stepX / 2 until bmp.width step stepX) {
            for (y in stepY / 2 until bmp.height step stepY) {
                val c = bmp.getPixel(x, y)
                r += (c shr 16) and 0xFF
                g += (c shr 8) and 0xFF
                b += c and 0xFF
                n++
            }
        }
        if (n == 0) return if (isDark) Color(0xFF7B93B8) else Color(0xFF5A6B82)
        val avgR = (r / n).toInt()
        val avgG = (g / n).toInt()
        val avgB = (b / n).toInt()
        Color(avgR, avgG, avgB)
    }.getOrDefault(if (isDark) Color(0xFF7B93B8) else Color(0xFF5A6B82))
}
