package com.bx.xiutanmu.ui.components

import androidx.compose.animation.Crossfade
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
import androidx.compose.foundation.Image
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bx.xiutanmu.R
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/** 「澄镜 · Siftkeep」全端统一动态形象状态枚举（零 .riv 依赖） */
enum class MascotState {
    IDLE,
    LISTENING,
    THINKING,
    SPEAKING,
    SUCCESS,
    ERROR,
}

/**
 * 「澄镜 · Siftkeep」全端统一伪 Live2D 动态形象组件（基于 512x512 对齐精灵图 + Compose graphicsLayer）：
 * 1) IDLE / LISTENING：3–5s 随机自然眨眼（idle -> half_blink 55ms -> blink 85ms -> half_blink 55ms -> idle）+ 3.2s 正弦浮空（±4dp）与呼吸缩放（1.0 ↔ 1.028）；
 * 2) LISTENING：微前倾 1.04f + 底层 2 层向外扩散的柔和声波圆环；
 * 3) THINKING：mascot_siftkeep_thinking + rotationZ ±3° 轻摆 + 顶圈 3 颗微光粒子公转；
 * 4) SPEAKING：~240ms 在 idle 与 speaking 间交替 + voiceLevel 弹性缩放（scaleY = 1 + voiceLevel * 0.06）+ 底部声波光带；
 * 5) SUCCESS：Animatable 单次弹性上跳 + 高亮青蓝光晕（1.5s 后回落 IDLE）；
 * 6) ERROR：Animatable 轻幅左右衰减晃头 + 光晕转弱（2s 后回落 IDLE）；
 * 7) 触控视线轻偏：拖动相对偏移映射为 ±3dp 位移与 ±2.5° 倾角，松手 spring 回正。
 */
