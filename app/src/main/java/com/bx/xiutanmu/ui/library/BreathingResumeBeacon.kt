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
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.database.DownloadEntity
import com.bx.xiutanmu.ui.common.formatDuration
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface

/**
 * 底部「呼吸律动微光光标」与弹簧展开续播卡片：
 * - 收起态（默认）：44x44dp 圆形高通透毛玻璃浮标 + 极淡封面主色外发光 + 4 根 2.5dp 细圆角律动光带；
 *   播放中错峰呼吸起伏，暂停时收平静止并柔和渐隐至 0.50f，零厚重阴影、零宽缝遮挡。
 * - 展开态：弹簧动画就地展开为圆角 20dp 操作卡（严格 `.clip` 裁切底边 2dp 进度线不外溢）。
 */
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
        contentAlignment = Alignment.CenterEnd,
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
                    modifier = Modifier.padding(end = 16.dp),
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
    val breathAlpha by inf.animateFloat(
        initialValue = 0.14f,
        targetValue = 0.36f,
        animationSpec = infiniteRepeatable(
            animation = tween(1600, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "glow_alpha",
    )
    // 4 根 2.5dp 细圆角光带错峰律动
    val bar0 by inf.animateFloat(
        initialValue = 5f,
        targetValue = 16f,
        animationSpec = infiniteRepeatable(tween(540, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar0",
    )
    val bar1 by inf.animateFloat(
        initialValue = 17f,
        targetValue = 6f,
        animationSpec = infiniteRepeatable(tween(680, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar1",
    )
    val bar2 by inf.animateFloat(
        initialValue = 7f,
        targetValue = 19f,
        animationSpec = infiniteRepeatable(tween(600, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar2",
    )
    val bar3 by inf.animateFloat(
        initialValue = 14f,
        targetValue = 5f,
        animationSpec = infiniteRepeatable(tween(720, easing = FastOutSlowInEasing), RepeatMode.Reverse),
        label = "bar3",
    )

    val containerAlpha by animateFloatAsState(
        targetValue = if (isPlaying) 1f else 0.50f,
        animationSpec = tween(260),
        label = "orb_alpha",
    )
    val h0 by animateDpAsState(if (isPlaying) bar0.dp else 4.dp, tween(220), label = "h0")
    val h1 by animateDpAsState(if (isPlaying) bar1.dp else 4.dp, tween(220), label = "h1")
    val h2 by animateDpAsState(if (isPlaying) bar2.dp else 4.dp, tween(220), label = "h2")
    val h3 by animateDpAsState(if (isPlaying) bar3.dp else 4.dp, tween(220), label = "h3")

    val glassBg = if (p.isDark) Color(0xCC16181D) else Color(0xDCFFFFFF)
    val effectiveGlowAlpha = if (isPlaying) breathAlpha else 0.06f

    // 外圈 54dp 承载极淡径向封面主色微光，内圆 44dp 为高通透毛玻璃浮标
    Box(
        modifier = modifier
            .size(54.dp)
            .alpha(containerAlpha),
        contentAlignment = Alignment.Center,
    ) {
        Box(
            Modifier
                .fillMaxSize()
                .background(
                    Brush.radialGradient(
                        colors = listOf(glowBase.copy(alpha = effectiveGlowAlpha), Color.Transparent),
                    ),
                    shape = CircleShape,
                ),
        )
        Box(
            Modifier
                .size(44.dp)
                .clip(CircleShape)
                .background(glassBg)
                .border(0.6.dp, p.glassBorder, CircleShape)
                .clickable(onClick = onClick),
            contentAlignment = Alignment.Center,
        ) {
            Row(
                horizontalArrangement = Arrangement.spacedBy(2.8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                listOf(h0, h1, h2, h3).forEach { barH ->
                    Box(
                        Modifier
                            .width(2.5.dp)
                            .height(barH)
                            .clip(RoundedCornerShape(2.dp))
                            .background(p.ink),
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
                    contentDescription = if (isPlaying) "暂停" else "继续播放",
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
                    XiuIcon(R.drawable.ic_skip_next, size = 17.dp, tint = p.ink, contentDescription = "下一条")
                }
            }
            Box(
                Modifier
                    .size(32.dp)
                    .clip(CircleShape)
                    .clickable(onClick = onDismiss),
                contentAlignment = Alignment.Center,
            ) {
                XiuIcon(R.drawable.ic_close, size = 15.dp, tint = p.inkMuted, contentDescription = "关闭续播")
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
