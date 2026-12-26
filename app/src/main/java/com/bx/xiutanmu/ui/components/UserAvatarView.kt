package com.bx.xiutanmu.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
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
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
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
 * 用户自设头像私有存储（仅存于 filesDir/user_avatar.png，零相册读取权限、零云端上传）。
 */
object UserAvatarStore {
    private const val FILE_NAME = "user_avatar.png"
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    fun avatarFile(context: Context): File = File(context.filesDir, FILE_NAME)

    fun hasCustomAvatar(context: Context): Boolean = avatarFile(context).let { it.exists() && it.length() > 0L }

    /** 从系统 Photo Picker 返回的 Uri 中心裁切为 256×256 PNG 存入应用私有目录 */
    suspend fun saveFromUri(context: Context, uri: Uri): Boolean = withContext(Dispatchers.IO) {
        runCatching {
            val raw = context.contentResolver.openInputStream(uri)?.use { BitmapFactory.decodeStream(it) }
                ?: return@runCatching false
            val side = minOf(raw.width, raw.height).coerceAtLeast(1)
            val x = (raw.width - side) / 2
            val y = (raw.height - side) / 2
            val square = Bitmap.createBitmap(raw, x, y, side, side)
            if (square !== raw) raw.recycle()
            val scaled = Bitmap.createScaledBitmap(square, 256, 256, true)
            if (scaled !== square) square.recycle()
            val outFile = avatarFile(context)
            FileOutputStream(outFile).use { fos ->
                scaled.compress(Bitmap.CompressFormat.PNG, 95, fos)
            }
            scaled.recycle()
            _version.value = _version.value + 1L
            true
        }.getOrDefault(false)
    }

    /** 恢复默认浅灰剪影底 */
    suspend fun resetToDefault(context: Context) = withContext(Dispatchers.IO) {
        runCatching { avatarFile(context).delete() }
        _version.value = _version.value + 1L
    }

    suspend fun loadBitmap(context: Context): Bitmap? = withContext(Dispatchers.IO) {
        runCatching {
            val f = avatarFile(context)
            if (!f.exists() || f.length() == 0L) null else BitmapFactory.decodeFile(f.absolutePath)
        }.getOrNull()
    }
}

/**
 * 虹彩玻璃边框用户头像组件：
 * - 底层：用户自选照片（或默认浅灰剪影底），按与虹彩框同款圆角方形裁剪；
 * - 顶层：原样叠加透明空心虹彩玻璃框（`avatar_frame_iridescent.png`）。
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
    var customBmp by remember { mutableStateOf<Bitmap?>(null) }

    LaunchedEffect(version) {
        customBmp = UserAvatarStore.loadBitmap(context)
    }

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
        // 底层：用户照片或默认浅灰剪影底
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPad)
                .clip(RoundedCornerShape(cornerRadius * 0.84f))
                .background(if (p.isDark) Color(0xFF1F2733) else Color(0xFFE7ECF2)),
            contentAlignment = Alignment.Center,
        ) {
            val bmp = customBmp
            if (bmp != null) {
                Image(
                    bitmap = bmp.asImageBitmap(),
                    contentDescription = null,
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.fillMaxSize(),
                )
            } else {
                // 默认极简浅灰人像剪影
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
        // 顶层：空心虹彩玻璃边框原样叠加
        Image(
            painter = painterResource(R.drawable.avatar_frame_iridescent),
            contentDescription = null,
            contentScale = ContentScale.FillBounds,
            modifier = Modifier.fillMaxSize(),
        )
    }
}
