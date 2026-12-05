package dev.logit.app

import java.time.LocalDate

internal data class WrappedStreak(val start: LocalDate, val end: LocalDate, val days: Int)
internal data class WrappedLeader(val id: String, val name: String, val logs: Long, val streak: WrappedStreak)
internal data class WrappedPeakDay(val day: LocalDate, val logs: Long, val ties: Int)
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
) {
    val hasStory get() = days >= 2
    val hasGuess get() = hasStory && leadersTied == 1 && activities > 1
    val hasStreak get() = (streak?.days ?: 0) > 1
    val hasMonths get() = months.count { it > 0 } > 1
}

internal class Wrapped(activities: List<Habit>, private val today: LocalDate) {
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

    val years = (history.flatMap { activity -> activity.days.keys.map(LocalDate::getYear) } + today.year)
        .distinct().sortedDescending()

    private fun validDay(key: String): LocalDate? =
        runCatching { LocalDate.parse(key) }.getOrNull()?.takeIf {
            key.length == 10 && it.toString() == key && it <= today
        }

    fun recap(year: Int): WrappedRecap {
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
        )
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
