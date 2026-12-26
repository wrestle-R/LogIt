package dev.logit.app

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.LocalDate

class WrappedTest {
    @Test fun habitHistoryCountsAndTotalsMatchTheMergeRuleForRandomizedInputs() {
        val random = java.util.Random(42L)
        val keys = listOf(
            "2019-12-31", "2020-02-29", "2020-03-01", "2023-12-31", "2024-01-01",
            "2024-02-29", "2024-03-01", "2025-12-31", "2026-01-01", "2026-02-29",
            "2026-12-25", "2026-12-26", "2026-12-27", "2027-01-01", "bad",
        )
        val values = longArrayOf(Long.MIN_VALUE, -1L, 0L, 1L, 3L, Long.MAX_VALUE)
        repeat(500) { trial ->
            val completions = List(random.nextInt(1, 20)) { keys[random.nextInt(keys.size)] }
            val counts = LinkedHashMap<String, Long>()
            repeat(random.nextInt(1, 20)) {
                counts[keys[random.nextInt(keys.size)]] = values[random.nextInt(values.size)]
            }
            val habit = Habit("h", "Habit", completions, counts)
            for (day in keys + "2021-06-01" + "2024-03-02" + "2026-12-28") {
                val expected = maxOf(counts[day] ?: 0L, if (day in completions) 1L else 0L)
                assertEquals("trial=$trial day=$day", expected, habit.count(day))
            }
            val expectedTotal = (completions.toSet() + counts.keys).sumOf { day ->
                maxOf(counts[day] ?: 0L, if (day in completions) 1L else 0L)
            }
            assertEquals("trial=$trial total", expectedTotal, habit.total())
        }
    }

    @Test fun positiveCountFastPathStillObservesMutableCountsAndLegacyCompletions() {
        val day = "2026-12-26"
        val counts = mutableMapOf(day to 4L)
        val habit = Habit("h", "Habit", List(12) { day }, counts)

        assertEquals(4L, habit.count(day))
        counts[day] = 0L
        assertEquals(1L, habit.count(day))
        assertEquals(1L, habit.total())
        counts[day] = -2L
        assertEquals(1L, habit.total())
        counts[day] = 5L
        assertEquals(5L, habit.count(day))
    }

    @Test fun peakActivityCountsUseTheSameDayAndCombineToItsTotal() {
        val day = "2025-05-27"
        val story = Wrapped(listOf(
            Habit("a", "Reading", listOf(day)),
            Habit("b", "Guitar", listOf(day), mapOf("2025-05-09" to 1L, day to 15L)),
            Habit("c", "Morning walks", listOf(day)),
            Habit("d", "Cooking", listOf("2025-05-09")),
        ), LocalDate.parse("2026-01-02")).recap(2025)
        val peak = story.highlights.peakDay!!
        assertEquals(listOf("Guitar" to 15L, "Reading" to 1L, "Morning walks" to 1L),
            peak.activities.map { it.name to it.logs })
        assertEquals(peak.logs, peak.activities.sumOf { it.logs })
        assertEquals(true, story.peakOnReturn)
    }

    @Test fun annualSleepIncludesSplitNightsOutsideTheLastThirty() {
        val nights = (1..31).associate { index ->
            val day = LocalDate.of(2025, 1, index).toString()
            val wake = Instant.parse("${day}T07:00:00Z").toEpochMilli()
            day to if (index == 1) SleepSummary(wake - 570 * 60_000L, wake,
                breaks = listOf(wake - 510 * 60_000L, wake - 480 * 60_000L))
            else SleepSummary(wake - 420 * 60_000L, wake)
        }
        val sleep = Wrapped(listOf(Habit("s", "Sleep", sleepSummaries = nights)),
            LocalDate.parse("2026-01-02")).recap(2025).sleep!!
        assertEquals(31, sleep.nights)
        assertEquals(1, sleep.splitNights)
        assertEquals(424, sleep.averageMinutes)
        assertEquals(540, sleep.longest.minutes)
        assertEquals(480, sleep.uninterrupted.minutes)
        assertEquals(30, sleep.chart.size)
        assertEquals(LocalDate.of(2025, 1, 2), sleep.chart.first().day)
        assertEquals(true, sleep.chart.all { it.total == it.uninterrupted })
    }

