package com.bx.xiutanmu.core.resolver

import android.content.Context
import android.webkit.CookieManager
import com.bx.xiutanmu.core.diagnostics.DiagnosticsLog
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.util.UUID

/** 单条视频 yt-dlp 解析结果 */
data class YtDlpDirectMedia(
    val title: String,
    val directUrl: String,
    val mimeType: String,
    val isAudio: Boolean,
    val coverUrl: String?,
    val subtitleLangs: List<String> = emptyList(),
    val subtitleTrackUrl: String? = null,
)

/** yt-dlp + ffmpeg 本地合并产出的真实媒体文件 */
data class YtDlpDownloadedFile(
    val file: File,
    val title: String,
    val mimeType: String,
    val isAudio: Boolean,
    val coverUrl: String?,
)

/**
 * Full 版通道 A：基于 youtubedl-android（yt-dlp + ffmpeg，GPL-3.0）。
 * 列表采用 `--flat-playlist -J` 读取完整 JSON，补齐真实标题、封面与时长。
 */
object YtDlpBridge {

    @Volatile
    private var initialized = false

    @Synchronized
    private fun ensureInit(context: Context) {
        if (initialized) return
        YoutubeDL.getInstance().init(context.applicationContext)
        runCatching { FFmpeg.getInstance().init(context.applicationContext) }
        initialized = true
    }

    fun fetchPlaylistMetadata(
        context: Context,
        url: String,
        start: Int = 1,
        end: Int = 25,
    ): Result<List<AuthorWorkItem>> = runCatching {
        ensureInit(context)
        withTempCookiesFile(context, url) { cookieFile ->
            val req = YoutubeDLRequest(url).apply {
                addOption("--flat-playlist")
                addOption("-J")
                addOption("--no-warnings")
                addOption("--playlist-start", start)
                addOption("--playlist-end", end)
                if (cookieFile != null) addOption("--cookies", cookieFile.absolutePath)
            }
            val resp = YoutubeDL.getInstance().execute(req, null)
            val out = resp.out.orEmpty().trim()
            val parsed = parseFlatJson(out)
            if (parsed.isEmpty()) {
                val stderrLine = resp.err.orEmpty()
                    .lineSequence()
                    .map { it.trim() }
                    .filter { it.isNotEmpty() }
                    .lastOrNull { it.contains("ERROR", true) || it.contains("HTTP", true) }
                    ?: resp.err.orEmpty().trim().take(200)
                if (stderrLine.isNotEmpty()) throw IllegalStateException(stderrLine)
            }
            parsed
        }
    }.recoverCatching { e ->
        val root = generateSequence(e) { it.cause }.last()
        val rawMsg = (root.message ?: e.message)?.trim().orEmpty()
        val keyLine = rawMsg.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .lastOrNull { it.contains("ERROR", true) || it.contains("HTTP", true) || it.contains("Unsupported", true) }
            ?: rawMsg.take(220)
        val fullDetail = if (keyLine.isNotEmpty()) "${root.javaClass.simpleName}: $keyLine"
        else "${e.javaClass.simpleName} -> ${root.javaClass.name}"
        DiagnosticsLog.recordRuntimeError("yt-dlp", url, fullDetail)
        android.util.Log.e("SiftkeepYtDlp", "yt-dlp failed: $fullDetail", e)
        throw IllegalStateException(fullDetail, e)
    }

