package com.bx.xiutanmu.ui.common

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.input.pointer.positionChange
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.platform.LocalViewConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.core.ai.MediaKnowledgeEngine
import com.bx.xiutanmu.ui.components.MascotState
import com.bx.xiutanmu.ui.components.SiftkeepMascot
import com.bx.xiutanmu.ui.theme.Xiu
import com.bx.xiutanmu.ui.theme.xiuSurface
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.hypot
import kotlin.math.roundToInt

/** 零 Token 主动气泡载荷 */
data class ProactiveBubble(
    val triggerType: String,
    val itemId: Long,
    val message: String,
    val quickPrompt: String,
) {
    val dedupKey: String get() = "$triggerType:$itemId"
}

/**
 * 纯 Kotlin 零 Token 主动气泡冷却与频控引擎（可单测）：
 * - 按 `(triggerType, itemId)` 记 24 小时冷却去重（`dismissedKeys`）；
 * - 单屏停留最多弹 1 次；
 * - 保险箱内硬隔离静默，绝不弹窗。
 */
class ProactiveBubbleTracker(
    private val cooldownMs: Long = 24L * 60L * 60L * 1000L,
) {
    private val dismissedAt = mutableMapOf<String, Long>()
    private var shownOnCurrentScreen: Boolean = false

    fun onScreenChanged() {
        shownOnCurrentScreen = false
    }

    fun canShow(
        triggerType: String,
        itemId: Long,
        inVault: Boolean,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (inVault || shownOnCurrentScreen) return false
        val key = "$triggerType:$itemId"
        val prev = dismissedAt[key] ?: return true
        return nowMs - prev >= cooldownMs
    }

    fun markShown() {
        shownOnCurrentScreen = true
    }

    fun markDismissed(
        triggerType: String,
        itemId: Long,
        nowMs: Long = System.currentTimeMillis(),
    ) {
        dismissedAt["$triggerType:$itemId"] = nowMs
        shownOnCurrentScreen = true
    }
}

/** 纯 Kotlin 边缘磁吸与安全距计算（>= 10dp 避开系统侧滑返回热区） */
object FloatingOrbPhysics {
    const val EDGE_MARGIN_DP = 12f

    fun snapTargetX(
        currentX: Float,
        orbPx: Float,
        containerWidthPx: Float,
        marginPx: Float,
    ): Pair<Float, Boolean> {
        val centerX = currentX + orbPx / 2f
        val dockRight = centerX >= containerWidthPx / 2f
        val targetX = if (dockRight) {
            (containerWidthPx - orbPx - marginPx).coerceAtLeast(marginPx)
        } else {
            marginPx
        }
        return targetX to dockRight
    }
}

/**
 * 全局顶层可自由拖动「澄镜小灵」悬浮球容器（零系统悬浮窗权限）：
 * - 手指任意拖动，严格区分 touchSlop（tap / drag）；
 * - 松手 Spring 弹性磁吸左/右边缘（保留 12dp 安全距避开系统侧滑返回热区），持久化位置；
 * - 静置 3 秒淡化半贴边并暂停 Canvas 连续动画循环；退后台/息屏/保险箱内同样暂停动画；
 * - 全屏视频、软键盘弹起自动隐藏；
 * - 轻点原地呼出 Muse 式连续对话浮层，不跳走丢当前上下文。
 */
