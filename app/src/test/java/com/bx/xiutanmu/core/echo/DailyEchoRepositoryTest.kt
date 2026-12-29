package com.bx.xiutanmu.core.echo

import com.bx.xiutanmu.core.database.DailyActivityEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.ZoneId
import java.time.ZonedDateTime

class DailyEchoRepositoryTest {

    @Test
    fun nonZeroCapsulesStrictlyOmitAllZeroDimensions() {
        val stats = EchoStats(
            range = EchoRange.YESTERDAY,
            startDate = "2026-12-28",
            endDate = "2026-12-28",
            totalDurationSeconds = 1800L,
            totalEvents = 7,
            videoCount = 5,
            audioCount = 1,
            documentCount = 0,
            noteCount = 1,
            aiActionCount = 0,
            mutedPopupsCount = 0,
            topReplayedTitle = "如何搭建专属的AI工作台.mp4",
            topReplayedCount = 3,
            latestActiveTime = "20:47",
            activeDaysCount = 1,
            videoDurationSeconds = 1200L,
            audioDurationSeconds = 400L,
            docNoteDurationSeconds = 200L,
        )

        val zhCapsules = DailyEchoRepository.buildNonZeroCapsules(stats, isEn = false)
        assertEquals(listOf("视频 5", "音频 1", "笔记 1"), zhCapsules.map { it.label })
        assertEquals(listOf(EchoTone.SLATE, EchoTone.SAGE, EchoTone.AMBER), zhCapsules.map { it.tone })

        val enCapsules = DailyEchoRepository.buildNonZeroCapsules(stats, isEn = true)
        assertEquals(listOf("Video 5", "Audio 1", "Notes 1"), enCapsules.map { it.label })

        // 全部为 0 时返回空列表，不展示任何 0 值灰块
        val emptyStats = stats.copy(
            totalDurationSeconds = 0L,
            totalEvents = 0,
            videoCount = 0,
            audioCount = 0,
            documentCount = 0,
            noteCount = 0,
            aiActionCount = 0,
            mutedPopupsCount = 0,
        )
        assertTrue(emptyStats.isQuiet)
        assertTrue(DailyEchoRepository.buildNonZeroCapsules(emptyStats, isEn = false).isEmpty())
    }

    @Test
    fun durationShareUsesActualSecondsAndFallsBackToCountsWhenDurationIsZero() {
        val withDur = EchoStats(
            range = EchoRange.YESTERDAY,
            startDate = "2026-12-28",
            endDate = "2026-12-28",
            totalDurationSeconds = 1000L,
            totalEvents = 4,
            videoCount = 2,
            audioCount = 1,
            documentCount = 0,
            noteCount = 1,
            aiActionCount = 0,
            mutedPopupsCount = 0,
            topReplayedTitle = null,
            topReplayedCount = 0,
            latestActiveTime = null,
            activeDaysCount = 1,
            videoDurationSeconds = 600L,
            audioDurationSeconds = 400L,
            docNoteDurationSeconds = 0L,
        )
        val share1 = DailyEchoRepository.computeDurationShare(withDur)
        assertEquals(0.6f, share1.videoRatio, 0.001f)
        assertEquals(0.4f, share1.audioRatio, 0.001f)
        assertEquals(0f, share1.docNoteRatio, 0.001f)

        // 当只有笔记/文档事件（时长 0 秒）时，按件数优雅回退且 0 值品类仍为 0f
        val zeroDur = withDur.copy(
            totalDurationSeconds = 0L,
            videoDurationSeconds = 0L,
            audioDurationSeconds = 0L,
            docNoteDurationSeconds = 0L,
            videoCount = 0,
            audioCount = 1,
            documentCount = 1,
            noteCount = 2,
        )
        val share2 = DailyEchoRepository.computeDurationShare(zeroDur)
        assertEquals(0f, share2.videoRatio, 0.001f)
        assertEquals(0.25f, share2.audioRatio, 0.001f)
        assertEquals(0.75f, share2.docNoteRatio, 0.001f)
    }

