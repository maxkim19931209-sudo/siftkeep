package com.bx.xiutanmu.ui.library

import android.graphics.Bitmap
import androidx.activity.compose.BackHandler
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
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
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.bx.xiutanmu.AppContainer
import com.bx.xiutanmu.R
import com.bx.xiutanmu.ui.common.PillButton
import com.bx.xiutanmu.ui.theme.Xiu

/**
 * 应用内全屏沉浸式图片预览器（零第三方图片库依赖）：
 * - 深色沉浸背景，支持双指缩放（1x–5x）、放大后拖动、双击放大/还原、单击显隐顶栏与返回关闭；
 * - 「分享文件」「保存到相册」「用外部应用打开」「移入回收站」收进右上角更多菜单，不再作为库内图片默认点击行为。
 */
@Composable
fun ImageViewerOverlay(
    title: String,
    contentUri: String,
    container: AppContainer,
    onShare: (() -> Unit)? = null,
    onSaveToGallery: (() -> Unit)? = null,
    onOpenExternal: (() -> Unit)? = null,
    onMoveToTrash: (() -> Unit)? = null,
    onClose: () -> Unit,
) {
    val context = LocalContext.current
    val p = Xiu.palette
    BackHandler(onBack = onClose)

    var bitmap by remember(contentUri) { mutableStateOf<Bitmap?>(null) }
    var loading by remember(contentUri) { mutableStateOf(true) }
    var fileMissing by remember(contentUri) { mutableStateOf(false) }
    var showChrome by remember { mutableStateOf(true) }
    var showMoreMenu by remember { mutableStateOf(false) }

    var scale by remember(contentUri) { mutableFloatStateOf(1f) }
    var offset by remember(contentUri) { mutableStateOf(Offset.Zero) }
    var containerSize by remember { mutableStateOf(IntSize.Zero) }

    LaunchedEffect(contentUri) {
        loading = true
        fileMissing = false
        scale = 1f
        offset = Offset.Zero
        val decoded = container.thumbnails.loadFullImage(contentUri, maxEdgePx = 2048)
        bitmap = decoded
        if (decoded == null) {
            fileMissing = kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.IO) {
                val localPath = com.bx.xiutanmu.core.download.ThumbnailCache.resolveLocalFilePath(contentUri)
                if (localPath != null) {
                    !java.io.File(localPath).isFile
                } else {
                    !com.bx.xiutanmu.core.download.ExternalShare.fileExists(context, android.net.Uri.parse(contentUri))
                }
            }
        }
        loading = false
    }

    fun clampOffset(raw: Offset, curScale: Float): Offset {
        if (curScale <= 1f || containerSize.width <= 0 || containerSize.height <= 0) {
            return Offset.Zero
        }
        val maxX = ((curScale - 1f) * containerSize.width) / 2f
        val maxY = ((curScale - 1f) * containerSize.height) / 2f
        return Offset(
            x = raw.x.coerceIn(-maxX, maxX),
            y = raw.y.coerceIn(-maxY, maxY),
        )
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF0A0C10))
            .onSizeChanged { containerSize = it },
    ) {
        when {
            loading -> {
                CircularProgressIndicator(
                    color = Color(0xFFE2E8F0),
                    strokeWidth = 2.dp,
                    modifier = Modifier.align(Alignment.Center),
                )
            }
            bitmap != null -> {
                val bmp = bitmap!!
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .pointerInput(contentUri) {
                            detectTapGestures(
                                onTap = { showChrome = !showChrome },
                                onDoubleTap = {
                                    if (scale > 1.15f) {
                                        scale = 1f
                                        offset = Offset.Zero
                                    } else {
                                        scale = 2.5f
                                        offset = Offset.Zero
                                    }
                                },
                            )
                        }
                        .pointerInput(contentUri) {
                            detectTransformGestures { _, pan, zoom, _ ->
                                val nextScale = (scale * zoom).coerceIn(1f, 5f)
                                val nextOffset = if (nextScale <= 1.02f) {
                                    Offset.Zero
                                } else {
                                    clampOffset(offset + pan, nextScale)
                                }
                                scale = nextScale
                                offset = nextOffset
                            }
                        },
                    contentAlignment = Alignment.Center,
                ) {
                    Image(
                        bitmap = bmp.asImageBitmap(),
                        contentDescription = title,
                        contentScale = ContentScale.Fit,
                        modifier = Modifier
                            .fillMaxSize()
                            .graphicsLayer {
                                scaleX = scale
                                scaleY = scale
                                translationX = offset.x
                                translationY = offset.y
                            },
                    )
                }
            }
            else -> {
                Column(
                    modifier = Modifier
                        .align(Alignment.Center)
                        .padding(horizontal = 28.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_image),
                        contentDescription = null,
                        tint = Color(0xFF94A3B8),
                        modifier = Modifier.size(44.dp),
                    )
                    Text(
                        text = if (fileMissing) {
                            stringResource(R.string.library_missing_title)
                        } else {
                            stringResource(R.string.aim_open_with_external_app)
                        },
                        color = Color(0xFFE2E8F0),
                        fontSize = 14.sp,
                    )
                    if (onOpenExternal != null) {
                        Spacer(Modifier.height(4.dp))
                        PillButton(stringResource(R.string.aim_open_with_external_app), filled = true) {
                            onOpenExternal()
                        }
                    }
                }
            }
        }

        // 顶部沉浸控制栏（单击图片可显隐）
        AnimatedVisibility(
            visible = showChrome,
            enter = fadeIn(),
            exit = fadeOut(),
            modifier = Modifier.align(Alignment.TopCenter),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(Color(0xCC0A0C10), Color(0x000A0C10)),
                        ),
                    )
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp, vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(
                    onClick = onClose,
                    modifier = Modifier
                        .size(38.dp)
                        .background(Color(0x551E293B), CircleShape),
                ) {
                    Icon(
                        painter = painterResource(R.drawable.ic_back),
                        contentDescription = stringResource(R.string.aim_back),
                        tint = Color(0xFFF8FAFC),
                        modifier = Modifier.size(20.dp),
                    )
                }
                Spacer(Modifier.width(10.dp))
                Text(
                    text = title.substringBeforeLast('.', title),
                    color = Color(0xFFF8FAFC),
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f),
                )
                if (onOpenExternal != null || onShare != null || onSaveToGallery != null || onMoveToTrash != null) {
                    Spacer(Modifier.width(8.dp))
                    Box {
                        IconButton(
                            onClick = { showMoreMenu = true },
                            modifier = Modifier
                                .size(38.dp)
                                .background(Color(0x551E293B), CircleShape),
                        ) {
                            Icon(
                                painter = painterResource(R.drawable.ic_more_vert),
                                contentDescription = stringResource(R.string.fin_lib_cd_more),
                                tint = Color(0xFFF8FAFC),
                                modifier = Modifier.size(20.dp),
                            )
                        }
                        DropdownMenu(
                            expanded = showMoreMenu,
                            onDismissRequest = { showMoreMenu = false },
                            modifier = Modifier.background(p.surface),
                        ) {
                            if (onShare != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.library_action_share_file), color = p.ink) },
                                    onClick = {
                                        showMoreMenu = false
                                        onShare()
                                    },
                                )
                            }
                            if (onSaveToGallery != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.v13_image_save_gallery), color = p.ink) },
                                    onClick = {
                                        showMoreMenu = false
                                        onSaveToGallery()
                                    },
                                )
                            }
                            if (onOpenExternal != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.library_action_open_external), color = p.ink) },
                                    onClick = {
                                        showMoreMenu = false
                                        onOpenExternal()
                                    },
                                )
                            }
                            if (onMoveToTrash != null) {
                                DropdownMenuItem(
                                    text = { Text(stringResource(R.string.v13_image_move_trash), color = p.inkSecondary) },
                                    onClick = {
                                        showMoreMenu = false
                                        onMoveToTrash()
                                    },
                                )
                            }
                        }
                    }
                }
            }
        }

        // 底部安全区占位（缩放倍率提示仅在放大时轻显）
        if (scale > 1.05f && showChrome) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .navigationBarsPadding()
                    .padding(bottom = 20.dp)
                    .background(Color(0x881E293B), CircleShape)
                    .padding(horizontal = 12.dp, vertical = 5.dp),
            ) {
                Text(
                    text = "${"%.1f".format(scale)}x",
                    color = Color(0xFFF8FAFC),
                    fontSize = 12.sp,
                )
            }
        }
    }
}
