package com.bx.xiutanmu.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.ImageDecoder
import android.graphics.drawable.AnimatedImageDrawable
import android.graphics.drawable.Drawable
import android.net.Uri
import android.os.Build
import android.widget.ImageView
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.rotate
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.theme.Xiu
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import java.io.File
import java.io.FileOutputStream

/**
 * 用户自设头像私有存储（仅存于 filesDir/user_avatar.png 或 user_avatar.gif，零相册读取权限、零云端上传）：
 * - 静态图片自动中心裁切为 256×256 PNG；
 * - GIF 动图原样保存（≤ 8 MB），在 Android 9+ 上通过原生 ImageDecoder 播放动图，零额外三方库体积。
 */
object UserAvatarStore {
    private const val PNG_NAME = "user_avatar.png"
    private const val GIF_NAME = "user_avatar.gif"
    private const val MAX_GIF_BYTES = 8L * 1024L * 1024L

    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun pngFile(context: Context): File = File(context.filesDir, PNG_NAME)
    fun gifFile(context: Context): File = File(context.filesDir, GIF_NAME)

    fun hasCustomAvatar(context: Context): Boolean =
        gifFile(context).let { it.exists() && it.length() > 0L } ||
            pngFile(context).let { it.exists() && it.length() > 0L }

    /** 从系统 Photo Picker 返回的 Uri 保存静态图或 GIF 动图至应用私有目录 */
    suspend fun saveFromUri(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val mime = context.contentResolver.getType(uri)?.lowercase().orEmpty()
            val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() }
                ?: return@runCatching false
            val isGif = mime == "image/gif" ||
                (bytes.size >= 6 && bytes[0] == 'G'.code.toByte() && bytes[1] == 'I'.code.toByte() && bytes[2] == 'F'.code.toByte())

            if (isGif && bytes.size <= MAX_GIF_BYTES) {
                pngFile(context).delete()
                gifFile(context).writeBytes(bytes)
                _version.value = _version.value + 1L
                return@runCatching true
            }

            val raw = BitmapFactory.decodeByteArray(bytes, 0, bytes.size) ?: return@runCatching false
            val side = minOf(raw.width, raw.height).coerceAtLeast(1)
            val x = (raw.width - side) / 2
            val y = (raw.height - side) / 2
            val square = Bitmap.createBitmap(raw, x, y, side, side)
            if (square !== raw) raw.recycle()
            val scaled = Bitmap.createScaledBitmap(square, 256, 256, true)
            if (scaled !== square) square.recycle()
            gifFile(context).delete()
            FileOutputStream(pngFile(context)).use { fos ->
                scaled.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            scaled.recycle()
            _version.value = _version.value + 1L
            true
        }.getOrDefault(false)
    }

    /** 恢复默认浅灰剪影底 */
    suspend fun resetToDefault(context: Context) = withContext(Dispatchers.IO) {
        runCatching { pngFile(context).delete() }
        runCatching { gifFile(context).delete() }
        _version.value = _version.value + 1L
    }

    suspend fun loadDrawableOrBitmap(context: Context): Pair<Drawable?, Bitmap?> = withContext(Dispatchers.IO) {
        val gf = gifFile(context)
        if (gf.exists() && gf.length() > 0L && Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val drawable = runCatching {
                val src = ImageDecoder.createSource(gf)
                ImageDecoder.decodeDrawable(src)
            }.getOrNull()
            if (drawable != null) return@withContext drawable to null
        }
        val pf = pngFile(context)
        val bmp = if (pf.exists() && pf.length() > 0L) {
            runCatching { BitmapFactory.decodeFile(pf.absolutePath) }.getOrNull()
        } else if (gf.exists() && gf.length() > 0L) {
            runCatching { BitmapFactory.decodeFile(gf.absolutePath) }.getOrNull()
        } else {
            null
        }
        null to bmp
    }
}

/**
 * 虹彩玻璃动效边框用户头像组件：
 * - 底层：用户自选照片 / GIF 动图（或默认浅灰剪影底），按与虹彩框同款圆角方形裁剪；
 * - 顶层：透明空心虹彩玻璃框（`avatar_frame_iridescent.png`）+ 慢速柔和旋转渐变光环 + 斜向流光 shimmer 扫过。
 */