    /**
     * 使用 yt-dlp + 内置 ffmpeg 下载并合并网页视频（如 B 站 DASH 音画分离、YouTube、抖音等）到本地兼容文件。
     * 优先选择 H.264/avc1 + m4a 确保 Android 原生硬解可播；同时输出真实标题与封面 URL。
     */
    fun downloadMediaToFile(
        context: Context,
        url: String,
        workDir: File,
        audioOnly: Boolean = false,
        userAgent: String? = null,
    ): Result<YtDlpDownloadedFile> = runCatching {
        ensureInit(context)
        workDir.mkdirs()
        val referer = when {
            url.contains("douyin.com", true) -> "https://www.douyin.com/"
            else -> runCatching {
                val u = URI(url)
                "${u.scheme ?: "https"}://${u.host}/"
            }.getOrDefault(url)
        }
        val effectiveUa = userAgent?.takeIf { it.isNotBlank() } ?: DESKTOP_UA
        withTempCookiesFile(context, url) { cookieFile ->
            val req = YoutubeDLRequest(url).apply {
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("--write-info-json")
                addOption("--user-agent", effectiveUa)
                addOption("--add-header", "Referer:$referer")
                addOption("-o", File(workDir, "media.%(ext)s").absolutePath)
                if (audioOnly) {
                    addOption("-f", "bestaudio[ext=m4a]/bestaudio")
                } else {
                    addOption(
                        "-f",
                        "bestvideo[vcodec^=avc1]+bestaudio[ext=m4a]/bestvideo[ext=mp4]+bestaudio[ext=m4a]/best[ext=mp4]/best",
                    )
                    addOption("--merge-output-format", "mp4")
                }
                if (cookieFile != null) addOption("--cookies", cookieFile.absolutePath)
            }
            YoutubeDL.getInstance().execute(req, null)

            // 读取 info.json 提取真实标题与封面
            val infoFile = workDir.listFiles()?.firstOrNull { it.name.endsWith(".info.json") }
            val infoObj = infoFile?.let { runCatching { JSONObject(it.readText(Charsets.UTF_8)) }.getOrNull() }
            val title = infoObj?.optString("title")?.takeIf { it.isNotBlank() } ?: "video"
            val coverUrl = infoObj?.optString("thumbnail")?.takeIf { it.startsWith("http") }
                ?: infoObj?.optJSONArray("thumbnails")?.let { arr ->
                    if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url") else null
                }?.takeIf { it.startsWith("http") }

            val mediaFile = workDir.listFiles()
                ?.filter {
                    it.isFile && !it.name.endsWith(".info.json") && !it.name.endsWith(".part") && it.length() > 0L
                }
                ?.maxByOrNull { it.length() }
                ?: throw IllegalStateException("yt-dlp 未生成有效媒体文件")

            val ext = mediaFile.extension.lowercase()
            val mime = when {
                audioOnly || ext == "m4a" -> "audio/mp4"
                ext == "mp3" -> "audio/mpeg"
                ext == "webm" -> if (audioOnly) "audio/webm" else "video/webm"
                else -> "video/mp4"
            }
            YtDlpDownloadedFile(
                file = mediaFile,
                title = title,
                mimeType = mime,
                isAudio = audioOnly || mime.startsWith("audio/"),
                coverUrl = coverUrl,
            )
        }
    }.onFailure { e ->
        DiagnosticsLog.recordRuntimeError("yt-dlp", url, e.message ?: e.javaClass.simpleName)
    }

    private const val DESKTOP_UA =
        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Safari/537.36"

    /** 解析单条 YouTube / B站 等公开视频直链（可选纯音频）；自动注入当前站点 WebView Cookie（用完即删） */
    fun resolveDirectMedia(
        context: Context,
        url: String,
        audioOnly: Boolean = false,
    ): Result<YtDlpDirectMedia> = runCatching {
        ensureInit(context)
        withTempCookiesFile(context, url) { cookieFile ->
            val req = YoutubeDLRequest(url).apply {
                addOption("-J")
                addOption("--no-playlist")
                addOption("--no-warnings")
                addOption("-f", if (audioOnly) "bestaudio[ext=m4a]/bestaudio" else "best[ext=mp4]/best")
                if (cookieFile != null) addOption("--cookies", cookieFile.absolutePath)
            }
            val resp = YoutubeDL.getInstance().execute(req, null)
            val obj = JSONObject(resp.out.orEmpty().trim())
            val directUrl = obj.optString("url").takeIf { it.startsWith("http") }
                ?: throw IllegalStateException("未解析出可下载直链")
            val title = obj.optString("title").ifBlank { "video" }
            val thumb = obj.optString("thumbnail").takeIf { it.startsWith("http") }
            val (subLangs, subUrl) = extractSubtitleInfo(obj)
            YtDlpDirectMedia(
                title = title,
                directUrl = directUrl,
                mimeType = if (audioOnly) "audio/mp4" else "video/mp4",
                isAudio = audioOnly,
                coverUrl = thumb,
                subtitleLangs = subLangs,
                subtitleTrackUrl = subUrl,
            )
        }
    }

    /** 从 yt-dlp `-J` 输出中提取公开字幕轨语言列表及最佳 VTT/SRT 字幕 URL（严禁碰 DRM/VIP） */
    private fun extractSubtitleInfo(obj: JSONObject): Pair<List<String>, String?> {
        val langs = LinkedHashSet<String>()
        var bestUrl: String? = null
        val preferred = listOf("zh-Hans", "zh-CN", "zh", "ai-zh", "en", "en-US")
        val containers = listOfNotNull(obj.optJSONObject("subtitles"), obj.optJSONObject("automatic_captions"))
        for (c in containers) {
            val keys = c.keys()
            while (keys.hasNext()) {
                val lang = keys.next()
                langs.add(lang)
            }
        }
        val orderedLangs = preferred.filter { it in langs } + langs.filterNot { it in preferred }
        outer@ for (lang in orderedLangs) {
            for (c in containers) {
                val arr = c.optJSONArray(lang) ?: continue
                for (i in 0 until arr.length()) {
                    val item = arr.optJSONObject(i) ?: continue
                    val ext = item.optString("ext").lowercase()
                    val u = item.optString("url")
                    if (u.startsWith("http") && (ext == "vtt" || ext == "srt" || ext == "json3")) {
                        bestUrl = u
                        break@outer
                    }
                }
            }
        }
        return langs.take(8) to bestUrl
    }

