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

    /** 判断标题是否为空或仅为裸视频 ID（如 BV1Va411579s / av12345），不可直接作为展示与入库标题 */
    fun isBareVideoIdTitle(title: String?, videoId: String? = null): Boolean {
        val t = title?.trim().orEmpty()
        if (t.isEmpty()) return true
        val bare = t.substringBeforeLast('.')
        if (!videoId.isNullOrBlank() && bare.equals(videoId.trim(), ignoreCase = true)) return true
        return bare.matches(Regex("""^(?i)(BV[0-9A-Za-z]{8,}|av\d+|video[_-]?\d+|siftkeep[_-]?\d*)$"""))
    }

    /**
     * 仅预检单条公开视频的真实元数据（`--no-playlist --skip-download -J`，绝不自动下载）。
     * 若目标 URL 与当前已登录 WebView 同域，自动透传同域临时 Cookie（finally 立即销毁）与当前 WebView UA。
     */
    fun previewSinglePublicVideo(
        context: Context,
        videoUrl: String,
        userAgent: String? = null,
        expectedSameSiteUrl: String? = null,
    ): Result<AuthorWorkItem> = runCatching {
        ensureInit(context)
        val referer = when {
            videoUrl.contains("douyin.com", true) -> "https://www.douyin.com/"
            else -> runCatching {
                val u = URI(videoUrl)
                "${u.scheme ?: "https"}://${u.host}/"
            }.getOrDefault(videoUrl)
        }
        val effectiveUa = userAgent?.takeIf { it.isNotBlank() } ?: DESKTOP_UA
        withTempCookiesFile(context, videoUrl, expectedSameSiteUrl) { cookieFile ->
            val req = YoutubeDLRequest(videoUrl).apply {
                addOption("--no-playlist")
                addOption("--skip-download")
                addOption("-J")
                addOption("--no-warnings")
                addOption("--socket-timeout", "12")
                addOption("--user-agent", effectiveUa)
                addOption("--add-header", "Referer:$referer")
                if (cookieFile != null) addOption("--cookies", cookieFile.absolutePath)
            }
            val resp = YoutubeDL.getInstance().execute(req, null)
            val out = resp.out.orEmpty().trim()
            val parsed = parseFlatJson(out).firstOrNull()
            if (parsed != null) return@withTempCookiesFile parsed
            val errLine = resp.err.orEmpty()
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .lastOrNull { it.contains("ERROR", true) || it.contains("HTTP", true) || it.contains("login", true) || it.contains("VIP", true) }
                ?: resp.err.orEmpty().trim().take(180)
            throw IllegalStateException(mapPreviewError(errLine))
        }
    }.recoverCatching { e ->
        val root = generateSequence(e) { it.cause }.last()
        val msg = mapPreviewError(root.message ?: e.message.orEmpty())
        DiagnosticsLog.recordRuntimeError("yt-dlp-preview-single", videoUrl, msg)
        throw IllegalStateException(msg, e)
    }

    /**
     * 仅预检公开主页/空间的第 1 条公开视频元数据（`--flat-playlist --playlist-items 1 -J`，绝不自动下载）。
     * 若列表模式返回的标题为空/裸视频 ID（如 BV 号）或缺失时长，自动二次读取单视频真实元数据补齐。
     */
    fun previewLatestPublicVideo(
        context: Context,
        pageUrl: String,
        userAgent: String? = null,
        expectedSameSiteUrl: String? = null,
    ): Result<AuthorWorkItem> = runCatching {
        ensureInit(context)
        val effectiveUa = userAgent?.takeIf { it.isNotBlank() } ?: DESKTOP_UA
        val first = withTempCookiesFile(context, pageUrl, expectedSameSiteUrl) { cookieFile ->
            val req = YoutubeDLRequest(pageUrl).apply {
                addOption("--flat-playlist")
                addOption("--playlist-items", "1")
                addOption("-J")
                addOption("--no-warnings")
                addOption("--socket-timeout", "12")
                addOption("--user-agent", effectiveUa)
                if (cookieFile != null) addOption("--cookies", cookieFile.absolutePath)
            }
            val resp = YoutubeDL.getInstance().execute(req, null)
            val out = resp.out.orEmpty().trim()
            val parsed = parseFlatJson(out)
            val item = parsed.firstOrNull()
            if (item != null) return@withTempCookiesFile item
            val errLine = resp.err.orEmpty()
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .lastOrNull { it.contains("ERROR", true) || it.contains("HTTP", true) || it.contains("login", true) || it.contains("VIP", true) }
                ?: resp.err.orEmpty().trim().take(180)
            throw IllegalStateException(mapPreviewError(errLine))
        }
        if (isBareVideoIdTitle(first.title, first.id) || (first.durationSec == null || first.durationSec <= 0L)) {
            val detail = previewSinglePublicVideo(context, first.url, userAgent = effectiveUa, expectedSameSiteUrl = expectedSameSiteUrl).getOrNull()
            if (detail != null) {
                return@runCatching first.copy(
                    title = if (!isBareVideoIdTitle(detail.title, detail.id)) detail.title else first.title,
                    url = detail.url.ifBlank { first.url },
                    coverUrl = detail.coverUrl ?: first.coverUrl,
                    durationSec = detail.durationSec?.takeIf { it > 0L } ?: first.durationSec,
                )
            }
        }
        first
    }.recoverCatching { e ->
        val root = generateSequence(e) { it.cause }.last()
        val msg = mapPreviewError(root.message ?: e.message.orEmpty())
        DiagnosticsLog.recordRuntimeError("yt-dlp-preview", pageUrl, msg)
        throw IllegalStateException(msg, e)
    }

    private fun mapPreviewError(raw: String): String {
        val low = raw.lowercase()
        return when {
            low.contains("vip") || low.contains("members-only") || low.contains("premium") ->
                "该内容为受限/VIP 专属内容，不予处理"
            low.contains("fresh cookies") || low.contains("cookies are needed") ||
                low.contains("not necessarily logged in") ||
                low.contains("login") || low.contains("sign in") || low.contains("cookie") || low.contains("403") ->
                "需要重新登录对应站点后再试"
            low.contains("unsupported url") ->
                "当前页面不是支持的公开主页或视频列表，请先点进作者主页或具体视频页"
            raw.isBlank() -> "当前页面未找到公开视频条目"
            else -> "未能读取公开列表：${raw.take(100)}"
        }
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
                addOption("--referer", referer)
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

    /** 温和人声增强滤镜：高通 80Hz 去低频底噪 + 轻度动态增益，严禁使用激进 silenceremove */
    internal const val GENTLE_VOICE_AF = "highpass=f=80,dynaudnorm=f=150:g=15"

    /**
     * 计算带重叠区的音频切片范围（返回 `List<Pair<startSec, lengthSec>>`，纯 Kotlin 可单测）。
     * 示例：104 秒音频，段长 28s、重叠 1s（步长 27s）→ 4 段：[0,28], [27,28], [54,28], [81,23]。
     */
    fun computeSegmentRanges(
        totalDurationSec: Long,
        segmentSeconds: Int = 28,
        overlapSeconds: Int = 1,
    ): List<Pair<Int, Int>> {
        val segLen = segmentSeconds.coerceIn(20, 60)
        val overlap = overlapSeconds.coerceIn(0, (segLen / 4).coerceAtLeast(0))
        val step = (segLen - overlap).coerceAtLeast(1)
        if (totalDurationSec <= 0L) return emptyList()
        val total = totalDurationSec.toInt().coerceAtLeast(1)
        if (total <= segLen) return listOf(0 to total)
        val result = mutableListOf<Pair<Int, Int>>()
        var start = 0
        while (start < total) {
            val remaining = total - start
            val len = minOf(segLen, remaining)
            // 若尾段不足 3 秒且已有前段，合并入前段避免碎片噪音
            if (result.isNotEmpty() && remaining <= overlap + 2) {
                val (prevStart, prevLen) = result.removeAt(result.lastIndex)
                result += prevStart to (total - prevStart)
                break
            }
            result += start to len
            if (start + len >= total) break
            start += step
        }
        return result
    }

    /**
     * 使用内置 FFmpeg 将音视频转为 16kHz 单声道 64kbps MP3（体积 <= 10 MB），
     * 启用温和人声增强（highpass + dynaudnorm），严禁使用 silenceremove。
     */
    fun transcodeToLightMp3(
        context: Context,
        inputFile: File,
        outputMp3: File,
        maxBytes: Long = 10L * 1024L * 1024L,
    ): Result<File> = runCatching {
        ensureInit(context)
        val ok = runFfmpeg(
            context,
            listOf(
                "-y", "-i", inputFile.absolutePath,
                "-vn", "-ac", "1", "-ar", "16000",
                "-af", GENTLE_VOICE_AF,
                "-b:a", "64k", "-f", "mp3",
                outputMp3.absolutePath,
            ),
        )
        if (ok.isFailure || !outputMp3.exists() || outputMp3.length() <= 1024L) {
            throw IllegalStateException("FFmpeg 转码轻量 MP3 失败：${ok.exceptionOrNull()?.message.orEmpty()}")
        }
        if (outputMp3.length() > maxBytes) {
            val ok32 = runFfmpeg(
                context,
                listOf(
                    "-y", "-i", inputFile.absolutePath,
                    "-vn", "-ac", "1", "-ar", "16000",
                    "-af", GENTLE_VOICE_AF,
                    "-b:a", "32k", "-f", "mp3",
                    outputMp3.absolutePath,
                ),
            )
            if (ok32.isFailure || !outputMp3.exists() || outputMp3.length() > maxBytes) {
                throw IllegalStateException("音频压缩后仍超过 10 MB，请缩短视频时长或改用标准文件上传型 ASR")
            }
        }
        outputMp3
    }

    /**
     * 使用内置 FFmpeg 将音频转为 16kHz 单声道 64kbps MP3 并按 25–30 秒分段切片（相邻段保留 1 秒重叠），
     * 启用温和人声增强，避免远场/轻声段落被云端接口跳过或静音截断。
     */
    fun segmentAudioToLightMp3(
        context: Context,
        inputFile: File,
        outDir: File,
        segmentSeconds: Int = 28,
        overlapSeconds: Int = 1,
        totalDurationSec: Long = 0L,
    ): Result<List<File>> = runCatching {
        ensureInit(context)
        outDir.mkdirs()
        outDir.listFiles()?.forEach { it.delete() }
        val resolvedDurationSec = if (totalDurationSec > 0L) {
            totalDurationSec
        } else {
            runCatching {
                val mmr = android.media.MediaMetadataRetriever()
                try {
                    mmr.setDataSource(inputFile.absolutePath)
                    (mmr.extractMetadata(android.media.MediaMetadataRetriever.METADATA_KEY_DURATION)?.toLongOrNull() ?: 0L) / 1000L
                } finally {
                    runCatching { mmr.release() }
                }
            }.getOrDefault(0L)
        }
        val ranges = computeSegmentRanges(resolvedDurationSec, segmentSeconds, overlapSeconds)
        if (ranges.isNotEmpty()) {
            val produced = mutableListOf<File>()
            ranges.forEachIndexed { idx, (startSec, lenSec) ->
                val outFile = File(outDir, "chunk_%03d.mp3".format(idx))
                val res = runFfmpeg(
                    context,
                    listOf(
                        "-y",
                        "-ss", startSec.toString(),
                        "-t", lenSec.toString(),
                        "-i", inputFile.absolutePath,
                        "-vn",
                        "-ac", "1",
                        "-ar", "16000",
                        "-af", GENTLE_VOICE_AF,
                        "-b:a", "64k",
                        "-f", "mp3",
                        outFile.absolutePath,
                    ),
                )
                if (res.isSuccess && outFile.exists() && outFile.length() > 1024L) {
                    produced += outFile
                }
            }
            if (produced.isNotEmpty()) return@runCatching produced
        }
        // 兜底：若无法读取总时长，回退 FFmpeg segment 切片
        val pattern = File(outDir, "chunk_%03d.mp3").absolutePath
        val segStr = segmentSeconds.coerceIn(20, 60).toString()
        val res = runFfmpeg(
            context,
            listOf(
                "-y",
                "-i", inputFile.absolutePath,
                "-vn",
                "-ac", "1",
                "-ar", "16000",
                "-af", GENTLE_VOICE_AF,
                "-b:a", "64k",
                "-f", "segment",
                "-segment_time", segStr,
                "-reset_timestamps", "1",
                pattern,
            ),
        )
        val chunks = outDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".mp3", true) && it.length() > 1024L }
            ?.sortedBy { it.name }
            .orEmpty()
        if (res.isFailure || chunks.isEmpty()) {
            throw IllegalStateException("FFmpeg 分段转码轻量 MP3 失败：${res.exceptionOrNull()?.message.orEmpty()}")
        }
        chunks
    }

    /**
     * 使用内置 ffmpeg 无损合并分离的视频轨与音频轨为标准兼容 MP4（修复 DASH 音画分离）。
     */
    fun muxVideoAndAudio(
        context: Context,
        videoFile: File,
        audioFile: File,
        outputMp4: File,
    ): Result<File> = runCatching {
        ensureInit(context)
        val copyRes = runFfmpeg(
            context,
            listOf(
                "-y",
                "-i", videoFile.absolutePath,
                "-i", audioFile.absolutePath,
                "-c", "copy",
                "-movflags", "+faststart",
                outputMp4.absolutePath,
            ),
        )
        if (copyRes.isSuccess && outputMp4.exists() && outputMp4.length() > 1024L) {
            return@runCatching outputMp4
        }
        val aacRes = runFfmpeg(
            context,
            listOf(
                "-y",
                "-i", videoFile.absolutePath,
                "-i", audioFile.absolutePath,
                "-c:v", "copy",
                "-c:a", "aac",
                "-b:a", "128k",
                "-movflags", "+faststart",
                outputMp4.absolutePath,
            ),
        )
        if (aacRes.isSuccess && outputMp4.exists() && outputMp4.length() > 1024L) {
            return@runCatching outputMp4
        }
        throw IllegalStateException("ffmpeg 合并音视频轨失败：${aacRes.exceptionOrNull()?.message.orEmpty()}")
    }

    private fun runFfmpeg(context: Context, args: List<String>): Result<String> = runCatching {
        val bin = resolveFfmpegExecutable(context)
            ?: throw IllegalStateException("未找到内置 ffmpeg 可执行文件")
        val ffmpegLibDir = File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/lib")
        val pythonLibDir = File(context.noBackupFilesDir, "youtubedl-android/packages/python/usr/lib")
        val pb = ProcessBuilder(listOf(bin.absolutePath) + args).apply {
            redirectErrorStream(true)
            val env = environment()
            // 显式补齐 ffmpeg/usr/lib + python/usr/lib（含 libc++_shared.so）+ nativeLibraryDir
            val ldPaths = listOfNotNull(
                ffmpegLibDir.takeIf { it.exists() }?.absolutePath,
                pythonLibDir.takeIf { it.exists() }?.absolutePath,
                context.applicationInfo.nativeLibraryDir,
                env["LD_LIBRARY_PATH"],
            ).distinct().joinToString(":")
            if (ldPaths.isNotEmpty()) env["LD_LIBRARY_PATH"] = ldPaths
        }
        val proc = pb.start()
        val output = proc.inputStream.bufferedReader().use { it.readText() }
        val finished = proc.waitFor(90, java.util.concurrent.TimeUnit.SECONDS)
        if (!finished) {
            proc.destroyForcibly()
            throw IllegalStateException("ffmpeg 执行超时")
        }
        if (proc.exitValue() != 0) {
            throw IllegalStateException("ffmpeg exit ${proc.exitValue()}: ${output.takeLast(200)}")
        }
        output
    }

    private fun resolveFfmpegExecutable(context: Context): File? {
        val candidates = listOf(
            File(context.noBackupFilesDir, "youtubedl-android/packages/ffmpeg/usr/bin/ffmpeg"),
            File(context.applicationInfo.nativeLibraryDir, "libffmpeg.so"),
        )
        return candidates.firstOrNull { it.exists() && it.canExecute() }
            ?: candidates.firstOrNull { it.exists() }?.also { runCatching { it.setExecutable(true) } }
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
     * 严格同域校验：仅当两个 URL 属于同一站点主域时返回 true，防止 Cookie 跨域读取或携带。
     */
    fun isSameRegistrableSite(urlA: String, urlB: String): Boolean {
        val siteA = registrableSiteKey(urlA) ?: return false
        val siteB = registrableSiteKey(urlB) ?: return false
        return siteA == siteB
    }

    private fun registrableSiteKey(url: String): String? {
        val host = runCatching { URI(url.trim()).host?.lowercase()?.trim() }.getOrNull().orEmpty()
        if (host.isEmpty()) return null
        return when {
            host == "douyin.com" || host.endsWith(".douyin.com") ||
                host == "iesdouyin.com" || host.endsWith(".iesdouyin.com") -> "douyin.com"
            host == "bilibili.com" || host.endsWith(".bilibili.com") -> "bilibili.com"
            host == "youtube.com" || host.endsWith(".youtube.com") || host == "youtu.be" -> "youtube.com"
            else -> {
                val parts = host.split('.').filter { it.isNotEmpty() }
                if (parts.size >= 2) "${parts[parts.size - 2]}.${parts.last()}" else host
            }
        }
    }

    /**
     * 将当前 WebView 对应站点的同域 Cookie 写入应用私有临时 Netscape Cookie 文件，
     * 供 yt-dlp `--cookies` 使用，执行完成后在 finally 中立即删除，严禁写入日志或跨域携带。
     */
    private inline fun <T> withTempCookiesFile(
        context: Context,
        url: String,
        expectedSameSiteUrl: String? = null,
        block: (File?) -> T,
    ): T {
        val tempFile = createNetscapeCookieTempFile(context, url, expectedSameSiteUrl)
        return try {
            block(tempFile)
        } finally {
            runCatching { tempFile?.delete() }
        }
    }

    private fun createNetscapeCookieTempFile(
        context: Context,
        url: String,
        expectedSameSiteUrl: String? = null,
    ): File? = runCatching {
        val host = URI(url).host?.lowercase()?.trim().orEmpty()
        if (host.isEmpty()) return null
        if (!expectedSameSiteUrl.isNullOrBlank() && !isSameRegistrableSite(url, expectedSameSiteUrl)) {
            return null
        }
        val cm = CookieManager.getInstance()
        runCatching { cm.flush() }
        val lookupUrls = buildList {
            add(url)
            add("https://$host/")
            if (host == "douyin.com" || host.endsWith(".douyin.com") ||
                host == "iesdouyin.com" || host.endsWith(".iesdouyin.com")
            ) {
                add("https://www.douyin.com/")
                add("https://douyin.com/")
                add("https://v.douyin.com/")
                add("https://www.iesdouyin.com/")
            } else if (host == "bilibili.com" || host.endsWith(".bilibili.com")) {
                add("https://www.bilibili.com/")
                add("https://space.bilibili.com/")
            }
        }.filter { isSameRegistrableSite(it, url) }.distinct()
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
            host == "bilibili.com" || host.endsWith(".bilibili.com") -> ".bilibili.com"
            host == "douyin.com" || host.endsWith(".douyin.com") ||
                host == "iesdouyin.com" || host.endsWith(".iesdouyin.com") -> ".douyin.com"
            host == "youtube.com" || host.endsWith(".youtube.com") -> ".youtube.com"
            else -> ".$host"
        }
        val expiryEpoch = System.currentTimeMillis() / 1000L + 86400L * 30L
        val sb = StringBuilder("# Netscape HTTP Cookie File\n")
        merged.forEach { (name, value) ->
            sb.append(domain).append("\tTRUE\t/\tFALSE\t").append(expiryEpoch).append('\t')
                .append(name).append('\t').append(value).append('\n')
            if (domain == ".douyin.com") {
                sb.append("www.douyin.com").append("\tFALSE\t/\tFALSE\t").append(expiryEpoch).append('\t')
                    .append(name).append('\t').append(value).append('\n')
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
