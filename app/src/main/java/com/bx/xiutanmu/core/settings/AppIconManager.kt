package com.bx.xiutanmu.core.settings

import android.content.ComponentName
import android.content.Context
import android.content.pm.PackageManager

/**
 * 桌面 APP 图标动态切换器：
 * 通过 AndroidManifest 中的 LauncherDarkAlias（深色钛黑，默认启用）与
 * LauncherLightAlias（浅色玻璃，默认禁用）真实切换桌面图标，并传 DONT_KILL_APP 避免闪退。
 */
object AppIconManager {

    const val SKIN_TITANIUM = "titanium"
    const val SKIN_GLASS = "glass"

    private const val ALIAS_DARK = "com.bx.xiutanmu.LauncherDarkAlias"
    private const val ALIAS_LIGHT = "com.bx.xiutanmu.LauncherLightAlias"

    fun applySkin(context: Context, skin: String): Boolean = runCatching {
        val pm = context.packageManager
        val pkg = context.packageName
        val darkComp = ComponentName(pkg, ALIAS_DARK)
        val lightComp = ComponentName(pkg, ALIAS_LIGHT)
        val useLight = skin == SKIN_GLASS

        val enableComp = if (useLight) lightComp else darkComp
        val disableComp = if (useLight) darkComp else lightComp

        pm.setComponentEnabledSetting(
            enableComp,
            PackageManager.COMPONENT_ENABLED_STATE_ENABLED,
            PackageManager.DONT_KILL_APP,
        )
        pm.setComponentEnabledSetting(
            disableComp,
            PackageManager.COMPONENT_ENABLED_STATE_DISABLED,
            PackageManager.DONT_KILL_APP,
        )
        true
    }.getOrDefault(false)
}
