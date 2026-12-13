package dev.logit.app

import java.time.LocalDate

internal data class WrappedStreak(val start: LocalDate, val end: LocalDate, val days: Int)
internal data class WrappedLeader(val id: String, val name: String, val logs: Long, val activeDays: Int, val streak: WrappedStreak)
internal data class WrappedPeakDay(val day: LocalDate, val logs: Long, val ties: Int)
internal data class WrappedWeekday(val index: Int, val dates: Int, val quiet: Int) {
    val logged get() = dates - quiet
}
internal data class WrappedWeekdays(
    val start: LocalDate,
    val end: LocalDate,
    val days: Int,
    val weekdays: List<WrappedWeekday>,
    val quietest: List<Int>,
) {
    val quiet get() = weekdays.sumOf { it.quiet }
    val logged get() = days - quiet
    val busiest: List<Int> = weekdays.maxOf { it.logged }.let { most ->
        weekdays.filter { most > 0 && it.logged == most }.map { it.index }
    }
}
internal data class WrappedSleepNight(val day: LocalDate, val minutes: Int, val ties: Int)
internal data class WrappedChartNight(val day: LocalDate, val total: Long, val uninterrupted: Long)
internal data class WrappedSleep(
    val nights: Int,
    val averageMinutes: Int,
    val estimated: Int,
    val imported: Int,
    val edited: Int,
    val shortest: WrappedSleepNight,
    val longest: WrappedSleepNight,
    val uninterrupted: WrappedSleepNight,
    val splitNights: Int,
    val chart: List<WrappedChartNight>,
)
internal data class WrappedFirstMark(val day: LocalDate, val names: List<String>)
internal data class WrappedActivityTotal(val name: String, val logs: Long)
internal data class WrappedDayHighlight(val day: LocalDate, val logs: Long, val activities: List<WrappedActivityTotal>, val ties: Int)
internal data class WrappedDoubleAct(val names: List<String>, val days: Int)
internal data class WrappedComeback(val start: LocalDate, val end: LocalDate, val days: Int, val logs: Long, val ties: Int)
internal data class WrappedRhythmGroup(val dates: Int, val logged: Int)
internal data class WrappedRhythm(val weekday: WrappedRhythmGroup, val weekend: WrappedRhythmGroup) {
    enum class Lead { WEEKDAY, WEEKEND }
    // Keep differences under two percentage points in the weekly breakdown.
    val lead: Lead? = (weekday.logged * weekend.dates - weekend.logged * weekday.dates).let { difference ->
        when {
            kotlin.math.abs(difference) * 50 < weekday.dates * weekend.dates -> null
            difference > 0 -> Lead.WEEKDAY
            else -> Lead.WEEKEND
        }
    }
}
internal data class WrappedHighlights(val firstMark: WrappedFirstMark?, val peakDay: WrappedDayHighlight?, val doubleAct: WrappedDoubleAct?, val comeback: WrappedComeback?, val rhythm: WrappedRhythm?)
internal data class WrappedRecap(
    val year: Int,
    val logs: Long,
    val days: Int,
    val dailyTotals: Map<LocalDate, Long>,
    val activities: Int,
    val leaders: List<WrappedLeader>,
    val leadersTied: Int,
    val activityStreak: WrappedLeader?,
    val streak: WrappedStreak?,
    val months: List<Long>,
    val busiestMonths: List<Int>,
    val busiestDay: WrappedPeakDay?,
    val weekdays: WrappedWeekdays?,
    val sleep: WrappedSleep?,
    val highlights: WrappedHighlights,
) {
    val hasStory get() = days >= 2
    val hasGuess get() = hasStory && leadersTied == 1 && activities > 1
    val hasStreak get() = (streak?.days ?: 0) > 1
    val hasWeekdays get() = weekdays != null && weekdays.days >= 14 && weekdays.logged >= 2
    val hasMonths get() = months.count { it > 0 } > 1
    val peakOnReturn get() = highlights.comeback != null && highlights.peakDay?.day == highlights.comeback.end
}

