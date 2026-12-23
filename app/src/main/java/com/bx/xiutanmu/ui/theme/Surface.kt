package com.bx.xiutanmu.ui.theme

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/**
 * 统一的「卡片表面」修饰：
 * - 白天：极柔和的暖灰投影 + `#FFFEFB` 底色；
 * - 黑夜：无投影，`#1C1C1B` 底色 + 0.5dp 白 6% 顶部微光边（沿圆角渐隐）。
 */
fun Modifier.xiuSurface(
    palette: XiuPalette,
    shape: Shape,
    elevation: Dp = 6.dp,
): Modifier {
    val shadowed = if (!palette.isDark && elevation > 0.dp) {
        this.shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = Color(0x261A1917),
            spotColor = Color(0x1F1A1917),
        )
    } else {
        this
    }
    val filled = shadowed.clip(shape).background(palette.surface)
    return if (palette.isDark) {
        filled.border(
            width = 0.5.dp,
            brush = Brush.verticalGradient(
                0f to palette.topGlow,
                0.45f to Color.Transparent,
            ),
            shape = shape,
        )
    } else {
        filled
    }
}
