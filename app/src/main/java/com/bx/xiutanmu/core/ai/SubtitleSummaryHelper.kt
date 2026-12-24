package com.bx.xiutanmu.core.ai

import com.bx.xiutanmu.core.sniffer.TitleCleaner
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject

/** 带时间戳的章节项（点击直接 seek 跳转） */
data class SubtitleChapter(
    val timeSec: Int,
    val label: String,
)

/** 字幕核心摘要 + 章节列表 */
data class SubtitleSummaryResult(
    val bullets: List<String>,
    val chapters: List<SubtitleChapter>,
)

/**
 * 进阶 AI 自动化辅助：
 * 1. 公开字幕（VTT / SRT / JSON3）拉取与纯文本带时间戳整理；
 * 2. 3 行核心摘要 + 章节 JSON 解析；
 * 3. 入库本地标题清洗与默认标签推荐（无网/关闭 AI 时同样安全可用）。
 */
object SubtitleSummaryHelper {

    /** 下载并清洗公开字幕文本，压缩为 `[mm:ss] 文本` 格式（最多 3500 字供模型摘要） */
    fun fetchAndFormatSubtitles(http: OkHttpClient, trackUrl: String): String? = runCatching {
        val req = Request.Builder().url(trackUrl).get().build()
        val raw = http.newCall(req).execute().use { resp ->
            if (!resp.isSuccessful) return null
            resp.body?.string().orEmpty()
        }
        if (raw.isBlank()) return null
        formatRawSubtitleText(raw)
    }.getOrNull()

    fun formatRawSubtitleText(raw: String): String {
        val trimmed = raw.trim()
        // 兼容 YouTube json3 格式
        if (trimmed.startsWith("{")) {
            val events = runCatching { JSONObject(trimmed).optJSONArray("events") }.getOrNull()
            if (events != null) {
                val sb = StringBuilder()
                for (i in 0 until events.length()) {
                    val ev = events.optJSONObject(i) ?: continue
                    val startMs = ev.optLong("tStartMs", -1L)
                    val segs = ev.optJSONArray("segs") ?: continue
                    val line = buildString {
                        for (j in 0 until segs.length()) {
                            append(segs.optJSONObject(j)?.optString("utf8").orEmpty())
                        }
                    }.replace('\n', ' ').trim()
                    if (line.isNotEmpty() && startMs >= 0) {
                        val sec = (startMs / 1000L).toInt()
                        sb.append("[%02d:%02d] %s\n".format(sec / 60, sec % 60, line))
                        if (sb.length > 3500) break
                    }
                }
                if (sb.isNotEmpty()) return sb.toString().trim()
            }
        }
        // VTT / SRT 轻量解析
        val timeRegex = Regex("""(\d{1,2}:)?(\d{2}):(\d{2})[.,]\d{3}\s*-->""")
        val sb = StringBuilder()
        var currentStamp = ""
        trimmed.lineSequence().forEach { line ->
            val l = line.trim()
            if (l.isEmpty() || l == "WEBVTT" || l.all(Char::isDigit)) return@forEach
            val m = timeRegex.find(l)
            if (m != null) {
                val h = m.groupValues[1].trimEnd(':').toIntOrNull() ?: 0
                val min = m.groupValues[2].toIntOrNull() ?: 0
                val sec = m.groupValues[3].toIntOrNull() ?: 0
                val totalMin = h * 60 + min
                currentStamp = "[%02d:%02d]".format(totalMin, sec)
            } else {
                val clean = l.replace(Regex("<[^>]+>"), "").trim()
                if (clean.isNotEmpty()) {
                    if (currentStamp.isNotEmpty()) sb.append(currentStamp).append(' ')
                    sb.append(clean).append('\n')
                    currentStamp = ""
                }
            }
            if (sb.length > 3500) return@forEach
        }
        return sb.toString().trim()
    }

    /** 解析 AI 返回的摘要与章节 JSON */
    fun parseSummaryJson(raw: String): SubtitleSummaryResult? = runCatching {
        val jsonStart = raw.indexOf('{')
        val jsonEnd = raw.lastIndexOf('}')
        if (jsonStart < 0 || jsonEnd <= jsonStart) return null
        val obj = JSONObject(raw.substring(jsonStart, jsonEnd + 1))
        val bullets = mutableListOf<String>()
        val bArr = obj.optJSONArray("bullets") ?: JSONArray()
        for (i in 0 until bArr.length()) {
            val s = bArr.optString(i).trim()
            if (s.isNotEmpty()) bullets += s
        }
        val chapters = mutableListOf<SubtitleChapter>()
        val cArr = obj.optJSONArray("chapters") ?: JSONArray()
        for (i in 0 until cArr.length()) {
            val co = cArr.optJSONObject(i) ?: continue
            val sec = co.optInt("time_sec", -1)
            val label = co.optString("label").trim()
            if (sec >= 0 && label.isNotEmpty()) {
                chapters += SubtitleChapter(sec, label)
            }
        }
        if (bullets.isEmpty() && chapters.isEmpty()) null else SubtitleSummaryResult(bullets.take(3), chapters.take(10))
    }.getOrNull()

    /** 入库自动洗标题（剥离 置顶 / @作者 / #话题 等噪音）+ 基础标签推荐（仅改索引，不动原文件） */
    fun cleanIndexTitleAndSuggestTag(rawFileName: String, isAudio: Boolean): Pair<String, String> {
        val ext = rawFileName.substringAfterLast('.', "").takeIf { it.length in 2..5 }
        val stem = if (ext != null) rawFileName.substringBeforeLast('.') else rawFileName
        val noNoise = stem
            .replace(Regex("""^置顶\s*"""), "")
            .replace(Regex("""@[^\s@#]+"""), "")
            .replace(Regex("""#[^\s@#]+"""), "")
            .replace(Regex("""\s+"""), " ")
            .trim()
        val cleanedStem = TitleCleaner.pickAndClean(noNoise, null, null) ?: noNoise.ifBlank { stem }
        val finalTitle = if (ext != null) "$cleanedStem.$ext" else cleanedStem
        val lower = cleanedStem.lowercase()
        val tag = when {
            isAudio && (lower.contains("助眠") || lower.contains("白噪音") || lower.contains("雨声") || lower.contains("sleep")) -> "助眠"
            isAudio -> "音乐"
            lower.contains("教程") || lower.contains("教学") || lower.contains("tutorial") -> "教程"
            lower.contains("直播") || lower.contains("live") -> "直播"
            else -> ""
        }
        return finalTitle to tag
    }
}
