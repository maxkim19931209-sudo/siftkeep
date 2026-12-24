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

/** 素白（滤光·微冷雾纸白）Tokens：#F5F6F8 底层 + #FFFFFF 承托面（靠 2–4% 明暗阶差与极细顶部高光区分层次） */
val LightPalette = XiuPalette(
    background = Color(0xFFF5F6F8),
    surface = Color(0xFFFFFFFF),
    surfaceMuted = Color(0xFFECEEF2),
    glassSurface = Color(0xFAFFFFFF),
    glassBorder = Color(0x1214161A),
    glassPill = Color(0xFAFFFFFF),
    sheetSurface = Color(0xFDF7F8FA),
    ink = Color(0xFF14161A),
    inkSecondary = Color(0xFF676D77),
    inkMuted = Color(0xFF989FA9),
    onInk = Color(0xFFFFFFFF),
    hairline = Color(0xFFE7E9EE),
    topGlow = Color(0x66FFFFFF),
    isDark = false,
)

/** 曜黑（滤光·暗房炭黑）Tokens：#0B0C0F 底层 + #14161B 承托面 + 极细顶部微光 */
val DarkPalette = XiuPalette(
    background = Color(0xFF0B0C0F),
    surface = Color(0xFF14161B),
    surfaceMuted = Color(0xFF1E2129),
    glassSurface = Color(0xF614161B),
    glassBorder = Color(0x12FFFFFF),
    glassPill = Color(0xF61B1E25),
    sheetSurface = Color(0xFD16181E),
    ink = Color(0xFFF2F4F7),
    inkSecondary = Color(0xFF989EA8),
    inkMuted = Color(0xFF636973),
    onInk = Color(0xFF0B0C0F),
    hairline = Color(0xFF232730),
    topGlow = Color(0x1CFFFFFF),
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
