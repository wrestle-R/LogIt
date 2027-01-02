package dev.logit.app

import java.time.Instant
import java.time.format.DateTimeFormatter

internal data class LimitOutcome(val earned: Boolean, val skipped: String?)

internal fun assessLimit(used: Long, threshold: Long, dayStart: Long, since: Long, access: Long,
                         zoneChange: Long, missingEvidence: String?): LimitOutcome {
    val skipped = when {
        since > dayStart -> "Rule started or changed mid-day"
        access > dayStart -> "Usage access or tracking interrupted"
        zoneChange > dayStart -> "Time zone changed"
        else -> missingEvidence
    }
    return LimitOutcome(skipped == null && used < threshold, skipped)
}

internal fun durationMinutes(hours: String, minutes: String): Int? {
    val h = hours.ifBlank { "0" }.toIntOrNull() ?: return null
    val m = minutes.ifBlank { "0" }.toIntOrNull() ?: return null
    if (h !in 0..24 || m !in 0..59) return null
    return (h * 60 + m).takeIf { it in 1..1440 }
}

internal data class LimitProgress(val used: Int?, val compact: String, val detail: String, val yesterday: String?)

internal fun ScreenLimit.progress(owner: String): LimitProgress {
    val blocked = when {
        !enabled -> "Limit paused"
        !PhoneTracking.automaticEnabled(owner) -> "Tracking paused"
        !AndroidUsage.allowed(Store.context) -> "Usage access needed"
        !AndroidUsage.screenEventsSupported -> "Full-day tracking requires Android 9 or later"
        else -> null
    }
    val target = formatUsageMinutes(minutes)
    if (blocked != null) return LimitProgress(null, blocked, "$target limit · $blocked", null)
    val today = Dates.todayDate()
    val used = PhoneTracking.reading(owner, id)?.takeIf { it.day == today.toString() }?.minutes
    val prior = PhoneTracking.reading(owner, id, yesterday = true)?.takeIf { it.day == today.minusDays(1).toString() }
    val yesterday = prior?.let {
        if (it.skipped != null) "Yesterday skipped · ${it.skipped}"
        else {
            val outcome = when {
                it.minutes >= minutes -> "Limit reached"
                activityId == null -> "Under limit"
                Store.habitsFor(owner).any { habit -> habit.id == activityId && habit.count(it.day) > 0 } ->
                    "Under limit · Logged"
                else -> "Under limit · No log yet"
            }
            "Yesterday · ${formatUsageMinutes(it.minutes)} · $outcome"
        }
    }
    val compact = if (used == null) "Waiting for usage" else "${formatUsageMinutes(used)} / $target"
    val firstDay = Instant.ofEpochMilli(since).atZone(Dates.zone).toLocalDate().let {
        if (Dates.startOfDay(it, Dates.zone).toEpochMilli() == since) it else it.plusDays(1)
    }
    val detail = when {
        used == null -> "Waiting for usage · $target limit"
        used >= minutes -> "$compact · Limit reached"
        else -> "$compact · ${formatUsageMinutes(minutes - used)} left"
    } + when {
        activityId == null -> " · No activity linked"
        today < firstDay -> " · First check after ${firstDay.format(DateTimeFormatter.ofPattern("d MMM"))} ends"
        used == null || used >= minutes -> ""
        else -> " · Checks after midnight"
    }
    return LimitProgress(used, compact, detail, yesterday)
}
