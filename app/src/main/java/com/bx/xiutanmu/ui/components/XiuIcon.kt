package com.bx.xiutanmu.ui.components

import androidx.annotation.DrawableRes
import androidx.compose.foundation.layout.size
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.bx.xiutanmu.ui.theme.Xiu

/** 轻量 Vector Drawable 图标封装，默认使用主文字色着色 */
@Composable
fun XiuIcon(
    @DrawableRes res: Int,
    modifier: Modifier = Modifier,
    size: Dp = 22.dp,
    tint: Color = Xiu.palette.ink,
    contentDescription: String? = null,
) {
    Icon(
        painter = painterResource(res),
        contentDescription = contentDescription,
        tint = tint,
        modifier = modifier.size(size),
    )
}
