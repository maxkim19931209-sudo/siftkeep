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
 * 澄镜 · Siftkeep Design System v2.0 拟物毛玻璃表面修饰：
 * - 素白：`#FFFFFFB8` + `1dp` 亮白内描边（`#FFFFFFE6`）+ 极轻柔雾影；
 * - 曜黑：`#131519B8` + `1dp` 高光细描边（`#FFFFFF1F`）。
 */
fun Modifier.xiuSurface(
    palette: XiuPalette,
    shape: Shape,
    elevation: Dp = 6.dp,
    opaque: Boolean = false,
): Modifier {
    val shadowed = if (!palette.isDark && elevation > 0.dp) {
        this.shadow(
            elevation = elevation,
            shape = shape,
            clip = false,
            ambientColor = Color(0x1E111214),
            spotColor = Color(0x16111214),
        )
    } else {
        this
    }
    val bg = if (opaque) palette.surface else palette.glassSurface
    return shadowed
        .clip(shape)
        .background(bg)
        .border(width = 1.dp, color = palette.glassBorder, shape = shape)
}

/** 全局 9:16 弥散氛围底图（素白 / 曜黑自动切换） */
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