    @Test
    fun aggregateStatsBuildsWeekMonthYearRhythmBucketsAndFeaturedCovers() {
        val zone = ZoneId.of("Asia/Shanghai")
        val ts1 = ZonedDateTime.of(2026, 12, 24, 20, 47, 0, 0, zone).toInstant().toEpochMilli()
        val ts2 = ZonedDateTime.of(2026, 12, 26, 10, 15, 0, 0, zone).toInstant().toEpochMilli()
        val logs = listOf(
            DailyActivityEntity(
                date = "2026-12-24", itemId = 101L, itemType = "video", title = "建筑漫游.mp4",
                action = "play", durationSeconds = 900, activeHour = 20, timestamp = ts1,
            ),
            DailyActivityEntity(
                date = "2026-12-24", itemId = 101L, itemType = "video", title = "建筑漫游.mp4",
                action = "play", durationSeconds = 300, activeHour = 20, timestamp = ts1 + 1000L,
            ),
            DailyActivityEntity(
                date = "2026-12-26", itemId = 102L, itemType = "audio", title = "雨夜电台.m4a",
                action = "play", durationSeconds = 600, activeHour = 10, timestamp = ts2,
            ),
        )

        val weekStats = DailyEchoRepository.aggregateStats(
            range = EchoRange.WEEK,
            startDate = "2026-12-22",
            endDate = "2026-12-28",
            records = logs,
            zoneId = zone,
        )
        assertEquals(7, weekStats.dailyBuckets.size)
        assertEquals(1200L, weekStats.videoDurationSeconds)
        assertEquals(600L, weekStats.audioDurationSeconds)
        assertEquals(101L, weekStats.topReplayedItemId)
        assertEquals("video", weekStats.topReplayedItemType)
        assertEquals(2, weekStats.featuredItems.size)
        assertEquals(EchoTone.SLATE, weekStats.dailyBuckets.first { it.date == "2026-12-24" }.dominantTone)
        assertEquals(EchoTone.SAGE, weekStats.dailyBuckets.first { it.date == "2026-12-26" }.dominantTone)

        val monthStats = DailyEchoRepository.aggregateStats(
            range = EchoRange.MONTH,
            startDate = "2026-11-29",
            endDate = "2026-12-28",
            records = logs,
            zoneId = zone,
        )
        assertEquals(30, monthStats.dailyBuckets.size)

        val yearStats = DailyEchoRepository.aggregateStats(
            range = EchoRange.YEAR,
            startDate = "2026-01-01",
            endDate = "2026-12-28",
            records = logs,
            zoneId = zone,
        )
        assertEquals(12, yearStats.dailyBuckets.size)
        assertEquals("12月", yearStats.dailyBuckets.last().label)
    }

    @Test
    fun localEditorialSuggestionAvoidsStatRepetitionAndOffersAction() {
        val stats = EchoStats(
            range = EchoRange.YESTERDAY,
            startDate = "2026-12-28",
            endDate = "2026-12-28",
            totalDurationSeconds = 1800L,
            totalEvents = 7,
            videoCount = 5,
            audioCount = 1,
            documentCount = 0,
            noteCount = 1,
            aiActionCount = 0,
            mutedPopupsCount = 0,
            topReplayedTitle = "语音 261225_104227.m4a",
            topReplayedCount = 5,
            latestActiveTime = "20:47",
            activeDaysCount = 1,
            topReplayedItemId = 88L,
            topReplayedItemType = "audio",
        )

        val suggestion = DailyEchoRepository.buildLocalEditorialSuggestion(
            stats = stats,
            recentHighlight = "把复杂留给后台，把清净留给你",
            isEn = false,
        )
        assertTrue(suggestion.observation.contains("语音 261225_104227"))
        assertTrue(suggestion.observation.contains("把复杂留给后台"))
        // 不复读冰冷报表数字
        assertFalse(suggestion.observation.contains("视频 5"))
        assertFalse(suggestion.observation.contains("静音 0"))
        assertEquals(EchoActionKind.OPEN_ITEM, suggestion.primaryAction)
        assertEquals(EchoActionKind.STEP_CARD, suggestion.secondaryAction)
        assertEquals(88L, suggestion.targetItemId)
    }
}
