package com.bx.xiutanmu.ui.theme

import androidx.compose.runtime.Immutable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp

/**
 * Siftkeep Design System v1.0 色彩 Tokens：纯粹黑白灰双模式（素白 Chalk / 曜黑 Obsidian）。
 *
 * @property background 页面底色
 * @property surface 卡片与面板底色
 * @property surfaceMuted 凹槽 / 次按钮底色
 * @property ink 主文字、主按钮、激活点
 * @property inkSecondary 次要文字与未激活图标
 * @property inkMuted 弱提示文字与占位符
 * @property onInk 主按钮（ink 底色）上的前景色
 * @property hairline 发丝线分隔
 * @property topGlow 卡片顶部微光边（仅曜黑模式）
 */
@Immutable
data class XiuPalette(
    val background: Color,
    val surface: Color,
    val surfaceMuted: Color,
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
    surfaceMuted = Color(0xFFECEBE6),
    ink = Color(0xFF111214),
    inkSecondary = Color(0xFF6B6D72),
    inkMuted = Color(0xFF9A9CA1),
    onInk = Color(0xFFFFFFFF),
    hairline = Color(0xFFE3E1DB),
    topGlow = Color.Transparent,
    isDark = false,
)

/** 曜黑（Obsidian）Tokens */
val DarkPalette = XiuPalette(
    background = Color(0xFF0A0B0E),
    surface = Color(0xFF131519),
    surfaceMuted = Color(0xFF1D2026),
    ink = Color(0xFFF4F3EF),
    inkSecondary = Color(0xFF9A9DA4),
    inkMuted = Color(0xFF666A72),
    onInk = Color(0xFF0A0B0E),
    hairline = Color(0xFF262A32),
    topGlow = Color(0x14FFFFFF),
    isDark = true,
)

/** 统一圆角层级 Tokens */
object XiuRadius {
    val Card = 20.dp
    val SheetTop = 28.dp
    val Control = 14.dp
    val Cover = 14.dp
    val Badge = 8.dp
}
