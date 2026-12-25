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

/** 本机硬件自检结果 */
data class HardwareProfile(
    val totalRamGb: Double,
    val effectiveTierGb: Int,
    val freeStorageGb: Double,
    val recommendedTierLabel: String,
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

    private val _downloadProgress = MutableStateFlow<Map<String, Int>>(emptyMap())
    val downloadProgress: StateFlow<Map<String, Int>> = _downloadProgress.asStateFlow()

    suspend fun loadCatalog() = withContext(Dispatchers.IO) {
        val raw = runCatching {
            context.assets.open("plugins.json").bufferedReader(Charsets.UTF_8).use { it.readText() }
        }.getOrDefault("{}")
        _specs.value = parseManifestJson(raw)
        _enabledHands.value = loadEnabledHands()
        _installedIds.value = scanInstalledLocalPlugins()
        _usedPluginBytes.value = computeUsedPluginBytes()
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

    /** 按需直连官方源或国内镜像下载端侧模型（支持 1.0 GB 硬配额校验、断点续传与流式 SHA-256 校验） */
    suspend fun installPlugin(spec: PluginSpec, useMirror: Boolean): Result<File> = withContext(Dispatchers.IO) {
        val url = (if (useMirror && spec.mirrorUrl.isNotBlank()) spec.mirrorUrl else spec.downloadUrl).trim()
        if (url.isEmpty()) return@withContext Result.failure(IllegalArgumentException("该插件无需下载"))
        // 1.0 GB (1024 MB) 硬配额校验
        val usedMb = computeUsedPluginBytes() / (1024L * 1024L)
        if (!canFitQuota(usedMb, spec.sizeMb)) {
            return@withContext Result.failure(
                IllegalStateException("已达 1.0 GB 插件空间上限（已用 ${usedMb} MB），请先卸载不常用插件再下载"),
            )
        }
        val freeMb = runCatching { StatFs(context.filesDir.absolutePath).availableBytes / (1024L * 1024L) }.getOrDefault(2048L)
        if (freeMb < spec.sizeMb + 64L) {
            return@withContext Result.failure(IllegalStateException("设备剩余存储空间不足（需至少 ${spec.sizeMb + 64} MB）"))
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
            tmpFile.renameTo(targetFile)
            File(dir, "installed.sha256").writeText(actualSha)
            _installedIds.value = scanInstalledLocalPlugins()
            _usedPluginBytes.value = computeUsedPluginBytes()
            Result.success(targetFile)
        } catch (t: Throwable) {
            Result.failure(t)
        } finally {
            _downloadProgress.update { it - spec.id }
        }
    }

    /** 一键卸载离线插件并彻底清理私有目录磁盘占用 */
    suspend fun uninstallPlugin(pluginId: String): Boolean = withContext(Dispatchers.IO) {
        val dir = File(pluginsRoot, pluginId)
        val ok = runCatching { dir.deleteRecursively() }.getOrDefault(false)
        _installedIds.value = scanInstalledLocalPlugins()
        _usedPluginBytes.value = computeUsedPluginBytes()
        ok
    }

    private fun computeUsedPluginBytes(): Long =
        pluginsRoot.listFiles()
            ?.filter { it.isDirectory }
            ?.sumOf { dir -> dir.walkTopDown().filter { it.isFile }.sumOf { it.length() } }
            ?: 0L

    private fun loadEnabledHands(): Set<String> {
        if (!stateFile.exists()) return DEFAULT_ENABLED_HANDS
        return runCatching {
            val arr = JSONArray(stateFile.readText())
            buildSet {
                for (i in 0 until arr.length()) add(arr.optString(i))
            }
        }.getOrDefault(DEFAULT_ENABLED_HANDS)
    }

    private fun scanInstalledLocalPlugins(): Set<String> {
        if (!pluginsRoot.exists()) return emptySet()
        return pluginsRoot.listFiles()
            ?.filter { it.isDirectory && File(it, "installed.sha256").exists() }
            ?.map { it.name }
            ?.toSet()
            ?: emptySet()
    }

    companion object {
        const val MAX_PLUGIN_QUOTA_MB = 1024

        fun canFitQuota(usedMb: Long, addMb: Int, quotaMb: Int = MAX_PLUGIN_QUOTA_MB): Boolean =
            usedMb + addMb.coerceAtLeast(0) <= quotaMb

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

        /** 纯 Kotlin 可单测：校验 SHA-256（64 位十六进制严格比对；占位符仅校非空） */
        fun verifySha256(expected: String, actual: String): Boolean {
            val exp = expected.trim().lowercase()
            if (exp.isEmpty() || exp == "verify_on_download" || exp == "builtin") {
                return actual.length == 64
            }
            return exp == actual.trim().lowercase()
        }
    }
}
