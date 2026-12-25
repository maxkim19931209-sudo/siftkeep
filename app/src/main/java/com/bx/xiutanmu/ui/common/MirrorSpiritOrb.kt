package com.bx.xiutanmu.ui.common

import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.sin
import kotlin.random.Random

/**
 * 澄镜小灵（水镜光点风）的活体情绪状态。
 * 优先级由 [MirrorSpiritStateResolver.resolve] 统一裁决，确保保险箱永远完全静默。
 */
enum class MirrorSpiritMood {
    /** 待机：柔和慢呼吸，每 4–7 秒轻眨一次，下方镜面水波线微幅荡漾 */
    IDLE,
    /** 活跃/播放：光点微亮、水波线随节律柔波起伏 */
    PLAYING,
    /** 倾听/录音：光点专注微聚，水波线随麦克风音量实时跳动成涟漪 */
    LISTENING,
    /** 思考/检索：光点与水波融合成缓慢扩散的同心水纹（沉思映照） */
    THINKING,
    /** 早安/任务完成：光点轻弯成细小柔弧，镜面斜向高光轻闪并微微弹跳 */
    HAPPY,
    /** 离线/静音时段：冷雾低饱和度，光点合拢成平静水平镜面微光 */
    OFFLINE_QUIET,
    /** 加密保险箱：完全静默暗态，不映照内容、不弹窗、不记录 */
    VAULT_SILENT,
}

/** 纯 Kotlin 状态优先级裁决器（便于单元测试覆盖全部边界） */
object MirrorSpiritStateResolver {
    /** 深夜静音时段（23:00–06:59） */
    fun isQuietHour(hour: Int): Boolean = hour >= 23 || hour < 7

    fun resolve(
        inVault: Boolean = false,
        listening: Boolean = false,
        thinking: Boolean = false,
        happyPulse: Boolean = false,
        offlineOrQuiet: Boolean = false,
        playing: Boolean = false,
    ): MirrorSpiritMood = when {
        inVault -> MirrorSpiritMood.VAULT_SILENT
        listening -> MirrorSpiritMood.LISTENING
        thinking -> MirrorSpiritMood.THINKING
        happyPulse -> MirrorSpiritMood.HAPPY
        offlineOrQuiet -> MirrorSpiritMood.OFFLINE_QUIET
        playing -> MirrorSpiritMood.PLAYING
        else -> MirrorSpiritMood.IDLE
    }
}

/**
 * 澄镜原创伴侣形象「澄镜小灵」（水镜光点风，纯 Compose Canvas + Spring 物理弹性，零外部图片/Lottie 依赖）：
 * - 本体：圆角光学镜片鹅卵石（默认 52dp），深曜烟灰半透玻璃底色 + 1dp 极细冷雾折射内描边 + 可随手势偏移的斜向雾面高光；
 * - 灵态特征：一对微小柔光星点/水滴瞳（间距偏宽、带极淡晕染，绝非粗白竖条），下方配一条 1.5dp 极细镜面水波线（含微弱对称倒影）；
 * - 支持全部 7 种活体状态与轻按/拖动果冻弹性形变。
 */
