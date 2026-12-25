package com.bx.xiutanmu.core.ai

import com.bx.xiutanmu.core.database.AiMemoryDao
import com.bx.xiutanmu.core.database.AiMemoryEntity
import kotlinx.coroutines.flow.Flow
import org.json.JSONArray
import org.json.JSONObject

/** AI 记忆分类 */
enum class MemoryCategory(val code: String, val label: String) {
    PREFERENCE("PREFERENCE", "偏好"),
    RULE("RULE", "规则"),
    CORRECTION("CORRECTION", "纠错");

    companion object {
        fun fromCode(code: String?): MemoryCategory =
            entries.firstOrNull { it.code.equals(code, ignoreCase = true) || it.label == code } ?: PREFERENCE
    }
}

/**
 * 「模型是租的，记忆是你的」本地 AI 记忆层：
 * - 存储于 SQLite `ai_memories` 表，切换 DeepSeek / MiMo / Gemini 或本地小模型零失忆；
 * - 注入硬上限 ≤800 tokens；
 * - 严格拦截疑似 API Key、WebDAV/NAS 密码或保险箱（Vault）相关内容，绝不写入、不导出、不注入。
 */
class AiMemoryRepository(private val dao: AiMemoryDao) {

    val memories: Flow<List<AiMemoryEntity>> = dao.observeAll()

    suspend fun getAll(): List<AiMemoryEntity> = dao.getAll()

    suspend fun getEnabledPromptBlock(): String? {
        val enabled = dao.getEnabled()
        return buildPromptMemoryBlock(enabled)
    }

    suspend fun upsert(id: Long = 0L, category: MemoryCategory, title: String, content: String, enabled: Boolean = true): Result<Long> {
        val t = title.trim()
        val c = content.trim()
        if (t.isEmpty() || c.isEmpty()) return Result.failure(IllegalArgumentException("标题和内容不能为空"))
        if (containsForbiddenSecret("$t\n$c")) {
            return Result.failure(IllegalArgumentException("安全拦截：记忆严禁保存 API Key、密码或保险箱信息"))
        }
        val rowId = dao.upsert(
            AiMemoryEntity(
                id = id,
                category = category.code,
                title = t.take(60),
                content = c.take(600),
                enabled = enabled,
                updatedAt = System.currentTimeMillis(),
            ),
        )
        return Result.success(rowId)
    }

    suspend fun setEnabled(id: Long, enabled: Boolean) = dao.setEnabled(id, enabled)

    suspend fun delete(id: Long) = dao.delete(id)

    suspend fun clearAll() = dao.deleteAll()

    /** 导入 JSON 备份（自动去重并过滤敏感词，返回导入条数） */
    suspend fun importJson(jsonText: String): Result<Int> = runCatching {
        val parsed = parseExportJson(jsonText)
        val existing = dao.getAll().map { "${it.category}|${it.title}|${it.content}" }.toMutableSet()
        var imported = 0
        parsed.forEach { m ->
            if (!containsForbiddenSecret("${m.title}\n${m.content}")) {
                val sig = "${m.category}|${m.title}|${m.content}"
                if (existing.add(sig)) {
                    dao.upsert(m.copy(id = 0L, updatedAt = System.currentTimeMillis()))
                    imported++
                }
            }
        }
        imported
    }

