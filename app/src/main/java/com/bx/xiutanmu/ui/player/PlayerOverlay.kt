package com.bx.xiutanmu.ui.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.graphics.Bitmap
import android.net.Uri
import android.util.Rational
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.audio.NativePlayerController
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.SheetAction
import com.bx.xiutanmu.ui.common.XiuDialog
import com.bx.xiutanmu.ui.common.XiuTextField
import com.bx.xiutanmu.ui.common.formatDuration
import com.bx.xiutanmu.ui.components.XiuIcon

private val SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
private val SLEEP_PRESETS = listOf(10, 15, 30, 45, 60, 90)

/**
 * 极简全屏原生播放器覆盖层：
 * - 按真实视频宽高居中留黑边等比渲染（严禁拉伸变形）；
 * - 进入 PiP 时自动隐藏顶栏与底栏，画面 100% 等比铺满小窗；
 * - 支持纯音频封面展示、细进度条、扩展睡眠定时（含播完当前条/自定义分钟）。
 */
@Composable
fun PlayerOverlay(
    container: AppContainer,
    player: NativePlayerController,
    inPip: Boolean,
    onClose: () -> Unit,
) {
    val state by player.state.collectAsStateWithLifecycle()
    val item = state.activeItem ?: return
    val context = LocalContext.current
    val isAudio = item.mimeType.startsWith("audio/") || item.kind == "AUDIO"
    var showSleepDialog by remember { mutableStateOf(false) }
    var coverBitmap by remember(item.id, state.coverUrl) { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(item.id, item.contentUri, state.coverUrl) {
        if (isAudio) {
            coverBitmap = container.thumbnails.loadCover(item.id, item.contentUri, state.coverUrl)
        }
    }

    BackHandler(enabled = !inPip) { onClose() }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF111110))
            .then(if (inPip) Modifier else Modifier.statusBarsPadding().navigationBarsPadding()),
    ) {
        // 顶栏（PiP 模式下彻底隐藏）
        if (!inPip) {
            Row(
                Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircleIconButton(R.drawable.ic_back, "关闭播放器", onClick = onClose)
                Spacer(Modifier.width(8.dp))
                Text(
                    item.fileName,
                    color = Color(0xFFEDEDEB),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (!isAudio) {
                    PillButton("小窗") {
                        val act = context as? Activity
                        val ratio = clampPipRatio(state.videoWidth, state.videoHeight)
                        runCatching {
                            act?.enterPictureInPictureMode(
                                PictureInPictureParams.Builder().setAspectRatio(ratio).build(),
                            )
                        }
                    }
                    Spacer(Modifier.width(4.dp))
                }
                CircleIconButton(R.drawable.ic_open_external, "外部播放器打开") {
                    item.contentUri?.let { ExternalShare.openFile(context, Uri.parse(it), item.mimeType) }
                }
            }
        }

        // 画面区：按视频真实 aspectRatio 居中留黑边等比渲染
        BoxWithConstraints(
            Modifier.weight(1f).fillMaxWidth().background(Color.Black),
            contentAlignment = Alignment.Center,
        ) {
            if (isAudio) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    val bmp = coverBitmap
                    if (bmp != null) {
                        Image(
                            bitmap = bmp.asImageBitmap(),
                            contentDescription = null,
                            contentScale = ContentScale.Crop,
                            modifier = Modifier.size(168.dp).clip(RoundedCornerShape(24.dp)),
                        )
                    } else {
                        Box(
                            Modifier.size(112.dp).background(Color(0xFF1C1C1B), RoundedCornerShape(28.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            XiuIcon(R.drawable.ic_audio, size = 44.dp, tint = Color(0xFFEDEDEB))
                        }
                    }
                    if (!inPip) {
                        Spacer(Modifier.height(14.dp))
                        Text("支持熄屏纯音频继续播放", color = Color(0xFF8E8D89), fontSize = 12.sp)
                    }
                }
            } else {
                val aspect = if (state.videoWidth > 0 && state.videoHeight > 0) {
                    state.videoWidth.toFloat() / state.videoHeight.toFloat()
                } else {
                    16f / 9f
                }
                val boxAspect = if (maxHeight.value > 0f) maxWidth.value / maxHeight.value else aspect
                val (targetW, targetH) = if (aspect > boxAspect) {
                    maxWidth to (maxWidth / aspect)
                } else {
                    (maxHeight * aspect) to maxHeight
                }
                AndroidView(
                    factory = { ctx ->
                        SurfaceView(ctx).apply {
                            holder.addCallback(object : SurfaceHolder.Callback {
                                override fun surfaceCreated(h: SurfaceHolder) = player.attachSurface(h)
                                override fun surfaceChanged(h: SurfaceHolder, f: Int, w: Int, ht: Int) = Unit
                                override fun surfaceDestroyed(h: SurfaceHolder) = player.attachSurface(null)
                            })
                        }
                    },
                    modifier = Modifier.width(targetW).height(targetH),
                )
            }

            if (!inPip) {
                state.error?.let { err ->
                    Text(
                        err,
                        color = Color(0xFFEDEDEB),
                        fontSize = 13.sp,
                        modifier = Modifier
                            .padding(24.dp)
                            .background(Color(0xDD1C1C1B), RoundedCornerShape(14.dp))
                            .padding(14.dp),
                    )
                }
            }
        }

        // 控制区（PiP 模式下彻底隐藏）
        if (!inPip) {
            Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 12.dp)) {
                val dur = state.durationMs.coerceAtLeast(1L)
                val fraction = (state.positionMs.toFloat() / dur).coerceIn(0f, 1f)
                // 极简细进度条（2.5dp 轨道 + 10dp 滑点）
                ThinSeekBar(
                    fraction = fraction,
                    onSeek = { f -> player.seekTo((f * dur).toLong()) },
                )
                Spacer(Modifier.height(4.dp))
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(formatDuration(state.positionMs / 1000.0) ?: "00:00", color = Color(0xFF8E8D89), fontSize = 11.sp)
                    Text(formatDuration(state.durationMs / 1000.0) ?: "00:00", color = Color(0xFF8E8D89), fontSize = 11.sp)
                }
                Spacer(Modifier.height(10.dp))
                Row(
                    Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    PillButton(
                        text = if (state.isPlaying) "暂停" else "播放",
                        filled = true,
                        icon = if (state.isPlaying) R.drawable.ic_pause else R.drawable.ic_play,
                        onClick = player::togglePlayPause,
                    )
                    PillButton("${state.speed}x") {
                        val idx = SPEEDS.indexOfFirst { it == state.speed }.let { if (it < 0) 1 else (it + 1) % SPEEDS.size }
                        player.setSpeed(SPEEDS[idx])
                    }
                    PillButton(if (state.looping) "循环:开" else "循环") {
                        player.toggleLooping()
                    }
                    val sleepLabel = when {
                        state.sleepAfterCurrent -> "播完停"
                        state.sleepRemainingMin > 0 -> "定时 ${state.sleepRemainingMin}m"
                        else -> "睡眠定时"
                    }
                    PillButton(sleepLabel) { showSleepDialog = true }
                }
            }
        }
    }

    if (showSleepDialog && !inPip) {
        var customMin by remember { mutableStateOf("") }
        XiuDialog(onDismiss = { showSleepDialog = false }, title = "睡眠定时") {
            SheetAction("关闭定时") { player.setSleepTimer(0); showSleepDialog = false }
            SheetAction("播完当前条自动停") { player.setSleepAfterCurrent(); showSleepDialog = false }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SLEEP_PRESETS.take(3).forEach { m ->
                    PillButton("${m}分") { player.setSleepTimer(m); showSleepDialog = false }
                }
            }
            Spacer(Modifier.height(6.dp))
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SLEEP_PRESETS.drop(3).forEach { m ->
                    PillButton("${m}分") { player.setSleepTimer(m); showSleepDialog = false }
                }
            }
            Spacer(Modifier.height(8.dp))
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Box(Modifier.weight(1f)) {
                    XiuTextField(customMin, { customMin = it.filter(Char::isDigit) }, "自定义分钟", KeyboardType.Number)
                }
                PillButton("确定", filled = true) {
                    val m = customMin.toIntOrNull()?.coerceIn(1, 600) ?: return@PillButton
                    player.setSleepTimer(m)
                    showSleepDialog = false
                }
            }
        }
    }
}

