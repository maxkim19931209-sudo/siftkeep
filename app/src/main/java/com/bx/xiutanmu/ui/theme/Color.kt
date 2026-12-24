package com.bx.xiutanmu.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * 澄镜 · Siftkeep Design System v2.1 色彩 Tokens：清透冷白（Chalk）/ 深邃钛黑（Obsidian）高不透明实底 + 0.5dp 细边。
 */
@Immutable
data class XiuPalette(
    val background: Color,
    val surface: Color,
    val surfaceMuted: Color,
    val glassSurface: Color,
    val glassBorder: Color,
    val glassPill: Color,
    val sheetSurface: Color,
    val ink: Color,
    val inkSecondary: Color,
    val inkMuted: Color,
    val onInk: Color,
    val hairline: Color,
    val topGlow: Color,
    val isDark: Boolean,
)

/** 素白（Chalk）Tokens：极净冷白 #F6F7F9 + 纯白卡片 #FFFFFF + 0.5dp #EAECEF */
val LightPalette = XiuPalette(
    background = Color(0xFFF6F7F9),
    surface = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFEFF1F4),
    glassSurface = Color(0xF5FFFFFF),
    glassBorder = Color(0xFFEAECEF),
    glassPill = Color(0xF5FFFFFF),
    sheetSurface = Color(0xFCF8F7F4),
    ink = Color(0xFF14161A),
    inkSecondary = Color(0xFF6B707A),
    inkMuted = Color(0xFF9AA0AA),
    onInk = Color(0xFFFFFFFF),
    hairline = Color(0xFFEAECEF),
    topGlow = Color(0x26FFFFFF),
    isDark = false,
)

/** 曜黑（Obsidian）Tokens：深邃钛黑 #0C0D10 + #16181D 卡片 + #FFFFFF @ 0.08 内描边 */
val DarkPalette = XiuPalette(
    background = Color(0xFF0C0D10),
    surface = Color(0xFF16181D),
    surfaceMuted = Color(0xFF252830),
    glassSurface = Color(0xF216181D),
    glassBorder = Color(0x14FFFFFF),
    glassPill = Color(0xF21C1F26),
    sheetSurface = Color(0xFC1B1D21),
    ink = Color(0xFFF2F4F7),
    inkSecondary = Color(0xFF9A9FA8),
    inkMuted = Color(0xFF686D76),
    onInk = Color(0xFF0C0D10),
    hairline = Color(0xFF252830),
    topGlow = Color(0x14FFFFFF),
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
