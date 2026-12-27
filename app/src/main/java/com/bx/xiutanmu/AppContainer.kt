package com.bx.xiutanmu

import android.content.Context
import com.bx.xiutanmu.core.adblock.AdBlocker
import com.bx.xiutanmu.core.ai.AiAssistantClient
import com.bx.xiutanmu.core.ai.AiChatStore
import com.bx.xiutanmu.core.ai.AiKeyStore
import com.bx.xiutanmu.core.audio.AudioExtractor
import com.bx.xiutanmu.core.audio.NativePlayerController
import com.bx.xiutanmu.core.download.ThumbnailCache
import com.bx.xiutanmu.core.nas.NasCredentialStore
import com.bx.xiutanmu.core.nas.NasPusher
import com.bx.xiutanmu.core.playlist.PlaylistRepository
import com.bx.xiutanmu.core.storage.StorageAuditEngine
import kotlinx.coroutines.launch
import com.bx.xiutanmu.core.settings.AppSettings
import com.bx.xiutanmu.core.bookmarks.BookmarkRepository
import com.bx.xiutanmu.core.bookmarks.FaviconCache
import com.bx.xiutanmu.core.browser.ImageSaver
import com.bx.xiutanmu.core.browser.NetworkGuard
import com.bx.xiutanmu.core.browser.WebHeaders
import com.bx.xiutanmu.core.browser.WebViewCookieJar
import com.bx.xiutanmu.core.resolver.ClipboardSettings
import com.bx.xiutanmu.core.database.AppDatabase
import com.bx.xiutanmu.core.download.DownloadRepository
import com.bx.xiutanmu.core.download.MediaStoreWriter
import com.bx.xiutanmu.core.sniffer.MediaSniffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import okhttp3.OkHttpClient
import java.util.concurrent.TimeUnit

/**
 * 极简手写依赖容器（不引入 DI 框架以控制体积）。所有成员均为应用级单例、懒加载。
 */
class AppContainer(context: Context) {
    private val app = context.applicationContext

    /** 应用级协程作用域：下载、存图等任务不随界面销毁而中断 */
    val appScope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

    @Volatile
    private var nasAllowedHost: String? = null

    @Volatile
    private var nasTempAllowedHost: String? = null

    /** 测试连接前临时放行用户输入的 NAS 主机（仅用于用户主动点击测试） */
    fun allowTemporaryNasHost(endpoint: String) {
        nasTempAllowedHost = NasPusher.extractHost(endpoint)
    }

    @Volatile
    private var aiAllowedHost: String? = null

    @Volatile
    private var customStorageTreeUri: String? = null

    val http: OkHttpClient by lazy {
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(30, TimeUnit.SECONDS)
            .followRedirects(true)
            .followSslRedirects(true)
            // 每一跳按目标 URL 取 WebView Cookie，302 跨域不泄漏原站 Cookie
            .cookieJar(WebViewCookieJar())
            // SSRF 拆分：拦截公网→内网跳转与后台自动探测内网，放行用户自配 NAS / 本地 AI（如 Ollama）端点
            .addNetworkInterceptor(NetworkGuard(userAllowedHosts = { setOfNotNull(nasAllowedHost, nasTempAllowedHost, aiAllowedHost) }))
            .build()
    }

