package dev.logit.app

import java.time.LocalDate

internal fun releasedWrappedYear(today: LocalDate) = today.year - if (today < LocalDate.of(today.year, 12, 25)) 1 else 0

private fun yearPrefix(key: String): Int? {
    if (key.length != 10 || key[4] != '-') return null
    var year = 0
    for (i in 0 until 4) {
        val digit = key[i] - '0'
        if (digit !in 0..9) return null
        year = year * 10 + digit
    }
    return year
}

internal fun hasWrappedData(
    habits: List<Habit>,
    year: Int,
    today: LocalDate = LocalDate.now(),
    now: Long = System.currentTimeMillis(),
): Boolean {
    val prefix = "$year-"
    fun valid(day: String) = day.startsWith(prefix) && wrappedRecordDay(day, today) != null
    if (habits.any { habit -> habit.completions.any(::valid) || habit.counts.any { (day, count) -> count > 0 && valid(day) } }) return true
    return wrappedSleepNights(habits, today, now).any { it.day.year == year }
}

internal fun wrappedReplayYear(habits: List<Habit>, today: LocalDate, now: Long = System.currentTimeMillis()): Int? {
    val released = releasedWrappedYear(today)
    var newest: Int? = null
    fun considerKey(key: String) {
        val prefix = yearPrefix(key) ?: return
        if (prefix <= (newest ?: 0) || prefix > released) return
        val year = wrappedRecordDay(key, today)?.year ?: return
        if (year > (newest ?: 0) && year <= released) newest = year
    }
    for (habit in habits) {
        habit.completions.forEach(::considerKey)
        habit.counts.forEach { (day, count) ->
            if (count > 0) considerKey(day)
        }
    }
    if (newest == released) return newest
    wrappedSleepNights(habits, today, now).forEach { night ->
        val year = night.day.year
        if (year > (newest ?: 0) && year <= released) newest = year
    }
    return newest
}

internal fun wrappedRecordDay(key: String, today: LocalDate): LocalDate? {
    if (key.length != 10) return null
    return runCatching { LocalDate.parse(key) }.getOrNull()?.takeIf {
        it.toString() == key && it <= today
    }
}

internal data class WrappedNight(val day: LocalDate, val summary: SleepSummary) {
    val duration get() = summary.duration
}

internal fun wrappedSleepNights(activities: List<Habit>, today: LocalDate, nowMillis: Long) =
    activities.flatMap { activity ->
        activity.sleepSummaries.mapNotNull { (key, summary) ->
            val day = wrappedRecordDay(key, today) ?: return@mapNotNull null
            if (summary.bedtime <= 0 || summary.wakeTime <= summary.bedtime || summary.wakeTime > nowMillis ||
                summary.wakeTime - summary.bedtime !in 60_000L..86_400_000L || summary.duration < 60_000L
            ) return@mapNotNull null
            WrappedNight(day, summary)
        }
    }.sortedWith(compareByDescending<WrappedNight> { it.summary.sourcePriority }.thenBy { it.day }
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
