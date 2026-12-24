package com.bx.xiutanmu.core.resolver

import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlin.coroutines.coroutineContext

/** 作者主页可见作品元数据条目 */
data class AuthorWorkItem(
    val id: String,
    val title: String,
    val url: String,
    val coverUrl: String? = null,
    val durationSec: Long? = null,
    val selected: Boolean = false,
    val status: WorkStatus = WorkStatus.IDLE,
    val error: String? = null,
)

enum class WorkStatus { IDLE, QUEUED, RUNNING, DONE, FAILED }

/**
 * Full 特色准备：作者主页作品列表轻量限速队列（默认间隔 1200ms + 并发上限 2），
 * 防自身账号/IP 限流，支持手动勾选加入队列、进度、取消与单条失败重试（纯 Kotlin 可单测）。
 */
class AuthorFeedQueue(
    private val scope: CoroutineScope,
    private val minIntervalMs: Long = 1_200L,
    private val maxConcurrency: Int = 2,
) {
    private val _items = MutableStateFlow<List<AuthorWorkItem>>(emptyList())
    val items: StateFlow<List<AuthorWorkItem>> = _items.asStateFlow()

    private val _running = MutableStateFlow(false)
    val running: StateFlow<Boolean> = _running.asStateFlow()

    private var batchJob: Job? = null

    fun setItems(list: List<AuthorWorkItem>) {
        _items.value = list
    }

    fun appendItems(more: List<AuthorWorkItem>) {
        _items.update { cur ->
            val seen = cur.map { it.url }.toHashSet()
            cur + more.filter { seen.add(it.url) }
        }
    }

    fun selectAll(selected: Boolean = true) {
        _items.update { list -> list.map { it.copy(selected = selected) } }
    }

    fun invertSelection() {
        _items.update { list -> list.map { it.copy(selected = !it.selected) } }
    }

    /** 仅勾选尚未下载过的作品 */
    fun selectOnlyNotDownloaded(downloadedUrls: Set<String>) {
        _items.update { list -> list.map { it.copy(selected = it.url !in downloadedUrls) } }
    }

    fun toggleSelect(id: String) {
        _items.update { list -> list.map { if (it.id == id) it.copy(selected = !it.selected) else it } }
    }

    /** 按限速间隔 + 低并发上限逐条提交已勾选作品 */
    fun startSelected(onDispatch: suspend (AuthorWorkItem) -> Unit) {
        batchJob?.cancel()
        val targets = _items.value.filter { it.selected && it.status != WorkStatus.DONE }
        if (targets.isEmpty()) return

        _items.update { list ->
            list.map { if (it.selected && it.status != WorkStatus.DONE) it.copy(status = WorkStatus.QUEUED, error = null) else it }
        }
        _running.value = true
        val limiter = Semaphore(maxConcurrency.coerceIn(1, 2))
        batchJob = scope.launch(Dispatchers.IO) {
            try {
                for ((idx, item) in targets.withIndex()) {
                    coroutineContext.ensureActive()
                    if (idx > 0 && minIntervalMs > 0) delay(minIntervalMs)
                    limiter.withPermit {
                        updateStatus(item.id, WorkStatus.RUNNING, null)
                        try {
                            onDispatch(item)
                            updateStatus(item.id, WorkStatus.DONE, null)
                        } catch (e: CancellationException) {
                            throw e
                        } catch (e: Throwable) {
                            updateStatus(item.id, WorkStatus.FAILED, e.message ?: "失败")
                        }
                    }
                }
            } finally {
                _running.value = false
            }
        }
    }

    /** 单条失败重试 */
    fun retryOne(id: String, onDispatch: suspend (AuthorWorkItem) -> Unit) {
        val target = _items.value.firstOrNull { it.id == id } ?: return
        scope.launch(Dispatchers.IO) {
            updateStatus(id, WorkStatus.RUNNING, null)
            try {
                onDispatch(target)
                updateStatus(id, WorkStatus.DONE, null)
            } catch (e: Throwable) {
                updateStatus(id, WorkStatus.FAILED, e.message ?: "失败")
            }
        }
    }

    fun cancelAll() {
        batchJob?.cancel()
        _running.value = false
    }

    private fun updateStatus(id: String, status: WorkStatus, error: String?) {
        _items.update { list -> list.map { if (it.id == id) it.copy(status = status, error = error) else it } }
    }
}