@Composable
fun MirrorSpiritOrb(
    mood: MirrorSpiritMood,
    modifier: Modifier = Modifier,
    size: Dp = 52.dp,
    glowTint: Color = Color(0xFF9EB4CE),
    audioLevel: Float = 0f,
    gazeOffsetX: Float = 0f,
    gazeOffsetY: Float = 0f,
    enableDragSquish: Boolean = false,
    animationsActive: Boolean = true,
    onClick: (() -> Unit)? = null,
) {
    val scope = rememberCoroutineScope()
    val interactionSource = remember { MutableInteractionSource() }
    val pressed by interactionSource.collectIsPressedAsState()

    // 拖动时的速度与果冻阻尼偏置（松手自动弹簧回中）
    val dragX = remember { Animatable(0f) }
    val dragY = remember { Animatable(0f) }
    var isDragging by remember { mutableStateOf(false) }

    val shouldAnimate = animationsActive && mood != MirrorSpiritMood.VAULT_SILENT

    // 4–7 秒随机轻眨一次（光点收成细水平光丝再展开；休眠/后台/保险箱自动暂停）
    val blinkAnim = remember { Animatable(1f) }
    LaunchedEffect(mood, shouldAnimate) {
        blinkAnim.snapTo(1f)
        if (shouldAnimate && (mood == MirrorSpiritMood.IDLE || mood == MirrorSpiritMood.PLAYING)) {
            while (true) {
                delay(Random.nextLong(4_200L, 6_800L))
                blinkAnim.animateTo(0.08f, tween(95, easing = FastOutSlowInEasing))
                blinkAnim.animateTo(1f, spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMedium))
            }
        }
    }

    // 任务完成/早安时的轻微弹性跳动与斜向高光闪过
    val happyBounce = remember { Animatable(0f) }
    val glossFlash = remember { Animatable(0f) }
    LaunchedEffect(mood, shouldAnimate) {
        if (shouldAnimate && mood == MirrorSpiritMood.HAPPY) {
            launch {
                happyBounce.animateTo(-5f, spring(dampingRatio = 0.45f, stiffness = Spring.StiffnessMedium))
                happyBounce.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessLow))
            }
            launch {
                glossFlash.snapTo(0f)
                glossFlash.animateTo(1f, tween(420, easing = FastOutSlowInEasing))
                glossFlash.animateTo(0f, tween(500, easing = FastOutSlowInEasing))
            }
        } else {
            happyBounce.snapTo(0f)
            glossFlash.snapTo(0f)
        }
    }

    // 休眠淡化、退后台、息屏或保险箱内暂停 Canvas 连续动画循环，零空转省电
    val breath: Float
    val wavePhase: Float
    val ripplePhase: Float
    if (shouldAnimate) {
        val inf = rememberInfiniteTransition(label = "mirror_spirit_loop")
        breath = inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(2400, easing = FastOutSlowInEasing), RepeatMode.Reverse),
            label = "spirit_breath",
        ).value
        wavePhase = inf.animateFloat(
            initialValue = 0f,
            targetValue = (2.0 * PI).toFloat(),
            animationSpec = infiniteRepeatable(tween(2200, easing = LinearEasing), RepeatMode.Restart),
            label = "spirit_wave",
        ).value
        ripplePhase = inf.animateFloat(
            initialValue = 0f,
            targetValue = 1f,
            animationSpec = infiniteRepeatable(tween(1800, easing = FastOutSlowInEasing), RepeatMode.Restart),
            label = "spirit_ripple",
        ).value
    } else {
        breath = 0.35f
        wavePhase = 0f
        ripplePhase = 0.25f
    }

    val squishX by animateFloatAsState(
        targetValue = when {
            pressed -> 1.07f
            isDragging -> 1.06f
            else -> 1f + breath * 0.015f
        },
        animationSpec = spring(dampingRatio = 0.52f, stiffness = Spring.StiffnessMedium),
        label = "spirit_squish_x",
    )
    val squishY by animateFloatAsState(
        targetValue = when {
            pressed -> 0.93f
            isDragging -> 0.95f
            else -> 1f - breath * 0.012f
        },
        animationSpec = spring(dampingRatio = 0.52f, stiffness = Spring.StiffnessMedium),
        label = "spirit_squish_y",
    )
    val smoothAudio by animateFloatAsState(
        targetValue = audioLevel.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.7f, stiffness = Spring.StiffnessMediumLow),
        label = "spirit_audio",
    )

    val containerAlpha = when (mood) {
        MirrorSpiritMood.VAULT_SILENT -> 0.62f
        MirrorSpiritMood.OFFLINE_QUIET -> 0.78f
        else -> 1f
    }

    val dragModifier = if (enableDragSquish) {
        Modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragStart = { isDragging = true },
                onDragEnd = {
                    isDragging = false
                    scope.launch { dragX.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = Spring.StiffnessMedium)) }
                    scope.launch { dragY.animateTo(0f, spring(dampingRatio = 0.48f, stiffness = Spring.StiffnessMedium)) }
                },
                onDragCancel = {
                    isDragging = false
                    scope.launch { dragX.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium)) }
                    scope.launch { dragY.animateTo(0f, spring(dampingRatio = 0.5f, stiffness = Spring.StiffnessMedium)) }
                },
                onDrag = { change, amount ->
                    change.consume()
                    scope.launch {
                        dragX.snapTo((dragX.value + amount.x * 0.35f).coerceIn(-12f, 12f))
                        dragY.snapTo((dragY.value + amount.y * 0.35f).coerceIn(-10f, 10f))
                    }
                },
            )
        }
    } else {
        Modifier
    }

    val clickModifier = if (onClick != null) {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
        )
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(size)
            .alpha(containerAlpha)
            .graphicsLayer {
                translationX = dragX.value
                translationY = dragY.value + happyBounce.value
                scaleX = squishX
                scaleY = squishY
                rotationZ = (dragX.value * 0.9f).coerceIn(-9f, 9f)
            }
            .then(dragModifier)
            .then(clickModifier),
        contentAlignment = Alignment.Center,
    ) {
        Canvas(modifier = Modifier.size(size)) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val pebbleInset = w * 0.06f
            val pebbleW = w - pebbleInset * 2f
            val pebbleH = h - pebbleInset * 2f
            val corner = CornerRadius(pebbleW * 0.38f, pebbleH * 0.38f)

            // 1. 外围柔和冷雾晕染（保险箱静默暗态完全关闭）
            if (mood != MirrorSpiritMood.VAULT_SILENT) {
                val auraAlpha = when (mood) {
                    MirrorSpiritMood.OFFLINE_QUIET -> 0.10f
                    MirrorSpiritMood.PLAYING, MirrorSpiritMood.LISTENING -> 0.22f + breath * 0.16f
                    else -> 0.14f + breath * 0.12f
                }
                drawCircle(
                    brush = Brush.radialGradient(
                        colors = listOf(glowTint.copy(alpha = auraAlpha), Color.Transparent),
                        center = Offset(cx, cy),
                        radius = w * 0.54f,
                    ),
                    radius = w * 0.54f,
                    center = Offset(cx, cy),
                )
            }

            // 2. 圆角光学镜片鹅卵石本体（深曜烟灰半透玻璃底色）
            val bodyTopColor = if (mood == MirrorSpiritMood.VAULT_SILENT) Color(0xE0111215) else Color(0xEB22262E)
            val bodyBotColor = if (mood == MirrorSpiritMood.VAULT_SILENT) Color(0xE60B0C0E) else Color(0xF214171D)
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(bodyTopColor, bodyBotColor),
                    start = Offset(pebbleInset, pebbleInset),
                    end = Offset(w - pebbleInset, h - pebbleInset),
                ),
                topLeft = Offset(pebbleInset, pebbleInset),
                size = Size(pebbleW, pebbleH),
                cornerRadius = corner,
            )

            // 3. 斜向雾面高光（随拖动/高光闪动轻微偏移）
            if (mood != MirrorSpiritMood.VAULT_SILENT) {
                val shiftX = dragX.value * 0.8f + glossFlash.value * pebbleW * 0.25f
                val glossAlpha = 0.13f + glossFlash.value * 0.20f
                drawRoundRect(
                    brush = Brush.linearGradient(
                        colors = listOf(
                            Color.White.copy(alpha = glossAlpha),
                            Color.White.copy(alpha = 0.02f),
                            Color.Transparent,
                        ),
                        start = Offset(pebbleInset + shiftX, pebbleInset),
                        end = Offset(pebbleInset + pebbleW * 0.72f + shiftX, pebbleInset + pebbleH * 0.65f),
                    ),
                    topLeft = Offset(pebbleInset, pebbleInset),
                    size = Size(pebbleW, pebbleH),
                    cornerRadius = corner,
                )
            }

            // 4. 1dp 极细冷雾折射内描边
            val rimAlpha = if (mood == MirrorSpiritMood.VAULT_SILENT) 0.10f else 0.24f
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color(0xFFEAF2FC).copy(alpha = rimAlpha),
                        Color(0xFF8A97A8).copy(alpha = rimAlpha * 0.35f),
                    ),
                    start = Offset(pebbleInset, pebbleInset),
                    end = Offset(w - pebbleInset, h - pebbleInset),
                ),
                topLeft = Offset(pebbleInset, pebbleInset),
                size = Size(pebbleW, pebbleH),
                cornerRadius = corner,
                style = Stroke(width = 1.dp.toPx()),
            )

            // 保险箱完全静默暗态：不绘制任何光点或水波
            if (mood == MirrorSpiritMood.VAULT_SILENT) return@Canvas

            val lookX = (gazeOffsetX.coerceIn(-1f, 1f) * w * 0.055f) + (dragX.value * 0.22f)
            val lookY = (gazeOffsetY.coerceIn(-1f, 1f) * h * 0.045f) + (dragY.value * 0.18f)
            val starCore = if (mood == MirrorSpiritMood.OFFLINE_QUIET) Color(0xFFB8C2CE) else Color(0xFFF6F9FD)
            val starHalo = if (mood == MirrorSpiritMood.OFFLINE_QUIET) Color(0xFF98A4B3) else Color(0xFFCEE2F8)

            when (mood) {
                MirrorSpiritMood.THINKING -> {
                    // 思考/检索：光点与水波融合成缓慢扩散的同心水纹（沉思映照感）
                    val r1 = pebbleW * (0.10f + ripplePhase * 0.26f)
                    val r2 = pebbleW * (0.10f + ((ripplePhase + 0.5f) % 1f) * 0.26f)
                    val a1 = (1f - ripplePhase) * 0.78f
                    val a2 = (1f - ((ripplePhase + 0.5f) % 1f)) * 0.78f
                    drawCircle(
                        color = starCore.copy(alpha = a1),
                        radius = r1,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.3.dp.toPx()),
                    )
                    drawCircle(
                        color = starHalo.copy(alpha = a2),
                        radius = r2,
                        center = Offset(cx, cy),
                        style = Stroke(width = 1.1.dp.toPx()),
                    )
                    drawCircle(
                        color = starCore.copy(alpha = 0.85f),
                        radius = 2.2.dp.toPx(),
                        center = Offset(cx, cy),
                    )
                }

                MirrorSpiritMood.OFFLINE_QUIET -> {
                    // 离线/静音时段：光点合拢成一条平静的水平镜面微光
                    val halfLen = pebbleW * 0.20f
                    drawLine(
                        color = starHalo.copy(alpha = 0.25f),
                        start = Offset(cx - halfLen * 1.2f, cy),
                        end = Offset(cx + halfLen * 1.2f, cy),
                        strokeWidth = 3.2.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                    drawLine(
                        color = starCore.copy(alpha = 0.82f),
                        start = Offset(cx - halfLen, cy),
                        end = Offset(cx + halfLen, cy),
                        strokeWidth = 1.4.dp.toPx(),
                        cap = StrokeCap.Round,
                    )
                }

                else -> {
                    // 灵态双眼：一对微小柔光星点/水滴瞳（间距偏宽、带极淡晕染，非粗白竖条）
                    val focusFactor = if (mood == MirrorSpiritMood.LISTENING) 0.82f else 1f
                    val eyeSpacing = pebbleW * 0.34f * focusFactor
                    val eyeY = cy - pebbleH * 0.08f + lookY
                    val leftEye = Offset(cx - eyeSpacing / 2f + lookX, eyeY)
                    val rightEye = Offset(cx + eyeSpacing / 2f + lookX, eyeY)
                    val dotRadius = (w * 0.052f) * (if (isDragging || mood == MirrorSpiritMood.PLAYING) 1.10f else 1f)

                    if (mood == MirrorSpiritMood.HAPPY) {
                        // 早安/任务完成：光点轻弯成细小柔弧（克制有灵气）
                        listOf(leftEye, rightEye).forEach { center ->
                            val arcW = dotRadius * 2.1f
                            val arcH = dotRadius * 1.1f
                            val arcPath = Path().apply {
                                moveTo(center.x - arcW / 2f, center.y + arcH * 0.25f)
                                quadraticTo(center.x, center.y - arcH, center.x + arcW / 2f, center.y + arcH * 0.25f)
                            }
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(starHalo.copy(alpha = 0.36f), Color.Transparent),
                                    center = center,
                                    radius = dotRadius * 2.8f,
                                ),
                                radius = dotRadius * 2.8f,
                                center = center,
                            )
                            drawPath(
                                path = arcPath,
                                color = starCore,
                                style = Stroke(width = 1.6.dp.toPx(), cap = StrokeCap.Round),
                            )
                        }
                    } else {
                        val openRatio = blinkAnim.value.coerceIn(0.08f, 1f)
                        listOf(leftEye, rightEye).forEach { center ->
                            // 极淡星点外晕
                            drawCircle(
                                brush = Brush.radialGradient(
                                    colors = listOf(starHalo.copy(alpha = 0.38f * openRatio), Color.Transparent),
                                    center = center,
                                    radius = dotRadius * 3.1f,
                                ),
                                radius = dotRadius * 3.1f,
                                center = center,
                            )
                            if (openRatio < 0.28f) {
                                // 眨眼瞬间：收成细水平光丝
                                drawLine(
                                    color = starCore.copy(alpha = 0.92f),
                                    start = Offset(center.x - dotRadius * 1.15f, center.y),
                                    end = Offset(center.x + dotRadius * 1.15f, center.y),
                                    strokeWidth = 1.2.dp.toPx(),
                                    cap = StrokeCap.Round,
                                )
                            } else {
                                // 微小柔光水滴/星点瞳
                                drawOval(
                                    color = starCore,
                                    topLeft = Offset(center.x - dotRadius, center.y - dotRadius * 1.08f * openRatio),
                                    size = Size(dotRadius * 2f, dotRadius * 2.16f * openRatio),
                                )
                            }
                        }
                    }

                    // 下方 1.5dp 极细「镜面水波线」+ 微弱对称倒影
                    val waveY = cy + pebbleH * 0.21f
                    val waveHalfW = pebbleW * 0.27f
                    val amp = when (mood) {
                        MirrorSpiritMood.LISTENING -> (2.2f + smoothAudio * 4.5f).dp.toPx()
                        MirrorSpiritMood.PLAYING -> (2.0f + breath * 1.4f).dp.toPx()
                        MirrorSpiritMood.HAPPY -> 1.8.dp.toPx()
                        else -> 1.0.dp.toPx()
                    }
                    val wavePath = Path()
                    val reflectionPath = Path()
                    val steps = 16
                    for (i in 0..steps) {
                        val t = i.toFloat() / steps
                        val x = (cx - waveHalfW) + t * (waveHalfW * 2f)
                        // 两端衰减包络，让水波在镜面中心柔和起伏
                        val envelope = sin(t * PI).toFloat()
                        val dy = sin(t * 2.4f * PI + wavePhase).toFloat() * amp * envelope
                        if (i == 0) {
                            wavePath.moveTo(x, waveY + dy)
                            reflectionPath.moveTo(x, waveY + 2.4.dp.toPx() - dy * 0.45f)
                        } else {
                            wavePath.lineTo(x, waveY + dy)
                            reflectionPath.lineTo(x, waveY + 2.4.dp.toPx() - dy * 0.45f)
                        }
                    }
                    // 对称微弱倒影线
                    drawPath(
                        path = reflectionPath,
                        color = starHalo.copy(alpha = 0.24f),
                        style = Stroke(width = 1.1.dp.toPx(), cap = StrokeCap.Round),
                    )
                    // 主镜面水波线（1.5dp）
                    drawPath(
                        path = wavePath,
                        color = starCore.copy(alpha = 0.88f),
                        style = Stroke(width = 1.5.dp.toPx(), cap = StrokeCap.Round),
                    )
                }
            }
        }
    }
}