internal class Wrapped(
    activities: List<Habit>,
    private val today: LocalDate,
    nowMillis: Long = System.currentTimeMillis(),
) {
    private data class History(val id: String, val name: String, val days: Map<LocalDate, Long>)

    private val history = run {
        val calendarDays = mutableMapOf<String, LocalDate?>()
        fun observedDay(key: String): LocalDate? {
            if (key in calendarDays) return calendarDays[key]
            return wrappedRecordDay(key, today).also { calendarDays[key] = it }
        }
        activities.map { activity ->
            val days = mutableMapOf<LocalDate, Long>()
            activity.completions.forEach { key ->
                observedDay(key)?.let { days[it] = 1 }
            }
            activity.counts.forEach { (key, count) ->
                if (count > 0) observedDay(key)?.let { days[it] = count }
            }
            History(activity.id, activity.name, days)
        }
    }

    private val firstLog = history.mapNotNull { it.days.keys.minOrNull() }.minOrNull()
    private val nights = wrappedSleepNights(activities, today, nowMillis)

    val years = (history.flatMap { activity -> activity.days.keys.map(LocalDate::getYear) } +
        nights.map { it.day.year } + today.year)
        .distinct().sortedDescending()

    private val recaps = mutableMapOf<Int, WrappedRecap>()
    fun recap(year: Int): WrappedRecap = recaps.getOrPut(year) { buildRecap(year) }
    private fun buildRecap(year: Int): WrappedRecap {
        val totals = mutableMapOf<LocalDate, Long>()
        val months = MutableList(12) { 0L }
        val leaders = history.mapNotNull { activity ->
            val days = activity.days.filterKeys { it.year == year }
            val streak = longest(days.keys) ?: return@mapNotNull null
            for ((day, count) in days) {
                totals[day] = (totals[day] ?: 0) + count
                months[day.monthValue - 1] += count
            }
            WrappedLeader(activity.id, activity.name, days.values.sum(), days.size, streak)
        }.sortedWith(compareByDescending<WrappedLeader> { it.logs }.thenBy { it.id })
        val activityStreak = leaders.minWithOrNull(
            compareByDescending<WrappedLeader> { it.streak.days }.thenBy { it.streak.start }.thenBy { it.id }
        )
        val busiest = totals.entries.minWithOrNull(
            compareByDescending<Map.Entry<LocalDate, Long>> { it.value }.thenBy { it.key }
        )
        val peakMonthLogs = months.max()
        val inYear = nights.filter { it.day.year == year }
        fun extremeNight(longest: Boolean, stretch: Boolean = false): WrappedSleepNight {
            fun length(night: WrappedNight) = if (stretch) night.summary.longest else night.duration
            val sorted = inYear.sortedWith(if (longest) compareByDescending<WrappedNight> { length(it) }.thenBy { it.day }
                else compareBy<WrappedNight> { length(it) }.thenBy { it.day })
            val night = sorted.first()
            return WrappedSleepNight(night.day, ((length(night) + 30_000L) / 60_000L).toInt(), inYear.count { length(it) == length(night) })
        }
        val sleep = inYear.takeIf { it.isNotEmpty() }?.let {
            WrappedSleep(
                nights = it.size,
                averageMinutes = ((it.sumOf(WrappedNight::duration) + it.size * 30_000L) / (it.size * 60_000L)).toInt(),
                estimated = it.count { night -> night.summary.sourcePriority == 0 },
                imported = it.count { night -> night.summary.sourcePriority == 1 },
                edited = it.count { night -> night.summary.sourcePriority == 2 },
                shortest = extremeNight(false),
                longest = extremeNight(true),
                uninterrupted = extremeNight(true, stretch = true),
                splitNights = it.count { night -> night.summary.breaks.isNotEmpty() },
                chart = it.sortedBy(WrappedNight::day).takeLast(30).map { night -> WrappedChartNight(night.day, night.duration, night.summary.longest) },
            )
        }
        val orderedDays = totals.keys.sorted()
        val firstMark = orderedDays.firstOrNull()?.takeIf { orderedDays.size >= 2 }?.let { day ->
            WrappedFirstMark(day, history.filter { day in it.days }.map { it.name })
        }
        val busiestDay = busiest?.let { WrappedPeakDay(it.key, it.value, totals.values.count { count -> count == it.value }) }
        val peakDay = busiestDay?.takeIf { it.logs > 1 && orderedDays.size >= 2 }?.let { peak ->
            val activities = history.mapNotNull { row ->
                row.days[peak.day]?.let { WrappedActivityTotal(row.name, it) }
            }.sortedByDescending { it.logs }
            WrappedDayHighlight(peak.day, peak.logs, activities, peak.ties)
        }
        val topTwo = leaders.take(2)
        val daysById = history.associate { it.id to it.days.keys }
        val together = if (topTwo.size == 2) orderedDays.count { day -> topTwo.all { day in daysById.getValue(it.id) } } else 0
        val distinctTopTwo = topTwo.size == 2 && topTwo[0].logs > topTwo[1].logs && topTwo[1].logs != leaders.getOrNull(2)?.logs
        val doubleAct = if (distinctTopTwo && together >= 3) WrappedDoubleAct(topTwo.map { it.name }, together) else null
        var comeback: WrappedComeback? = null
        orderedDays.zipWithNext().forEach { (before, after) ->
            val gap = java.time.temporal.ChronoUnit.DAYS.between(before, after).toInt() - 1
            val best = comeback
            if (gap >= 7 && (best == null || gap > best.days)) comeback = WrappedComeback(before, after, gap, totals.getValue(after), 1)
            else if (best != null && gap == best.days) comeback = best.copy(ties = best.ties + 1)
        }
        val weekdays = quietWeekdays(year, totals)
        fun rhythmGroup(rows: List<WrappedWeekday>) = WrappedRhythmGroup(rows.sumOf { it.dates }, rows.sumOf { it.dates - it.quiet })
        val rhythm = weekdays?.takeIf { it.days >= 28 && it.logged >= 5 }?.let { WrappedRhythm(rhythmGroup(it.weekdays.take(5)), rhythmGroup(it.weekdays.drop(5))) }
        return WrappedRecap(
            year = year,
            logs = months.sum(),
            days = totals.size,
            dailyTotals = totals.toMap(),
            activities = leaders.size,
            leaders = leaders.take(4),
            leadersTied = leaders.count { it.logs == leaders.firstOrNull()?.logs },
            activityStreak = activityStreak,
            streak = longest(totals.keys),
            months = months,
            busiestMonths = months.indices.filter { months[it] > 0 && months[it] == peakMonthLogs },
            busiestDay = busiestDay,
            weekdays = weekdays,
            highlights = WrappedHighlights(firstMark, peakDay, doubleAct, comeback, rhythm),
            sleep = sleep,
        )
    }

    private fun quietWeekdays(year: Int, totals: Map<LocalDate, Long>): WrappedWeekdays? {
        if (year > today.year || firstLog == null) return null
        val start = maxOf(firstLog, LocalDate.of(year, 1, 1))
        val end = if (year < today.year) LocalDate.of(year, 12, 31) else today.minusDays(1)
        if (start > end) return null
        val dates = IntArray(7)
        val quiet = IntArray(7)
        var day = start
        var count = 0
        while (day <= end) {
            val index = day.dayOfWeek.value - 1
            dates[index]++
            if (day !in totals) quiet[index]++
            count++
            day = day.plusDays(1)
        }
        val rows = dates.indices.map { WrappedWeekday(it, dates[it], quiet[it]) }
        val byRate = Comparator<WrappedWeekday> { a, b ->
            (a.quiet * b.dates).compareTo(b.quiet * a.dates)
        }
        val peak = rows.maxWith(byRate)
        val quietest = if (count >= 14 && peak.quiet > 0) rows.filter { byRate.compare(it, peak) == 0 }
            .map { it.index } else emptyList()
        return WrappedWeekdays(start, end, count, rows, quietest)
    }

    private fun longest(days: Set<LocalDate>): WrappedStreak? {
        var best: WrappedStreak? = null
        var run: WrappedStreak? = null
        for (day in days.sorted()) {
            val previous = run
            run = if (previous != null && previous.end.plusDays(1) == day) {
                WrappedStreak(previous.start, day, previous.days + 1)
            } else {
                WrappedStreak(day, day, 1)
            }
            if (run.days > (best?.days ?: 0)) best = run
        }
        return best
    }
}
