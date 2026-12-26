package com.bx.xiutanmu.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/** 当前调色板的 CompositionLocal */
val LocalXiuPalette = staticCompositionLocalOf { LightPalette }

/** 便捷访问入口：`Xiu.palette.ink` */
object Xiu {
    val palette: XiuPalette
        @Composable @ReadOnlyComposable get() = LocalXiuPalette.current
}

/**
 * 将黑白灰 Token 映射到 Material 3 的全部颜色槽位，
 * 确保任何 M3 组件（Switch、Dialog、Menu、Progress 等）都不会渲染出彩色。
 */
private fun schemeOf(p: XiuPalette): ColorScheme {
    val base = if (p.isDark) darkColorScheme() else lightColorScheme()
    return base.copy(
        primary = p.ink,
        onPrimary = p.onInk,
        primaryContainer = p.surface,
        onPrimaryContainer = p.ink,
        inversePrimary = p.inkSecondary,
        secondary = p.inkSecondary,
        onSecondary = p.onInk,
        secondaryContainer = p.hairline,
        onSecondaryContainer = p.ink,
        tertiary = p.inkSecondary,
        onTertiary = p.onInk,
        tertiaryContainer = p.surface,
        onTertiaryContainer = p.ink,
        background = p.background,
        onBackground = p.ink,
        surface = p.surface,
        onSurface = p.ink,
        surfaceVariant = p.background,
        onSurfaceVariant = p.inkSecondary,
        surfaceTint = Color.Transparent,
        inverseSurface = p.ink,
        inverseOnSurface = p.onInk,
        error = p.ink,
        onError = p.onInk,
        errorContainer = p.surface,
        onErrorContainer = p.ink,
        outline = p.inkSecondary.copy(alpha = 0.5f),
        outlineVariant = p.hairline,
        surfaceBright = p.surface,
        surfaceDim = p.background,
        surfaceContainerLowest = p.surface,
        surfaceContainerLow = p.surface,
        surfaceContainer = p.surface,
        surfaceContainerHigh = p.surface,
        surfaceContainerHighest = p.background,
    )
}

/**
 * 澄镜 · Siftkeep 主题：跟随系统白天/黑夜模式。
 */
@Composable
fun XiutanmuTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val palette = if (darkTheme) DarkPalette else LightPalette
    CompositionLocalProvider(LocalXiuPalette provides palette) {
        MaterialTheme(
            colorScheme = schemeOf(palette),
            typography = XiuTypography,
            content = content,
        )
    }
}
