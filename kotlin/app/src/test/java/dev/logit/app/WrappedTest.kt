package dev.logit.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.LocalDate

class WrappedTest {
    @Test fun countsLegacyDatesAndModernLogsOnceAndIgnoresInvalidOrFutureDays() {
        val wrapped = Wrapped(listOf(
            Habit("read", "Read", listOf("2023-02-28", "2023-02-29", "2024-02-29", "2024-02-29", "2024-03-02"),
                mapOf("2024-02-29" to 3, "2024-03-01" to 2, "2024-03-02" to 0, "2024-03-03" to 12))
        ), LocalDate.parse("2024-03-02"))
        val recap = wrapped.recap(2024)
        assertEquals(listOf(2024, 2023), wrapped.years)
        assertEquals(6L, recap.logs)
        assertEquals(3, recap.days)
        assertEquals(listOf(1, 2), recap.busiestMonths)
        assertEquals(WrappedPeakDay(LocalDate.parse("2024-02-29"), 3, 1), recap.busiestDay)
    }

    @Test fun clipsStreaksToTheYearAndDistinguishesSingleActivityFromAnyActivity() {
        val recap = Wrapped(listOf(
            Habit("walk", "Walk", listOf("2023-12-31", "2024-01-01", "2024-01-02", "2024-01-05")),
            Habit("read", "Read", counts = mapOf("2024-01-03" to 8, "2024-01-04" to 1)),
            Habit("empty", "Empty"),
        ), LocalDate.parse("2025-01-01")).recap(2024)
        assertEquals(5, recap.streak?.days)
        assertEquals("Walk", recap.activityStreak?.name)
        assertEquals(2, recap.activityStreak?.streak?.days)
        assertEquals(LocalDate.parse("2024-01-01"), recap.activityStreak?.streak?.start)
        assertEquals("Read", recap.leaders.first().name)
        assertEquals(2, recap.activities)
    }

    @Test fun preservesEmptyCurrentYearAndReportsJointWinners() {
        val wrapped = Wrapped(listOf(
            Habit("walk", "Walk", listOf("2024-01-01")),
            Habit("read", "Read", listOf("2024-02-01")),
        ), LocalDate.parse("2025-01-01"))
        assertEquals(listOf(2025, 2024), wrapped.years)
        assertEquals(0L, wrapped.recap(2025).logs)
        assertNull(wrapped.recap(2025).streak)
        assertEquals(2, wrapped.recap(2024).leadersTied)
        assertEquals(2, wrapped.recap(2024).busiestDay?.ties)
    }
}
