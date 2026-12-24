package com.bx.xiutanmu.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bx.xiutanmu.R

/**
 * 澄镜 · Siftkeep「滤光」三层物理材质承托面：
 * - 去掉多余硬灰四周边框，靠 2%–4% 明暗阶差 + 顶部 0.5dp 极细微光边区分空间层次；
 * - 素白配极轻柔影（elevation <= 1.5dp）；曜黑靠顶部微光呈现光学棱镜质感。
 */
fun Modifier.xiuSurface(
    palette: XiuPalette,
    shape: Shape,
    elevation: Dp = 1.5.dp,
    opaque: Boolean = false,
): Modifier {
    val clampedElev = elevation.coerceAtMost(2.dp)
    val shadowed = if (!palette.isDark && clampedElev > 0.dp) {
        this.shadow(
            elevation = clampedElev,
            shape = shape,
            clip = false,
            ambientColor = Color(0x0A14161A),
            spotColor = Color(0x0814161A),
        )
    } else {
        this
    }
    val bg = if (opaque) palette.surface else palette.glassSurface
    return shadowed
        .clip(shape)
        .background(bg)
        .drawWithContent {
            drawContent()
            // 仅在顶部绘制 0.5dp 极细微光边，避免四周边框的廉价货架感
            drawLine(
                brush = Brush.horizontalGradient(
                    colors = listOf(Color.Transparent, palette.topGlow, Color.Transparent),
                ),
                start = Offset(0f, 0.5f),
                end = Offset(size.width, 0.5f),
                strokeWidth = 1f,
            )
        }
}

/** 全局 9:16 清透弥散氛围底图（素白冷白顶部冰蓝雾紫 / 曜黑钛黑顶部冷青靛蓝） */
@Composable
fun MistBackdrop(modifier: Modifier = Modifier) {
    val p = Xiu.palette
    Image(
        painter = painterResource(if (p.isDark) R.drawable.bg_obsidian_mist else R.drawable.bg_chalk_mist),
        contentDescription = null,
        contentScale = ContentScale.Crop,
        modifier = modifier
            .fillMaxSize()
            .background(p.background),
    )
}
