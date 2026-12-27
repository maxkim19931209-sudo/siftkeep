package com.bx.xiutanmu.core.storage

import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.StatFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.io.File
import java.util.concurrent.TimeUnit

/**
 * 三档「无感」收存统一策略层：
 * 1) 连载小说（[SilentChapterAutoAppender]）：按书开启「边读边收」，正文指纹优先去重，零点击安静追加；
 * 2) 单篇文章（[OneTapBackgroundSaver]）：一触即走，后台排版 + 归位 + 写 `.meta.md`，轻闪「收好了」；
 * 3) 视频/大文件（[WifiTempMediaCache]）：仅 Wi-Fi 非计费 + 用户主动收藏/完播时进 7 天临时缓存，转正才入永久 SAF 库。
 */

// ------------------------------------------------------------
// 第 1 档：小说 / 连载正文（真·零点击）
// ------------------------------------------------------------
data class ChapterSnapshot(
    val url: String,
    val bookKey: String,
    val chapterTitle: String,
    val bodyText: String,
    /** 规范化去空白 SHA-256 指纹 */
    val bodyFingerprint: String,
    /** 本次触发来源（url / scroll / mutation），随快照传递避免并发日志串标 */
    val triggerSource: String = "url",
)

class SilentChapterAutoAppender(
    private val scope: CoroutineScope,
    private val minBodyChars: Int = BrowserSaveBridge.MIN_AUTO_APPEND_CHARS,
    private val settleDelayMs: Long = 1500L,
    private val isAutoAppendEnabled: (bookKey: String) -> Boolean,
    private val hasBodyFingerprint: suspend (bookKey: String, fingerprint: String) -> Boolean,
    private val appendChapter: suspend (ChapterSnapshot) -> Int,
    private val onSilentCountUpdated: (chapterCount: Int) -> Unit,
) {
    private var pendingJob: Job? = null
    private var pendingKey: String? = null
    private val appendMutex = Mutex()

    /**
     * 在 onPageFinished / doUpdateVisitedHistory / SPA pushState / 可视标题变化时调用。
     * - 同 contentKey 的重复触发自动防抖合并；
     * - 切到新章节 URL（不同 contentKey）时，不取消上一章已进入落盘的写入，确保多章独立 URL 顺序稳定采集不漏章。
     */
    fun onActiveContentChanged(
        contentKey: String = "",
        snapshotProvider: suspend () -> ChapterSnapshot?,
    ) {
        if (contentKey.isBlank() || contentKey == pendingKey) {
            pendingJob?.cancel()
        }
        pendingKey = contentKey
        pendingJob = scope.launch {
            if (settleDelayMs > 0L) delay(settleDelayMs)
            val snap = snapshotProvider() ?: return@launch
            if (!isAutoAppendEnabled(snap.bookKey)) return@launch
            val effectiveChars = snap.bodyText.count { it.isLetterOrDigit() || it in '\u4E00'..'\u9FFF' }
            if (effectiveChars < minBodyChars) return@launch

            // 核心规则：正文指纹优先于 URL（兼容 m.qimao.com 单 URL 与 17K 独立章节 URL）
            if (snap.bodyFingerprint.isBlank()) return@launch
            appendMutex.withLock {
                if (hasBodyFingerprint(snap.bookKey, snap.bodyFingerprint)) return@withLock
                val newCount = appendChapter(snap)
                if (newCount > 0) {
                    onSilentCountUpdated(newCount)
                }
            }
        }
    }

    fun cancel() {
        pendingJob?.cancel()
        pendingJob = null
        pendingKey = null
    }
}

// ------------------------------------------------------------
// 第 2 档：单篇文章 / 网页（一触即走）
// ------------------------------------------------------------
class OneTapBackgroundSaver(
    private val ioScope: CoroutineScope,
    private val extractFormatAndSave: suspend () -> SaveOutcome,
    private val onQuietToast: (String) -> Unit,
) {
    sealed class SaveOutcome {
        data class Saved(val displayName: String) : SaveOutcome()
        data class Duplicate(val reason: String) : SaveOutcome()
        data class Failed(val userMessage: String) : SaveOutcome()
    }

    /**
     * 点击即返回，不锁 UI、不弹选文件夹窗、不打断浏览。
     */
    fun saveAndKeepBrowsing(savedShortLabel: String = "收好了", fallbackError: String = "这一页暂时没存下来，稍后再试试") {
        ioScope.launch {
            when (
                val res = runCatching { extractFormatAndSave() }.getOrElse {
                    SaveOutcome.Failed(fallbackError)
                }
            ) {
                is SaveOutcome.Saved -> onQuietToast(savedShortLabel)
                is SaveOutcome.Duplicate -> onQuietToast(res.reason)
                is SaveOutcome.Failed -> onQuietToast(res.userMessage)
            }
        }
    }
}

// ------------------------------------------------------------
// 第 3 档：视频 / 大文件（Wi-Fi 无感临时缓存 + 转正入库）
// ------------------------------------------------------------
data class TempCachePolicy(
    val maxSingleBytes: Long = 200L * 1024 * 1024,   // 单条上限 200 MB
    val maxTotalBytes: Long = 1024L * 1024 * 1024,   // 临时区上限 1 GB
    val ttlDays: Long = 7L,                          // 7 天未转正自动清理
    val requireWifi: Boolean = true,
)

