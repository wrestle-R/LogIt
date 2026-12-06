package dev.logit.app

import java.time.LocalDate

internal data class WrappedStreak(val start: LocalDate, val end: LocalDate, val days: Int)
internal data class WrappedLeader(val id: String, val name: String, val logs: Long, val streak: WrappedStreak)
internal data class WrappedPeakDay(val day: LocalDate, val logs: Long, val ties: Int)
internal data class WrappedWeekday(val index: Int, val dates: Int, val quiet: Int)
internal data class WrappedWeekdays(
    val start: LocalDate,
    val end: LocalDate,
    val days: Int,
    val weekdays: List<WrappedWeekday>,
    val quietest: List<Int>,
) {
    val quiet get() = weekdays.sumOf { it.quiet }
}
internal data class WrappedSleepNight(val day: LocalDate, val minutes: Int, val ties: Int)
internal data class WrappedSleep(
    val nights: Int,
    val averageMinutes: Int,
    val estimated: Int,
    val imported: Int,
    val edited: Int,
    val shortest: WrappedSleepNight,
    val longest: WrappedSleepNight,
)
internal data class WrappedDayHighlight(val day: LocalDate, val logs: Long, val names: List<String>, val ties: Int = 1)
internal data class WrappedDoubleAct(val names: List<String>, val days: Int)
internal data class WrappedComeback(val start: LocalDate, val end: LocalDate, val days: Int, val logs: Long, val ties: Int)
internal data class WrappedRhythmGroup(val dates: Int, val logged: Int)
internal data class WrappedRhythm(val weekday: WrappedRhythmGroup, val weekend: WrappedRhythmGroup)
internal data class WrappedHighlights(val firstMark: WrappedDayHighlight?, val peakDay: WrappedDayHighlight?, val doubleAct: WrappedDoubleAct?, val comeback: WrappedComeback?, val rhythm: WrappedRhythm?)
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
    val showSleep: Boolean,
    val highlights: WrappedHighlights,
) {
    val hasStory get() = days >= 2
    val hasGuess get() = hasStory && leadersTied == 1 && activities > 1
    val hasStreak get() = (streak?.days ?: 0) > 1
    val hasMonths get() = months.count { it > 0 } > 1
}

internal class Wrapped(
    activities: List<Habit>,
    private val today: LocalDate,
    private val sleepEnabled: Boolean = false,
    nowMillis: Long = System.currentTimeMillis(),
) {
    private data class History(val id: String, val name: String, val days: Map<LocalDate, Long>)

    private val history = activities.map { activity ->
        val days = mutableMapOf<LocalDate, Long>()
        activity.completions.forEach { key ->
            validDay(key)?.let { days[it] = 1 }
        }
        activity.counts.forEach { (key, count) ->
            if (count > 0) validDay(key)?.let { days[it] = count }
        }
        History(activity.id, activity.name, days)
    }

    private data class Night(val day: LocalDate, val summary: SleepSummary) {
        val duration get() = summary.wakeTime - summary.bedtime
    }

    private val firstLog = history.mapNotNull { it.days.keys.minOrNull() }.minOrNull()
    private val nights = activities.flatMap { activity ->
        activity.sleepSummaries.mapNotNull { (key, summary) ->
            val day = validDay(key) ?: return@mapNotNull null
            if (summary.bedtime <= 0 || summary.wakeTime <= summary.bedtime || summary.wakeTime > nowMillis ||
                summary.wakeTime - summary.bedtime !in 60_000L..86_400_000L
            ) return@mapNotNull null
            Night(day, summary)
        }
    }.sortedWith(compareByDescending<Night> { it.summary.sourcePriority }.thenBy { it.day }
        .thenByDescending { it.duration }.thenBy { it.summary.bedtime }).let { candidates ->
        val days = mutableSetOf<LocalDate>()
        val intervals = mutableSetOf<Pair<Long, Long>>()
        candidates.filter { (day, summary) ->
            val interval = summary.bedtime to summary.wakeTime
            if (day in days || interval in intervals) false
            else {
                days.add(day)
                intervals.add(interval)
                true
            }
        }
    }

    val years = (history.flatMap { activity -> activity.days.keys.map(LocalDate::getYear) } +
        nights.map { it.day.year } + today.year)
        .distinct().sortedDescending()

    private fun validDay(key: String): LocalDate? =
        runCatching { LocalDate.parse(key) }.getOrNull()?.takeIf {
            key.length == 10 && it.toString() == key && it <= today
        }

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
            WrappedLeader(activity.id, activity.name, days.values.sum(), streak)
        }.sortedWith(compareByDescending<WrappedLeader> { it.logs }.thenBy { it.id })
        val activityStreak = leaders.minWithOrNull(
            compareByDescending<WrappedLeader> { it.streak.days }.thenBy { it.streak.start }.thenBy { it.id }
        )
        val busiest = totals.entries.minWithOrNull(
            compareByDescending<Map.Entry<LocalDate, Long>> { it.value }.thenBy { it.key }
        )
        val peak = months.max()
        val inYear = nights.filter { it.day.year == year }
        fun extremeNight(longest: Boolean): WrappedSleepNight {
            val sorted = inYear.sortedWith(if (longest) compareByDescending<Night> { it.duration }.thenBy { it.day }
                else compareBy<Night> { it.duration }.thenBy { it.day })
            val night = sorted.first()
            return WrappedSleepNight(night.day, ((night.duration + 30_000L) / 60_000L).toInt(), inYear.count { it.duration == night.duration })
        }
        val sleep = inYear.takeIf { it.isNotEmpty() }?.let {
            WrappedSleep(
                nights = it.size,
                averageMinutes = ((it.sumOf(Night::duration) + it.size * 30_000L) / (it.size * 60_000L)).toInt(),
                estimated = it.count { night -> night.summary.sourcePriority == 0 },
                imported = it.count { night -> night.summary.sourcePriority == 1 },
                edited = it.count { night -> night.summary.sourcePriority == 2 },
                shortest = extremeNight(false),
                longest = extremeNight(true),
            )
        }
        val orderedDays = totals.keys.sorted()
        fun namesOn(day: LocalDate) = history.filter { (it.days[day] ?: 0) > 0 }.map { it.name }
        val firstMark = orderedDays.firstOrNull()?.takeIf { orderedDays.size >= 2 }?.let { WrappedDayHighlight(it, totals.getValue(it), namesOn(it)) }
        val peakDay = busiest?.takeIf { it.value > 1 && orderedDays.size >= 2 }?.let { WrappedDayHighlight(it.key, it.value, namesOn(it.key), totals.values.count { count -> count == it.value }) }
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
        val rhythm = weekdays?.takeIf { it.days >= 28 && totals.size >= 5 }?.let { WrappedRhythm(rhythmGroup(it.weekdays.take(5)), rhythmGroup(it.weekdays.drop(5))) }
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
            busiestMonths = months.indices.filter { months[it] > 0 && months[it] == peak },
            busiestDay = busiest?.let { WrappedPeakDay(it.key, it.value, totals.values.count { count -> count == it.value }) },
            weekdays = weekdays,
            highlights = WrappedHighlights(firstMark, peakDay, doubleAct, comeback, rhythm),
            sleep = sleep,
            showSleep = sleep != null || (sleepEnabled && year == today.year),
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
