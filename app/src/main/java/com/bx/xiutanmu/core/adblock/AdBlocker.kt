package com.bx.xiutanmu.core.adblock

import android.content.Context
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

private val Context.adblockStore by preferencesDataStore(name = "adblock")

/**
 * 离线广告拦截器。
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

    private val _enabled = MutableStateFlow(true)
    val enabled: StateFlow<Boolean> = _enabled.asStateFlow()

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
            context.adblockStore.data.map { it[KEY_ENABLED] ?: true }.collect {
                enabledCache = it
                _enabled.value = it
            }
        }
    }

    /**
     * 供 WebView 网络线程调用：判断该子资源主机是否应被拦截。
     */
    fun shouldBlock(host: String?): Boolean {
        if (!enabledCache) return false
        val hit = matcher.matches(host)
        if (hit) _blockedOnPage.update { it + 1 }
        return hit
    }

    /** 新页面开始加载时重置计数 */
    fun onNewPage() {
        _blockedOnPage.value = 0
    }

    suspend fun setEnabled(value: Boolean) {
        context.adblockStore.edit { it[KEY_ENABLED] = value }
    }

    companion object {
        const val ASSET_PATH = "adblock/domains.txt"
        private val KEY_ENABLED = booleanPreferencesKey("enabled")
    }
}
