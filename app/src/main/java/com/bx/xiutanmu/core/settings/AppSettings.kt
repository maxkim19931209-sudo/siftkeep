package com.bx.xiutanmu.core.settings

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map

private val Context.appSettingsStore by preferencesDataStore(name = "app_settings")

/** 三段主题模式：跟随系统 / 素白（Chalk）/ 曜黑（Obsidian） */
enum class ThemeMode(val label: String) {
    SYSTEM("跟随系统"),
    PAPER("素白"),
    DARKROOM("曜黑"),
}

/** 应用语言模式（配合 AppCompatDelegate.setApplicationLocales 与系统「应用语言」同步） */
enum class AppLanguage(val tag: String) {
    SYSTEM(""),
    ZH_CN("zh-CN"),
    EN("en"),
}

/** 内置搜索引擎 */
enum class SearchEngine(val label: String, val template: String) {
    BING("Bing", "https://www.bing.com/search?q=%s"),
    DUCKDUCKGO("DuckDuckGo", "https://duckduckgo.com/?q=%s"),
    BAIDU("百度", "https://www.baidu.com/s?wd=%s"),
    GOOGLE("Google", "https://www.google.com/search?q=%s"),
}

/** NAS 推送协议 */
enum class NasProtocol(val label: String) {
    WEBHOOK("Webhook"),
    ARIA2("Aria2 RPC"),
    WEBDAV("WebDAV"),
}

/**
 * 全局极简设置（DataStore 本地持久化，零遥测）。
 */
class AppSettings(private val context: Context) {

    val themeMode: Flow<ThemeMode> = context.appSettingsStore.data.map { prefs ->
        runCatching { ThemeMode.valueOf(prefs[KEY_THEME] ?: ThemeMode.SYSTEM.name) }.getOrDefault(ThemeMode.SYSTEM)
    }

    val searchEngine: Flow<SearchEngine> = context.appSettingsStore.data.map { prefs ->
        runCatching { SearchEngine.valueOf(prefs[KEY_SEARCH_ENGINE] ?: SearchEngine.BING.name) }.getOrDefault(SearchEngine.BING)
    }

