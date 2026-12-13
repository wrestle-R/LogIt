package dev.logit.app

import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.junit.Assert.*
import org.junit.Test

class SplitSleepTest {
    private val day = LocalDate.of(2026, 11, 25)
    private val zone = ZoneId.of("Asia/Kolkata")
    private fun at(h: Int, m: Int = 0) = day.atTime(h, m).atZone(zone).toInstant().toEpochMilli()
    private val night = SleepSummary(at(2), at(9), breaks = listOf(at(5), at(5, 15)))

    @Test fun aFailedNightWriteRestoresThePreviousEntryAndCanBeRetried() {
        val edit = night.copy(edited = true)
        var memory: SleepSummary? = night
        var disk: SleepSummary? = night
        var writable = false
        val synced = mutableListOf<SleepSummary?>()
        fun save() = saveSleepNight(null, memory, edit, commit = { entry ->
            memory = entry
            if (writable) disk = entry
            writable
        }) { synced.add(disk) }
        assertFalse(save())
        assertEquals(night, memory)
        assertEquals(night, disk)
        assertTrue(synced.isEmpty())
        writable = true
        assertTrue(save())
        assertEquals(edit, disk)
        assertEquals(listOf(edit), synced)
    }

    @Test fun anIdenticalPendingNightMustBeDurableBeforeReportingSuccess() {
        val edit = night.copy(edited = true)
        var disk: SleepSummary? = null
        assertFalse(saveSleepNight(null, edit, edit, { false }) { fail("Uncommitted sleep reached sync") })
        assertTrue(saveSleepNight(null, edit, edit, { disk = it; true }) { assertEquals(edit, disk) })
        assertEquals(edit, disk)
        assertTrue(saveSleepNight(edit, null, edit, { error("Already saved") }) { fail("Duplicate sync") })
        assertFalse(saveSleepNight(edit, null, night, { error("Manual entry overwritten") }) { fail("Lower-priority sync") })
    }

    @Test fun countsBothStretchesAfterMorningPhoneUse() {
        val events = listOf(
            UsageSample(at(1, 59), UsageSignal.Unlocked),
            UsageSample(at(2), UsageSignal.ScreenOff),
            UsageSample(at(5), UsageSignal.Unlocked),
            UsageSample(at(5, 15), UsageSignal.Locked),
            UsageSample(at(9), UsageSignal.Unlocked),
        )
        fun estimate(until: Long) = UsageTimeline(events, until).sleep(day, SleepSchedule(), zone, 0)
        assertEquals(180, estimate(at(5, 20))?.minutes)
        assertEquals(night, estimate(at(9, 5)))
        assertEquals(405, night.minutes)
        assertEquals(225, night.uninterruptedMinutes)
        val goal = SleepTracking("sleep", SleepSchedule(), 0, 360)
        assertTrue(goal.met(night))
        assertFalse(goal.copy(uninterruptedGoal = 360).met(night))
        assertTrue(goal.copy(uninterruptedGoal = 225).met(night))
        assertFalse(goal.copy(goalMinutes = 406, uninterruptedGoal = 225).met(night))
    }

    @Test fun healthCombinesOverlapsAndExcludesAwakeStages() {
        val first = SleepSummary(at(2), at(5), healthConnect = true)
        val second = first.copy(bedtime = at(5, 15), wakeTime = at(9))
        val result = selectHealthSleep(listOf(second, first, first.copy(bedtime = at(3))), day,
            Instant.ofEpochMilli(at(10)), SleepSchedule(), zone)
        assertEquals(night.copy(healthConnect = true), result)
        assertEquals(result, healthNight(at(2), at(9), listOf(SleepSpan(at(5), at(5, 15)))))
        assertNull(healthNight(at(2), at(9), listOf(SleepSpan(at(2), at(9)))))
    }

    @Test fun manualTimesAcrossMidnightAndInvalidBreaks() {
        fun time(h: Int, m: Int = 0) = LocalTime.of(h, m)
        assertEquals(night.copy(edited = true), manualNight(day, listOf(time(2) to time(5), time(5, 15) to time(9)), zone))
        assertEquals(435, manualNight(day, listOf(time(22) to time(23), time(23, 45) to time(6)), zone)?.minutes)
        assertNull(manualNight(day, listOf(time(2) to time(6), time(5) to time(9)), zone))
        assertEquals(night, SleepSummary.parse(at(2), at(9), false, false, night.fields()["breaks"]))
        assertNull(SleepSummary.parse(at(2), at(9), false, false, listOf(at(5))))
        assertNull(SleepSummary.parse(at(2), at(9), false, false, listOf(at(5), at(4))))
    }

    @Test fun wrappedUsesAsleepTimeAndCountsTheNightOnce() {
        val habit = Habit("sleep", "Sleep", sleepSummaries = mapOf(day.toString() to night))
        val sleep = Wrapped(listOf(habit), day, at(10)).recap(day.year).sleep!!
        assertEquals(1, sleep.nights)
        assertEquals(1, sleep.splitNights)
        assertEquals(405, sleep.averageMinutes)
        assertEquals(225, sleep.uninterrupted.minutes)
    }
}
