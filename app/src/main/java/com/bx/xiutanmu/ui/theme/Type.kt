package com.bx.xiutanmu.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** 所有文字样式统一启用 `tnum` 等宽数字特性，保证时间、时长、文件大小、进度与计数稳定对齐 */
const val TABULAR_NUMS = "tnum"

private fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = TABULAR_NUMS)

val XiuTypography: Typography = Typography().let { t ->
    t.copy(
        displayLarge = t.displayLarge.tabular(),
        displayMedium = t.displayMedium.tabular(),
        displaySmall = t.displaySmall.tabular(),
        headlineLarge = t.headlineLarge.tabular(),
        headlineMedium = t.headlineMedium.copy(
            fontSize = 26.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.4).sp,
            lineHeight = 32.sp,
        ).tabular(),
        headlineSmall = t.headlineSmall.tabular(),
        titleLarge = t.titleLarge.tabular(),
        titleMedium = t.titleMedium.tabular(),
        titleSmall = t.titleSmall.copy(
            fontSize = 12.sp,
            fontWeight = FontWeight.Medium,
            letterSpacing = 0.2.sp,
        ).tabular(),
        bodyLarge = t.bodyLarge.tabular(),
        bodyMedium = t.bodyMedium.tabular(),
        bodySmall = t.bodySmall.tabular(),
        labelLarge = t.labelLarge.tabular(),
        labelMedium = t.labelMedium.tabular(),
        labelSmall = t.labelSmall.tabular(),
    )
}
