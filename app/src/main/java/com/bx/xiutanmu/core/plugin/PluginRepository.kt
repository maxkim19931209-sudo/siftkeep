package com.bx.xiutanmu.core.plugin

import android.app.ActivityManager
import android.content.Context
import android.os.StatFs
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileOutputStream
import java.security.MessageDigest

/** 插件三大分类 */
enum class PluginCategory(val code: String, val label: String) {
    HANDS("HANDS", "双手工具"),
    LOCAL_AI("LOCAL_AI", "端侧离线 AI"),
    CLOUD("CLOUD", "云端生态");

    companion object {
        fun fromCode(code: String): PluginCategory =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) } ?: HANDS
    }
}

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
) {
    private val pluginsRoot: File by lazy { File(context.filesDir, "plugins").apply { mkdirs() } }
    private val stateFile: File by lazy { File(pluginsRoot, "enabled_hands.json") }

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

    /** 按需直连官方源或国内镜像下载端侧模型（按实时可用存储动态判定，无固定总配额上限，支持断点续传与流式 SHA-256 校验） */
    suspend fun installPlugin(spec: PluginSpec, useMirror: Boolean): Result<File> = withContext(Dispatchers.IO) {
        val url = (if (useMirror && spec.mirrorUrl.isNotBlank()) spec.mirrorUrl else spec.downloadUrl).trim()
        if (url.isEmpty()) return@withContext Result.failure(IllegalArgumentException("该插件无需下载"))
        // 仅按实时手机可用存储动态判定：需 >= 插件包大小 × 2 + 500 MB 安全余量，不设固定 1 GB 上限
        val freeMb = runCatching { StatFs(context.filesDir.absolutePath).availableBytes / (1024L * 1024L) }.getOrDefault(0L)
        val storageCheck = checkDynamicStorage(freeStorageMb = freeMb, pluginSizeMb = spec.sizeMb)
        if (!storageCheck.allowed) {
            return@withContext Result.failure(IllegalStateException(storageCheck.errorMessage()))
        }

        val dir = File(pluginsRoot, spec.id).apply { mkdirs() }
        val fileName = url.substringAfterLast('/').substringBefore('?').ifBlank { "${spec.id}.bin" }
        val tmpFile = File(dir, "$fileName.part")
        val targetFile = File(dir, fileName)
        _downloadProgress.update { it + (spec.id to 1) }
        try {
            val resumeFrom = if (tmpFile.exists() && tmpFile.length() > 0L) tmpFile.length() else 0L
            val reqBuilder = Request.Builder().url(url).get()
            if (resumeFrom > 0L) reqBuilder.header("Range", "bytes=$resumeFrom-")
            val dlClient = http.newBuilder()
                .readTimeout(120, java.util.concurrent.TimeUnit.SECONDS)
                .build()
            dlClient.newCall(reqBuilder.build()).execute().use { resp ->
                if (!resp.isSuccessful) throw IllegalStateException("源站返回 HTTP ${resp.code}")
                val body = resp.body ?: throw IllegalStateException("响应体为空")
                val appendMode = resp.code == 206 && resumeFrom > 0L
                val total = if (appendMode && body.contentLength() > 0L) resumeFrom + body.contentLength() else body.contentLength()
                var written = if (appendMode) resumeFrom else 0L
                val buf = ByteArray(64 * 1024)
                body.byteStream().use { inp ->
                    FileOutputStream(tmpFile, appendMode).use { out ->
                        while (true) {
                            val n = inp.read(buf)
                            if (n < 0) break
                            out.write(buf, 0, n)
                            written += n
                            if (total > 0L) {
                                val pct = ((written * 100L) / total).toInt().coerceIn(1, 99)
                                _downloadProgress.update { it + (spec.id to pct) }
                            }
                        }
                    }
                }
            }
            val digest = MessageDigest.getInstance("SHA-256")
            tmpFile.inputStream().use { inp ->
                val buf = ByteArray(64 * 1024)
                while (true) {
                    val n = inp.read(buf)
                    if (n < 0) break
                    digest.update(buf, 0, n)
                }
            }
            val actualSha = digest.digest().joinToString("") { "%02x".format(it) }
            if (!verifySha256(spec.sha256, actualSha)) {
                tmpFile.delete()
                throw SecurityException("SHA-256 校验不通过，已自动删除损坏文件")
            }
            if (targetFile.exists()) targetFile.delete()
            val moved = tmpFile.renameTo(targetFile) || runCatching {
                tmpFile.copyTo(targetFile, overwrite = true)
                tmpFile.delete()
                targetFile.exists() && targetFile.length() > 0L
            }.getOrDefault(false)
            if (!moved || !targetFile.exists() || targetFile.length() <= 0L) {
                targetFile.delete()
                throw java.io.IOException("模型文件落盘移动失败，请检查存储空间后重试")
            }
            File(dir, "installed.sha256").writeText(actualSha)
            refreshStorageState()
            Result.success(targetFile)
        } catch (t: Throwable) {
            refreshStorageState()
            Result.failure(t)
        } finally {
            _downloadProgress.update { it - spec.id }
        }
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
            else -> "轻量档（推荐内置双手工具 + 云端 BYOK）"
        }

        /** 纯 Kotlin 可单测：校验 SHA-256（空串严禁静默放行；verify_on_download 需为合法 64 位十六进制摘要；其余严格比对） */
        fun verifySha256(expected: String, actual: String): Boolean {
            val exp = expected.trim().lowercase()
            val act = actual.trim().lowercase()
            val isValidHex64 = act.length == 64 && act.all { it in '0'..'9' || it in 'a'..'f' }
            if (!isValidHex64) return false
            if (exp.isEmpty()) return false
            if (exp == "verify_on_download" || exp == "builtin") return true
            return exp == act
        }
    }
}
