package com.bx.xiutanmu.core.bookmarks

import org.json.JSONArray
import org.json.JSONObject

/** 书签的可移植表示（导入导出用） */
data class PortableBookmark(
    val title: String,
    val url: String,
    val pinned: Boolean,
)

/**
 * 书签 JSON 编解码。格式：
 * ```json
 * {"format":"xiutanmu-bookmarks","version":1,"bookmarks":[{"title":"…","url":"…","pinned":false}]}
 * ```
 * 导入时也兼容直接给出数组 `[{"title","url"}]` 的简化格式。
 */
object BookmarkJson {
    private const val FORMAT = "xiutanmu-bookmarks"
    private const val VERSION = 1

    fun encode(items: List<PortableBookmark>): String {
        val arr = JSONArray()
        items.forEach {
            arr.put(JSONObject().put("title", it.title).put("url", it.url).put("pinned", it.pinned))
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("bookmarks", arr)
            .toString(2)
    }

    /** 解析失败抛出 [IllegalArgumentException]；跳过缺少 url 或非 http(s) 的条目 */
    fun decode(text: String): List<PortableBookmark> {
        val trimmed = text.trim()
        val arr = try {
            if (trimmed.startsWith("[")) JSONArray(trimmed) else JSONObject(trimmed).getJSONArray("bookmarks")
        } catch (e: Exception) {
            throw IllegalArgumentException("不是有效的书签 JSON 文件", e)
        }
        val out = ArrayList<PortableBookmark>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val url = o.optString("url").trim()
            if (!url.startsWith("http://", true) && !url.startsWith("https://", true)) continue
            val title = o.optString("title").trim().ifEmpty { hostOf(url) }
            out += PortableBookmark(title.take(40), url, o.optBoolean("pinned", false))
        }
        return out
    }

    fun hostOf(url: String): String =
        url.substringAfter("://").substringBefore('/').substringBefore('?').removePrefix("www.")
}