class WifiTempMediaCache(
    private val cacheRootProvider: () -> File,
    private val unmeteredWifiProvider: () -> Boolean,
    private val policy: TempCachePolicy = TempCachePolicy(),
) {
    constructor(
        context: Context,
        policy: TempCachePolicy = TempCachePolicy(
            maxTotalBytes = resolveMaxTempCacheBytes(context.applicationContext),
        ),
    ) : this(
        cacheRootProvider = { File(context.applicationContext.cacheDir, "siftkeep_temp_media").apply { mkdirs() } },
        unmeteredWifiProvider = { isOnUnmeteredWifi(context.applicationContext) },
        policy = policy,
    )

    private val cacheRoot: File
        get() = cacheRootProvider().apply { if (!exists()) mkdirs() }

    /**
     * 仅在用户主动收藏或完播，且网络/体积条件均满足时返回 true。
     */
    fun shouldSilentlyCache(
        userFavoritedOrCompleted: Boolean,
        expectedSizeBytes: Long,
        nowMs: Long = System.currentTimeMillis(),
    ): Boolean {
        if (!userFavoritedOrCompleted) return false
        if (policy.requireWifi && !unmeteredWifiProvider()) return false
        if (expectedSizeBytes <= 0L || expectedSizeBytes > policy.maxSingleBytes) return false
        pruneExpiredAndOverQuota(nowMs)
        return currentCacheBytes() + expectedSizeBytes <= policy.maxTotalBytes
    }

    /** 获取临时缓存目录内待写入目标文件 */
    fun resolveTempFile(fileName: String): File =
        File(cacheRoot, SmartFolderEngine.sanitizeFileName(fileName))

    /**
     * 将临时缓存文件正式转正到用户 SAF 真实文件夹（完成后清理临时副本）。
     */
    suspend fun promoteToLibrary(
        tempFile: File,
        writeToSaf: suspend (File) -> Boolean,
    ): Boolean {
        if (!tempFile.exists() || !tempFile.isFile) return false
        val ok = runCatching { writeToSaf(tempFile) }.getOrDefault(false)
        if (ok) {
            runCatching { tempFile.delete() }
        }
        return ok
    }

    /** 清理超过 7 天未转正的过期文件，并在超出 1 GB 总上限时按最久未修改优先淘汰 */
    fun pruneExpiredAndOverQuota(nowMs: Long = System.currentTimeMillis()) {
        val cutoff = nowMs - TimeUnit.DAYS.toMillis(policy.ttlDays)
        val files = cacheRoot.listFiles()?.toList().orEmpty()
        files.filter { it.isFile && it.lastModified() < cutoff }.forEach { runCatching { it.delete() } }

        val remaining = cacheRoot.listFiles()
            ?.filter { it.isFile }
            ?.sortedBy { it.lastModified() }
            ?.toMutableList()
            ?: return
        var total = remaining.sumOf { it.length() }
        while (total > policy.maxTotalBytes && remaining.isNotEmpty()) {
            val oldest = remaining.removeAt(0)
            total -= oldest.length()
            runCatching { oldest.delete() }
        }
    }

    fun currentCacheBytes(): Long =
        cacheRoot.listFiles()?.filter { it.isFile }?.sumOf { it.length() } ?: 0L

    companion object {
        const val DEFAULT_MIN_TEMP_CACHE_BYTES = 1L * 1024 * 1024 * 1024 // 下限 1 GB
        const val DEFAULT_MAX_TEMP_CACHE_BYTES = 5L * 1024 * 1024 * 1024 // 上限 5 GB

        /** 纯 Kotlin 可单测：按可用空间比例动态计算临时缓存上限并钳位到 [minBytes, maxBytes] */
        fun computeMaxTempCacheBytes(
            availableBytes: Long,
            userOverrideBytes: Long? = null,
            freeSpaceRatio: Double = 0.05,
            minBytes: Long = DEFAULT_MIN_TEMP_CACHE_BYTES,
            maxBytes: Long = DEFAULT_MAX_TEMP_CACHE_BYTES,
        ): Long {
            if (userOverrideBytes != null && userOverrideBytes > 0L) {
                return userOverrideBytes
            }
            if (availableBytes <= 0L) return minBytes
            val computed = (availableBytes * freeSpaceRatio).toLong()
            return computed.coerceIn(minBytes, maxBytes)
        }

        /** 按本机 cacheDir 剩余空间动态解析临时缓存上限（默认 5%，钳位 1 GB ~ 5 GB） */
        fun resolveMaxTempCacheBytes(
            context: Context,
            userOverrideBytes: Long? = null,
            freeSpaceRatio: Double = 0.05,
            minBytes: Long = DEFAULT_MIN_TEMP_CACHE_BYTES,
            maxBytes: Long = DEFAULT_MAX_TEMP_CACHE_BYTES,
        ): Long {
            if (userOverrideBytes != null && userOverrideBytes > 0L) {
                return userOverrideBytes
            }
            return runCatching {
                val stat = StatFs(context.cacheDir.absolutePath)
                computeMaxTempCacheBytes(
                    availableBytes = stat.availableBytes,
                    userOverrideBytes = null,
                    freeSpaceRatio = freeSpaceRatio,
                    minBytes = minBytes,
                    maxBytes = maxBytes,
                )
            }.getOrDefault(minBytes)
        }

        internal fun isOnUnmeteredWifi(context: Context): Boolean = runCatching {
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
                ?: return false
            val network = cm.activeNetwork ?: return false
            val caps = cm.getNetworkCapabilities(network) ?: return false
            caps.hasTransport(NetworkCapabilities.TRANSPORT_WIFI) &&
                caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
        }.getOrDefault(false)
    }
}