@Composable
fun FloatingMirrorSpiritHost(
    container: AppContainer,
    visible: Boolean,
    isPlaying: Boolean,
    detectedMediaCount: Int = 0,
    proactiveBubble: ProactiveBubble?,
    onDismissBubble: (ProactiveBubble) -> Unit,
    onAcceptBubble: (ProactiveBubble) -> Unit,
    onTapOrb: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val p = Xiu.palette
    val context = LocalContext.current
    val view = LocalView.current
    val density = LocalDensity.current
    val touchSlop = LocalViewConfiguration.current.touchSlop
    val scope = rememberCoroutineScope()

    val savedDockRight by container.settings.spiritDockRight.collectAsStateWithLifecycle(initialValue = true)
    val savedYFraction by container.settings.spiritYFraction.collectAsStateWithLifecycle(initialValue = 0.86f)
    val inVault by container.inVaultSession.collectAsStateWithLifecycle()
    val listening by container.spiritListening.collectAsStateWithLifecycle()
    val thinking by container.spiritThinking.collectAsStateWithLifecycle()
    val happyPulse by container.spiritHappyPulse.collectAsStateWithLifecycle()
    val audioLevel by container.spiritAudioLevel.collectAsStateWithLifecycle()

    // 监听前后台生命周期：退后台/息屏立即暂停连续动画循环
    val lifecycleOwner = LocalLifecycleOwner.current
    var appForeground by remember { mutableStateOf(true) }
    DisposableEffect(lifecycleOwner) {
        val obs = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_RESUME -> appForeground = true
                Lifecycle.Event.ON_PAUSE, Lifecycle.Event.ON_STOP -> appForeground = false
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(obs)
        onDispose { lifecycleOwner.lifecycle.removeObserver(obs) }
    }

    // 软键盘弹起时自动隐藏悬浮球，不遮挡输入框
    val imeBottomPx = WindowInsets.ime.getBottom(density)
    val effectiveVisible = visible && imeBottomPx == 0 && !inVault

    val isOnline = remember(isPlaying, inVault, listening, thinking, appForeground) {
        MediaKnowledgeEngine.isNetworkAvailable(context)
    }
    val isQuietHours = remember(isPlaying, appForeground) {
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

    // 3 秒静置淡化半贴边，并暂停 Canvas 连续动画循环
    var interactTick by remember { mutableIntStateOf(0) }
    var isDragging by remember { mutableStateOf(false) }
    var idleDimmed by remember { mutableStateOf(false) }
    LaunchedEffect(interactTick, mood, isDragging, proactiveBubble != null) {
        if (isDragging || proactiveBubble != null || mood == MirrorSpiritMood.PLAYING || mood == MirrorSpiritMood.LISTENING || mood == MirrorSpiritMood.THINKING || mood == MirrorSpiritMood.HAPPY) {
            idleDimmed = false
            return@LaunchedEffect
        }
        delay(3_000L)
        idleDimmed = true
    }

    val orbAlpha by animateFloatAsState(
        targetValue = if (idleDimmed) (if (p.isDark) 0.94f else 0.78f) else 1f,
        animationSpec = tween(420),
        label = "floating_orb_alpha",
    )
    val orbScale by animateFloatAsState(
        targetValue = if (effectiveVisible) 1f else 0.01f,
        animationSpec = spring(dampingRatio = 0.75f, stiffness = Spring.StiffnessMediumLow),
        label = "floating_orb_scale",
    )

    if (!effectiveVisible && orbScale <= 0.05f) return

    BoxWithConstraints(modifier = modifier.fillMaxSize()) {
        val containerW = constraints.maxWidth.toFloat()
        val containerH = constraints.maxHeight.toFloat()
        val orbSizeDp = 60.dp
        val orbPx = with(density) { orbSizeDp.toPx() }
        val edgeMarginPx = with(density) { FloatingOrbPhysics.EDGE_MARGIN_DP.dp.toPx() }
        val topSafePx = with(density) { 84.dp.toPx() }
        val bottomSafePx = with(density) { 112.dp.toPx() }
        val minY = topSafePx
        val maxY = (containerH - orbPx - bottomSafePx).coerceAtLeast(minY)

        val initX = if (savedDockRight) (containerW - orbPx - edgeMarginPx).coerceAtLeast(edgeMarginPx) else edgeMarginPx
        val initY = (minY + (maxY - minY) * savedYFraction).coerceIn(minY, maxY)

        val offsetX = remember { Animatable(initX) }
        val offsetY = remember { Animatable(initY) }
        var dockedRight by remember { mutableStateOf(savedDockRight) }
        var dragTilt by remember { mutableStateOf(0f) }

        // 容器尺寸或持久化位置首次加载后对齐
        LaunchedEffect(containerW, containerH, savedDockRight, savedYFraction) {
            if (!isDragging && containerW > 0f && containerH > 0f) {
                dockedRight = savedDockRight
                val tx = if (savedDockRight) (containerW - orbPx - edgeMarginPx).coerceAtLeast(edgeMarginPx) else edgeMarginPx
                val ty = (minY + (maxY - minY) * savedYFraction).coerceIn(minY, maxY)
                offsetX.snapTo(tx)
                offsetY.snapTo(ty)
            }
        }

        // 零 Token 主动气泡（贴在悬浮球内侧，不遮挡侧滑热区）
        AnimatedVisibility(
            visible = effectiveVisible && proactiveBubble != null && !isDragging,
            enter = fadeIn() + scaleIn(initialScale = 0.92f),
            exit = fadeOut() + scaleOut(targetScale = 0.94f),
            modifier = Modifier.offset {
                val bubbleW = with(density) { 216.dp.roundToPx() }
                val bx = if (dockedRight) {
                    (offsetX.value.roundToInt() - bubbleW - with(density) { 8.dp.roundToPx() }).coerceAtLeast(edgeMarginPx.roundToInt())
                } else {
                    (offsetX.value.roundToInt() + orbPx.roundToInt() + with(density) { 8.dp.roundToPx() })
                        .coerceAtMost((containerW - bubbleW - edgeMarginPx).roundToInt().coerceAtLeast(0))
                }
                val by = (offsetY.value.roundToInt() + with(density) { 4.dp.roundToPx() }).coerceIn(minY.roundToInt(), maxY.roundToInt())
                IntOffset(bx, by)
            },
        ) {
            proactiveBubble?.let { bubble ->
                Row(
                    modifier = Modifier
                        .widthIn(max = 216.dp)
                        .xiuSurface(p, RoundedCornerShape(16.dp), elevation = 6.dp, opaque = true)
                        .clip(RoundedCornerShape(16.dp))
                        .clickable {
                            SiftkeepHaptics.tick(view)
                            onAcceptBubble(bubble)
                        }
                        .padding(horizontal = 12.dp, vertical = 9.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Text(
                        text = bubble.message,
                        color = p.ink,
                        fontSize = 12.sp,
                        lineHeight = 16.sp,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.weight(1f),
                    )
                    Text(
                        text = "×",
                        color = p.inkSecondary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier
                            .clip(CircleShape)
                            .clickable {
                                SiftkeepHaptics.tick(view)
                                onDismissBubble(bubble)
                            }
                            .padding(horizontal = 4.dp),
                    )
                }
            }
        }

        // 自由拖动悬浮球本体（严守「亮灯不说话，点她才开口」：媒体数 > 0 时亮冰蓝光环与极简角标）
        val hasMediaAlert = detectedMediaCount > 0
        val animationsActive = appForeground && effectiveVisible && (!idleDimmed || hasMediaAlert)
        Box(
            modifier = Modifier
                .offset {
                    val tuckPx = if (idleDimmed && !isDragging && !hasMediaAlert) with(density) { 14.dp.roundToPx() } else 0
                    val finalX = offsetX.value.roundToInt() + if (dockedRight) tuckPx else -tuckPx
                    IntOffset(finalX, offsetY.value.roundToInt())
                }
                .size(orbSizeDp)
                .alpha(if (hasMediaAlert) 1f else orbAlpha)
                .graphicsLayer {
                    scaleX = orbScale * if (isDragging) 1.06f else 1f
                    scaleY = orbScale * if (isDragging) 0.95f else 1f
                    rotationZ = dragTilt
                }
                .pointerInput(containerW, containerH, touchSlop) {
                    awaitEachGesture {
                        val down = awaitFirstDown(requireUnconsumed = false)
                        var totalDx = 0f
                        var totalDy = 0f
                        var dragged = false
                        interactTick++
                        while (true) {
                            val event = awaitPointerEvent()
                            val change = event.changes.firstOrNull { it.id == down.id } ?: break
                            if (!change.pressed) break
                            val delta = change.positionChange()
                            totalDx += delta.x
                            totalDy += delta.y
                            if (!dragged && hypot(totalDx.toDouble(), totalDy.toDouble()) > touchSlop) {
                                dragged = true
                                isDragging = true
                            }
                            if (dragged) {
                                change.consume()
                                dragTilt = (delta.x * 0.45f).coerceIn(-10f, 10f)
                                scope.launch {
                                    val nx = (offsetX.value + delta.x).coerceIn(edgeMarginPx, (containerW - orbPx - edgeMarginPx).coerceAtLeast(edgeMarginPx))
                                    val ny = (offsetY.value + delta.y).coerceIn(minY, maxY)
                                    offsetX.snapTo(nx)
                                    offsetY.snapTo(ny)
                                }
                            }
                        }
                        dragTilt = 0f
                        if (dragged) {
                            isDragging = false
                            val (targetX, isRight) = FloatingOrbPhysics.snapTargetX(offsetX.value, orbPx, containerW, edgeMarginPx)
                            dockedRight = isRight
                            val yFrac = if (maxY > minY) ((offsetY.value - minY) / (maxY - minY)).coerceIn(0.18f, 0.84f) else 0.72f
                            scope.launch {
                                offsetX.animateTo(targetX, spring(dampingRatio = 0.58f, stiffness = Spring.StiffnessMedium))
                            }
                            container.appScope.launch {
                                container.settings.setSpiritPosition(isRight, yFrac)
                            }
                        } else {
                            SiftkeepHaptics.tick(view)
                            onTapOrb()
                        }
                    }
                },
            contentAlignment = Alignment.Center,
        ) {
            val mascotState = when (mood) {
                MirrorSpiritMood.LISTENING -> MascotState.LISTENING
                MirrorSpiritMood.THINKING -> MascotState.THINKING
                MirrorSpiritMood.PLAYING -> MascotState.SPEAKING
                MirrorSpiritMood.HAPPY -> MascotState.SUCCESS
                else -> MascotState.IDLE
            }
            // 检测到可存媒体时外围亮起柔和冰蓝光环；深色模式日常保持柔和微光衬底防发灰
            if (hasMediaAlert || p.isDark) {
                androidx.compose.foundation.Canvas(Modifier.size(orbSizeDp + if (hasMediaAlert) 12.dp else 8.dp)) {
                    val ringAlpha = if (hasMediaAlert) 0.34f else 0.16f
                    drawCircle(
                        brush = androidx.compose.ui.graphics.Brush.radialGradient(
                            colors = listOf(
                                Color(0xFF7EC8FF).copy(alpha = ringAlpha),
                                Color(0xFF7EC8FF).copy(alpha = ringAlpha * 0.4f),
                                Color.Transparent,
                            ),
                            center = center,
                            radius = size.minDimension / 2f,
                        ),
                    )
                    if (hasMediaAlert) {
                        drawCircle(
                            color = Color(0xFF7EC8FF).copy(alpha = 0.68f),
                            radius = size.minDimension / 2f - 2.dp.toPx(),
                            style = androidx.compose.ui.graphics.drawscope.Stroke(width = 1.6.dp.toPx()),
                        )
                    }
                }
            }
            // 全 App 仅在右下角悬浮球（60dp）维护 1 个轻量离线真骨骼 WebView 实例（异常自动平滑回落 7 帧 PNG）
            com.bx.xiutanmu.ui.components.SiftkeepLiveMascotStage(
                state = mascotState,
                size = orbSizeDp,
                voiceLevel = audioLevel,
                enableTouchGaze = false,
            )
            // 检测到可收存媒体时，右上角显示极简小数字角标（亮灯不说话，点她才开口）
            if (hasMediaAlert) {
                Box(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(top = 1.dp, end = 1.dp)
                        .clip(CircleShape)
                        .background(Color(0xFF2B8EFF))
                        .border(1.dp, if (p.isDark) Color(0xFF141821) else Color.White, CircleShape)
                        .padding(horizontal = 5.dp, vertical = 1.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    Text(
                        text = if (detectedMediaCount > 99) "99+" else "$detectedMediaCount",
                        color = Color.White,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 1,
                    )
                }
            }
        }
    }
}
