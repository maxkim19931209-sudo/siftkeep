package com.bx.xiutanmu.core.plugin

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import okhttp3.Call
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicLong

/** 插件三大分类（去内部术语：内置工具 / 离线模型 / 云端服务） */
enum class PluginCategory(val code: String, val label: String) {
    HANDS("HANDS", "内置工具"),
    LOCAL_AI("LOCAL_AI", "离线模型"),
    CLOUD("CLOUD", "云端服务");

    companion object {
        fun fromCode(code: String): PluginCategory =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: HANDS
    }
}

/** 实时下载进度状态（百分比 + 已下/总大小 + 速度 + 重连/校验提示） */
data class PluginDownloadState(
    val percent: Int = 0,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val speedBytesPerSec: Long = 0L,
    val reconnecting: Boolean = false,
    val verifying: Boolean = false,
)

/** 静态插件清单条目（零开发者服务器依赖） */
data class PluginSpec(
    val id: String,
    val name: String,
    val category: PluginCategory,
    /** LIGHT（轻量推荐日常必装）| ADVANCED（进阶大模型按需选装）| BUILTIN | CLOUD */
    val group: String = "LIGHT",
    val tier: String,
    val minRamGb: Int,
    val sizeMb: Int,
    val description: String,
    val downloadUrl: String,
    val mirrorUrl: String,
    val sha256: String,
    val license: String,
    val builtin: Boolean,
    val ready: Boolean = true,
)

/** plugins/ 目录下未在当前清单登记或未完成的可见占用条目，确保每一 MB 都透明可删 */
data class OrphanPluginEntry(
    val id: String,
    val sizeBytes: Long,
)

/** 本机硬件自检结果 */
data class HardwareProfile(
    val totalRamGb: Double,
    val effectiveTierGb: Int,
    val freeStorageGb: Double,
    val recommendedTierLabel: String,
)

/** 动态剩余存储校验结果（零固定总配额上限） */
data class StorageCheckResult(
    val allowed: Boolean,
    val requiredMb: Long,
    val freeMb: Long,
    val deficitMb: Long,
) {
    fun errorMessage(): String =
        "手机可用空间不足：安装此插件需至少 $requiredMb MB（含解压与 500 MB 安全余量），当前仅剩 $freeMb MB，还差 $deficitMb MB"
}

/** 插件专属目录占用拆分（已装插件 vs 旧版孤儿/未完成残留） */
data class PluginStorageStats(
    val installedBytes: Long,
    val orphanCacheBytes: Long,
)

/**
 * 零服务器成本插件中心仓库：
 * - 从内置静态 `assets/plugins.json` 加载清单，零中心化商店服务器；
 * - 内置 5 个确定性「双手」工具开关持久化；
 * - 端侧离线 AI 插件按需直连官方源（Hugging Face / GitHub Releases）或国内镜像下载至 `filesDir/plugins/{id}/`，
 *   流式校验 SHA-256 通过后启用，支持一键卸载彻底释放磁盘。
 */