@Composable
private fun ThinSeekBar(fraction: Float, onSeek: (Float) -> Unit) {
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(22.dp)
            .pointerInput(Unit) {
                detectTapGestures { offset ->
                    if (size.width > 0) onSeek((offset.x / size.width).coerceIn(0f, 1f))
                }
            }
            .pointerInput(Unit) {
                detectHorizontalDragGestures { change, _ ->
                    change.consume()
                    if (size.width > 0) onSeek((change.position.x / size.width).coerceIn(0f, 1f))
                }
            },
        contentAlignment = Alignment.CenterStart,
    ) {
        Box(
            Modifier.fillMaxWidth().height(2.5.dp).background(Color(0x33EDEDEB), CircleShape),
        )
        Box(
            Modifier.fillMaxWidth(fraction).height(2.5.dp).background(Color(0xFFEDEDEB), CircleShape),
        )
        Box(
            Modifier
                .padding(start = (maxWidth - 10.dp) * fraction)
                .size(10.dp)
                .background(Color(0xFFEDEDEB), CircleShape),
        )
    }
}

/** 按 Android 系统 PiP 宽高比限制 clamp 在 [1/2.39, 2.39] */
private fun clampPipRatio(w: Int, h: Int): Rational {
    if (w <= 0 || h <= 0) return Rational(16, 9)
    val r = w.toDouble() / h.toDouble()
    return when {
        r > 2.39 -> Rational(239, 100)
        r < 1.0 / 2.39 -> Rational(100, 239)
        else -> Rational(w, h)
    }
}
