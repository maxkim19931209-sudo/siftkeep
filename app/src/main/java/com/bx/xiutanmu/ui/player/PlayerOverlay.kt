package com.bx.xiutanmu.ui.player

import android.app.Activity
import android.app.PictureInPictureParams
import android.net.Uri
import android.view.SurfaceHolder
import android.view.SurfaceView
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.R
import com.bx.xiutanmu.core.audio.NativePlayerController
import com.bx.xiutanmu.core.download.ExternalShare
import com.bx.xiutanmu.ui.common.CircleIconButton
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.common.formatDuration
import com.bx.xiutanmu.ui.components.XiuIcon
import com.bx.xiutanmu.ui.theme.Xiu

private val SPEEDS = listOf(0.75f, 1.0f, 1.25f, 1.5f, 2.0f)
private val SLEEP_OPTIONS = listOf(0, 15, 30, 60)

/**
 * 极简全屏原生播放器覆盖层（纯黑白灰暗房风，支持熄屏纯音频继续播放、倍速、循环与睡眠定时）。
 */
@Composable
fun PlayerOverlay(
    player: NativePlayerController,
    onClose: () -> Unit,
) {
    val state by player.state.collectAsStateWithLifecycle()
    val item = state.activeItem ?: return
    val context = LocalContext.current
    val p = Xiu.palette
    val isAudio = item.mimeType.startsWith("audio/") || item.kind == "AUDIO"

    BackHandler { onClose() }

    Column(
        Modifier
            .fillMaxSize()
            .background(Color(0xFF111110))
            .statusBarsPadding()
            .navigationBarsPadding(),
    ) {
        // 顶栏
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
                    runCatching {
                        act?.enterPictureInPictureMode(PictureInPictureParams.Builder().build())
                    }
                }
                Spacer(Modifier.width(4.dp))
            }
            CircleIconButton(R.drawable.ic_open_external, "外部播放器打开") {
                item.contentUri?.let { ExternalShare.openFile(context, Uri.parse(it), item.mimeType) }
            }
        }

        // 画面区
        Box(Modifier.weight(1f).fillMaxWidth(), contentAlignment = Alignment.Center) {
            if (isAudio) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(
                        Modifier.size(96.dp).background(Color(0xFF1C1C1B), RoundedCornerShape(28.dp)),
                        contentAlignment = Alignment.Center,
                    ) {
                        XiuIcon(R.drawable.ic_audio, size = 40.dp, tint = Color(0xFFEDEDEB))
                    }
                    Spacer(Modifier.height(14.dp))
                    Text("支持熄屏纯音频继续播放", color = Color(0xFF8E8D89), fontSize = 12.sp)
                }
            } else {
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
                    modifier = Modifier.fillMaxSize(),
                )
            }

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

        // 控制区
        Column(Modifier.fillMaxWidth().padding(horizontal = 20.dp, vertical = 14.dp)) {
            val dur = state.durationMs.coerceAtLeast(1L)
            Slider(
                value = (state.positionMs.toFloat() / dur).coerceIn(0f, 1f),
                onValueChange = { frac -> player.seekTo((frac * dur).toLong()) },
                colors = SliderDefaults.colors(
                    thumbColor = Color(0xFFEDEDEB),
                    activeTrackColor = Color(0xFFEDEDEB),
                    inactiveTrackColor = Color(0x33EDEDEB),
                ),
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(formatDuration(state.positionMs / 1000.0) ?: "00:00", color = Color(0xFF8E8D89), fontSize = 12.sp)
                Text(formatDuration(state.durationMs / 1000.0) ?: "00:00", color = Color(0xFF8E8D89), fontSize = 12.sp)
            }
            Spacer(Modifier.height(12.dp))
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
                PillButton(
                    text = "${state.speed}x",
                    onClick = {
                        val idx = SPEEDS.indexOfFirst { it == state.speed }.let { if (it < 0) 1 else (it + 1) % SPEEDS.size }
                        player.setSpeed(SPEEDS[idx])
                    },
                )
                PillButton(
                    text = if (state.looping) "单曲循环:开" else "循环:关",
                    onClick = player::toggleLooping,
                )
                PillButton(
                    text = if (state.sleepRemainingMin > 0) "定时 ${state.sleepRemainingMin}m" else "睡眠定时",
                    onClick = {
                        val idx = SLEEP_OPTIONS.indexOfFirst { it >= state.sleepRemainingMin && it != state.sleepRemainingMin }
                        val next = if (idx < 0) 0 else SLEEP_OPTIONS[idx]
                        player.setSleepTimer(next)
                    },
                )
            }
        }
    }
}
