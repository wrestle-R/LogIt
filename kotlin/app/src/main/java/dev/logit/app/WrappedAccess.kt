package dev.logit.app

import java.time.LocalDate

internal fun releasedWrappedYear(today: LocalDate) = today.year - if (today < LocalDate.of(today.year, 12, 25)) 1 else 0
internal fun hasWrappedData(habits: List<Habit>, year: Int, today: LocalDate = LocalDate.now(), now: Long = System.currentTimeMillis()): Boolean {
    fun valid(key: String): Boolean = runCatching { LocalDate.parse(key) }.getOrNull()?.let { key.length == 10 && it.toString() == key && it.year == year && it <= today } == true
    return habits.any { habit -> habit.completions.any(::valid) || habit.counts.any { (day, count) -> valid(day) && count > 0 } || habit.sleepSummaries.any { (day, night) -> valid(day) && night.bedtime > 0 && night.wakeTime <= now && night.wakeTime - night.bedtime in 60_000L..86_400_000L } }
}

internal fun wrappedReplayYear(habits: List<Habit>, today: LocalDate): Int? {
    val released = releasedWrappedYear(today)
    val years = mutableSetOf<Int>()
    habits.forEach { habit -> (habit.completions + habit.counts.keys + habit.sleepSummaries.keys).forEach { key ->
        key.take(4).toIntOrNull()?.takeIf { it in 1..released }?.let(years::add)
    } }
    return years.sortedDescending().firstOrNull { hasWrappedData(habits, it, today) }
}
