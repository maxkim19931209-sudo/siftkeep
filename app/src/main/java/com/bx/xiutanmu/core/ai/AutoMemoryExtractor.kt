package com.bx.xiutanmu.core.ai

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext

/** 自动记忆提取结果，用于展示带「撤销」按钮的轻提示 */
data class AutoMemorySaved(
    val id: Long,
    val summary: String,
)

/**
 * 自动记忆提取器（纯本地规则触发，零额外 Token 消耗）：
 * - 仅在用户明确表达长期偏好/规则/纠错意图时提取并写入本地 AI 记忆；
 * - 严格经过 [AiMemoryRepository.containsForbiddenSecret] 脱敏拦截（密钥、密码、保险箱、健康、金融、证件号一律拒绝）；
 * - 支持一键撤销（调用 repo.delete(saved.id)）。
 */
object AutoMemoryExtractor {
    private val PREF_HINTS = listOf(
        "我喜欢",
        "以后都",
        "默认用",
        "帮我记住",
        "不要再",
        "偏好",
        "remember that",
        "always use",
        "i prefer",
        "by default",
    )

    suspend fun maybeExtractAndSave(
        userPrompt: String,
        repo: AiMemoryRepository,
    ): AutoMemorySaved? = withContext(Dispatchers.IO) {
        val clean = userPrompt.trim()
        if (clean.length !in 6..160) return@withContext null
        val low = clean.lowercase()
        if (PREF_HINTS.none { low.contains(it) }) return@withContext null
        if (AiMemoryRepository.containsForbiddenSecret(clean)) return@withContext null

        val existing = repo.getAll()
        if (existing.any { it.content == clean || (it.title.length >= 4 && clean.contains(it.title)) }) {
            return@withContext null
        }

        val title = clean.take(18)
        val savedId = repo.upsert(
            category = MemoryCategory.PREFERENCE,
            title = title,
            content = clean,
            enabled = true,
        ).getOrNull() ?: return@withContext null
        AutoMemorySaved(savedId, title)
    }
}
