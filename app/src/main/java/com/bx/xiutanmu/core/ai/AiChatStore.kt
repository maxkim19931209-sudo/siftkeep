package com.bx.xiutanmu.core.ai

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * AI 对话历史本地持久化存储（应用私有目录 JSON，零遥测、零云同步）。
 * 重启 App 或返回重进「AI 指令」页自动恢复，最多保留最近 100 条；通过 [version] 通知后台第二轮回复实时刷新。
 */
class AiChatStore(private val context: Context) {

    private val file: File by lazy { File(context.filesDir, "ai/chat_history.json") }
    private val _version = MutableStateFlow(0L)
    val version: StateFlow<Long> = _version.asStateFlow()

    @Synchronized
    fun load(): List<AiChatMessage> = runCatching {
        if (!file.exists()) return emptyList()
        decodeJson(file.readText(Charsets.UTF_8))
    }.getOrDefault(emptyList())

    @Synchronized
    fun save(messages: List<AiChatMessage>) {
        runCatching {
            file.parentFile?.mkdirs()
            file.writeText(encodeJson(messages.takeLast(MAX_STORED)), Charsets.UTF_8)
            _version.value = _version.value + 1L
        }
    }

    @Synchronized
    fun clear() {
        runCatching { file.delete() }
        _version.value = _version.value + 1L
    }

    companion object {
        private const val MAX_STORED = 100

        fun encodeJson(messages: List<AiChatMessage>): String {
            val arr = JSONArray()
            messages.forEach { m ->
                val obj = JSONObject()
                    .put("id", m.id)
                    .put("role", m.role)
                    .put("content", m.content)
                    .put("toolName", m.toolName ?: JSONObject.NULL)
                    .put("timestamp", m.timestamp)
                if (m.sources.isNotEmpty()) {
                    val srcArr = JSONArray()
                    m.sources.forEach { s ->
                        srcArr.put(
                            JSONObject()
                                .put("item_id", s.itemId)
                                .put("title", s.title)
                                .put("locator", s.locator),
                        )
                    }
                    obj.put("sources", srcArr)
                }
                arr.put(obj)
            }
            return arr.toString()
        }

        fun decodeJson(raw: String): List<AiChatMessage> {
            val trimmed = raw.trim()
            if (trimmed.isEmpty()) return emptyList()
            val arr = JSONArray(trimmed)
            val list = ArrayList<AiChatMessage>(arr.length())
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val role = o.optString("role")
                if (role.isBlank()) continue
                val content = o.optString("content")
                val toolName = if (o.isNull("toolName")) null else o.optString("toolName").ifBlank { null }
                val sources = mutableListOf<AiChatSource>()
                val srcArr = o.optJSONArray("sources")
                if (srcArr != null) {
                    for (j in 0 until srcArr.length()) {
                        val s = srcArr.optJSONObject(j) ?: continue
                        val sid = s.optLong("item_id", -1L)
                        val stitle = s.optString("title").trim()
                        if (sid > 0L && stitle.isNotEmpty()) {
                            sources += AiChatSource(sid, stitle, s.optString("locator").trim())
                        }
                    }
                }
                list += AiChatMessage(
                    id = o.optLong("id", System.nanoTime() + i),
                    role = role,
                    content = content,
                    toolName = toolName,
                    timestamp = o.optLong("timestamp", System.currentTimeMillis()),
                    sources = sources,
                )
            }
            return list
        }
    }
}
