package com.bx.xiutanmu.core.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appSettingsStore by preferencesDataStore(name = "app_settings")

/** 三段主题模式：跟随系统 / 纸白（Paper）/ 暗房（Darkroom） */
enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    PAPER("纸白"),
    DARKROOM("暗房"),
}

/**
 * 全局极简设置（DataStore 本地持久化，零遥测）。
 */
class AppSettings(private val context: Context) {

    val themeMode: Flow<ThemeMode> = context.appSettingsStore.data.map { prefs ->
        runCatching { ThemeMode.valueOf(prefs[KEY_THEME] ?: ThemeMode.SYSTEM.name) }
            .getOrDefault(ThemeMode.SYSTEM)
    }

    val defaultPlaybackSpeed: Flow<Float> = context.appSettingsStore.data.map { prefs ->
        prefs[KEY_PLAYBACK_SPEED] ?: 1.0f
    }

    /** NAS 远程推送占位地址（0.4.0 仅本地保存占位，不发起网络连接） */
    val nasPlaceholderEndpoint: Flow<String> = context.appSettingsStore.data.map { prefs ->
        prefs[KEY_NAS_ENDPOINT] ?: ""
    }

    suspend fun setThemeMode(mode: ThemeMode) {
        context.appSettingsStore.edit { it[KEY_THEME] = mode.name }
    }

    suspend fun setDefaultPlaybackSpeed(speed: Float) {
        context.appSettingsStore.edit { it[KEY_PLAYBACK_SPEED] = speed.coerceIn(0.5f, 2.0f) }
    }

    suspend fun setNasPlaceholderEndpoint(endpoint: String) {
        context.appSettingsStore.edit { it[KEY_NAS_ENDPOINT] = endpoint.trim() }
    }

    private companion object {
        val KEY_THEME = stringPreferencesKey("theme_mode")
        val KEY_PLAYBACK_SPEED = floatPreferencesKey("default_playback_speed")
        val KEY_NAS_ENDPOINT = stringPreferencesKey("nas_placeholder_endpoint")
    }
}
