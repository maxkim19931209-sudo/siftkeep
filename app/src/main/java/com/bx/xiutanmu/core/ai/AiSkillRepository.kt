package com.bx.xiutanmu.core.ai

import com.bx.xiutanmu.core.database.AiSkillDao
import com.bx.xiutanmu.core.database.AiSkillEntity
import kotlinx.coroutines.flow.Flow

/**
 * 个人技能 / 常用指令模板仓库：
 * 首次初始化自动预置 4 个高频实用模板，用户可自由增删改并一键调用。
 */
class AiSkillRepository(private val dao: AiSkillDao) {

    val skills: Flow<List<AiSkillEntity>> = dao.observeAll()

    suspend fun ensureDefaultsSeeded() {
        if (dao.count() > 0) return
        val now = System.currentTimeMillis()
        DEFAULT_SKILLS.forEachIndexed { idx, (title, prompt) ->
            dao.upsert(
                AiSkillEntity(
                    title = title,
                    prompt = prompt,
                    createdAt = now - (DEFAULT_SKILLS.size - idx) * 1000L,
                    updatedAt = now - (DEFAULT_SKILLS.size - idx) * 1000L,
                ),
            )
        }
    }

    suspend fun upsert(id: Long = 0L, title: String, prompt: String): Result<Long> {
        val t = title.trim()
        val p = prompt.trim()
        if (t.isEmpty() || p.isEmpty()) return Result.failure(IllegalArgumentException("模板名称和提示词不能为空"))
        val now = System.currentTimeMillis()
        val rowId = dao.upsert(
            AiSkillEntity(
                id = id,
                title = t.take(32),
                prompt = p.take(800),
                createdAt = now,
                updatedAt = now,
            ),
        )
        return Result.success(rowId)
    }

    suspend fun delete(id: Long) = dao.delete(id)

    companion object {
        val DEFAULT_SKILLS: List<Pair<String, String>> = listOf(
            "整理成行动清单" to "请读取我库里最新一条笔记或视频摘要，把它整理成按优先级排列的可执行行动清单（每条含动词和预期产出）。",
            "提炼核心观点与金句" to "请检索我库里最新一条音视频或笔记，提炼 3 条核心观点与 3 句值得摘录的金句。",
            "整理为结构化笔记" to "请帮我把库里最新一条素材整理成结构化笔记：包含一句话结论、3 个主题分段和后续思考问题。",
            "对比两条库内素材异同" to "请检索我库里最近保存的两条音视频或笔记，对比它们的核心观点、侧重点与互补之处。",
        )
    }
}