    @Test fun aComebackLeadsIntoThePeakOnlyWhenBothChaptersShowTheSameDate() {
        fun recap(first: Long, back: Long) = Wrapped(listOf(
            Habit("g", "Guitar", emptyList(), mapOf("2025-05-09" to first, "2025-05-27" to back))
        ), LocalDate.parse("2026-01-02")).recap(2025)
        val story = recap(1, 17)
        assertEquals(17, story.highlights.comeback?.days)
        assertEquals(17L, story.highlights.peakDay?.logs)
        assertEquals(true, story.peakOnReturn)
        assertEquals(false, recap(17, 17).peakOnReturn)
        assertEquals(false, recap(1, 1).peakOnReturn)
        assertEquals(false, Wrapped(emptyList(), LocalDate.parse("2026-01-02")).recap(2025).peakOnReturn)
    }

    @Test fun aFiftyThirdWednesdayAndRepeatLogsDoNotBreakAWeekdayTie() {
        val days = (1..7).map { "2025-01-0$it" }
        val recap = Wrapped(listOf(
            Habit("a", "Read", days, mapOf("2025-01-01" to 30L)),
            Habit("b", "Walk", listOf("2025-01-01")),
        ), LocalDate.parse("2026-01-01")).recap(2025)
        assertEquals(7, recap.leaders.first().activeDays)
        assertEquals(36L, recap.leaders.first().logs)
        assertEquals((0..6).toList(), recap.weekdays?.busiest)
        assertNull(recap.highlights.rhythm?.lead)
    }

    @Test fun weekdayHighlightsCountFinishedDatesAndRhythmComparesRates() {
        val days = listOf("2026-01-03", "2026-01-10", "2026-01-17", "2026-01-24", "2026-01-31", "2026-02-01")
        val recap = Wrapped(listOf(Habit("a", "Read", days)), LocalDate.parse("2026-02-01")).recap(2026)
        assertEquals(6, recap.leaders.first().activeDays)
        assertEquals(listOf(5), recap.weekdays?.busiest)
        assertEquals(5, recap.highlights.rhythm?.weekend?.logged)
        assertEquals(WrappedRhythm.Lead.WEEKEND, recap.highlights.rhythm?.lead)
    }

    @Test fun weekdayChaptersUseOnlyCompletedDateSamples() {
        val today = LocalDate.parse("2026-12-26")
        fun recap(vararg dates: String) = Wrapped(listOf(Habit("read", "Read", dates.toList())), today).recap(2026)
        assertEquals(false, recap("2026-01-01", "2026-12-26").hasWeekdays)
        assertEquals(false, recap("2026-12-22", "2026-12-23").hasWeekdays)
        assertEquals(true, recap("2026-01-01", "2026-01-02").hasWeekdays)
        assertNull(recap("2026-01-01", "2026-01-02", "2026-01-03", "2026-01-04", "2026-12-26").highlights.rhythm)
    }

    @Test fun aDuplicateSleepIntervalCannotUnlockTwoYears() {
        val wake = Instant.parse("2026-01-01T06:00:00Z").toEpochMilli()
        val night = SleepSummary(wake - 28_800_000, wake)
        val today = LocalDate.parse("2026-12-26")
        val habits = listOf(Habit("sleep", "Sleep", sleepSummaries = mapOf(
            "2025-12-31" to night.copy(edited = true),
            "2026-01-01" to night,
        )))
        assertEquals(false, hasWrappedData(habits, 2026, today, wake))
        assertEquals(2025, wrappedReplayYear(habits, today, wake))
    }

    @Test fun omitsDoubleActWhenSecondPlaceTies() {
        val days = listOf("2026-01-01", "2026-01-02", "2026-01-03")
        val recap = Wrapped(listOf(
            Habit("a", "Read", days, mapOf("2026-01-01" to 3L)),
            Habit("b", "Walk", days),
            Habit("c", "Run", listOf("2026-02-01", "2026-02-02", "2026-02-03")),
        ), LocalDate.parse("2026-12-26")).recap(2026)
        assertNull(recap.highlights.doubleAct)
    }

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

