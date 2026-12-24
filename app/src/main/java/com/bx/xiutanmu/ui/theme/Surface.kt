package com.bx.xiutanmu.ui.theme

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bx.xiutanmu.R

/**
 * 澄镜 · Siftkeep Design System v2.1 高不透明实底卡片 + 0.5dp 细高光边：
 * - 素白：纯白 #FFFFFF（alpha 0.96）+ 0.5dp #EAECEF 描边 + 极轻阴影（elevation <= 2dp，alpha <= 0.05）；
 * - 曜黑：#16181D（alpha 0.95）+ 0.5dp 微光内描边（#FFFFFF @ 0.08）。
 */
fun Modifier.xiuSurface(
    palette: XiuPalette,
    shape: Shape,
    elevation: Dp = 2.dp,
    opaque: Boolean = false,
): Modifier {
    val clampedElev = elevation.coerceAtMost(2.dp)
    val shadowed = if (!palette.isDark && clampedElev > 0.dp) {
        this.shadow(
            elevation = clampedElev,
            shape = shape,
            clip = false,
            ambientColor = Color(0x0D14161A),
            spotColor = Color(0x0A14161A),
        )
    } else {
        this
    }
    val bg = if (opaque) palette.surface else palette.glassSurface
    return shadowed
        .clip(shape)
        .background(bg)
        .border(width = 0.5.dp, color = palette.glassBorder, shape = shape)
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
