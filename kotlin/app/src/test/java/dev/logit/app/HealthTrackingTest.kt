package dev.logit.app

import androidx.health.connect.client.records.ExerciseSessionRecord
import java.text.NumberFormat
import java.time.LocalDate
import java.time.LocalTime
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthTrackingTest {
    private val wakeDay = LocalDate.of(2026, 11, 25)

    private fun at(day: LocalDate, hour: Int, minute: Int = 0) =
        day.atTime(hour, minute).atZone(Dates.zone).toInstant()

    @Test fun workoutCountsOnItsStartDateWhenItCrossesMidnight() {
        val dayStart = at(wakeDay, 0)
        val dayEnd = at(wakeDay.plusDays(1), 0)
        val workoutStart = at(wakeDay.minusDays(1), 23, 45)
        val workoutEnd = at(wakeDay, 0, 15)
        val previousDayStart = at(wakeDay.minusDays(1), 0)
        val workouts = listOf(workoutStart to workoutEnd)
        assertEquals(30L, longestWorkoutMinutes(workouts, previousDayStart, dayStart))
        assertNull(longestWorkoutMinutes(workouts, dayStart, dayEnd))
    }

    @Test fun workoutProgressShowsOneWalkAgainstThePerSessionGoal() {
        val start = at(wakeDay, 9)
        val end = at(wakeDay, 9, 14)
        val workouts = listOf(
            start to end,
            at(wakeDay, 8) to at(wakeDay, 8, 8),
        )

        val dayStart = at(wakeDay, 0)
        val dayEnd = at(wakeDay.plusDays(1), 0)
        assertEquals(14L, longestWorkoutMinutes(workouts, dayStart, dayEnd))
        assertEquals(15L, longestWorkoutMinutes(workouts + (start to end.plusSeconds(60)), dayStart, dayEnd))
    }

    @Test fun workoutRulesKeepWalkingAndRunningSeparate() {
        assertTrue(HealthMetric.Running.matchesExercise(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING))
        assertTrue(HealthMetric.Running.matchesExercise(ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL))
        assertFalse(HealthMetric.Running.matchesExercise(ExerciseSessionRecord.EXERCISE_TYPE_WALKING))
        assertTrue(HealthMetric.Walking.matchesExercise(ExerciseSessionRecord.EXERCISE_TYPE_WALKING))
    }

    @Test fun healthGoalsKeepTheirUnitsEvenWithNoReading() {
        val steps = NumberFormat.getIntegerInstance().format(1000)
        assertEquals("$steps steps per day", HealthGoal(HealthMetric.Steps, 1000, null).progressLabel)
        assertEquals("105 / $steps steps today", HealthGoal(HealthMetric.Steps, 1000, 105).progressLabel)
        assertEquals("14m / 15m per walk", HealthGoal(HealthMetric.Walking, 15, 14).progressLabel)
        assertEquals("6h minimum sleep", HealthGoal(HealthMetric.Sleep, 360, null).progressLabel)
        assertEquals("5h / 6h sleep", HealthGoal(HealthMetric.Sleep, 360, 300).progressLabel)
    }

    @Test fun sleepChoosesTheMainSessionOnTheWakeDate() {
        val main = SleepSummary(at(wakeDay.minusDays(1), 23).toEpochMilli(), at(wakeDay, 5).toEpochMilli(), healthConnect = true)
        val other = SleepSummary(at(wakeDay, 7).toEpochMilli(), at(wakeDay, 14).toEpochMilli(), healthConnect = true)
        val schedule = SleepSchedule(LocalTime.of(23, 0), LocalTime.of(7, 0))
        assertEquals(main, selectHealthSleep(listOf(other, main), wakeDay, at(wakeDay, 15), schedule))
        assertNull(selectHealthSleep(listOf(main), wakeDay, at(wakeDay, 4), schedule))
        assertNull(selectHealthSleep(listOf(main), wakeDay.plusDays(1), at(wakeDay.plusDays(1), 9), schedule))
    }

    @Test fun manualSleepWinsAndAHealthImportWinsOverAnEstimate() {
        val estimate = SleepSummary.parse(1000L, 2000L, false)
        val imported = SleepSummary(1100L, 2100L, healthConnect = true)
        val edited = SleepSummary(1200L, 2200L, edited = true)
        assertTrue(estimate.canBeReplacedBy(imported))
        assertFalse(imported.canBeReplacedBy(estimate!!))
        assertFalse(imported.canBeReplacedBy(imported))
        assertFalse(edited.canBeReplacedBy(imported))
        assertTrue(imported.canBeReplacedBy(edited))
        assertEquals(imported, SleepSummary.parse(1100L, 2100L, false, true))
    }
}
