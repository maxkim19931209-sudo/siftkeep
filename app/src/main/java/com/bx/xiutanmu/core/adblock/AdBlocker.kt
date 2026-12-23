package com.bx.xiutanmu.core.adblock

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringSetPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.util.Locale

private val Context.adblockStore by preferencesDataStore(name = "adblock")

/**
 * 离线广告拦截器（支持按域名记忆放行）。
 *
 * 规则来自 `assets/adblock/domains.txt` 内置快照，应用启动时在 IO 线程一次性加载；
 * 加载完成前不拦截任何请求（宁可漏拦，不可误拦导致白屏）。
 * 只对子资源请求生效，用户主动打开的主框架页面永不拦截。
 */
class AdBlocker(
    private val context: Context,
    scope: CoroutineScope,
) {
    @Volatile
    private var matcher: DomainSuffixMatcher = DomainSuffixMatcher.EMPTY

    @Volatile
    private var enabledCache = true

    @Volatile
    private var allowedHostsCache: Set<String> = emptySet()

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

    private val _allowedHosts = MutableStateFlow<Set<String>>(emptySet())
    /** 已按域名放行的站点集合（规范化主机名，不含 www.） */
    val allowedHosts: StateFlow<Set<String>> = _allowedHosts.asStateFlow()

    private val _ruleCount = MutableStateFlow(0)
    val ruleCount: StateFlow<Int> = _ruleCount.asStateFlow()

    private val _blockedOnPage = MutableStateFlow(0)
    /** 当前页面已拦截的请求数 */
    val blockedOnPage: StateFlow<Int> = _blockedOnPage.asStateFlow()

    init {
        scope.launch(Dispatchers.IO) {
            val loaded = runCatching {
                context.assets.open(ASSET_PATH).bufferedReader().useLines { DomainSuffixMatcher.fromLines(it) }
            }.getOrDefault(DomainSuffixMatcher.EMPTY)
            matcher = loaded
            _ruleCount.value = loaded.size
        }
        scope.launch {
            context.adblockStore.data.collect { prefs ->
                val en = prefs[KEY_ENABLED] ?: true
                val allowed = prefs[KEY_ALLOWED_HOSTS] ?: emptySet()
                enabledCache = en
                allowedHostsCache = allowed
                _enabled.value = en
                _allowedHosts.value = allowed
            }
        }
    }

    /**
     * 供 WebView 网络线程调用：判断该子资源主机是否应被拦截。
     * @param host 子资源请求主机名
     * @param pageHost 当前主框架页面主机名；若已在放行名单中则整页放行
     */
    fun shouldBlock(host: String?, pageHost: String? = null): Boolean {
        if (!enabledCache) return false
        val normalizedPage = normalizeHost(pageHost)
        if (normalizedPage != null && normalizedPage in allowedHostsCache) return false
        val hit = matcher.matches(host)
        if (hit) _blockedOnPage.update { it + 1 }
        return hit
    }

    fun isHostAllowed(host: String?): Boolean {
        val norm = normalizeHost(host) ?: return false
        return norm in allowedHostsCache
    }

    /** 新页面开始加载时重置计数 */
    fun onNewPage() {
        _blockedOnPage.value = 0
    }

    suspend fun setEnabled(value: Boolean) {
        enabledCache = value
        _enabled.value = value
        context.adblockStore.edit { it[KEY_ENABLED] = value }
    }

    /** 切换指定域名的放行状态，返回切换后的放行状态（true=已放行） */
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

    companion object {
        const val ASSET_PATH = "adblock/domains.txt"
        private val KEY_ENABLED = booleanPreferencesKey("enabled")
        private val KEY_ALLOWED_HOSTS = stringSetPreferencesKey("allowed_hosts")

        fun normalizeHost(host: String?): String? {
            if (host.isNullOrBlank()) return null
            return host.trim().lowercase(Locale.US).removePrefix("www.").trimEnd('.').takeIf { it.isNotEmpty() }
        }
    }
}
