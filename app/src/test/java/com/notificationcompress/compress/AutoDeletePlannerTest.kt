package com.notificationcompress.compress

import com.notificationcompress.data.AppPrefs
import com.notificationcompress.model.PendingAutoDelete
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoDeletePlannerTest {

    @Test
    fun computeDeleteAtMs_addsExactlyTenMinutesByDefault() {
        val start = 1_700_000_000_000L
        assertEquals(start + 600_000L, AutoDeleteWorker.computeDeleteAtMs(start))
        assertEquals(10L, AppPrefs.AUTO_DELETE_DELAY_MINUTES)
        assertEquals(600_000L, AppPrefs.AUTO_DELETE_DELAY_MS)
    }

    @Test
    fun partitionPending_splitsDueWithinGraceFromUpcoming() {
        val now = 1_000_000L
        val overdue = PendingAutoDelete("1", "content://media/1", "a.mp4", deleteAtMs = now - 60_000L)
        val dueExact = PendingAutoDelete("2", "content://media/2", "b.mp4", deleteAtMs = now)
        val withinGrace = PendingAutoDelete("3", "content://media/3", "c.mp4", deleteAtMs = now + 10_000L)
        val upcoming = PendingAutoDelete("4", "content://media/4", "d.mp4", deleteAtMs = now + 120_000L)

        val partition = AutoDeleteWorker.partitionPending(
            items = listOf(overdue, dueExact, withinGrace, upcoming),
            nowMs = now,
            graceMs = 15_000L,
        )

        assertEquals(listOf("1", "2", "3"), partition.dueNow.map { it.id })
        assertEquals(listOf("4"), partition.upcoming.map { it.id })
    }

    @Test
    fun remainingDelayMs_clampsNegativeDelayToZero() {
        assertEquals(0L, AutoDeleteWorker.remainingDelayMs(deleteAtMs = 500L, nowMs = 1_000L))
        assertEquals(0L, AutoDeleteWorker.remainingDelayMs(deleteAtMs = 1_000L, nowMs = 1_000L))
        assertEquals(45_000L, AutoDeleteWorker.remainingDelayMs(deleteAtMs = 46_000L, nowMs = 1_000L))
    }

    @Test
    fun partitionPending_emptyInputReturnsEmptyLists() {
        val partition = AutoDeleteWorker.partitionPending(emptyList(), nowMs = 1_000_000L)
        assertTrue(partition.dueNow.isEmpty())
        assertTrue(partition.upcoming.isEmpty())
    }
}
