package dev.logit.app

import org.junit.Assert.assertEquals
import org.junit.Test

class OfflineProjectionParityTest {
    private val day = "2026-12-26"

    @Test
    fun projectionPreservesOrderAndClampsDeletions() {
        val base = Habit("read", "Read", counts = mapOf(day to 1L))
        val result = OfflineLogQueue.project(
            listOf(base),
            listOf(
                LogOp("add", "a", "read", day, 2),
                LogOp("delete", "a", "read", day, -5),
                LogOp("add-again", "a", "read", day, 1),
            ),
        ).single()
        assertEquals(1L, result.count(day))
        assertEquals(setOf("add", "delete", "add-again"), result.appliedOps)
    }

    @Test
    fun duplicateOperationIdsApplyOnlyOnce() {
        val op = LogOp("same", "a", "read", day, 1)
        val result = OfflineLogQueue.project(listOf(Habit("read", "Read")), listOf(op, op)).single()
        assertEquals(1L, result.count(day))
        assertEquals(setOf("same"), result.appliedOps)
    }

    @Test
    fun remoteConflictSkipsAlreadyAppliedAndSkippedAutomaticOperations() {
        val base = Habit(
            "read", "Read", counts = mapOf(day to 4L),
            appliedOps = setOf("remote-receipt", "auto-skipped"),
            skippedAutomaticOps = setOf("auto-skipped"),
        )
        val result = OfflineLogQueue.project(
            listOf(base),
            listOf(
                LogOp("remote-receipt", "a", "read", day, -2),
                LogOp("auto-skipped", "a", "read", day, 1, automatic = true),
                LogOp("manual", "a", "read", day, 1),
            ),
        ).single()
        assertEquals(5L, result.count(day))
    }

    @Test
    fun missingAndOtherAccountHabitIdsDoNotReceiveQueuedOperations() {
        val visibleForA = listOf(Habit("shared", "A"))
        val visibleForB = listOf(Habit("shared", "B"))
        val queueForA = listOf(
            LogOp("a-op", "account-a", "shared", day, 1),
            LogOp("b-op", "account-b", "shared-b", day, 1),
            LogOp("deleted-op", "account-a", "deleted", day, 1),
        )
        val queueForB = listOf(LogOp("b-op", "account-b", "shared", day, 2))
        val result = OfflineLogQueue.project(visibleForA, queueForA).single()
        val accountBResult = OfflineLogQueue.project(visibleForB, queueForB).single()
        assertEquals(1L, result.count(day))
        assertEquals(2L, accountBResult.count(day))
        assertEquals("A", result.name)
        assertEquals("B", accountBResult.name)
    }
}
