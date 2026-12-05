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
        assertEquals(mapOf(
            LocalDate.parse("2024-02-29") to 3L,
            LocalDate.parse("2024-03-01") to 2L,
            LocalDate.parse("2024-03-02") to 1L,
        ), recap.dailyTotals)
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

    @Test fun unlocksChaptersIndependentlyForMixedHistories() {
        val jan30 = "2026-01-30"
        val jan31 = "2026-01-31"
        val feb1 = "2026-02-01"
        fun read(vararg logs: Pair<String, Long>) = Habit("read", "Read", counts = mapOf(*logs))
        fun walk(vararg logs: Pair<String, Long>) = Habit("walk", "Walk", counts = mapOf(*logs))
        val cases = listOf(
            emptyList<Habit>() to listOf(false, false, false, false),
            listOf(read(jan30 to 300L), walk(jan30 to 6L)) to listOf(false, false, false, false),
            listOf(read(jan30 to 1L, jan31 to 1L)) to listOf(true, false, true, false),
            listOf(read(jan30 to 6L), walk(feb1 to 2L)) to listOf(true, true, false, true),
            listOf(read(jan31 to 2L), walk(feb1 to 2L)) to listOf(true, false, true, true),
            listOf(read(jan31 to 3L), walk(feb1 to 2L)) to listOf(true, true, true, true),
        )
        for ((activities, expected) in cases) {
            val recap = Wrapped(activities, LocalDate.parse("2026-02-02")).recap(2026)
            assertEquals(expected, listOf(recap.hasStory, recap.hasGuess, recap.hasStreak, recap.hasMonths))
        }
    }

    @Test fun keepsDecemberAndJanuaryInSeparateRecaps() {
        val history = Wrapped(listOf(
            Habit("walk", "Walk", listOf("2024-02-30", "2025-12-31", "2026-01-01", "2026-01-02"))
        ), LocalDate.parse("2026-01-01"))
        assertEquals(listOf(2026, 2025), history.years)
        assertEquals(1, history.recap(2025).streak?.days)
        assertEquals(1, history.recap(2026).streak?.days)
        assertEquals(false, history.recap(2026).hasStory)
    }
}
