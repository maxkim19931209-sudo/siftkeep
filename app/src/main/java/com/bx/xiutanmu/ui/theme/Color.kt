package com.bx.xiutanmu.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color

/**
 * 「光学极简」调色板：只有黑白灰，不包含任何黄色、琥珀色或高饱和强调色。
 *
 * @property background 页面底色
 * @property surface 卡片、底栏、地址栏的底色
 * @property ink 主文字、主按钮、激活点
 * @property inkSecondary 次要文字与未激活图标
 * @property onInk 主按钮（ink 底色）上的前景色
 * @property hairline 极淡分隔线 / 进度条轨道
 * @property topGlow 卡片顶部微光边（仅黑夜模式，白 6%）
 */
@Immutable
data class XiuPalette(
    val background: Color,
    val surface: Color,
    val ink: Color,
    val inkSecondary: Color,
    val onInk: Color,
    val hairline: Color,
    val topGlow: Color,
    val isDark: Boolean,
)

/** 白天模式 Token */
val LightPalette = XiuPalette(
    background = Color(0xFFF5F3EE),
    surface = Color(0xFFFFFEFB),
    ink = Color(0xFF1A1917),
    inkSecondary = Color(0xFF6E6A63),
    onInk = Color(0xFFFFFEFB),
    hairline = Color(0x1A1A1917),
    topGlow = Color.Transparent,
    isDark = false,
)

/** 黑夜模式 Token；topGlow = 白色 6% 透明度（0x0F ≈ 0.06 × 255） */
val DarkPalette = XiuPalette(
    background = Color(0xFF111110),
    surface = Color(0xFF1C1C1B),
    ink = Color(0xFFEDEDEB),
    inkSecondary = Color(0xFF8E8D89),
    onInk = Color(0xFF111110),
    hairline = Color(0x1FEDEDEB),
    topGlow = Color(0x0FFFFFFF),
    isDark = true,
)