class PluginRepository(
    private val context: Context,
    private val http: OkHttpClient,
    private val appScope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
) {
    private val pluginsRoot: File by lazy { File(context.filesDir, "plugins").apply { mkdirs() } }
    private val stateFile: File by lazy { File(pluginsRoot, "enabled_hands.json") }
    private val activeJobs = ConcurrentHashMap<String, Job>()
    private val activeCalls = ConcurrentHashMap<String, Call>()

    private val _specs = MutableStateFlow<List<PluginSpec>>(emptyList())
    val specs: StateFlow<List<PluginSpec>> = _specs.asStateFlow()

    private val _enabledHands = MutableStateFlow<Set<String>>(DEFAULT_ENABLED_HANDS)
    val enabledHands: StateFlow<Set<String>> = _enabledHands.asStateFlow()

    private val _installedIds = MutableStateFlow<Set<String>>(emptySet())
    val installedIds: StateFlow<Set<String>> = _installedIds.asStateFlow()

    private val _usedPluginBytes = MutableStateFlow(0L)
    val usedPluginBytes: StateFlow<Long> = _usedPluginBytes.asStateFlow()

    private val _orphanCacheBytes = MutableStateFlow(0L)
    val orphanCacheBytes: StateFlow<Long> = _orphanCacheBytes.asStateFlow()

    private val _orphanEntries = MutableStateFlow<List<OrphanPluginEntry>>(emptyList())
    val orphanEntries: StateFlow<List<OrphanPluginEntry>> = _orphanEntries.asStateFlow()

    private val _downloadProgress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Int>> = _downloadProgress.asStateFlow()

    private val _downloadStates = MutableStateFlow<Map<String, PluginDownloadState>>(emptyMap())
    val downloadStates: StateFlow<Map<String, PluginDownloadState>> = _downloadStates.asStateFlow()

    suspend fun loadCatalog() = withContext(Dispatchers.IO) {
        val raw = runCatching {
            context.assets.open("plugins.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrDefault("{}")
        val parsed = parseManifestJson(raw)
        _specs.value = parsed
        _enabledHands.value = loadEnabledHands()
        refreshStorageState(parsed.map { it.id }.toSet())
    }

    fun inspectHardware(): HardwareProfile {
        val am = context.getSystemService(ActivityManager::class.java)
        val memInfo = ActivityManager.MemoryInfo()
        am?.getMemoryInfo(memInfo)
        val rawGb = memInfo.totalMem.toDouble() / (1024.0 * 1024.0 * 1024.0)
        val tierGb = effectiveTierGbForRawRam(rawGb)
        val stat = StatFs(context.filesDir.absolutePath)
        val freeGb = stat.availableBytes.toDouble() / (1024.0 * 1024.0 * 1024.0)
        return HardwareProfile(
            totalRamGb = rawGb,
            effectiveTierGb = tierGb,
            freeStorageGb = freeGb,
            recommendedTierLabel = tierLabelForRawRam(rawGb),
        )
    }

    fun isHandEnabled(id: String): Boolean = id in _enabledHands.value

    suspend fun setHandEnabled(id: String, enabled: Boolean) = withContext(Dispatchers.IO) {
        val next = if (enabled) _enabledHands.value + id else _enabledHands.value - id
        _enabledHands.value = next
        val arr = JSONArray()
        next.forEach { arr.put(it) }
        stateFile.parentFile?.mkdirs()
        stateFile.writeText(arr.toString())
    }

    /** 在 Application 级 Scope 中启动下载，离开页面或锁屏不中断 */
    fun startDownload(
        spec: PluginSpec,
        useMirror: Boolean,
        onFinished: (Result<File>) -> Unit = {},
    ) {
        if (activeJobs[spec.id]?.isActive == true) return
        val job = appScope.launch(Dispatchers.IO) {
            val res = installPlugin(spec, useMirror)
            withContext(Dispatchers.Main) { onFinished(res) }
        }
        activeJobs[spec.id] = job
        job.invokeOnCompletion { activeJobs.remove(spec.id) }
    }

    /** 取消正在进行的下载并立即删除对应 .part 临时文件，刷新空间占用 */
    suspend fun cancelAndCleanDownload(pluginId: String): Long = withContext(Dispatchers.IO) {
        activeCalls.remove(pluginId)?.cancel()
        activeJobs.remove(pluginId)?.cancel()
        _downloadProgress.update { it - pluginId }
        _downloadStates.update { it - pluginId }
        val dir = File(pluginsRoot, pluginId)
        var freed = 0L
        if (dir.exists()) {
            dir.walkTopDown()
                .filter { it.isFile && it.name.endsWith(".part", ignoreCase = true) }
                .forEach { part ->
                    val len = part.length()
                    if (part.delete()) freed += len
                }
            if (!File(dir, "installed.sha256").exists() && dir.listFiles().isNullOrEmpty()) {
                dir.delete()
            }
        }
        refreshStorageState()
        freed
    }

    /**
     * 按需直连国内镜像或官方源下载离线模型：
     * - OkHttp 显式开启 followRedirects / followSslRedirects，connectTimeout=15s、readTimeout=30s；
     * - 15 秒无字节增长看门狗自动重连（最多 2 次 Range 断点续传）；仅 HTTP 206 追加，HTTP 200 清空旧 .part 重写；
     * - 镜像失败自动回退官方源；错误透出脱敏 URL + HTTP 状态码/异常或 SHA-256 前 8 位。
     */
    suspend fun installPlugin(spec: PluginSpec, useMirror: Boolean): Result<File> = withContext(Dispatchers.IO) {
        val primaryUrl = (if (useMirror && spec.mirrorUrl.isNotBlank()) spec.mirrorUrl else spec.downloadUrl).trim()
        val fallbackUrl = spec.downloadUrl.trim().takeIf { it.isNotEmpty() && it != primaryUrl }
        if (primaryUrl.isEmpty()) return@withContext Result.failure(IllegalArgumentException("该插件无需下载"))

        val freeMb = runCatching { StatFs(context.filesDir.absolutePath).availableBytes / (1024L * 1024L) }.getOrDefault(0L)
        val storageCheck = checkDynamicStorage(freeStorageMb = freeMb, pluginSizeMb = spec.sizeMb)
        if (!storageCheck.allowed) {
            return@withContext Result.failure(IllegalStateException(storageCheck.errorMessage()))
        }

        val candidateUrls = listOfNotNull(primaryUrl, fallbackUrl)
        var lastError: Throwable? = null

        _downloadProgress.update { it + (spec.id to 1) }
        _downloadStates.update { it + (spec.id to PluginDownloadState(percent = 1)) }

        try {
            for ((urlIdx, url) in candidateUrls.withIndex()) {
                val safeUrlLabel = sanitizeUrlForDiagnostic(url)
                val dir = File(pluginsRoot, spec.id).apply { mkdirs() }
                val fileName = url.substringAfterLast('/').substringBefore('?').ifBlank { "${spec.id}.bin" }
                val tmpFile = File(dir, "$fileName.part")
                val targetFile = File(dir, fileName)

                val attemptResult = runCatching {
                    downloadWithWatchdogAndResume(spec.id, url, safeUrlLabel, tmpFile)
                    _downloadProgress.update { it + (spec.id to 100) }
                    _downloadStates.update { cur ->
                        val st = cur[spec.id] ?: PluginDownloadState()
                        val actualLen = tmpFile.length()
                        cur + (
                            spec.id to st.copy(
                                percent = 100,
                                downloadedBytes = actualLen,
                                totalBytes = if (st.totalBytes > 0L) st.totalBytes else actualLen,
                                speedBytesPerSec = 0L,
                                reconnecting = false,
                                verifying = true,
                            )
                            )
                    }
                    val actualSha = computeFileSha256(tmpFile)
                    if (!verifySha256(spec.sha256, actualSha)) {
                        tmpFile.delete()
                        val expShort = spec.sha256.trim().take(8).ifBlank { "(empty)" }
                        val actShort = actualSha.take(8)
                        throw SecurityException("SHA-256 不匹配（期望 $expShort…，实际 $actShort…）[$safeUrlLabel]")
                    }
                    if (targetFile.exists()) targetFile.delete()
                    val moved = tmpFile.renameTo(targetFile) || runCatching {
                        tmpFile.copyTo(targetFile, overwrite = true)
                        tmpFile.delete()
                        targetFile.exists() && targetFile.length() > 0L
                    }.getOrDefault(false)
                    if (!moved || !targetFile.exists() || targetFile.length() <= 0L) {
                        targetFile.delete()
                        throw java.io.IOException("模型文件落盘移动失败 [$safeUrlLabel]")
                    }
                    File(dir, "installed.sha256").writeText(actualSha)
                    refreshStorageState()
                    targetFile
                }

                if (attemptResult.isSuccess) {
                    return@withContext attemptResult
                }
                lastError = attemptResult.exceptionOrNull()
                if (lastError is kotlinx.coroutines.CancellationException) throw lastError
                // 镜像源失败时清理旧源 .part 后自动回退官方源
                if (urlIdx < candidateUrls.lastIndex) {
                    tmpFile.delete()
                    _downloadStates.update { cur ->
                        cur + (spec.id to (cur[spec.id] ?: PluginDownloadState()).copy(reconnecting = true))
                    }
                }
            }
            refreshStorageState()
            Result.failure(lastError ?: IllegalStateException("下载失败"))
        } catch (t: Throwable) {
            refreshStorageState()
            Result.failure(t)
        } finally {
            activeCalls.remove(spec.id)
            _downloadProgress.update { it - spec.id }
            _downloadStates.update { it - spec.id }
        }
    }

    private suspend fun downloadWithWatchdogAndResume(
        pluginId: String,
        url: String,
        safeUrlLabel: String,
        tmpFile: File,
    ) {
        val dlClient = http.newBuilder()
            .followRedirects(true)
            .followSslRedirects(true)
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()

        var attempt = 0
        val maxAttempts = 6 // 首次 + 最多 5 次 Range 断点续传重连（适配 1 GB+ 大模型）
        while (attempt < maxAttempts) {
            attempt++
            val resumeFrom = if (tmpFile.exists() && tmpFile.length() > 0L) tmpFile.length() else 0L
            val reqBuilder = Request.Builder().url(url).get()
            if (resumeFrom > 0L) reqBuilder.header("Range", "bytes=$resumeFrom-")
            val call = dlClient.newCall(reqBuilder.build())
            activeCalls[pluginId] = call

            val lastByteAt = AtomicLong(System.currentTimeMillis())
            val watchdogJob = appScope.launch(Dispatchers.IO) {
                while (isActive) {
                    delay(2_000L)
                    val stalledMs = System.currentTimeMillis() - lastByteAt.get()
                    if (stalledMs >= 25_000L) {
                        call.cancel()
                        break
                    } else if (stalledMs >= 5_000L) {
                        _downloadStates.update { cur ->
                            val st = cur[pluginId] ?: PluginDownloadState()
                            cur + (pluginId to st.copy(reconnecting = true, speedBytesPerSec = 0L))
                        }
                    }
                }
            }

            try {
                call.execute().use { resp ->
                    // HTTP 416：若本地 .part 已恰好收满总字节则直接进入校验；否则清理失效 .part 触发从 0 重下
                    if (resp.code == 416 && resumeFrom > 0L) {
                        val rangeTotal = parseTotalBytesFromContentRange(resp.header("Content-Range"))
                        if (rangeTotal > 0L && resumeFrom == rangeTotal) {
                            return
                        }
                        tmpFile.delete()
                        throw java.io.IOException("断点偏移失效（416），重置重下 [$safeUrlLabel]")
                    }
                    if (!resp.isSuccessful) {
                        throw IllegalStateException("HTTP ${resp.code} [$safeUrlLabel]")
                    }
                    val body = resp.body ?: throw IllegalStateException("响应体为空 [$safeUrlLabel]")
                    // 仅在 HTTP 206 时追加写入 .part；HTTP 200 必须清空旧 .part 重写
                    val appendMode = resp.code == 206 && resumeFrom > 0L
                    if (!appendMode && tmpFile.exists()) {
                        tmpFile.delete()
                    }
                    val rangeTotal = parseTotalBytesFromContentRange(resp.header("Content-Range"))
                    val contentLength = body.contentLength()
                    val total = when {
                        rangeTotal > 0L -> rangeTotal
                        appendMode && contentLength > 0L -> resumeFrom + contentLength
                        contentLength > 0L -> contentLength
                        else -> -1L
                    }
                    var written = if (appendMode) resumeFrom else 0L
                    var speedWindowStart = System.currentTimeMillis()
                    var speedWindowBytes = 0L
                    var speedBps = 0L
                    val buf = ByteArray(64 * 1024)

                    body.byteStream().use { inp ->
                        FileOutputStream(tmpFile, appendMode).use { out ->
                            while (true) {
                                val n = inp.read(buf)
                                if (n < 0) break
                                out.write(buf, 0, n)
                                written += n
                                speedWindowBytes += n
                                val now = System.currentTimeMillis()
                                lastByteAt.set(now)
                                val elapsed = now - speedWindowStart
                                if (elapsed >= 600L) {
                                    speedBps = (speedWindowBytes * 1000L) / elapsed.coerceAtLeast(1L)
                                    speedWindowStart = now
                                    speedWindowBytes = 0L
                                    val pct = if (total > 0L) ((written * 100L) / total).toInt().coerceIn(1, 99) else 1
                                    _downloadProgress.update { it + (pluginId to pct) }
                                    _downloadStates.update {
                                        it + (
                                            pluginId to PluginDownloadState(
                                                percent = pct,
                                                downloadedBytes = written,
                                                totalBytes = total,
                                                speedBytesPerSec = speedBps,
                                                reconnecting = false,
                                                verifying = false,
                                            )
                                            )
                                    }
                                }
                            }
                            out.flush()
                        }
                    }
                    // 严格校验字节完整性：若服务端/代理提前断开导致未收满字节，必须触发 Range 续传，严禁直接算 SHA-256 删文件
                    if (isTruncatedTransfer(writtenBytes = written, expectedTotalBytes = total)) {
                        throw java.io.EOFException("下载提前中断（已收 $written / $total 字节），继续断点续传 [$safeUrlLabel]")
                    }
                }
                return // 下载完整结束
            } catch (t: Throwable) {
                if (t is kotlinx.coroutines.CancellationException) throw t
                val msg = t.message.orEmpty()
                val isFatalHttp4xx = msg.startsWith("HTTP 4") &&
                    !msg.startsWith("HTTP 408") &&
                    !msg.startsWith("HTTP 416") &&
                    !msg.startsWith("HTTP 429")
                if (isFatalHttp4xx || attempt >= maxAttempts) {
                    val reason = msg.takeIf { it.contains(safeUrlLabel) }
                        ?: "${t.javaClass.simpleName}: ${msg.take(80)} [$safeUrlLabel]"
                    throw java.io.IOException(reason, t)
                }
                _downloadStates.update { cur ->
                    val st = cur[pluginId] ?: PluginDownloadState()
                    cur + (pluginId to st.copy(reconnecting = true, speedBytesPerSec = 0L))
                }
                delay(1_200L)
            } finally {
                watchdogJob.cancel()
                activeCalls.remove(pluginId, call)
            }
        }
    }

    private fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { inp ->
            val buf = ByteArray(64 * 1024)
            while (true) {
                val n = inp.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    /** 一键卸载离线插件并彻底清理私有目录磁盘占用 */
    suspend fun uninstallPlugin(pluginId: String): Boolean = withContext(Dispatchers.IO) {
        val dir = File(pluginsRoot, pluginId)
        val ok = runCatching { dir.deleteRecursively() }.getOrDefault(false)
        refreshStorageState()
        ok
    }

    /** 清理 plugins/ 目录下单个旧版/孤儿目录或未完成文件，返回释放字节数 */
    suspend fun deleteOrphanEntry(entryId: String): Long = withContext(Dispatchers.IO) {
        val target = File(pluginsRoot, entryId)
        val bytes = if (target.isDirectory) {
            target.walkTopDown().filter { it.isFile }.sumOf { it.length() }
        } else if (target.isFile) {
            target.length()
        } else {
            0L
        }
        val ok = runCatching {
            if (target.isDirectory) target.deleteRecursively() else target.delete()
        }.getOrDefault(false)
        refreshStorageState()
        if (ok) bytes else 0L
    }

    /** 清理 plugins/ 目录下旧版未登记孤儿模型目录与未完成 .part 残留文件，返回释放字节数 */
    suspend fun clearOrphanPluginCache(): Long = withContext(Dispatchers.IO) {
        val knownIds = _specs.value.map { it.id }.toSet()
        val freed = deleteOrphanFiles(pluginsRoot, knownIds)
        refreshStorageState(knownIds)
        freed
    }

    private fun refreshStorageState(knownIds: Set<String> = _specs.value.map { it.id }.toSet()) {
        _installedIds.value = scanInstalledLocalPlugins(knownIds)
        val stats = computePluginStorageStats(pluginsRoot, knownIds)
        _usedPluginBytes.value = stats.installedBytes
        _orphanCacheBytes.value = stats.orphanCacheBytes
        _orphanEntries.value = scanOrphanEntries(pluginsRoot, knownIds)
    }

    private fun loadEnabledHands(): Set<String> {
        if (!stateFile.exists()) return DEFAULT_ENABLED_HANDS
        return runCatching {
            val arr = JSONArray(stateFile.readText())
            buildSet {
                for (i in 0 until arr.length()) add(arr.optString(i))
            }
        }.getOrDefault(DEFAULT_ENABLED_HANDS)
    }

    private fun scanInstalledLocalPlugins(knownIds: Set<String> = _specs.value.map { it.id }.toSet()): Set<String> {
        if (!pluginsRoot.exists()) return emptySet()
        return pluginsRoot.listFiles()
            ?.filter { dir ->
                dir.isDirectory &&
                    (knownIds.isEmpty() || dir.name in knownIds) &&
                    File(dir, "installed.sha256").exists()
            }
            ?.map { it.name }
            ?.toSet()
            ?: emptySet()
    }

    companion object {
        /** 动态剩余存储安全余量（MB）：保障下载 + 解压 + 系统流畅运行 */
        const val STORAGE_SAFETY_MARGIN_MB = 500L

        /** 计算下载安装所需最小可用空间：插件包大小 × 2 + 500 MB */
        fun requiredStorageMb(pluginSizeMb: Int): Long =
            pluginSizeMb.coerceAtLeast(1).toLong() * 2L + STORAGE_SAFETY_MARGIN_MB

        /** 纯 Kotlin 可单测：按手机实时可用空间动态判定是否允许下载 */
        fun checkDynamicStorage(freeStorageMb: Long, pluginSizeMb: Int): StorageCheckResult {
            val required = requiredStorageMb(pluginSizeMb)
            val safeFree = freeStorageMb.coerceAtLeast(0L)
            val deficit = (required - safeFree).coerceAtLeast(0L)
            return StorageCheckResult(
                allowed = safeFree >= required,
                requiredMb = required,
                freeMb = safeFree,
                deficitMb = deficit,
            )
        }

        /**
         * 纯 Kotlin 可单测：仅统计专属 plugins/ 内已登记且已完成安装（含 installed.sha256）的真实文件体积；
         * 旧版未登记孤儿目录、未完成安装目录及 .part 临时文件全部归入 orphanCacheBytes，绝不虚高已装占用。
         */
        fun computePluginStorageStats(pluginsRoot: File, knownIds: Set<String>): PluginStorageStats {
            if (!pluginsRoot.exists()) return PluginStorageStats(0L, 0L)
            var installedBytes = 0L
            var orphanBytes = 0L
            pluginsRoot.listFiles().orEmpty().forEach { entry ->
                if (entry.isFile) {
                    // enabled_hands.json 为内置开关配置，其余散落文件归入残留
                    if (entry.name != "enabled_hands.json") orphanBytes += entry.length()
                    return@forEach
                }
                if (!entry.isDirectory) return@forEach
                val isRegisteredInstalled = (knownIds.isEmpty() || entry.name in knownIds) &&
                    File(entry, "installed.sha256").exists()
                entry.walkTopDown().filter { it.isFile }.forEach { f ->
                    val len = f.length()
                    if (isRegisteredInstalled && !f.name.endsWith(".part", ignoreCase = true)) {
                        installedBytes += len
                    } else {
                        orphanBytes += len
                    }
                }
            }
            return PluginStorageStats(installedBytes = installedBytes, orphanCacheBytes = orphanBytes)
        }

        /** 纯 Kotlin 可单测：列出 plugins/ 目录下所有未登记或未完成条目（确保磁盘占用 100% 透明可卸载） */
        fun scanOrphanEntries(pluginsRoot: File, knownIds: Set<String>): List<OrphanPluginEntry> {
            if (!pluginsRoot.exists()) return emptyList()
            val result = mutableListOf<OrphanPluginEntry>()
            pluginsRoot.listFiles().orEmpty().forEach { entry ->
                if (entry.isFile) {
                    if (entry.name != "enabled_hands.json" && entry.length() > 0L) {
                        result += OrphanPluginEntry(id = entry.name, sizeBytes = entry.length())
                    }
                    return@forEach
                }
                if (!entry.isDirectory) return@forEach
                val isRegisteredInstalled = (knownIds.isEmpty() || entry.name in knownIds) &&
                    File(entry, "installed.sha256").exists()
                if (!isRegisteredInstalled) {
                    val dirBytes = entry.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    if (dirBytes > 0L) {
                        result += OrphanPluginEntry(id = entry.name, sizeBytes = dirBytes)
                    }
                }
            }
            return result.sortedByDescending { it.sizeBytes }
        }

        /** 纯 Kotlin 可单测：清理旧版未登记目录与 .part 临时残留，返回释放字节数 */
        fun deleteOrphanFiles(pluginsRoot: File, knownIds: Set<String>): Long {
            if (!pluginsRoot.exists()) return 0L
            var freed = 0L
            pluginsRoot.listFiles().orEmpty().forEach { entry ->
                if (entry.isFile) {
                    if (entry.name != "enabled_hands.json") {
                        val len = entry.length()
                        if (entry.delete()) freed += len
                    }
                    return@forEach
                }
                if (!entry.isDirectory) return@forEach
                val isRegisteredInstalled = (knownIds.isEmpty() || entry.name in knownIds) &&
                    File(entry, "installed.sha256").exists()
                if (!isRegisteredInstalled) {
                    val dirBytes = entry.walkTopDown().filter { it.isFile }.sumOf { it.length() }
                    if (entry.deleteRecursively()) freed += dirBytes
                } else {
                    entry.walkTopDown()
                        .filter { it.isFile && it.name.endsWith(".part", ignoreCase = true) }
                        .forEach { part ->
                            val len = part.length()
                            if (part.delete()) freed += len
                        }
                }
            }
            return freed
        }

        val DEFAULT_ENABLED_HANDS = setOf(
            "hands_playlist_dj",
            "hands_ffmpeg_editor",
            "hands_dedup_auditor",
            "hands_nas_archiver",
            "hands_web_reader",
        )

        /** 纯 Kotlin 可单测：解析静态 plugins.json 清单 */
        fun parseManifestJson(rawJson: String): List<PluginSpec> = runCatching {
            val arr = JSONObject(rawJson).optJSONArray("plugins") ?: return emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val id = o.optString("id").trim()
                    if (id.isEmpty()) continue
                    add(
                        PluginSpec(
                            id = id,
                            name = o.optString("name", id),
                            category = PluginCategory.fromCode(o.optString("category")),
                            group = o.optString("group", "LIGHT"),
                            tier = o.optString("tier", "BUILTIN"),
                            minRamGb = o.optInt("minRamGb", 2),
                            sizeMb = o.optInt("sizeMb", 0),
                            description = o.optString("description"),
                            downloadUrl = o.optString("downloadUrl"),
                            mirrorUrl = o.optString("mirrorUrl"),
                            sha256 = o.optString("sha256"),
                            license = o.optString("license", "MIT"),
                            builtin = o.optBoolean("builtin", false),
                            ready = o.optBoolean("ready", true),
                        ),
                    )
                }
            }
        }.getOrDefault(emptyList())

        /**
         * 纯 Kotlin 可单测：按 Android 真实上报的物理内存（GB）映射到标准机型档位：
         * Android 12GB 旗舰通常上报 10.5–11.4GB，因此 >= 10.0 归入 12GB 旗舰档，>= 14.5 归入 16GB+ 顶配档。
         */
        fun effectiveTierGbForRawRam(rawGb: Double): Int = when {
            rawGb >= 14.5 -> 16
            rawGb >= 10.0 -> 12
            rawGb >= 5.5 -> 6
            else -> 4
        }

        fun tierLabelForRawRam(rawGb: Double): String = tierLabelForRam(effectiveTierGbForRawRam(rawGb))

        /** 纯 Kotlin 可单测：按标准 RAM 档位推荐文案 */
        fun tierLabelForRam(ramGb: Int): String = when {
            ramGb >= 16 -> "16–24 GB 顶配旗舰档（可全量运行离线大模型）"
            ramGb >= 12 -> "12 GB+ 旗舰档（推荐视觉 VLM 与 4B–7B 大脑）"
            ramGb >= 6 -> "6–8 GB 中等机档（推荐离线 OCR / Whisper / TTS）"
            else -> "轻量档（推荐内置工具 + 云端 BYOK）"
        }

        /** 纯 Kotlin 可单测：脱敏诊断 URL（仅保留 host 与末段文件名，绝不暴露查询参数/凭据） */
        fun sanitizeUrlForDiagnostic(url: String): String = runCatching {
            val u = java.net.URI(url.trim())
            val host = u.host.orEmpty()
            val file = u.path.orEmpty().substringAfterLast('/').ifBlank { "file" }
            "$host/…/$file"
        }.getOrDefault("remote/file")

        /** 纯 Kotlin 可单测：从 Content-Range 响应头（如 bytes 1024-2047/1117320736）解析远端总字节数 */
        fun parseTotalBytesFromContentRange(contentRange: String?): Long {
            val raw = contentRange?.trim().orEmpty()
            val slashIdx = raw.lastIndexOf('/')
            if (slashIdx < 0 || slashIdx >= raw.lastIndex) return -1L
            return raw.substring(slashIdx + 1).trim().toLongOrNull()?.takeIf { it > 0L } ?: -1L
        }

        /** 纯 Kotlin 可单测：判定下载流是否提前截断（防止把残缺文件直接送去 SHA-256 校验导致删档失败） */
        fun isTruncatedTransfer(writtenBytes: Long, expectedTotalBytes: Long): Boolean =
            expectedTotalBytes > 0L && writtenBytes < expectedTotalBytes

        /** 纯 Kotlin 可单测：校验 SHA-256（仅 builtin 放行；空串与 verify_on_download 占位符严禁静默放行，其余严格比对 64 位十六进制摘要） */
        fun verifySha256(expected: String, actual: String): Boolean {
            val exp = expected.trim().lowercase()
            val act = actual.trim().lowercase()
            val isValidHex64 = act.length == 64 && act.all { it in '0'..'9' || it in 'a'..'f' }
            if (!isValidHex64) return false
            if (exp == "builtin") return true
            if (exp.isEmpty() || exp == "verify_on_download") return false
            val expValidHex64 = exp.length == 64 && exp.all { it in '0'..'9' || it in 'a'..'f' }
            return expValidHex64 && exp == act
        }
    }
}