    /**
     * 将当前 WebView 对应站点的 Cookie 写入应用私有临时 Netscape Cookie 文件，
     * 供 yt-dlp `--cookies` 使用，执行完成后在 finally 中立即删除，严禁写入日志。
     */
    private inline fun <T> withTempCookiesFile(context: Context, url: String, block: (File?) -> T): T {
        val tempFile = createNetscapeCookieTempFile(context, url)
        return try {
            block(tempFile)
        } finally {
            runCatching { tempFile?.delete() }
        }
    }

    private fun createNetscapeCookieTempFile(context: Context, url: String): File? = runCatching {
        val host = URI(url).host?.lowercase()?.trim().orEmpty()
        if (host.isEmpty()) return null
        val cm = CookieManager.getInstance()
        val lookupUrls = buildList {
            add(url)
            add("https://$host/")
            if (host.endsWith("douyin.com")) {
                add("https://www.douyin.com/")
                add("https://douyin.com/")
                add("https://www.iesdouyin.com/")
            } else if (host.endsWith("bilibili.com")) {
                add("https://www.bilibili.com/")
                add("https://space.bilibili.com/")
            }
        }
        val merged = LinkedHashMap<String, String>()
        lookupUrls.forEach { u ->
            cm.getCookie(u)?.split(';')?.forEach { pair ->
                val idx = pair.indexOf('=')
                if (idx > 0) {
                    val name = pair.substring(0, idx).trim()
                    val value = pair.substring(idx + 1).trim()
                    if (name.isNotEmpty() && !name.contains('\t') && !value.contains('\n')) {
                        merged[name] = value
                    }
                }
            }
        }
        if (merged.isEmpty()) return null
        val domain = when {
            host.endsWith("bilibili.com") -> ".bilibili.com"
            host.endsWith("douyin.com") -> ".douyin.com"
            host.endsWith("youtube.com") -> ".youtube.com"
            else -> ".$host"
        }
        val sb = StringBuilder("# Netscape HTTP Cookie File\n")
        merged.forEach { (name, value) ->
            sb.append(domain).append("\tTRUE\t/\tTRUE\t0\t").append(name).append('\t').append(value).append('\n')
            if (domain == ".douyin.com") {
                sb.append("www.douyin.com").append("\tFALSE\t/\tTRUE\t0\t").append(name).append('\t').append(value).append('\n')
            }
        }
        File(context.cacheDir, "ytdlp_ck_${UUID.randomUUID()}.txt").apply {
            writeText(sb.toString(), Charsets.UTF_8)
        }
    }.getOrNull()

    /** 兼容 `-J` 单对象（含 `entries` 数组）与 `--dump-json` 多行 JSON */
    fun parseFlatJson(raw: String): List<AuthorWorkItem> {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return emptyList()
        if (trimmed.startsWith("{") && trimmed.endsWith("}")) {
            val single = runCatching { JSONObject(trimmed) }.getOrNull()
            val entries = single?.optJSONArray("entries")
            if (entries != null) {
                val list = mutableListOf<AuthorWorkItem>()
                for (i in 0 until entries.length()) {
                    entries.optJSONObject(i)?.let { parseEntry(it, i) }?.let { list += it }
                }
                if (list.isNotEmpty()) return list
            } else if (single != null) {
                parseEntry(single, 0)?.let { return listOf(it) }
            }
        }
        val items = mutableListOf<AuthorWorkItem>()
        trimmed.lineSequence().forEachIndexed { idx, line ->
            val l = line.trim()
            if (l.startsWith("{")) {
                runCatching { parseEntry(JSONObject(l), idx) }.getOrNull()?.let { items += it }
            }
        }
        return items
    }

    private fun parseEntry(obj: JSONObject, idx: Int): AuthorWorkItem? {
        val itemUrl = obj.optString("webpage_url").ifBlank { obj.optString("url") }.trim()
        if (itemUrl.isBlank()) return null
        val id = obj.optString("id").ifBlank { "${idx + 1}" }
        val finalUrl = when {
            itemUrl.startsWith("http") -> itemUrl
            id.startsWith("BV") -> "https://www.bilibili.com/video/$id"
            else -> "https://www.youtube.com/watch?v=$itemUrl"
        }
        val title = obj.optString("title").ifBlank { id }
        val thumb = obj.optString("thumbnail").takeIf { it.startsWith("http") }
            ?: obj.optJSONArray("thumbnails")?.let { arr ->
                if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url") else null
            }
        val dur = obj.optDouble("duration", -1.0).takeIf { it > 0 }?.toLong()
        return AuthorWorkItem(id = id, title = title, url = finalUrl, coverUrl = thumb, durationSec = dur)
    }
}