@Composable
fun UserAvatarView(
    size: Dp,
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
) {
    val context = LocalContext.current
    val p = Xiu.palette
    val version by UserAvatarStore.version.collectAsStateWithLifecycle()
    var animatedDrawable by remember { mutableStateOf<Drawable?>(null) }
    var customBmp by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(version) {
        val (dr, bmp) = UserAvatarStore.loadDrawableOrBitmap(context)
        animatedDrawable = dr
        customBmp = bmp
    }

    val inf = rememberInfiniteTransition(label = "avatarIridescentMotion")
    val ringAngle by inf.animateFloat(
        initialValue = 0f,
        targetValue = 360f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 8200, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "ringRotate",
    )
    val shimmerPos by inf.animateFloat(
        initialValue = -0.6f,
        targetValue = 1.6f,
        animationSpec = infiniteRepeatable(
            animation = tween(durationMillis = 3600, easing = LinearEasing),
            repeatMode = RepeatMode.Restart,
        ),
        label = "shimmerSweep",
    )

    val cornerRadius = size * 0.22f
    val innerPad = size * 0.06f
    val baseModifier = modifier
        .size(size)
        .clip(RoundedCornerShape(cornerRadius))
        .let { if (onClick != null) it.clickable(onClick = onClick) else it }

    Box(
        modifier = baseModifier,
        contentAlignment = Alignment.Center,
    ) {
        // 底层：用户照片 / GIF 动图 / 默认极简浅灰剪影底
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPad)
                .clip(RoundedCornerShape(cornerRadius * 0.84f))
                .background(if (p.isDark) Color(0xFF1F2733) else Color(0xFFE7ECF2)),
            contentAlignment = Alignment.Center,
        ) {
            val dr = animatedDrawable
            val bmp = customBmp
            when {
                dr != null -> {
                    AndroidView(
                        modifier = Modifier.fillMaxSize(),
                        factory = { ctx ->
                            ImageView(ctx).apply {
                                scaleType = ImageView.ScaleType.CENTER_CROP
                                setImageDrawable(dr)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dr is AnimatedImageDrawable) {
                                    dr.start()
                                }
                            }
                        },
                        update = { iv ->
                            if (iv.drawable !== dr) {
                                iv.setImageDrawable(dr)
                            }
                            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P && dr is AnimatedImageDrawable && !dr.isRunning) {
                                dr.start()
                            }
                        },
                    )
                }
                bmp != null -> {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = null,
                        contentScale = ContentScale.Crop,
                        modifier = Modifier.fillMaxSize(),
                    )
                }
                else -> {
                    val silColor = if (p.isDark) Color(0xFF6B788B) else Color(0xFF9BA7B6)
                    Canvas(Modifier.fillMaxSize()) {
                        val w = this.size.width
                        val h = this.size.height
                        drawCircle(
                            color = silColor,
                            radius = w * 0.19f,
                            center = Offset(w * 0.5f, h * 0.37f),
                        )
                        drawOval(
                            color = silColor,
                            topLeft = Offset(w * 0.18f, h * 0.62f),
                            size = androidx.compose.ui.geometry.Size(w * 0.64f, h * 0.46f),
                        )
                    }
                }
            }
        }

        // 中层：透明空心虹彩玻璃边框原样叠加
        Image(
            painter = painterResource(R.drawable.avatar_frame_iridescent),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )

        // 顶层：轻量动效（慢速柔和旋转渐变光环 + 斜向流光 shimmer 扫过）
        Canvas(Modifier.fillMaxSize()) {
            val strokePx = (size * 0.055f).toPx().coerceAtLeast(1.4.dp.toPx())
            val cr = CornerRadius(cornerRadius.toPx(), cornerRadius.toPx())
            // 1. 慢速旋转虹彩柔和光环
            rotate(degrees = ringAngle, pivot = center) {
                drawRoundRect(
                    brush = Brush.sweepGradient(
                        colors = listOf(
                            Color(0x00A2D9FF),
                            Color(0x558ED0FF),
                            Color(0x48E3C6FF),
                            Color(0x55FFFFFF),
                            Color(0x00A2D9FF),
                        ),
                        center = center,
                    ),
                    cornerRadius = cr,
                    style = Stroke(width = strokePx),
                )
            }
            // 2. 斜向流光 shimmer 扫过边框高光
            val startX = this.size.width * shimmerPos
            val startY = this.size.height * (shimmerPos - 0.35f)
            val span = this.size.width * 0.42f
            drawRoundRect(
                brush = Brush.linearGradient(
                    colors = listOf(
                        Color.Transparent,
                        Color.White.copy(alpha = 0.42f),
                        Color.Transparent,
                    ),
                    start = Offset(startX - span, startY - span),
                    end = Offset(startX + span, startY + span),
                ),
                cornerRadius = cr,
                style = Stroke(width = strokePx * 1.15f),
            )
        }
    }
}