    val database: AppDatabase by lazy { AppDatabase.build(app) }
    val webHeaders: WebHeaders by lazy { WebHeaders(app) }
    val adBlocker: AdBlocker by lazy { AdBlocker(app, appScope) }
    val bookmarks: BookmarkRepository by lazy {
        BookmarkRepository(database.bookmarkDao(), java.io.File(app.filesDir, "bookmarks_backup"))
    }
    val favicons: FaviconCache by lazy { FaviconCache(app, http, appScope) }
    val mediaStore: MediaStoreWriter by lazy {
        MediaStoreWriter(app, customTreeUriProvider = { customStorageTreeUri })
    }
    val sniffer: MediaSniffer by lazy { MediaSniffer(http, appScope, webHeaders::forUrl) }
    val smartFolders: com.bx.xiutanmu.core.storage.SmartFolderRepository by lazy {
        com.bx.xiutanmu.core.storage.SmartFolderRepository(app, database.folderRuleDao(), settings)
    }
    /** 三档无感收存第 3 档：Wi-Fi 非计费临时媒体缓存（单条 ≤ 200MB、总量 ≤ 1GB、7 天自动清理） */
    val tempMediaCache: com.bx.xiutanmu.core.storage.WifiTempMediaCache by lazy {
        com.bx.xiutanmu.core.storage.WifiTempMediaCache(app).also { cache ->
            appScope.launch(Dispatchers.IO) { runCatching { cache.pruneExpiredAndOverQuota() } }
        }
    }
    val downloads: DownloadRepository by lazy {
        DownloadRepository(
            app,
            database.downloadDao(),
            http,
            mediaStore,
            webHeaders,
            appScope,
            thumbnails,
            companionTrackProvider = { pageUrl, needAudio, excludeUrl ->
                sniffer.findCompanionTrack(pageUrl, needAudio, excludeUrl)
            },
            knowledgeDao = database.mediaKnowledgeDao(),
            ftsDao = database.mediaFtsDao(),
            smartFolders = smartFolders,
        )
    }
    val imageSaver: ImageSaver by lazy { ImageSaver(http, mediaStore, webHeaders) }
    val audioExtractor: AudioExtractor by lazy { AudioExtractor(app, mediaStore) }
    val clipboardSettings: ClipboardSettings by lazy { ClipboardSettings(app) }
    val settings: AppSettings by lazy {
        AppSettings(app).also { s ->
            appScope.launch {
                s.nasEndpoint.collect { ep -> nasAllowedHost = NasPusher.extractHost(ep) }
            }
            appScope.launch {
                s.aiBaseUrl.collect { ep -> aiAllowedHost = NasPusher.extractHost(ep) }
            }
            appScope.launch {
                s.customStorageTreeUri.collect { uri -> customStorageTreeUri = uri.ifBlank { null } }
            }
        }
    }
    val nasCredentials: NasCredentialStore by lazy { NasCredentialStore(app) }
    val nasPusher: NasPusher by lazy { NasPusher(app, http, nasCredentials) }
    val aiKeyStore: AiKeyStore by lazy { AiKeyStore(app) }
    val aiChatStore: AiChatStore by lazy { AiChatStore(app) }
    val suggestionUsage: com.bx.xiutanmu.core.ai.SuggestionUsageStore by lazy {
        com.bx.xiutanmu.core.ai.SuggestionUsageStore(app)
    }
    val aiMemories: com.bx.xiutanmu.core.ai.AiMemoryRepository by lazy {
        com.bx.xiutanmu.core.ai.AiMemoryRepository(database.aiMemoryDao())
    }
    val aiSkills: com.bx.xiutanmu.core.ai.AiSkillRepository by lazy {
        com.bx.xiutanmu.core.ai.AiSkillRepository(database.aiSkillDao())
    }
    val aiUsage: com.bx.xiutanmu.core.ai.AiUsageTracker by lazy {
        com.bx.xiutanmu.core.ai.AiUsageTracker(database.aiUsageLogDao())
    }
    val aiClient: AiAssistantClient by lazy { AiAssistantClient(http, aiKeyStore, aiUsage) }
    val vault: com.bx.xiutanmu.core.vault.VaultRepository by lazy {
        com.bx.xiutanmu.core.vault.VaultRepository(app, mediaStore)
    }
    val plugins: com.bx.xiutanmu.core.plugin.PluginRepository by lazy {
        com.bx.xiutanmu.core.plugin.PluginRepository(app, http, appScope)
    }
    val thumbnails: ThumbnailCache by lazy { ThumbnailCache(app, database.downloadDao()) }
    val player: NativePlayerController by lazy {
        NativePlayerController(app, database.downloadDao(), appScope) { item ->
            appScope.launch {
                val isAudio = item.kind == "AUDIO" || item.mimeType.startsWith("audio/")
                dailyEcho.recordActivity(
                    itemId = item.id,
                    itemType = if (isAudio) "audio" else "video",
                    title = item.fileName,
                    action = "play",
                    durationSeconds = (item.durationMs / 1000L).toInt().coerceAtLeast(0),
                )
            }
        }
    }
    val playlists: PlaylistRepository by lazy { PlaylistRepository(database.playlistDao(), database.downloadDao()) }
    val storageAudit: StorageAuditEngine by lazy { StorageAuditEngine(app, database.downloadDao()) }
    val dailyEcho: com.bx.xiutanmu.core.echo.DailyEchoRepository by lazy {
        com.bx.xiutanmu.core.echo.DailyEchoRepository(app, database.dailyActivityDao(), aiClient, mediaStore)
    }

    /** 来自分享/外部打开的待处理链接，由界面消费后置空 */
    val pendingLink = MutableStateFlow<String?>(null)

    /** 跨页联动：携带视频文稿/对比上下文直跳「AI 指令」页 */
    val pendingAiPrompt = MutableStateFlow<String?>(null)

    /** 跨页联动：一键跳转到「设置」（如配置 ASR 语音转写或 LLM Key） */
    val pendingOpenSettings = MutableStateFlow(false)

    /** 跨页联动：一键跳转到「插件中心」（如断网下载离线语音/OCR 插件） */
    val pendingOpenPlugins = MutableStateFlow(false)

    /** 跨页联动：一键跳转到「澄镜足迹 / 昨日回响」 */
    val pendingOpenEcho = MutableStateFlow(false)

    /** 跨页联动：从澄镜引用问答角标直达库内对应文档 */
    val pendingOpenRecordId = MutableStateFlow<Long?>(null)

    /** 澄镜小灵全局状态信号（保险箱静默 / 任务完成微闪 / 倾听 / 思考） */
    val inVaultSession = MutableStateFlow(false)
    val spiritListening = MutableStateFlow(false)
    val spiritThinking = MutableStateFlow(false)
    val spiritHappyPulse = MutableStateFlow(false)
    val spiritAudioLevel = MutableStateFlow(0f)
}