    companion object {
        const val MAX_MEMORY_TOKENS = 800
        const val WEBDAV_BACKUP_FILENAME = "siftkeep_ai_memories.json"

        private val SECRET_PATTERNS = listOf(
            Regex("""(?i)\b(sk-[A-Za-z0-9_\-]{8,}|bearer\s+[A-Za-z0-9._\-]{8,})\b"""),
            Regex("""(?i)(api[_\-\s]?key|webdav[_\-\s]?pass|nas[_\-\s]?pass|rpc[_\-\s]?secret|keystore|密码\s*[:：=]\s*\S+)"""),
            Regex("""(?i)(加密保险箱|保险箱\s*pin|vault[_\-\s]?pin|filesDir/vault)"""),
            Regex("""(?i)(身份证|护照|银行卡|病历|诊断|处方|血压|血糖|salary|password|passport|id\s*number)"""),
        )

        /** 校验是否包含严禁进入 AI 记忆层的敏感信息（Key / 密码 / 保险箱） */
        fun containsForbiddenSecret(text: String): Boolean =
            SECRET_PATTERNS.any { it.containsMatchIn(text) }

        /** 轻量中英文混合 token 估算（中文/全角约 1 token/字，ASCII 约 0.28 token/字符） */
        fun estimateTokens(text: String): Int {
            if (text.isEmpty()) return 0
            var cjk = 0
            var ascii = 0
            for (ch in text) {
                if (ch.code > 127) cjk++ else ascii++
            }
            return cjk + ((ascii + 3) / 4)
        }

        /**
         * 将已启用记忆组装为精简 System Prompt 注入块（严格 ≤800 tokens，自动剔除敏感条目）。
         */
        fun buildPromptMemoryBlock(memories: List<AiMemoryEntity>, maxTokens: Int = MAX_MEMORY_TOKENS): String? {
            val safe = memories.filter { it.enabled && !containsForbiddenSecret("${it.title}\n${it.content}") }
            if (safe.isEmpty()) return null
            val sb = StringBuilder("【用户长期记忆（跨模型生效，请严格遵守）】\n")
            var used = estimateTokens(sb.toString())
            var count = 0
            for (m in safe) {
                val cat = MemoryCategory.fromCode(m.category).label
                val line = "- [$cat] ${m.title.trim()}：${m.content.trim()}\n"
                val lineTokens = estimateTokens(line)
                if (used + lineTokens > maxTokens) break
                sb.append(line)
                used += lineTokens
                count++
            }
            return if (count > 0) sb.toString().trimEnd() else null
        }

        /** 导出为脱敏 JSON（严格排除 Key / 密码 / 保险箱） */
        fun exportToJson(memories: List<AiMemoryEntity>): String {
            val arr = JSONArray()
            memories
                .filter { !containsForbiddenSecret("${it.title}\n${it.content}") }
                .forEach { m ->
                    arr.put(
                        JSONObject()
                            .put("category", m.category)
                            .put("title", m.title)
                            .put("content", m.content)
                            .put("enabled", m.enabled)
                            .put("updatedAt", m.updatedAt),
                    )
                }
            return JSONObject()
                .put("schema", "siftkeep_ai_memories_v1")
                .put("exportedAt", System.currentTimeMillis())
                .put("memories", arr)
                .toString(2)
        }

        /** 导出为人类可读 Markdown */
        fun exportToMarkdown(memories: List<AiMemoryEntity>): String {
            val safe = memories.filter { !containsForbiddenSecret("${it.title}\n${it.content}") }
            return buildString {
                appendLine("# 澄镜 · Siftkeep AI 记忆备份")
                appendLine()
                if (safe.isEmpty()) {
                    appendLine("_暂无记忆条目_")
                } else {
                    safe.forEach { m ->
                        val cat = MemoryCategory.fromCode(m.category).label
                        val status = if (m.enabled) "启用" else "停用"
                        appendLine("- **[$cat · $status] ${m.title}**：${m.content}")
                    }
                }
            }
        }

        fun parseExportJson(jsonText: String): List<AiMemoryEntity> {
            val trimmed = jsonText.trim()
            val arr = if (trimmed.startsWith("[")) {
                JSONArray(trimmed)
            } else {
                JSONObject(trimmed).optJSONArray("memories") ?: JSONArray()
            }
            return buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    val title = o.optString("title").trim()
                    val content = o.optString("content").trim()
                    if (title.isEmpty() || content.isEmpty()) continue
                    val cat = MemoryCategory.fromCode(o.optString("category")).code
                    add(
                        AiMemoryEntity(
                            category = cat,
                            title = title.take(60),
                            content = content.take(600),
                            enabled = o.optBoolean("enabled", true),
                            updatedAt = o.optLong("updatedAt", System.currentTimeMillis()),
                        ),
                    )
                }
            }
        }
    }
}
