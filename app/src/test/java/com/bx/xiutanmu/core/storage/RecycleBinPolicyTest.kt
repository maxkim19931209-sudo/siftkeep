package com.bx.xiutanmu.core.storage

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.concurrent.TimeUnit

class RecycleBinPolicyTest {

    @Test
    fun activeItemIsNeverExpiredAndHasZeroRemainingDays() {
        val now = 1_800_000_000_000L
        assertFalse(RecycleBinPolicy.isExpired(deletedAtMs = 0L, nowMs = now))
        assertEquals(0, RecycleBinPolicy.remainingDays(deletedAtMs = 0L, nowMs = now))
    }

    @Test
    fun newlyDeletedItemHas30DaysRemainingAndNotExpired() {
        val now = 1_800_000_000_000L
        val deletedJustNow = now - TimeUnit.MINUTES.toMillis(5)
        assertFalse(RecycleBinPolicy.isExpired(deletedJustNow, now))
        assertEquals(30, RecycleBinPolicy.remainingDays(deletedJustNow, now))
    }

    @Test
    fun halfRetentionItemShowsAccurateRemainingDays() {
        val now = 1_800_000_000_000L
        val deleted15DaysAgo = now - TimeUnit.DAYS.toMillis(15)
        assertFalse(RecycleBinPolicy.isExpired(deleted15DaysAgo, now))
        assertEquals(15, RecycleBinPolicy.remainingDays(deleted15DaysAgo, now))
    }

    @Test
    fun itemPast30DaysIsExpiredAndSelectedForPrune() {
        val now = 1_800_000_000_000L
        val expiredExact = now - TimeUnit.DAYS.toMillis(30)
        val expiredOld = now - TimeUnit.DAYS.toMillis(45)
        val stillKept = now - TimeUnit.DAYS.toMillis(29)
        val activeRestored = 0L

        assertTrue(RecycleBinPolicy.isExpired(expiredExact, now))
        assertTrue(RecycleBinPolicy.isExpired(expiredOld, now))
        assertFalse(RecycleBinPolicy.isExpired(stillKept, now))
        assertEquals(0, RecycleBinPolicy.remainingDays(expiredExact, now))

        val toPrune = RecycleBinPolicy.selectExpiredIds(
            listOf(
                1L to expiredExact,
                2L to expiredOld,
                3L to stillKept,
                4L to activeRestored,
            ),
            nowMs = now,
        )
        assertEquals(listOf(1L, 2L), toPrune)
    }
}
