package com.bx.xiutanmu.ui.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.TextStyle

/** 所有文字样式统一启用 `tnum` 等宽数字特性，保证进度、体积、计数不跳动 */
private const val TABULAR_NUMS = "tnum"

private fun TextStyle.tabular(): TextStyle = copy(fontFeatureSettings = TABULAR_NUMS)

val XiuTypography: Typography = Typography().let { t ->
    t.copy(
        displayLarge = t.displayLarge.tabular(),
        displayMedium = t.displayMedium.tabular(),
        displaySmall = t.displaySmall.tabular(),
        headlineLarge = t.headlineLarge.tabular(),
        headlineMedium = t.headlineMedium.tabular(),
        headlineSmall = t.headlineSmall.tabular(),
        titleLarge = t.titleLarge.tabular(),
        titleMedium = t.titleMedium.tabular(),
        titleSmall = t.titleSmall.tabular(),
        bodyLarge = t.bodyLarge.tabular(),
        bodyMedium = t.bodyMedium.tabular(),
        bodySmall = t.bodySmall.tabular(),
        labelLarge = t.labelLarge.tabular(),
        labelMedium = t.labelMedium.tabular(),
        labelSmall = t.labelSmall.tabular(),
    )
}