    @Test fun equalStreaksKeepTheEarliestRunAcrossLeapDayAndUnorderedDuplicates() {
        val recap = Wrapped(listOf(Habit("read", "Read", listOf(
            "2024-03-11", "2024-02-29", "2024-03-09", "2024-02-28",
            "2024-03-10", "2024-03-02", "2024-03-08", "2024-03-01",
            "2024-02-29",
        ))), LocalDate.parse("2024-03-11")).recap(2024)

        val earliest = WrappedStreak(LocalDate.parse("2024-02-28"), LocalDate.parse("2024-03-02"), 4)
        assertEquals(earliest, recap.activityStreak?.streak)
        assertEquals(earliest, recap.streak)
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

    @Test fun ranksWeekdayRatesWithinCompletedDatesAndPreservesTies() {
        val logs = listOf(1, 2, 3, 6, 7, 10, 13, 14, 16).map { "2024-01-${it.toString().padStart(2, '0')}" }
        val report = Wrapped(listOf(Habit("walk", "Walk", logs)), LocalDate.parse("2024-01-16"))
            .recap(2024).weekdays!!
        assertEquals(LocalDate.parse("2024-01-01"), report.start)
        assertEquals(LocalDate.parse("2024-01-15"), report.end)
        assertEquals(listOf(WrappedWeekday(0, 3, 2), WrappedWeekday(1, 2, 1)), report.weekdays.take(2))
        assertEquals(listOf(3, 4), report.quietest)
    }

    @Test fun keepsSparseAndConsistentWeekdaysAndSkipsAnEmptyWindow() {
        val activity = Habit("walk", "Walk", listOf("2023-12-31", "2024-01-01"))
        fun report(today: String) = Wrapped(listOf(activity), LocalDate.parse(today)).recap(2024).weekdays
        val sparse = report("2024-01-03")!!
        assertEquals(2, sparse.days)
        assertEquals(1, sparse.quiet)
        assertEquals(emptyList<Int>(), sparse.quietest)
        assertEquals(0, report("2024-01-02")!!.quiet)
        assertNull(report("2024-01-01"))
    }

    @Test fun countsUniqueValidSleepIntervalsAndKeepsSourceCounts() {
        val first = Instant.parse("2024-01-01T08:00:00Z").toEpochMilli()
        val day = 86_400_000L
        fun night(wake: Long, hours: Int) = SleepSummary(wake - hours * 3_600_000L, wake)
        val history = Wrapped(listOf(
            Habit("tracked", "Rest", sleepSummaries = mapOf(
                "2023-12-31" to night(first - day, 7),
                "2024-01-01" to night(first, 5),
                "2024-01-02" to night(first + day, 6).copy(healthConnect = true),
                "2024-01-03" to night(first + 2 * day, 7),
                "2024-01-04" to night(first + 3 * day, 25),
                "2024-01-05" to night(first + 4 * day, 0),
                "2024-01-06" to night(first + 5 * day + 1, 6),
                "2024-01-07" to night(first + 5 * day, 6),
                "2024-02-30" to night(first + 4 * day, 6),
            )),
            Habit("duplicate", "Night notes", sleepSummaries = mapOf(
                "2024-01-01" to night(first, 8).copy(edited = true, healthConnect = true),
                "2024-01-03" to night(first + day, 6),
            )),
        ), LocalDate.parse("2024-01-06"), nowMillis = first + 5 * day)
        assertEquals(listOf(2024, 2023), history.years)
        assertEquals(WrappedSleep(3, 420, 1, 1, 1, WrappedSleepNight(LocalDate.parse("2024-01-02"), 360, 1), WrappedSleepNight(LocalDate.parse("2024-01-01"), 480, 1),
            WrappedSleepNight(LocalDate.parse("2024-01-01"), 480, 1), 0,
            listOf(8L, 6L, 7L).mapIndexed { index, hours ->
                WrappedChartNight(LocalDate.of(2024, 1, index + 1), hours * 3_600_000L, hours * 3_600_000L)
            }), history.recap(2024).sleep)
        assertEquals(1, history.recap(2023).sleep?.nights)
    }

    @Test fun aSleepActivityWithoutSavedNightsHasNoSleepStats() {
        val habits = listOf(Habit("unrelated", "Sleep", listOf("2024-01-02")))
        val recap = Wrapped(habits, LocalDate.parse("2024-01-06")).recap(2024)
        assertNull(recap.sleep)
        assertEquals(1L, recap.logs)
    }

    @Test fun sleepHighlightsKeepTiesAndSingleNights() {
        fun night(day: Int, hours: Int): SleepSummary {
            val wake = java.time.Instant.parse("2024-01-${day.toString().padStart(2, '0')}T08:00:00Z").toEpochMilli()
            return SleepSummary(wake - hours * 3_600_000L, wake)
        }
        val habit = Habit("s", "Rest", sleepSummaries = mapOf("2024-01-01" to night(1, 9), "2024-01-02" to night(2, 5), "2024-01-03" to night(3, 9)))
        val sleep = Wrapped(listOf(habit), LocalDate.parse("2024-01-05")).recap(2024).sleep!!
        assertEquals(WrappedSleepNight(LocalDate.parse("2024-01-01"), 540, 2), sleep.longest)
        assertEquals(WrappedSleepNight(LocalDate.parse("2024-01-02"), 300, 1), sleep.shortest)
        val single = Wrapped(listOf(habit.copy(sleepSummaries = mapOf("2024-01-01" to night(1, 9)))), LocalDate.parse("2024-01-05")).recap(2024).sleep!!
        assertEquals(single.shortest, single.longest)
    }

    @Test fun extraChaptersUseRecordedOverlapAndReturnedGaps() {
        val habits = listOf(Habit("a", "Read", counts = mapOf("2026-01-01" to 10L, "2026-01-02" to 1L, "2026-01-03" to 1L, "2026-01-12" to 2L)), Habit("b", "Walk", completions = listOf("2026-01-01", "2026-01-02", "2026-01-03")))
        val history = Wrapped(habits, LocalDate.parse("2026-02-01"))
        val recap = history.recap(2026)
        assertEquals(WrappedDoubleAct(listOf("Read", "Walk"), 3), recap.highlights.doubleAct)
        assertEquals(WrappedComeback(LocalDate.parse("2026-01-03"), LocalDate.parse("2026-01-12"), 8, 2L, 1), recap.highlights.comeback)
        assertEquals(11L, recap.highlights.peakDay?.logs)
        assertEquals(recap, history.recap(2026))
        assertEquals(true, recap === history.recap(2026))
        assertNull(Wrapped(emptyList(), LocalDate.parse("2026-12-26")).recap(2026).highlights.firstMark)
    }
    @Test fun wrappedUnlocksOnDecember25AndRemainsReplayableNextYear() {
        assertEquals(2025, releasedWrappedYear(LocalDate.parse("2026-12-24")))
        assertEquals(2026, releasedWrappedYear(LocalDate.parse("2026-12-25")))
        assertEquals(2026, releasedWrappedYear(LocalDate.parse("2027-01-01")))
        assertEquals(2026, releasedWrappedYear(LocalDate.parse("2027-12-24")))
        assertEquals(2027, releasedWrappedYear(LocalDate.parse("2027-12-25")))
    }

    @Test fun wrappedAccessMatchesDateAndCrossYearSleepBoundaries() {
        val today = LocalDate.of(2026, 12, 26)
        assertEquals(LocalDate.of(2000, 2, 29), wrappedRecordDay("2000-02-29", today))
        assertEquals(LocalDate.of(0, 2, 29), wrappedRecordDay("0000-02-29", today))
        assertNull(wrappedRecordDay("1900-02-29", today))
        assertNull(wrappedRecordDay("2026-02-29", today))
        assertNull(wrappedRecordDay("2026-1-01", today))
        assertNull(wrappedRecordDay("2026-12-27", today))
        assertNull(wrappedRecordDay("٢٠٢٦-٠١-٠١", today))

        // Match legacy prefix behavior for years under 1000 while keeping sleep year matching exact.
        val zeroYearCompletion = listOf(Habit("a", "A", completions = listOf("0000-01-01", "0001-01-01")))
        assertEquals(false, hasWrappedData(zeroYearCompletion, 0, today))
        assertEquals(false, hasWrappedData(zeroYearCompletion, 1, today))
        val wake = Instant.parse("2026-01-01T06:00:00Z").toEpochMilli()
        val zeroYearSleep = listOf(Habit("s", "S", sleepSummaries = mapOf("0000-01-01" to SleepSummary(wake - 28_800_000L, wake))))
        assertEquals(true, hasWrappedData(zeroYearSleep, 0, today, wake))

        // Transitive cross-year sleep dedup: edited 2026-01-02 removes I1 on 2025-12-30, letting I2 suppress 2026-01-01.
        val i1 = SleepSummary(wake - 32_400_000L, wake - 3_600_000L)
        val i2 = SleepSummary(wake - 28_800_000L, wake)
        val transitive = listOf(
            Habit("a", "A", sleepSummaries = mapOf("2026-01-02" to i1.copy(edited = true), "2025-12-30" to i2)),
            Habit("b", "B", sleepSummaries = mapOf("2025-12-30" to i1.copy(healthConnect = true), "2026-01-01" to i2)),
        )
        assertEquals(listOf(LocalDate.of(2026, 1, 2), LocalDate.of(2025, 12, 30)),
            wrappedSleepNights(transitive, today, wake).map { it.day })
        assertEquals(true, hasWrappedData(transitive, 2026, today, wake))
    }

}
