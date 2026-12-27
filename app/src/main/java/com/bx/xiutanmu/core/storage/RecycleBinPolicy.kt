package com.bx.xiutanmu.core.storage

import java.util.concurrent.TimeUnit
import kotlin.math.ceil

/**
 * 30 天回收站纯 Kotlin 策略工具（零 Android 依赖，便于单元测试）：
 * - 负责过期判定、剩余保留天数计算与过期条目筛选；
 * - 软删除期间始终保留同目录原件与 `.meta.md`，仅在用户手动清空/彻底删除或满 30 天时才执行物理清理。
 */
object RecycleBinPolicy {

    /** 回收站默认保留天数 */
    const val RETENTION_DAYS: Long = 30L

    /** 回收站默认保留毫秒数（30 天） */
    val RETENTION_MS: Long = TimeUnit.DAYS.toMillis(RETENTION_DAYS)

    /** 计算给定当前时间下的过期截止时间戳（`deletedAtMs <= cutoffMs` 即视为已满 30 天） */
    fun expiredCutoffMs(nowMs: Long, retentionMs: Long = RETENTION_MS): Long =
        (nowMs - retentionMs).coerceAtLeast(1L)

    /** 判断单条回收站记录是否已过期 */
    fun isExpired(
        deletedAtMs: Long,
        nowMs: Long,
        retentionMs: Long = RETENTION_MS,
    ): Boolean {
        if (deletedAtMs <= 0L) return false
        return nowMs - deletedAtMs >= retentionMs
    }

    /**
     * 计算距离自动清理还剩多少天（向上取整，范围 `0..30`）：
     * - 刚移入回收站显示 `30`；
     * - 已到期返回 `0`。
     */
    fun remainingDays(
        deletedAtMs: Long,
        nowMs: Long,
        retentionMs: Long = RETENTION_MS,
    ): Int {
        if (deletedAtMs <= 0L) return 0
        val leftMs = (deletedAtMs + retentionMs) - nowMs
        if (leftMs <= 0L) return 0
        val dayMs = TimeUnit.DAYS.toMillis(1L).toDouble()
        return ceil(leftMs / dayMs).toInt().coerceIn(1, RETENTION_DAYS.toInt())
    }

    /** 从 `(id, deletedAtMs)` 列表中筛出已满 30 天的条目 ID */
    fun selectExpiredIds(
        entries: List<Pair<Long, Long>>,
        nowMs: Long,
        retentionMs: Long = RETENTION_MS,
    ): List<Long> = entries
        .filter { (_, deletedAtMs) -> isExpired(deletedAtMs, nowMs, retentionMs) }
        .map { (id, _) -> id }
}