    val desktopUa: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_DESKTOP_UA] ?: false }
    val silentInterceptNotice: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_SILENT_NOTICE] ?: true }
    val defaultPlaybackSpeed: Flow<Float> = context.appSettingsStore.data.map { it[KEY_PLAYBACK_SPEED] ?: 1.0f }

    // 下载设置
    val wifiOnlyDownload: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_WIFI_ONLY_DL] ?: false }
    val downloadThreads: Flow<Int> = context.appSettingsStore.data.map { (it[KEY_DL_THREADS] ?: 3).coerceIn(1, 5) }
    val dedupDownloadPrompt: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_DEDUP_PROMPT] ?: true }
    val autoExtractAudio: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_AUTO_EXTRACT_AUDIO] ?: false }
    val namingRule: Flow<String> = context.appSettingsStore.data.map { it[KEY_NAMING_RULE] ?: "{title}" }

    // 库锁屏/生物识别保护（默认关）
    val libraryBiometricLock: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_LIB_LOCK] ?: false }

    // 自定义存储目录（SAF OpenDocumentTree 持久化 Uri，为空时走系统公共 MediaStore）
    val customStorageTreeUri: Flow<String> = context.appSettingsStore.data.map { it[KEY_STORAGE_TREE_URI] ?: "" }
    val customStorageLabel: Flow<String> = context.appSettingsStore.data.map { it[KEY_STORAGE_LABEL] ?: "" }

    // AI 助手（BYOK + Function Calling，默认关闭；API Key 由 AiKeyStore 加密存储）
    val aiEnabled: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_AI_ENABLED] ?: false }
    val aiBaseUrl: Flow<String> = context.appSettingsStore.data.map { it[KEY_AI_BASE_URL] ?: "https://api.openai.com/v1" }
    val aiModel: Flow<String> = context.appSettingsStore.data.map { it[KEY_AI_MODEL] ?: "gpt-4o-mini" }
    val aiAutoOrganize: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_AI_AUTO_ORGANIZE] ?: false }
    val aiTtsEnabled: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_AI_TTS_ENABLED] ?: false }
    /** 打开「澄镜对话」页时是否自动朗读本地主动开场白（默认关闭） */
    val voiceGreetingOnOpen: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_VOICE_GREETING_ON_OPEN] ?: false }
    /** 「澄镜对话」双模式偏好（助手 / 陪聊，默认陪聊，持久化保存） */
    val companionMode: Flow<com.bx.xiutanmu.core.ai.CompanionMode> = context.appSettingsStore.data.map { prefs ->
        runCatching {
            com.bx.xiutanmu.core.ai.CompanionMode.valueOf(
                prefs[KEY_COMPANION_MODE] ?: com.bx.xiutanmu.core.ai.CompanionMode.CHAT.name,
            )
        }.getOrDefault(com.bx.xiutanmu.core.ai.CompanionMode.CHAT)
    }
    /** 「澄镜对话」顶部建议胶囊显示开关（默认开启，允许偏好极简的用户一键关闭） */
    val aiSuggestionsEnabled: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_AI_SUGGESTIONS_ENABLED] ?: true }
    // 可选语音转写接口（ASR，用于抖音等无外挂字幕视频听写提炼）
    val asrBaseUrl: Flow<String> = context.appSettingsStore.data.map { it[KEY_ASR_BASE_URL] ?: "https://api.siliconflow.cn/v1" }
    val asrModel: Flow<String> = context.appSettingsStore.data.map { it[KEY_ASR_MODEL] ?: "FunAudioLLM/SenseVoiceSmall" }
    // 可选视觉理解模型（VLM，用于看视频画面问答）
    val vlmReuseLlm: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_VLM_REUSE_LLM] ?: true }
    val vlmBaseUrl: Flow<String> = context.appSettingsStore.data.map { it[KEY_VLM_BASE_URL] ?: "https://open.bigmodel.cn/api/paas/v4" }
    val vlmModel: Flow<String> = context.appSettingsStore.data.map { it[KEY_VLM_MODEL] ?: "glm-4v-flash" }
    // 首次安装《使用须知与合规承诺》本地同意标志与零 Key 欢迎引导标志
    val complianceAccepted: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_COMPLIANCE_ACCEPTED] ?: false }
    val welcomeGuideSeen: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_WELCOME_GUIDE_SEEN] ?: false }

    // NAS 配置（按 Webhook / Aria2 / WebDAV 三模式独立存储端点，凭证由 NasCredentialStore 分模式 Keystore 加密存储）
    val nasProtocol: Flow<NasProtocol> = context.appSettingsStore.data.map { prefs ->
        runCatching { NasProtocol.valueOf(prefs[KEY_NAS_PROTO] ?: NasProtocol.WEBHOOK.name) }.getOrDefault(NasProtocol.WEBHOOK)
    }
    val nasWebhookEndpoint: Flow<String> = context.appSettingsStore.data.map { prefs ->
        prefs[KEY_NAS_WEBHOOK_ENDPOINT] ?: prefs[KEY_NAS_ENDPOINT] ?: ""
    }
    val nasAria2Endpoint: Flow<String> = context.appSettingsStore.data.map { it[KEY_NAS_ARIA2_ENDPOINT] ?: "" }
    val nasWebDavEndpoint: Flow<String> = context.appSettingsStore.data.map { it[KEY_NAS_WEBDAV_ENDPOINT] ?: "" }
    val nasWebDavUsername: Flow<String> = context.appSettingsStore.data.map { it[KEY_NAS_WEBDAV_USER] ?: "" }
    val nasEndpoint: Flow<String> = context.appSettingsStore.data.map { prefs ->
        val proto = runCatching { NasProtocol.valueOf(prefs[KEY_NAS_PROTO] ?: NasProtocol.WEBHOOK.name) }.getOrDefault(NasProtocol.WEBHOOK)
        when (proto) {
            NasProtocol.WEBHOOK -> prefs[KEY_NAS_WEBHOOK_ENDPOINT] ?: prefs[KEY_NAS_ENDPOINT] ?: ""
            NasProtocol.ARIA2 -> prefs[KEY_NAS_ARIA2_ENDPOINT] ?: ""
            NasProtocol.WEBDAV -> prefs[KEY_NAS_WEBDAV_ENDPOINT] ?: ""
        }
    }
    val nasWifiOnly: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_NAS_WIFI_ONLY] ?: false }

    // 0.6.6 体验与仪表偏好
    val hapticsEnabled: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_HAPTICS_ENABLED] ?: true }
    val spiritDockRight: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_SPIRIT_DOCK_RIGHT] ?: true }
    val spiritYFraction: Flow<Float> = context.appSettingsStore.data.map { (it[KEY_SPIRIT_Y_FRACTION] ?: 0.86f).coerceIn(0.18f, 0.90f) }
    val libraryViewMode: Flow<String> = context.appSettingsStore.data.map { it[KEY_LIBRARY_VIEW_MODE] ?: "grid" }
    val firstLaunchAt: Flow<Long> = context.appSettingsStore.data.map { it[KEY_FIRST_LAUNCH_AT] ?: 0L }
    val totalMutedCount: Flow<Long> = context.appSettingsStore.data.map { it[KEY_TOTAL_MUTED_COUNT] ?: 0L }

    suspend fun setThemeMode(mode: ThemeMode) = edit { it[KEY_THEME] = mode.name }
    suspend fun setSearchEngine(engine: SearchEngine) = edit { it[KEY_SEARCH_ENGINE] = engine.name }
    suspend fun setDesktopUa(enabled: Boolean) = edit { it[KEY_DESKTOP_UA] = enabled }
    suspend fun setSilentInterceptNotice(silent: Boolean) = edit { it[KEY_SILENT_NOTICE] = silent }
    suspend fun setDefaultPlaybackSpeed(speed: Float) = edit { it[KEY_PLAYBACK_SPEED] = speed.coerceIn(0.5f, 2.0f) }
    suspend fun setWifiOnlyDownload(enabled: Boolean) = edit { it[KEY_WIFI_ONLY_DL] = enabled }
    suspend fun setDownloadThreads(threads: Int) = edit { it[KEY_DL_THREADS] = threads.coerceIn(1, 5) }
    suspend fun setDedupDownloadPrompt(enabled: Boolean) = edit { it[KEY_DEDUP_PROMPT] = enabled }
    suspend fun setAutoExtractAudio(enabled: Boolean) = edit { it[KEY_AUTO_EXTRACT_AUDIO] = enabled }
    suspend fun setNamingRule(rule: String) = edit { it[KEY_NAMING_RULE] = rule.ifBlank { "{title}" } }
    suspend fun setLibraryBiometricLock(enabled: Boolean) = edit { it[KEY_LIB_LOCK] = enabled }
    suspend fun setCustomStorage(treeUri: String, label: String) = edit {
        it[KEY_STORAGE_TREE_URI] = treeUri.trim()
        it[KEY_STORAGE_LABEL] = label.trim()
    }
    suspend fun clearCustomStorage() = edit {
        it[KEY_STORAGE_TREE_URI] = ""
        it[KEY_STORAGE_LABEL] = ""
    }
    /** 智能文件夹：存入真实子目录后是否尝试删除原文件（默认关闭，保护原文件） */
    val deleteSourceAfterImport: Flow<Boolean> =
        context.appSettingsStore.data.map { it[KEY_DELETE_SOURCE_AFTER_IMPORT] ?: false }

    suspend fun setDeleteSourceAfterImport(enabled: Boolean) = edit {
        it[KEY_DELETE_SOURCE_AFTER_IMPORT] = enabled
    }
    suspend fun setAiEnabled(enabled: Boolean) = edit { it[KEY_AI_ENABLED] = enabled }
    suspend fun setAiBaseUrl(url: String) = edit { it[KEY_AI_BASE_URL] = url.trim().trimEnd('/') }
    suspend fun setAiModel(model: String) = edit { it[KEY_AI_MODEL] = model.trim() }
    suspend fun setAiAutoOrganize(enabled: Boolean) = edit { it[KEY_AI_AUTO_ORGANIZE] = enabled }
    suspend fun setAiTtsEnabled(enabled: Boolean) = edit { it[KEY_AI_TTS_ENABLED] = enabled }
    suspend fun setVoiceGreetingOnOpen(enabled: Boolean) = edit { it[KEY_VOICE_GREETING_ON_OPEN] = enabled }
    suspend fun setCompanionMode(mode: com.bx.xiutanmu.core.ai.CompanionMode) = edit { it[KEY_COMPANION_MODE] = mode.name }
    suspend fun setAiSuggestionsEnabled(enabled: Boolean) = edit { it[KEY_AI_SUGGESTIONS_ENABLED] = enabled }
    suspend fun setAsrBaseUrl(url: String) = edit { it[KEY_ASR_BASE_URL] = url.trim().trimEnd('/') }
    suspend fun setAsrModel(model: String) = edit { it[KEY_ASR_MODEL] = model.trim() }
    suspend fun setVlmReuseLlm(reuse: Boolean) = edit { it[KEY_VLM_REUSE_LLM] = reuse }
    suspend fun setVlmBaseUrl(url: String) = edit { it[KEY_VLM_BASE_URL] = url.trim().trimEnd('/') }
    suspend fun setVlmModel(model: String) = edit { it[KEY_VLM_MODEL] = model.trim() }
    suspend fun setComplianceAccepted(accepted: Boolean) = edit { it[KEY_COMPLIANCE_ACCEPTED] = accepted }
    suspend fun setWelcomeGuideSeen(seen: Boolean) = edit { it[KEY_WELCOME_GUIDE_SEEN] = seen }
    suspend fun setNasProtocol(protocol: NasProtocol) = edit { it[KEY_NAS_PROTO] = protocol.name }
    suspend fun setNasEndpoint(endpoint: String) = edit { it[KEY_NAS_ENDPOINT] = endpoint.trim() }
    suspend fun setNasEndpointFor(protocol: NasProtocol, endpoint: String) = edit {
        val clean = endpoint.trim()
        when (protocol) {
            NasProtocol.WEBHOOK -> it[KEY_NAS_WEBHOOK_ENDPOINT] = clean
            NasProtocol.ARIA2 -> it[KEY_NAS_ARIA2_ENDPOINT] = clean
            NasProtocol.WEBDAV -> it[KEY_NAS_WEBDAV_ENDPOINT] = clean
        }
    }
    suspend fun setNasWebDavUsername(username: String) = edit { it[KEY_NAS_WEBDAV_USER] = username.trim() }
    suspend fun setNasWifiOnly(enabled: Boolean) = edit { it[KEY_NAS_WIFI_ONLY] = enabled }
    suspend fun setHapticsEnabled(enabled: Boolean) = edit { it[KEY_HAPTICS_ENABLED] = enabled }
    suspend fun setSpiritPosition(dockRight: Boolean, yFraction: Float) = edit {
        it[KEY_SPIRIT_DOCK_RIGHT] = dockRight
        it[KEY_SPIRIT_Y_FRACTION] = yFraction.coerceIn(0.18f, 0.84f)
    }
    suspend fun setLibraryViewMode(mode: String) = edit { it[KEY_LIBRARY_VIEW_MODE] = mode }
    suspend fun ensureFirstLaunchRecorded(nowMs: Long = System.currentTimeMillis()) = edit {
        val current = it[KEY_FIRST_LAUNCH_AT] ?: 0L
        if (current <= 0L || (nowMs > 0L && nowMs < current)) {
            it[KEY_FIRST_LAUNCH_AT] = nowMs
        }
    }
    suspend fun addMutedCount(delta: Long) {
        if (delta <= 0L) return
        edit { it[KEY_TOTAL_MUTED_COUNT] = (it[KEY_TOTAL_MUTED_COUNT] ?: 0L) + delta }
    }

    // 澄镜足迹 · 昨日回响与状态台偏好（默认全关，零静默扣费）
    val echoAutoAiComment: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_ECHO_AUTO_AI] ?: false }
    val echoMorningNotify: Flow<Boolean> = context.appSettingsStore.data.map { it[KEY_ECHO_MORNING_NOTIFY] ?: false }
    val lastWebDavSyncAt: Flow<Long> = context.appSettingsStore.data.map { it[KEY_LAST_WEBDAV_SYNC_AT] ?: 0L }
    val lastWebDavSyncSummary: Flow<String> = context.appSettingsStore.data.map { it[KEY_LAST_WEBDAV_SYNC_SUMMARY] ?: "" }
    val lastLocalBackupAt: Flow<Long> = context.appSettingsStore.data.map { it[KEY_LAST_LOCAL_BACKUP_AT] ?: 0L }

    suspend fun setEchoAutoAiComment(enabled: Boolean) = edit { it[KEY_ECHO_AUTO_AI] = enabled }
    suspend fun setEchoMorningNotify(enabled: Boolean) = edit { it[KEY_ECHO_MORNING_NOTIFY] = enabled }
    suspend fun recordWebDavSync(summary: String, nowMs: Long = System.currentTimeMillis()) = edit {
        it[KEY_LAST_WEBDAV_SYNC_AT] = nowMs
        it[KEY_LAST_WEBDAV_SYNC_SUMMARY] = summary.take(80)
    }
    suspend fun recordLocalBackup(nowMs: Long = System.currentTimeMillis()) = edit {
        it[KEY_LAST_LOCAL_BACKUP_AT] = nowMs
    }

    val ttsMode: Flow<String> = context.appSettingsStore.data.map { it[KEY_TTS_MODE] ?: "system" }
    val ttsBaseUrl: Flow<String> = context.appSettingsStore.data.map { it[KEY_TTS_BASE_URL] ?: "" }
    val ttsModel: Flow<String> = context.appSettingsStore.data.map { it[KEY_TTS_MODEL] ?: "tts-1" }
    val ttsVoice: Flow<String> = context.appSettingsStore.data.map { it[KEY_TTS_VOICE] ?: "alloy" }

    suspend fun setTtsMode(mode: String) = edit { it[KEY_TTS_MODE] = if (mode == "custom_api") "custom_api" else "system" }
    suspend fun setTtsBaseUrl(url: String) = edit { it[KEY_TTS_BASE_URL] = url.trim().trimEnd('/') }
    suspend fun setTtsModel(model: String) = edit { it[KEY_TTS_MODEL] = model.trim().ifEmpty { "tts-1" } }
    suspend fun setTtsVoice(voice: String) = edit { it[KEY_TTS_VOICE] = voice.trim().ifEmpty { "alloy" } }

    private suspend fun edit(block: (androidx.datastore.preferences.core.MutablePreferences) -> Unit) {
        context.appSettingsStore.edit(block)
    }

    private companion object {
        val KEY_THEME = stringPreferencesKey("theme_mode")
        val KEY_SEARCH_ENGINE = stringPreferencesKey("search_engine")
        val KEY_DESKTOP_UA = booleanPreferencesKey("desktop_ua")
        val KEY_DELETE_SOURCE_AFTER_IMPORT = booleanPreferencesKey("delete_source_after_import")
        val KEY_SILENT_NOTICE = booleanPreferencesKey("silent_intercept_notice")
        val KEY_PLAYBACK_SPEED = floatPreferencesKey("default_playback_speed")
        val KEY_WIFI_ONLY_DL = booleanPreferencesKey("wifi_only_download")
        val KEY_DL_THREADS = intPreferencesKey("download_threads")
        val KEY_DEDUP_PROMPT = booleanPreferencesKey("dedup_download_prompt")
        val KEY_AUTO_EXTRACT_AUDIO = booleanPreferencesKey("auto_extract_audio")
        val KEY_NAMING_RULE = stringPreferencesKey("naming_rule")
        val KEY_LIB_LOCK = booleanPreferencesKey("library_biometric_lock")
        val KEY_STORAGE_TREE_URI = stringPreferencesKey("custom_storage_tree_uri")
        val KEY_STORAGE_LABEL = stringPreferencesKey("custom_storage_label")
        val KEY_AI_ENABLED = booleanPreferencesKey("ai_enabled")
        val KEY_AI_BASE_URL = stringPreferencesKey("ai_base_url")
        val KEY_AI_MODEL = stringPreferencesKey("ai_model")
        val KEY_AI_AUTO_ORGANIZE = booleanPreferencesKey("ai_auto_organize")
        val KEY_AI_TTS_ENABLED = booleanPreferencesKey("ai_tts_enabled")
        val KEY_VOICE_GREETING_ON_OPEN = booleanPreferencesKey("voice_greeting_on_open")
        val KEY_COMPANION_MODE = stringPreferencesKey("companion_mode")
        val KEY_AI_SUGGESTIONS_ENABLED = booleanPreferencesKey("ai_suggestions_enabled")
        val KEY_TTS_MODE = stringPreferencesKey("tts_mode")
        val KEY_TTS_BASE_URL = stringPreferencesKey("tts_base_url")
        val KEY_TTS_MODEL = stringPreferencesKey("tts_model")
        val KEY_TTS_VOICE = stringPreferencesKey("tts_voice")
        val KEY_ASR_BASE_URL = stringPreferencesKey("asr_base_url")
        val KEY_ASR_MODEL = stringPreferencesKey("asr_model")
        val KEY_VLM_REUSE_LLM = booleanPreferencesKey("vlm_reuse_llm")
        val KEY_VLM_BASE_URL = stringPreferencesKey("vlm_base_url")
        val KEY_VLM_MODEL = stringPreferencesKey("vlm_model")
        val KEY_COMPLIANCE_ACCEPTED = booleanPreferencesKey("compliance_accepted_v1")
        val KEY_WELCOME_GUIDE_SEEN = booleanPreferencesKey("welcome_guide_seen_v1")
        val KEY_NAS_PROTO = stringPreferencesKey("nas_protocol")
        val KEY_NAS_ENDPOINT = stringPreferencesKey("nas_placeholder_endpoint")
        val KEY_NAS_WEBHOOK_ENDPOINT = stringPreferencesKey("nas_webhook_endpoint")
        val KEY_NAS_ARIA2_ENDPOINT = stringPreferencesKey("nas_aria2_endpoint")
        val KEY_NAS_WEBDAV_ENDPOINT = stringPreferencesKey("nas_webdav_endpoint")
        val KEY_NAS_WEBDAV_USER = stringPreferencesKey("nas_webdav_username")
        val KEY_NAS_WIFI_ONLY = booleanPreferencesKey("nas_wifi_only")
        val KEY_HAPTICS_ENABLED = booleanPreferencesKey("haptics_enabled")
        val KEY_SPIRIT_DOCK_RIGHT = booleanPreferencesKey("spirit_dock_right")
        val KEY_SPIRIT_Y_FRACTION = floatPreferencesKey("spirit_y_fraction")
        val KEY_LIBRARY_VIEW_MODE = stringPreferencesKey("library_view_mode")
        val KEY_FIRST_LAUNCH_AT = longPreferencesKey("first_launch_at")
        val KEY_TOTAL_MUTED_COUNT = longPreferencesKey("total_muted_count")
        val KEY_ECHO_AUTO_AI = booleanPreferencesKey("echo_auto_ai_comment")
        val KEY_ECHO_MORNING_NOTIFY = booleanPreferencesKey("echo_morning_notify")
        val KEY_LAST_WEBDAV_SYNC_AT = longPreferencesKey("last_webdav_sync_at")
        val KEY_LAST_WEBDAV_SYNC_SUMMARY = stringPreferencesKey("last_webdav_sync_summary")
        val KEY_LAST_LOCAL_BACKUP_AT = longPreferencesKey("last_local_backup_at")
    }
}
