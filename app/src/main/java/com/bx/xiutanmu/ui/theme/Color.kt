package com.bx.xiutanmu.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 澄镜 · Siftkeep Design System v2.0 色彩 Tokens：拟物毛玻璃（素白 Chalk / 曜黑 Obsidian）。
 */
@Immutable
data class XiuPalette(
    val background: Color,
    val surface: Color,
    val surfaceMuted: Color,
    val glassSurface: Color,
    val glassBorder: Color,
    val glassPill: Color,
    val ink: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val onInk: Color,
    val hairline: Color,
    val topGlow: Color,
    val isDark: Boolean,
)

/** 素白（Chalk）Tokens */
val LightPalette = XiuPalette(
    background = Color(0xFFF6F5F1),
    surface = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xCCECEBE6),
    glassSurface = Color(0xB8FFFFFF),
    glassBorder = Color(0xE6FFFFFF),
    glassPill = Color(0xCCFFFFFF),
    ink = Color(0xFF111214),
    inkSecondary = Color(0xFF6B6D72),
    inkMuted = Color(0xFF9A9CA1),
    onInk = Color(0xFFFFFFFF),
    hairline = Color(0xFFE3E1DB),
    topGlow = Color(0x26FFFFFF),
    isDark = false,
)

/** 曜黑（Obsidian）Tokens */
val DarkPalette = XiuPalette(
    background = Color(0xFF0A0B0E),
    surface = Color(0xFF131519),
    surfaceMuted = Color(0xCC1D2026),
    glassSurface = Color(0xB8131519),
    glassBorder = Color(0x1FFFFFFF),
    glassPill = Color(0xCC1D2026),
    ink = Color(0xFFF4F3EF),
    inkSecondary = Color(0xFF9A9DA4),
    inkMuted = Color(0xFF666A72),
    onInk = Color(0xFF0A0B0E),
    hairline = Color(0xFF262A32),
    topGlow = Color(0x1FFFFFFF),
    isDark = true,
)

/** 统一圆角层级 Tokens */
object XiuRadius {
    val Card = 20.dp
    val FeaturedCard = 24.dp
    val SheetTop = 28.dp
    val Control = 14.dp
    val Cover = 14.dp
    val Badge = 8.dp
}
