package com.bx.xiutanmu.core.resources

import android.content.Context
import com.bx.xiutanmu.core.download.ArchiveHintProvider
import com.bx.xiutanmu.core.download.DownloadCategory
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

/**
 * 资源导航本地仓库：仅本机 JSON 文件持久化（`filesDir/resource_nav.json`），
 * 无任何网络请求、无远端下发配置；最近访问只在非无痕会话且开关开启时记录。
 */
class ResourceNavRepository(
    private val file: File,
    private val nowProvider: () -> Long = { System.currentTimeMillis() },
) : ArchiveHintProvider {

    private val mutex = Mutex()
    private val _state = MutableStateFlow(load())
    val state: StateFlow<ResourceNavState> = _state.asStateFlow()

    private fun load(): ResourceNavState {
        val text = runCatching { if (file.isFile) file.readText() else null }.getOrNull()
        return text?.let { ResourceNavJson.decodeStore(it) } ?: ResourceNavState.defaults()
    }

    private fun persist(state: ResourceNavState) {
        runCatching {
            file.parentFile?.mkdirs()
            val tmp = File(file.parentFile, "${file.name}.tmp")
            tmp.writeText(ResourceNavJson.encodeStore(state))
            if (!tmp.renameTo(file)) {
                file.writeText(ResourceNavJson.encodeStore(state))
                tmp.delete()
            }
        }
    }

    /** 串行应用一次变更；成功后落盘。写入放在 [NonCancellable] 中，避免界面协程取消丢数据 */
    suspend fun apply(block: (ResourceNavState) -> NavOp): NavOp = withContext(NonCancellable) {
        mutex.withLock {
            val op = block(_state.value)
            if (op.ok) {
                _state.value = op.state
                persist(op.state)
            }
            op
        }
    }

    suspend fun addSite(name: String, url: String, categoryId: String, customLabel: String? = null): NavOp =
        apply { it.addSite(name, url, categoryId, customLabel) }

    suspend fun editSite(id: String, name: String, url: String, categoryId: String, customLabel: String? = null): NavOp =
        apply { it.editSite(id, name, url, categoryId, customLabel) }

    suspend fun deleteSite(id: String): NavOp = apply { it.deleteSite(id) }

    suspend fun togglePin(id: String): NavOp = apply { it.togglePin(id) }

    suspend fun move(id: String, delta: Int): NavOp = apply { it.move(id, delta) }

    suspend fun restoreDefaults(): NavOp = apply { it.restoreDefaults() }

    suspend fun clearPresets(): NavOp = apply { it.clearPresets() }

    suspend fun setShowRecents(show: Boolean): NavOp = apply { NavOp(it.setShowRecents(show)) }

    suspend fun clearRecents(): NavOp = apply { NavOp(it.clearRecents()) }

    /** 记录最近访问：无痕会话直接跳过，不触碰磁盘 */
    suspend fun recordVisit(url: String, title: String, incognito: Boolean) {
        if (incognito) return
        apply { NavOp(it.recordVisit(url, title, incognito = false, nowMs = nowProvider())) }
    }

    fun exportJson(): String = ResourceNavJson.exportSites(_state.value)

    suspend fun importJson(text: String, replace: Boolean): NavOp =
        apply { ResourceNavJson.importSites(it, text, replace) }

    override fun archiveFolderFor(referer: String?, category: DownloadCategory, isEnglish: Boolean): String? =
        _state.value.archiveFolderFor(referer, category, isEnglish)
}

/**
 * 下载归档目录语言锁：首次归档时按当时界面语言确定，之后永久沿用，
 * 避免用户切换界面语言导致同一类文件分裂到中英文两套真实目录。
 */
class DownloadArchiveLanguage(context: Context) {
    private val prefs = context.applicationContext.getSharedPreferences("download_archive_lang", Context.MODE_PRIVATE)

    fun isEnglish(currentIsEnglish: Boolean): Boolean {
        val stored = prefs.getString(KEY, null)
        if (stored != null) return stored == "en"
        prefs.edit().putString(KEY, if (currentIsEnglish) "en" else "zh").apply()
        return currentIsEnglish
    }

    private companion object {
        const val KEY = "lang"
    }
}
