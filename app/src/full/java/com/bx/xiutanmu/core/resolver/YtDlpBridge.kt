package com.bx.xiutanmu.core.resolver

import android.content.Context
import com.yausername.ffmpeg.FFmpeg
import com.yausername.youtubedl_android.YoutubeDL
import com.yausername.youtubedl_android.YoutubeDLRequest
import org.json.JSONObject

/**
 * Full 版通道 A：基于 youtubedl-android（yt-dlp + ffmpeg，GPL-3.0）拉取公开作品列表元数据。
 * 仅使用 `--flat-playlist --dump-json` 分页拉取公开列表，不绕过任何付费/DRM/VIP。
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
        val req = YoutubeDLRequest(url).apply {
            addOption("--flat-playlist")
            addOption("--dump-json")
            addOption("--no-warnings")
            addOption("--playlist-start", start)
            addOption("--playlist-end", end)
        }
        val resp = YoutubeDL.getInstance().execute(req, null)
        val out = resp.out.orEmpty()
        val parsed = parseJsonLines(out)
        if (parsed.isEmpty()) {
            val stderrLine = resp.err.orEmpty()
                .lineSequence()
                .map { it.trim() }
                .filter { it.isNotEmpty() }
                .lastOrNull { it.contains("ERROR", true) || it.contains("HTTP", true) }
                ?: resp.err.orEmpty().trim().take(180)
            if (stderrLine.isNotEmpty()) {
                throw IllegalStateException(stderrLine)
            }
        }
        parsed
    }.recoverCatching { e ->
        // 展开完整 cause 链（兼容 ExceptionInInitializerError 等 Error），方便定位真实原因
        val root = generateSequence(e) { it.cause }.last()
        val rawMsg = (root.message ?: e.message)?.trim().orEmpty()
        val keyLine = rawMsg.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() }
            .lastOrNull { it.contains("ERROR", true) || it.contains("HTTP", true) || it.contains("Unsupported", true) }
            ?: rawMsg.take(220)
        val fullDetail = if (keyLine.isNotEmpty()) "${root.javaClass.simpleName}: $keyLine"
        else "${e.javaClass.simpleName} -> ${root.javaClass.name}"
        android.util.Log.e("XiuYtDlp", "yt-dlp failed: $fullDetail", e)
        throw IllegalStateException(fullDetail, e)
    }

    /** 解析 yt-dlp `--flat-playlist --dump-json` 输出的多行 JSON */
    fun parseJsonLines(raw: String): List<AuthorWorkItem> {
        val items = mutableListOf<AuthorWorkItem>()
        raw.lineSequence().forEachIndexed { idx, line ->
            val trimmed = line.trim()
            if (!trimmed.startsWith("{")) return@forEachIndexed
            runCatching {
                val obj = JSONObject(trimmed)
                val itemUrl = obj.optString("webpage_url").ifBlank { obj.optString("url") }.trim()
                if (itemUrl.isBlank()) return@runCatching
                val finalUrl = if (itemUrl.startsWith("http")) itemUrl else "https://www.youtube.com/watch?v=$itemUrl"
                val id = obj.optString("id").ifBlank { "${idx + 1}" }
                val title = obj.optString("title").ifBlank { finalUrl }
                val thumb = obj.optString("thumbnail").takeIf { it.startsWith("http") }
                    ?: obj.optJSONArray("thumbnails")?.let { arr ->
                        if (arr.length() > 0) arr.optJSONObject(arr.length() - 1)?.optString("url") else null
                    }
                val dur = obj.optDouble("duration", -1.0).takeIf { it > 0 }?.toLong()
                items += AuthorWorkItem(
                    id = id,
                    title = title,
                    url = finalUrl,
                    coverUrl = thumb,
                    durationSec = dur,
                )
            }
        }
        return items
    }
}
