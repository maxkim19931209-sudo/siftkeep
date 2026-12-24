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
 * 离线广告拦截器（支持按域名记忆放行、抖音纯净去边框、单页强力净化与本地纯声明式规则导入）。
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
    private var douyinCleanCache = true

    @Volatile
    private var strictPurifyCache = false

    @Volatile
    private var allowedHostsCache: Set<String> = emptySet()

    @Volatile
    private var cosmeticCss: String = ""

    @Volatile
    private var douyinCleanCss: String = ""

    @Volatile
    private var customCss: String = ""

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _douyinClean = MutableStateFlow(true)
    /** 抖音纯净去边框模式开关（默认开启，可在盾牌弹窗临时恢复） */
    val douyinClean: StateFlow<Boolean> = _douyinClean.asStateFlow()

    private val _strictPurify = MutableStateFlow(false)
    /** 强力净化单页开关（拦第三方域名图片和脚本，仅放行视频流；切页自动重置） */
    val strictPurify: StateFlow<Boolean> = _strictPurify.asStateFlow()

    private val _allowedHosts = MutableStateFlow<Set<String>>(emptySet())
    val allowedHosts: StateFlow<Set<String>> = _allowedHosts.asStateFlow()

    private val _ruleCount = MutableStateFlow(0)
    val ruleCount: StateFlow<Int> = _ruleCount.asStateFlow()

    private val _blockedOnPage = MutableStateFlow(0)
    val blockedOnPage: StateFlow<Int> = _blockedOnPage.asStateFlow()

    private val _interceptedOnPage = MutableStateFlow(0)
    val interceptedOnPage: StateFlow<Int> = _interceptedOnPage.asStateFlow()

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
                val en = prefs[KEY_ENABLED] ?: true
                val dy = prefs[KEY_DOUYIN_CLEAN] ?: true
                val allowed = prefs[KEY_ALLOWED_HOSTS] ?: emptySet()
                enabledCache = en
                douyinCleanCache = dy
                allowedHostsCache = allowed
                _enabled.value = en
                _douyinClean.value = dy
                _allowedHosts.value = allowed
            }
        }
    }

    /**
     * 供 WebView 网络线程调用：判断该子资源是否应被拦截。
     * 开启「强力净化」时额外拦截第三方域名的图片与脚本，放行视频/音频/HLS 流。
     */
    fun shouldBlock(host: String?, pageHost: String? = null, requestUrl: String? = null): Boolean {
        if (!enabledCache) return false
        val normalizedPage = normalizeHost(pageHost)
        if (normalizedPage != null && normalizedPage in allowedHostsCache) return false

        if (matcher.matches(host)) {
            _blockedOnPage.update { it + 1 }
            return true
        }
        if (strictPurifyCache && requestUrl != null && shouldStrictPurifyBlock(requestUrl, host, pageHost)) {
            _blockedOnPage.update { it + 1 }
            return true
        }
        return false
    }

    /** 强力净化：拦截第三方域名的图片与脚本，放行视频/音频/HLS 流 */
    private fun shouldStrictPurifyBlock(requestUrl: String, requestHost: String?, pageHost: String?): Boolean {
        if (requestHost.isNullOrBlank() || pageHost.isNullOrBlank()) return false
        // 放行音视频/流媒体直链
        if (MediaClassifier.classify(requestUrl) != null) return false
        val reqRoot = MediaSniffer.rootDomainOf(requestUrl) ?: return false
        val pageRoot = MediaSniffer.rootDomainOf("https://$pageHost/") ?: return false
        if (reqRoot == pageRoot) return false

        val ext = requestUrl.substringBefore('#').substringBefore('?')
            .substringAfterLast('/').substringAfterLast('.', "").lowercase(Locale.US)
        return ext in STRICT_BLOCK_EXTS
    }

    /** 当前页面应注入的声明式 CSS 隐藏规则 */
    fun cosmeticCssFor(pageHost: String?): String? {
        if (!enabledCache) return null
        val normalizedPage = normalizeHost(pageHost)
        if (normalizedPage != null && normalizedPage in allowedHostsCache) return null

        val parts = mutableListOf<String>()
        if (cosmeticCss.isNotBlank()) parts += cosmeticCss
        if (douyinCleanCache && isDouyinHost(normalizedPage) && douyinCleanCss.isNotBlank()) {
            parts += douyinCleanCss
        }
        if (customCss.isNotBlank()) parts += customCss
        return parts.takeIf { it.isNotEmpty() }?.joinToString("\n")
    }

    fun isHostAllowed(host: String?): Boolean {
        val norm = normalizeHost(host) ?: return false
        return norm in allowedHostsCache
    }

    fun onIntercepted() {
        _interceptedOnPage.update { it + 1 }
    }

    /** 新页面开始加载时重置计数与单页强力净化开关 */
    fun onNewPage() {
        _blockedOnPage.value = 0
        _interceptedOnPage.value = 0
        strictPurifyCache = false
        _strictPurify.value = false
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

    suspend fun setDouyinClean(value: Boolean) {
        douyinCleanCache = value
        _douyinClean.value = value
        context.adblockStore.edit { it[KEY_DOUYIN_CLEAN] = value }
    }

    suspend fun toggleHostAllowed(host: String): Boolean {
        val norm = normalizeHost(host) ?: return false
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

    /** 导入本地纯声明式规则文本（严禁可执行 JS），持久化并立即生效 */
    suspend fun importCustomRules(rawText: String): ParsedCustomRules = withContext(Dispatchers.IO) {
        val parsed = CustomRuleImporter.parse(rawText)
        val file = customRulesFile()
        file.parentFile?.mkdirs()
        file.writeText(rawText)
        reloadCombinedRules()
        parsed
    }

    private fun reloadCombinedRules() {
        val customText = runCatching { customRulesFile().takeIf { it.exists() }?.readText() }.getOrNull().orEmpty()
        val parsed = if (customText.isNotBlank()) CustomRuleImporter.parse(customText) else null
        customCss = parsed?.toCosmeticCss().orEmpty()
        val allLines = builtinLines.asSequence() + (parsed?.domains?.asSequence() ?: emptySequence())
        val loaded = DomainSuffixMatcher.fromLines(allLines)
        matcher = loaded
        _ruleCount.value = loaded.size
    }

    private fun customRulesFile(): File = File(context.filesDir, "adblock/custom_rules.txt")

    companion object {
        const val ASSET_PATH = "adblock/domains.txt"
        const val COSMETIC_PATH = "adblock/cosmetic.css"
        const val DOUYIN_CSS_PATH = "adblock/douyin_clean.css"
        private val KEY_ENABLED = booleanPreferencesKey("enabled")
        private val KEY_DOUYIN_CLEAN = booleanPreferencesKey("douyin_clean")
        private val KEY_ALLOWED_HOSTS = stringSetPreferencesKey("allowed_hosts")
        private val STRICT_BLOCK_EXTS = setOf("js", "mjs", "png", "jpg", "jpeg", "gif", "webp", "svg", "avif", "bmp", "ico")

        fun isDouyinHost(host: String?): Boolean {
            val h = normalizeHost(host) ?: return false
            return h == "douyin.com" || h.endsWith(".douyin.com") ||
                h == "iesdouyin.com" || h.endsWith(".iesdouyin.com")
        }

        fun normalizeHost(host: String?): String? {
            if (host.isNullOrBlank()) return null
            return host.trim().lowercase(Locale.US).removePrefix("www.").trimEnd('.').takeIf { it.isNotEmpty() }
        }
    }
}
