package com.bx.xiutanmu.core.ai

import com.bx.xiutanmu.core.database.AiUsageLogDao
import com.bx.xiutanmu.core.database.AiUsageLogEntity
import kotlinx.coroutines.flow.Flow
import java.util.Calendar

/** 单模型用量分组汇总 */
data class ModelUsageSummary(
    val model: String,
    val calls: Int,
    val totalTokens: Long,
    val hasEstimated: Boolean,
)

/** 看板整体汇总（今日 / 本月 / 按模型分组） */
data class AiUsageDashboardSummary(
    val todayCalls: Int,
    val todayTokens: Long,
    val todayEstimated: Boolean,
    val monthCalls: Int,
    val monthTokens: Long,
    val monthEstimated: Boolean,
    val byModel: List<ModelUsageSummary>,
)

/**
 * 轻量本地 AI 用量看板追踪器（纯 SQLite 本地统计，零上报）。
 */
class AiUsageTracker(private val dao: AiUsageLogDao) {

    val logs: Flow<List<AiUsageLogEntity>> = dao.observeAll()

    suspend fun record(
        model: String,
        callType: String,
        inputTokens: Int,
        outputTokens: Int,
        estimated: Boolean,
        success: Boolean,
        latencyMs: Long,
    ) {
        runCatching {
            dao.insert(
                AiUsageLogEntity(
                    timestamp = System.currentTimeMillis(),
                    model = model.trim().ifBlank { "unknown" },
                    callType = callType,
                    inputTokens = inputTokens.coerceAtLeast(0),
                    outputTokens = outputTokens.coerceAtLeast(0),
                    estimated = estimated,
                    success = success,
                    latencyMs = latencyMs.coerceAtLeast(0L),
                ),
            )
        }
    }

    suspend fun clearAll() {
        runCatching { dao.deleteAll() }
    }

    companion object {
        const val TYPE_CHAT = "CHAT"
        const val TYPE_SUMMARY = "SUMMARY"
        const val TYPE_ASR = "ASR"
        const val TYPE_TTS = "TTS"

        /** 纯 Kotlin 可单测：按今日 / 本月 / 按模型分组聚合用量（支持显式指定时区以保证跨时区确定性） */
        fun aggregate(
            logs: List<AiUsageLogEntity>,
            nowMs: Long = System.currentTimeMillis(),
            timeZone: java.util.TimeZone = java.util.TimeZone.getDefault(),
        ): AiUsageDashboardSummary {
            val cal = Calendar.getInstance(timeZone).apply { timeInMillis = nowMs }
            cal.set(Calendar.HOUR_OF_DAY, 0)
            cal.set(Calendar.MINUTE, 0)
            cal.set(Calendar.SECOND, 0)
            cal.set(Calendar.MILLISECOND, 0)
            val todayStart = cal.timeInMillis

            cal.set(Calendar.DAY_OF_MONTH, 1)
            val monthStart = cal.timeInMillis

            val todayList = logs.filter { it.timestamp >= todayStart }
            val monthList = logs.filter { it.timestamp >= monthStart }

            val byModel = monthList
                .groupBy { it.model.ifBlank { "unknown" } }
                .entries
                .map { (model, list) ->
                    ModelUsageSummary(
                        model = model,
                        calls = list.size,
                        totalTokens = list.sumOf { (it.inputTokens + it.outputTokens).toLong() },
                        hasEstimated = list.any { it.estimated },
                    )
                }
                .sortedByDescending { it.totalTokens }

            return AiUsageDashboardSummary(
                todayCalls = todayList.size,
                todayTokens = todayList.sumOf { (it.inputTokens + it.outputTokens).toLong() },
                todayEstimated = todayList.any { it.estimated },
                monthCalls = monthList.size,
                monthTokens = monthList.sumOf { (it.inputTokens + it.outputTokens).toLong() },
                monthEstimated = monthList.any { it.estimated },
                byModel = byModel,
            )
        }

        fun formatTokenCount(
            tokens: Long,
            estimated: Boolean,
            isEnglish: Boolean = java.util.Locale.getDefault().language.equals("en", ignoreCase = true),
        ): String {
            val base = when {
                tokens >= 1_000_000L -> String.format(java.util.Locale.US, "%.2fM", tokens / 1_000_000.0)
                tokens >= 1_000L -> String.format(java.util.Locale.US, "%.1fK", tokens / 1_000.0)
                else -> tokens.toString()
            }
            val prefix = if (isEnglish) "~" else "约 "
            return if (estimated && tokens > 0L) "$prefix$base" else base
        }
    }
}
