package com.bx.xiutanmu.core.download

import com.bx.xiutanmu.core.database.DownloadEntity
import org.json.JSONArray
import org.json.JSONObject

/** 库元数据索引条目（不含视频本体） */
data class PortableLibraryEntry(
    val fileName: String,
    val url: String,
    val mimeType: String,
    val kind: String,
    val totalBytes: Long,
    val durationMs: Long,
    val isFavorite: Boolean,
    val tag: String,
)

/**
 * 库元数据索引 JSON 编解码（仅导出元数据，不含视频本体）。
 */
object LibraryIndexJson {
    private const val FORMAT = "xiutanmu-library-index"
    private const val VERSION = 1

    fun encode(items: List<DownloadEntity>): String {
        val arr = JSONArray()
        items.forEach { e ->
            arr.put(
                JSONObject()
                    .put("fileName", e.fileName)
                    .put("url", e.url)
                    .put("mimeType", e.mimeType)
                    .put("kind", e.kind)
                    .put("totalBytes", e.totalBytes)
                    .put("durationMs", e.durationMs)
                    .put("isFavorite", e.isFavorite)
                    .put("tag", e.tag),
            )
        }
        return JSONObject()
            .put("format", FORMAT)
            .put("version", VERSION)
            .put("exportedAt", System.currentTimeMillis())
            .put("items", arr)
            .toString(2)
    }

    fun decode(text: String): List<PortableLibraryEntry> {
        val root = JSONObject(text.trim())
        val arr = root.getJSONArray("items")
        val out = ArrayList<PortableLibraryEntry>(arr.length())
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            val name = o.optString("fileName").trim()
            if (name.isEmpty()) continue
            out += PortableLibraryEntry(
                fileName = name,
                url = o.optString("url"),
                mimeType = o.optString("mimeType", "video/mp4"),
                kind = o.optString("kind", "VIDEO"),
                totalBytes = o.optLong("totalBytes", 0L),
                durationMs = o.optLong("durationMs", 0L),
                isFavorite = o.optBoolean("isFavorite", false),
                tag = o.optString("tag", ""),
            )
        }
        return out
    }
}
