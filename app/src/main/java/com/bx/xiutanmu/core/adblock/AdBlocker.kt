package com.bx.xiutanmu.core.adblock

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import com.bx.xiutanmu.core.sniffer.MediaClassifier
import com.bx.xiutanmu.core.sniffer.MediaSniffer
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.util.Locale

private val Context.adblockStore by preferencesDataStore(name = "adblock")

/**
 * 离线广告拦截器（0.5.0：三分类开关与计数、本页已拦域名明细、自定义黑白名单持久化）。
 */
class AdBlocker(
    private val context: Context,
    scope: CoroutineScope,
) {
    @Volatile
    private var builtinLines: List<String> = emptyList()

    @Volatile
    private var matcher: DomainSuffixMatcher = DomainSuffixMatcher.EMPTY

    @Volatile
    private var enabledCache = true

    @Volatile
    private var blockAdsCache = true

    @Volatile
    private var blockAppJumpCache = true

    @Volatile
    private var blockOverlayCache = true

    @Volatile
    private var douyinCleanCache = true

    @Volatile
    private var strictPurifyCache = false

    @Volatile
    private var allowedHostsCache: Set<String> = emptySet()

    @Volatile
    private var incognitoSessionActive: Boolean = false

    @Volatile
    private var incognitoAllowedHostsCache: Set<String> = emptySet()

    @Volatile
    private var userBlockHostsCache: Set<String> = emptySet()

    @Volatile
    private var cosmeticCss: String = ""

    @Volatile
    private var douyinCleanCss: String = ""

    @Volatile
    private var customCss: String = ""

    /** 纯净阅读总开关 */
    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    /** 分类 1：广告与追踪 */
    private val _blockAds = MutableStateFlow(true)
    val blockAds: StateFlow<Boolean> = _blockAds.asStateFlow()

    /** 分类 2：App 唤起与跳转 */
    private val _blockAppJump = MutableStateFlow(true)
    val blockAppJump: StateFlow<Boolean> = _blockAppJump.asStateFlow()

    /** 分类 3：弹窗遮罩 */
    private val _blockOverlay = MutableStateFlow(true)
    val blockOverlay: StateFlow<Boolean> = _blockOverlay.asStateFlow()

    private val _douyinClean = MutableStateFlow(true)
    val douyinClean: StateFlow<Boolean> = _douyinClean.asStateFlow()

    private val _strictPurify = MutableStateFlow(false)
    val strictPurify: StateFlow<Boolean> = _strictPurify.asStateFlow()

    /** 自定义白名单（放行域名） */
    private val _allowedHosts = MutableStateFlow<Set<String>>(emptySet())
    val allowedHosts: StateFlow<Set<String>> = _allowedHosts.asStateFlow()

    /** 自定义黑名单（强制拦截域名） */
    private val _userBlockHosts = MutableStateFlow<Set<String>>(emptySet())
    val userBlockHosts: StateFlow<Set<String>> = _userBlockHosts.asStateFlow()

    private val _ruleCount = MutableStateFlow(0)
    val ruleCount: StateFlow<Int> = _ruleCount.asStateFlow()

    /** 本页三分类实时计数 */
    private val _blockedOnPage = MutableStateFlow(0)
    val blockedOnPage: StateFlow<Int> = _blockedOnPage.asStateFlow()

    private val _interceptedOnPage = MutableStateFlow(0)
    val interceptedOnPage: StateFlow<Int> = _interceptedOnPage.asStateFlow()

    private val _overlayBlockedOnPage = MutableStateFlow(0)
    val overlayBlockedOnPage: StateFlow<Int> = _overlayBlockedOnPage.asStateFlow()

    /** 本页已拦域名明细（去重，最多保留 40 条） */
    private val _blockedDomainsOnPage = MutableStateFlow<List<String>>(emptyList())
    val blockedDomainsOnPage: StateFlow<List<String>> = _blockedDomainsOnPage.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            builtinLines = runCatching {
                context.assets.open(ASSET_PATH).bufferedReader().readLines()
            }.getOrDefault(emptyList())
            cosmeticCss = runCatching {
                context.assets.open(COSMETIC_PATH).bufferedReader().use { it.readText() }
            }.getOrDefault("")
            douyinCleanCss = runCatching {
                context.assets.open(DOUYIN_CSS_PATH).bufferedReader().use { it.readText() }
            }.getOrDefault("")
            reloadCombinedRules()
        }
        scope.launch {
            context.adblockStore.data.collect { prefs ->
                enabledCache = prefs[KEY_ENABLED] ?: true
                blockAdsCache = prefs[KEY_BLOCK_ADS] ?: true
                blockAppJumpCache = prefs[KEY_BLOCK_APP_JUMP] ?: true
                blockOverlayCache = prefs[KEY_BLOCK_OVERLAY] ?: true
                douyinCleanCache = prefs[KEY_DOUYIN_CLEAN] ?: true
                allowedHostsCache = prefs[KEY_ALLOWED_HOSTS] ?: emptySet()
                val newUserBlocks = prefs[KEY_USER_BLOCK_HOSTS] ?: emptySet()
                val blockChanged = newUserBlocks != userBlockHostsCache
                userBlockHostsCache = newUserBlocks

                _enabled.value = enabledCache
                _blockAds.value = blockAdsCache
                _blockAppJump.value = blockAppJumpCache
                _blockOverlay.value = blockOverlayCache
                _douyinClean.value = douyinCleanCache
                _allowedHosts.value = allowedHostsCache
                _userBlockHosts.value = userBlockHostsCache
                if (blockChanged) {
                    launch(Dispatchers.IO) { reloadCombinedRules() }
                }
            }
        }
    }

    /**
     * 切换无痕会话隔离态：
     * - 进入无痕：盾牌拦截默认保持启用，不继承普通模式单站白名单，单站放行仅存内存；
     * - 退出无痕：立即清空内存级单站放行与本页计数/域名明细，绝不写入普通模式磁盘配置。
     */
    fun setIncognitoSession(active: Boolean) {
        if (incognitoSessionActive == active) return
        incognitoSessionActive = active
        incognitoAllowedHostsCache = emptySet()
        if (!active) {
            _blockedOnPage.value = 0
            _interceptedOnPage.value = 0
            _overlayBlockedOnPage.value = 0
            _blockedDomainsOnPage.value = emptyList()
            _allowedHosts.value = allowedHostsCache
        } else {
            _allowedHosts.value = emptySet()
        }
    }

    fun isIncognitoSession(): Boolean = incognitoSessionActive

    private fun isShieldEnabledNow(): Boolean = if (incognitoSessionActive) true else enabledCache
    private fun isAdsBlockingNow(): Boolean = if (incognitoSessionActive) true else blockAdsCache
    private fun isAppJumpBlockingNow(): Boolean = if (incognitoSessionActive) true else blockAppJumpCache
    private fun isOverlayBlockingNow(): Boolean = if (incognitoSessionActive) true else blockOverlayCache
    private fun activeAllowedHosts(): Set<String> = if (incognitoSessionActive) incognitoAllowedHostsCache else allowedHostsCache

    fun shouldBlockAppJump(pageHost: String?): Boolean {
        if (!isShieldEnabledNow() || !isAppJumpBlockingNow()) return false
        val norm = normalizeHost(pageHost)
        return norm == null || norm !in activeAllowedHosts()
    }

    fun shouldBlock(host: String?, pageHost: String? = null, requestUrl: String? = null): Boolean {
        if (!isShieldEnabledNow() || !isAdsBlockingNow()) return false
        val normalizedPage = normalizeHost(pageHost)
        if (normalizedPage != null && normalizedPage in activeAllowedHosts()) return false
        val normalizedHost = normalizeHost(host)
        if (normalizedHost != null && isEssentialVerifyOrMediaHost(normalizedHost)) return false

        val ruleHit = matcher.matches(host)
        val strictHit = !ruleHit && strictPurifyCache && requestUrl != null && shouldStrictPurifyBlock(requestUrl, host, pageHost)
        val hit = ruleHit || strictHit
        if (hit) {
            _blockedOnPage.update { it + 1 }
            val cat = if (strictHit) "强力净化" else "广告与追踪"
            normalizeHost(host)?.let { h ->
                val entry = "$h · $cat"
                _blockedDomainsOnPage.update { list ->
                    if (entry in list || list.size >= 40) list else list + entry
                }
            }
        }
        return hit
    }

    /** 强力净化：拦截第三方域名的图片与脚本，放行视频/音频/HLS 流与同站系媒体 CDN */
    private fun shouldStrictPurifyBlock(requestUrl: String, requestHost: String?, pageHost: String?): Boolean {
        if (requestHost.isNullOrBlank() || pageHost.isNullOrBlank()) return false
        if (MediaClassifier.classify(requestUrl) != null) return false
        val reqRoot = MediaSniffer.rootDomainOf(requestUrl) ?: return false
        val pageRoot = MediaSniffer.rootDomainOf("https://$pageHost/") ?: return false
        if (reqRoot == pageRoot) return false
        // 放行同站系媒体 CDN，避免图文/封面变成空白
        if (isAllowedMediaCdn(reqRoot, pageRoot)) return false

        val ext = requestUrl.substringBefore('#').substringBefore('?')
            .substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.US)
        return ext in STRICT_BLOCK_EXTS
    }

    fun cosmeticCssFor(pageHost: String?): String? {
        if (!isShieldEnabledNow() || !isOverlayBlockingNow()) return null
        val normalizedPage = normalizeHost(pageHost)
        if (normalizedPage != null && normalizedPage in activeAllowedHosts()) return null

        val parts = mutableListOf<String>()
        if (cosmeticCss.isNotBlank()) parts += cosmeticCss
        if (douyinCleanCache && isDouyinHost(normalizedPage) && douyinCleanCss.isNotBlank()) {
            parts += douyinCleanCss
        }
        // YouTube 移动网页强力净化：隐藏顶部「打开应用」引导条与推广浮层，不影响视频流与字幕
        if (strictPurifyCache && normalizedPage != null && (normalizedPage == "youtube.com" || normalizedPage.endsWith(".youtube.com"))) {
            parts += """
                ytm-mealbar-promo-renderer,
                ytm-promoted-sparkles-web-renderer,
                ytm-companion-slot,
                .open-app-button,
                a[href*="open_app"],
                ytm-mobile-topbar-renderer button[aria-label*="App"],
                ytm-mobile-topbar-renderer button[aria-label*="应用"] {
                    display: none !important;
                }
            """.trimIndent()
        }
        if (customCss.isNotBlank()) parts += customCss
        if (parts.isNotEmpty()) {
            _overlayBlockedOnPage.update { if (it == 0) 1 else it }
        }
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    fun isOverlayBlockingActive(host: String?): Boolean {
        if (!isShieldEnabledNow() || !isOverlayBlockingNow()) return false
        return !isHostAllowed(host)
    }

    fun isHostAllowed(host: String?): Boolean {
        val norm = normalizeHost(host) ?: return false
        return norm in activeAllowedHosts()
    }

    fun onIntercepted() {
        _interceptedOnPage.update { it + 1 }
    }

    @Volatile
    private var lastPageHost: String? = null

    /** 新页面开始加载时重置计数；仅切换不同站点时重置单页「强力净化」，同页刷新保留开关状态 */
    fun onNewPage(pageHost: String? = null) {
        _blockedOnPage.value = 0
        _interceptedOnPage.value = 0
        _overlayBlockedOnPage.value = 0
        _blockedDomainsOnPage.value = emptyList()
        val norm = normalizeHost(pageHost)
        if (norm == null || norm != lastPageHost) {
            strictPurifyCache = false
            _strictPurify.value = false
        }
        lastPageHost = norm
    }

    fun setStrictPurify(value: Boolean) {
        strictPurifyCache = value
        _strictPurify.value = value
    }

    suspend fun setEnabled(value: Boolean) {
        enabledCache = value
        _enabled.value = value
        context.adblockStore.edit { it[KEY_ENABLED] = value }
    }

    suspend fun setBlockAds(value: Boolean) {
        blockAdsCache = value
        _blockAds.value = value
        context.adblockStore.edit { it[KEY_BLOCK_ADS] = value }
    }

    suspend fun setBlockAppJump(value: Boolean) {
        blockAppJumpCache = value
        _blockAppJump.value = value
        context.adblockStore.edit { it[KEY_BLOCK_APP_JUMP] = value }
    }

    suspend fun setBlockOverlay(value: Boolean) {
        blockOverlayCache = value
        _blockOverlay.value = value
        context.adblockStore.edit { it[KEY_BLOCK_OVERLAY] = value }
    }

    suspend fun setDouyinClean(value: Boolean) {
        douyinCleanCache = value
        _douyinClean.value = value
        context.adblockStore.edit { it[KEY_DOUYIN_CLEAN] = value }
    }

    suspend fun toggleHostAllowed(host: String): Boolean {
        val norm = normalizeHost(host) ?: return false
        // 无痕会话：单站放行仅在当前内存会话内生效，绝不写入磁盘或污染普通模式
        if (incognitoSessionActive) {
            val next = incognitoAllowedHostsCache.toMutableSet()
            val nowAllowed = if (norm in next) {
                next.remove(norm)
                false
            } else {
                next.add(norm)
                true
            }
            incognitoAllowedHostsCache = next.toSet()
            _allowedHosts.value = incognitoAllowedHostsCache
            return nowAllowed
        }
        var nowAllowed = false
        context.adblockStore.edit { prefs ->
            val current = prefs[KEY_ALLOWED_HOSTS]?.toMutableSet() ?: mutableSetOf()
            nowAllowed = if (norm in current) {
                current.remove(norm)
                false
            } else {
                current.add(norm)
                true
            }
            prefs[KEY_ALLOWED_HOSTS] = current
            allowedHostsCache = current.toSet()
            _allowedHosts.value = allowedHostsCache
        }
        return nowAllowed
    }

    suspend fun addAllowedHost(host: String) {
        val norm = normalizeHost(host) ?: return
        context.adblockStore.edit { prefs ->
            val cur = prefs[KEY_ALLOWED_HOSTS]?.toMutableSet() ?: mutableSetOf()
            cur.add(norm)
            prefs[KEY_ALLOWED_HOSTS] = cur
        }
    }

    suspend fun removeAllowedHost(host: String) {
        val norm = normalizeHost(host) ?: return
        context.adblockStore.edit { prefs ->
            val cur = prefs[KEY_ALLOWED_HOSTS]?.toMutableSet() ?: mutableSetOf()
            cur.remove(norm)
            prefs[KEY_ALLOWED_HOSTS] = cur
        }
    }

    suspend fun addUserBlockHost(host: String) {
        val norm = normalizeHost(host) ?: return
        context.adblockStore.edit { prefs ->
            val cur = prefs[KEY_USER_BLOCK_HOSTS]?.toMutableSet() ?: mutableSetOf()
            cur.add(norm)
            prefs[KEY_USER_BLOCK_HOSTS] = cur
        }
    }

    suspend fun removeUserBlockHost(host: String) {
        val norm = normalizeHost(host) ?: return
        context.adblockStore.edit { prefs ->
            val cur = prefs[KEY_USER_BLOCK_HOSTS]?.toMutableSet() ?: mutableSetOf()
            cur.remove(norm)
            prefs[KEY_USER_BLOCK_HOSTS] = cur
        }
    }

    suspend fun importCustomRules(rawText: String): ParsedCustomRules = withContext(Dispatchers.IO) {
        val parsed = CustomRuleImporter.parse(rawText)
        val file = customRulesFile()
        file.parentFile?.mkdirs()
        file.writeText(rawText)
        reloadCombinedRules()
        parsed
    }

    /** 在线检查并更新标准纯声明式规则（仅用户主动点击时触发，失败自动回退旧快照） */
    suspend fun checkAndUpdateOnlineRules(http: okhttp3.OkHttpClient): Result<Pair<Int, Long>> = withContext(Dispatchers.IO) {
        runCatching {
            val req = okhttp3.Request.Builder().url(ONLINE_RULE_SOURCE_URL).get().build()
            val raw = http.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) error("HTTP ${resp.code}")
                resp.body?.string().orEmpty()
            }
            val parsed = CustomRuleImporter.parse(raw)
            // 剔除所有同站系媒体 CDN，防止误杀视频流与封面
            val safeDomains = parsed.domains.filterNot { d ->
                TRUSTED_MEDIA_CDNS.any { d == it || d.endsWith(".$it") }
            }
            if (safeDomains.size < 100) error("规则源返回条数异常，已保留现有快照")
            val file = onlineRulesFile()
            file.parentFile?.mkdirs()
            file.writeText(safeDomains.take(25_000).joinToString("\n"))
            val ts = System.currentTimeMillis()
            reloadCombinedRules()
            _ruleCount.value to ts
        }
    }

    private fun reloadCombinedRules() {
        val onlineText = runCatching { onlineRulesFile().takeIf { it.exists() }?.readText() }.getOrNull().orEmpty()
        val customText = runCatching { customRulesFile().takeIf { it.exists() }?.readText() }.getOrNull().orEmpty()
        val parsed = if (customText.isNotBlank()) CustomRuleImporter.parse(customText) else null
        customCss = parsed?.toCosmeticCss().orEmpty()
        val onlineLines = if (onlineText.isNotBlank()) onlineText.lineSequence() else emptySequence()
        val allLines = builtinLines.asSequence() +
            onlineLines +
            userBlockHostsCache.asSequence() +
            (parsed?.domains?.asSequence() ?: emptySequence())
        val loaded = DomainSuffixMatcher.fromLines(allLines)
        matcher = loaded
        _ruleCount.value = loaded.size
    }

    private fun customRulesFile(): File = File(context.filesDir, "adblock/custom_rules.txt")
    private fun onlineRulesFile(): File = File(context.filesDir, "adblock/online_rules.txt")

    companion object {
        const val ASSET_PATH = "adblock/domains.txt"
        const val COSMETIC_PATH = "adblock/cosmetic.css"
        const val DOUYIN_CSS_PATH = "adblock/douyin_clean.css"
        private val KEY_ENABLED = booleanPreferencesKey("enabled")
        private val KEY_BLOCK_ADS = booleanPreferencesKey("block_ads")
        private val KEY_BLOCK_APP_JUMP = booleanPreferencesKey("block_app_jump")
        private val KEY_BLOCK_OVERLAY = booleanPreferencesKey("block_overlay")
        private val KEY_DOUYIN_CLEAN = booleanPreferencesKey("douyin_clean")
        private val KEY_ALLOWED_HOSTS = stringSetPreferencesKey("allowed_hosts")
        private val KEY_USER_BLOCK_HOSTS = stringSetPreferencesKey("user_block_hosts")
        private const val ONLINE_RULE_SOURCE_URL = "https://adguardteam.github.io/AdGuardSDNSFilter/Filters/filter.txt"
        private val STRICT_BLOCK_EXTS = setOf("js", "mjs", "png", "jpg", "jpeg", "gif", "webp", "svg", "avif", "bmp", "ico")
        private val TRUSTED_MEDIA_CDNS = setOf(
            "douyinpic.com", "douyinvod.com", "douyincdn.com", "byteimg.com", "bytedance.com",
            "bytescm.com", "yhgfb-cn-static.com", "snssdk.com", "isnssdk.com", "zijieapi.com",
            "pstatp.com", "zjcdn.com", "bytegoofy.com", "amemv.com", "hdslb.com", "bilivideo.com",
            "xhscdn.com", "ytimg.com", "googlevideo.com", "ggpht.com",
        )

        /** 抖音滑块验证与风控初始化必需域名，始终放行，避免验证通过后仍报错 */
        fun isEssentialVerifyOrMediaHost(host: String): Boolean {
            val h = host.lowercase(Locale.US)
            return ESSENTIAL_VERIFY_DOMAINS.any { h == it || h.endsWith(".$it") }
        }

        private val ESSENTIAL_VERIFY_DOMAINS = setOf(
            "verify.snssdk.com", "snssdk.com", "isnssdk.com",
            "bytescm.com", "bytedance.com", "yhgfb-cn-static.com",
            "douyinvod.com", "douyincdn.com", "douyinpic.com", "zijieapi.com",
        )
        private val SITE_FAMILIES = listOf(
            setOf("douyin.com", "iesdouyin.com", "douyinpic.com", "douyinvod.com", "douyincdn.com", "byteimg.com", "bytedance.com", "pstatp.com", "zjcdn.com", "bytegoofy.com", "snssdk.com", "amemv.com"),
            setOf("bilibili.com", "hdslb.com", "bilivideo.com", "biliapi.net", "b23.tv"),
            setOf("xiaohongshu.com", "xhscdn.com"),
            setOf("youtube.com", "ytimg.com", "googlevideo.com", "ggpht.com"),
        )

        /** 判断是否属于同站系媒体 CDN 或受信任媒体 CDN（供强力净化与单元测试调用） */
        fun isAllowedMediaCdn(reqRoot: String, pageRoot: String): Boolean {
            if (reqRoot == pageRoot) return true
            if (reqRoot in TRUSTED_MEDIA_CDNS) return true
            return SITE_FAMILIES.any { family -> reqRoot in family && pageRoot in family }
        }

        fun isDouyinHost(host: String?): Boolean {
            val h = normalizeHost(host) ?: return false
            return h == "douyin.com" || h.endsWith(".douyin.com") ||
                h == "iesdouyin.com" || h.endsWith(".iesdouyin.com") ||
                h == "amemv.com" || h.endsWith(".amemv.com")
        }

        fun normalizeHost(host: String?): String? {
            if (host.isNullOrBlank()) return null
            return host.trim().lowercase(Locale.US).removePrefix("www.").trimEnd('.').takeIf { it.isNotEmpty() }
        }
    }
}