@Composable
fun SiftkeepMascot(
    state: MascotState = MascotState.IDLE,
    size: Dp = 56.dp,
    voiceLevel: Float = 0f,
    enableTouchLook: Boolean = false,
    compact: Boolean = false,
    modifier: Modifier = Modifier,
) {
    val density = LocalDensity.current
    val scope = rememberCoroutineScope()

    // SUCCESS（1.5s）/ ERROR（2s）展示结束后自动柔和回落 IDLE
    var effectiveState by remember(state) { mutableStateOf(state) }
    LaunchedEffect(state) {
        effectiveState = state
        when (state) {
            MascotState.SUCCESS -> {
                delay(1_500L)
                effectiveState = MascotState.IDLE
            }
            MascotState.ERROR -> {
                delay(2_000L)
                effectiveState = MascotState.IDLE
            }
            else -> Unit
        }
    }

    // 眨眼阶段：0=睁眼(idle), 1=半眨(half_blink), 2=闭眼(blink)
    var blinkStage by remember { mutableIntStateOf(0) }
    LaunchedEffect(effectiveState) {
        blinkStage = 0
        if (effectiveState != MascotState.IDLE && effectiveState != MascotState.LISTENING) return@LaunchedEffect
        while (isActive) {
            delay(Random.nextLong(3_000L, 5_001L))
            blinkStage = 1
            delay(55L)
            blinkStage = 2
            delay(85L)
            blinkStage = 1
            delay(55L)
            blinkStage = 0
        }
    }

    // 说话口型交替：~240ms 在 idle 与 speaking 之间交替
    var speakMouthOpen by remember { mutableStateOf(false) }
    LaunchedEffect(effectiveState) {
        speakMouthOpen = false
        if (effectiveState != MascotState.SPEAKING) return@LaunchedEffect
        while (isActive) {
            speakMouthOpen = true
            delay(240L)
            speakMouthOpen = false
            delay(240L)
        }
    }

    // SUCCESS 单次弹性上跳 & ERROR 左右衰减晃头
    val jumpOffsetY = remember { Animatable(0f) }
    val shakeOffsetX = remember { Animatable(0f) }
    val glowBoost = remember { Animatable(0f) }
    LaunchedEffect(state) {
        jumpOffsetY.snapTo(0f)
        shakeOffsetX.snapTo(0f)
        when (state) {
            MascotState.SUCCESS -> {
                launch { glowBoost.animateTo(1f, tween(220)) }
                val jumpPx = with(density) { (if (compact) -6.dp else -14.dp).toPx() }
                jumpOffsetY.animateTo(jumpPx, tween(160, easing = FastOutSlowInEasing))
                jumpOffsetY.animateTo(0f, spring(dampingRatio = 0.42f, stiffness = Spring.StiffnessMediumLow))
                delay(900L)
                glowBoost.animateTo(0f, tween(360))
            }
            MascotState.ERROR -> {
                launch { glowBoost.animateTo(-0.55f, tween(200)) }
                val amp = with(density) { (if (compact) 3.dp else 6.dp).toPx() }
                for (factor in listOf(-1f, 0.8f, -0.55f, 0.3f, 0f)) {
                    shakeOffsetX.animateTo(amp * factor, tween(75, easing = FastOutSlowInEasing))
                }
                delay(1_400L)
                glowBoost.animateTo(0f, tween(360))
            }
            else -> {
                glowBoost.animateTo(0f, tween(240))
            }
        }
    }

    // 触控视线轻偏：±3dp 位移与 ±2.5° 倾角，松手 spring 回正
    val touchShiftX = remember { Animatable(0f) }
    val touchShiftY = remember { Animatable(0f) }
    val touchTiltDeg = remember { Animatable(0f) }
    val maxTouchShiftPx = with(density) { 3.dp.toPx() }

    // 连续周期动画：3.2s 正弦浮空呼吸、思考微摆与粒子公转、聆听双声波环
    val infinite = rememberInfiniteTransition(label = "siftkeep_mascot_loop")
    val breathPhase by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3_200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "mascot_breath_phase",
    )
    val thinkSwing by infinite.animateFloat(
        initialValue = -3f,
        targetValue = 3f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_300, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "mascot_think_swing",
    )
    val orbitAngle by infinite.animateFloat(
        initialValue = 0f,
        targetValue = (2.0 * PI).toFloat(),
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 2_400, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "mascot_orbit_angle",
    )
    val listenWave by infinite.animateFloat(
        initialValue = 0f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 1_500, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "mascot_listen_wave",
    )
    val smoothVoice by animateFloatAsState(
        targetValue = voiceLevel.coerceIn(0f, 1f),
        animationSpec = spring(dampingRatio = 0.65f, stiffness = Spring.StiffnessMedium),
        label = "mascot_voice_level",
    )

    val floatAmpPx = with(density) { (if (compact) 1.5.dp else 4.dp).toPx() }
    val sinVal = sin(breathPhase)
    val floatY = if (effectiveState == MascotState.IDLE || effectiveState == MascotState.LISTENING) {
        sinVal * floatAmpPx
    } else {
        0f
    }
    val breathScale = if (effectiveState == MascotState.IDLE || effectiveState == MascotState.LISTENING) {
        1.0f + ((sinVal + 1f) * 0.5f) * 0.028f
    } else {
        1.0f
    }
    val listenScale = if (effectiveState == MascotState.LISTENING) 1.04f else 1.0f
    val speakingScaleY = if (effectiveState == MascotState.SPEAKING) {
        1.0f + smoothVoice * 0.06f
    } else {
        1.0f
    }
    val finalScaleX = breathScale * listenScale
    val finalScaleY = breathScale * listenScale * speakingScaleY
    val finalRotZ = (if (effectiveState == MascotState.THINKING) thinkSwing else 0f) + touchTiltDeg.value

    val activeRes = when (effectiveState) {
        MascotState.IDLE, MascotState.LISTENING -> when (blinkStage) {
            1 -> R.drawable.mascot_siftkeep_half_blink
            2 -> R.drawable.mascot_siftkeep_blink
            else -> R.drawable.mascot_siftkeep_idle
        }
        MascotState.THINKING -> R.drawable.mascot_siftkeep_thinking
        MascotState.SPEAKING -> if (speakMouthOpen) R.drawable.mascot_siftkeep_speaking else R.drawable.mascot_siftkeep_idle
        MascotState.SUCCESS -> R.drawable.mascot_siftkeep_success
        MascotState.ERROR -> R.drawable.mascot_siftkeep_error
    }

    val touchModifier = if (enableTouchLook) {
        Modifier.pointerInput(Unit) {
            detectDragGestures(
                onDragEnd = {
                    scope.launch { touchShiftX.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)) }
                    scope.launch { touchShiftY.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)) }
                    scope.launch { touchTiltDeg.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)) }
                },
                onDragCancel = {
                    scope.launch { touchShiftX.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)) }
                    scope.launch { touchShiftY.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)) }
                    scope.launch { touchTiltDeg.animateTo(0f, spring(dampingRatio = 0.55f, stiffness = Spring.StiffnessMediumLow)) }
                },
                onDrag = { change, dragAmount ->
                    change.consume()
                    val nx = (touchShiftX.value + dragAmount.x * 0.25f).coerceIn(-maxTouchShiftPx, maxTouchShiftPx)
                    val ny = (touchShiftY.value + dragAmount.y * 0.25f).coerceIn(-maxTouchShiftPx, maxTouchShiftPx)
                    val tilt = (nx / maxTouchShiftPx.coerceAtLeast(1f)) * 2.5f
                    scope.launch {
                        touchShiftX.snapTo(nx)
                        touchShiftY.snapTo(ny)
                        touchTiltDeg.snapTo(tilt)
                    }
                },
            )
        }
    } else {
        Modifier
    }

    Box(
        modifier = modifier
            .size(size)
            .then(touchModifier),
        contentAlignment = Alignment.Center,
    ) {
        // 底层动态光晕 + LISTENING 扩散双声波圆环 + THINKING 3 颗微光粒子公转 + SPEAKING 底部声波光带
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = this.size.width
            val h = this.size.height
            val cx = w / 2f
            val cy = h / 2f
            val baseR = minOf(w, h) * 0.46f

            // 氛围柔和青蓝底晕（SUCCESS 高亮，ERROR 转弱）
            val glowAlpha = when {
                glowBoost.value > 0.05f -> (0.20f + glowBoost.value * 0.26f).coerceAtMost(0.48f)
                glowBoost.value < -0.05f -> 0.05f
                effectiveState == MascotState.ERROR -> 0.05f
                compact -> 0.14f
                else -> 0.20f
            }
            val glowColor = if (effectiveState == MascotState.ERROR) Color(0xFF94A3B8) else Color(0xFF60B8F5)
            drawCircle(
                brush = Brush.radialGradient(
                    colors = listOf(glowColor.copy(alpha = glowAlpha), Color.Transparent),
                    center = Offset(cx, cy),
                    radius = baseR * 1.12f,
                ),
                radius = baseR * 1.12f,
                center = Offset(cx, cy),
            )

            // LISTENING：底层 2 层向外扩散的柔和声波圆环
            if (effectiveState == MascotState.LISTENING) {
                for (layer in 0..1) {
                    val p = (listenWave + layer * 0.5f) % 1f
                    val ringR = baseR * (0.58f + p * 0.52f)
                    val alpha = (1f - p) * (0.34f + smoothVoice * 0.22f)
                    drawCircle(
                        color = Color(0xFF7DD3FC).copy(alpha = alpha.coerceIn(0f, 0.6f)),
                        radius = ringR,
                        center = Offset(cx, cy),
                        style = Stroke(width = if (compact) 1.5.dp.toPx() else 2.2.dp.toPx()),
                    )
                }
            }

            // THINKING：顶圈 3 颗微光粒子公转
            if (effectiveState == MascotState.THINKING) {
                val orbitRx = baseR * 0.72f
                val orbitRy = baseR * 0.22f
                val orbitCy = cy - baseR * 0.76f
                val dotR = if (compact) 2.2.dp.toPx() else 3.4.dp.toPx()
                for (idx in 0..2) {
                    val angle = orbitAngle + idx * (2.0 * PI / 3.0).toFloat()
                    val px = cx + cos(angle) * orbitRx
                    val py = orbitCy + sin(angle) * orbitRy
                    val depthAlpha = (0.45f + (sin(angle) + 1f) * 0.27f).coerceIn(0.35f, 0.95f)
                    drawCircle(
                        color = Color(0xFF93C5FD).copy(alpha = depthAlpha),
                        radius = dotR,
                        center = Offset(px, py),
                    )
                }
            }

            // SPEAKING：底部声波光带
            if (effectiveState == MascotState.SPEAKING && !compact) {
                val barCount = 5
                val barW = 3.2.dp.toPx()
                val gap = 4.dp.toPx()
                val totalW = barCount * barW + (barCount - 1) * gap
                val startX = cx - totalW / 2f
                val baseY = h - 4.dp.toPx()
                for (i in 0 until barCount) {
                    val phase = orbitAngle * 2f + i * 0.9f
                    val amp = (0.35f + smoothVoice * 0.65f) * (0.45f + ((sin(phase) + 1f) * 0.275f))
                    val bh = (4.dp.toPx() + 9.dp.toPx() * amp)
                    drawRoundRect(
                        color = Color(0xFF60B8F5).copy(alpha = 0.78f),
                        topLeft = Offset(startX + i * (barW + gap), baseY - bh),
                        size = Size(barW, bh),
                        cornerRadius = CornerRadius(barW / 2f, barW / 2f),
                    )
                }
            }
        }

        // 主形象精灵图（全 512x512 RGBA 对齐，零抖动 Crossfade）
        Crossfade(
            targetState = activeRes,
            animationSpec = tween(durationMillis = 65),
            label = "mascot_sprite_crossfade",
            modifier = Modifier
                .fillMaxSize()
                .graphicsLayer {
                    translationX = shakeOffsetX.value + touchShiftX.value
                    translationY = floatY + jumpOffsetY.value + touchShiftY.value
                    scaleX = finalScaleX
                    scaleY = finalScaleY
                    rotationZ = finalRotZ
                },
        ) { resId ->
            Image(
                painter = painterResource(id = resId),
                contentDescription = "Siftkeep Mascot",
                contentScale = ContentScale.Fit,
                modifier = Modifier.fillMaxSize(),
            )
        }
    }
}
