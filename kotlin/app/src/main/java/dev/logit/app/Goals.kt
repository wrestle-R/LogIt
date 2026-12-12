package dev.logit.app

import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.temporal.TemporalAdjusters

data class Goal(val period: String, val target: Int, val since: String) {
    fun fields() = mapOf("period" to period, "target" to target, "since" to since)

    companion object {
        fun parse(period: String?, target: Number?, since: String?): Goal? {
            val amount = target?.toInt() ?: return null
            if (period !in listOf("daily", "weekly") || amount !in 1..999 || target.toDouble() != amount.toDouble()) return null
            return Goal(period!!, amount, since.orEmpty())
        }
    }
}

fun LocalDate.monday(): LocalDate = with(TemporalAdjusters.previousOrSame(DayOfWeek.MONDAY))

fun Habit.goalCount(day: LocalDate): Long {
    val start = if (goal?.period == "weekly") day.monday() else day
    return (0..(day.toEpochDay() - start.toEpochDay())).sumOf { count(start.plusDays(it).toString()) }
}

fun Habit.goalLabel(day: LocalDate): String? = goal?.let {
    "${goalCount(day)} of ${it.target} ${if (it.period == "weekly") "this week" else "today"}"
}

internal data class HealthGoal(val metric: HealthMetric, val target: Int, val amount: Long?, val uninterrupted: Boolean = false) {
    val targetLabel: String get() = when (metric) {
        HealthMetric.Steps -> "${metric.formatValue(target.toLong())} per day"
        HealthMetric.Walking -> "${metric.formatValue(target.toLong())} per walk"
        HealthMetric.Running -> "${metric.formatValue(target.toLong())} per run"
        HealthMetric.Sleep -> if (uninterrupted) "${metric.formatValue(target.toLong())} uninterrupted"
            else "${metric.formatValue(target.toLong())} minimum sleep"
    }

    val progressLabel: String get() {
        val current = amount ?: return targetLabel
        val value = if (metric == HealthMetric.Steps) NumberFormat.getIntegerInstance().format(current)
            else metric.formatValue(current)
        val progress = "$value / ${metric.formatValue(target.toLong())}"
        return when (metric) {
            HealthMetric.Walking -> "$progress per walk"
            HealthMetric.Running -> "$progress per run"
            HealthMetric.Sleep -> if (uninterrupted) "$progress uninterrupted" else "$progress sleep"
            HealthMetric.Steps -> "$progress today"
        }
    }
}

internal fun Habit.healthGoals(owner: String, day: String = Dates.today()): List<HealthGoal> = buildList {
    PhoneTracking.sleep(owner)?.takeIf { it.activityId == id }?.let {
        val night = PhoneTracking.summary(owner, this@healthGoals, day)
        add(HealthGoal(HealthMetric.Sleep, it.goalMinutes, night?.minutes?.toLong()))
        it.uninterruptedGoal?.let { target ->
            add(HealthGoal(HealthMetric.Sleep, target, night?.uninterruptedMinutes?.toLong(), uninterrupted = true))
        }
    }
    for (metric in HealthMetric.entries) {
        if (metric == HealthMetric.Sleep) continue
        val rule = HealthTracking.rule(owner, metric)?.takeIf { it.activityId == id } ?: continue
        val amount = if (day == Dates.today()) HealthTracking.todayValue(owner, metric) else null
        add(HealthGoal(metric, rule.target, amount))
    }
}

internal fun reminderSlot(now: java.time.ZonedDateTime, start: Int, missed: Boolean): Pair<LocalDate, Boolean>? {
    val minutes = now.hour * 60 + now.minute
    if (minutes < start || minutes >= start + 180) return null
    return now.toLocalDate().minusDays(if (missed) 1 else 0) to missed
}

internal fun Habit.needsReminder(day: LocalDate): Boolean {
    val active = goal ?: return false
    if (active.period == "weekly" && day.dayOfWeek != DayOfWeek.SUNDAY) return false
    return active.since <= day.toString() && goalCount(day) < active.target
}
