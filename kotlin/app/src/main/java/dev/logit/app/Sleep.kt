package dev.logit.app

import java.time.Duration
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import org.json.JSONArray

internal val sleepBreakLimit = Duration.ofHours(1).toMillis()

internal data class SleepSpan(val start: Long, val end: Long) {
    val duration get() = end - start
}

// Keep the original outer timestamps. Each pair in breaks is awake from / asleep again.
// A flat list works in Firestore, the offline JSON cache and older single-session records.
data class SleepSummary(
    val bedtime: Long,
    val wakeTime: Long,
    val edited: Boolean = false,
    val healthConnect: Boolean = false,
    val breaks: List<Long> = emptyList(),
) {
    internal val spans get() = (listOf(bedtime) + breaks + wakeTime).chunked(2).map { SleepSpan(it[0], it[1]) }
    internal val duration get() = spans.sumOf(SleepSpan::duration)
    internal val longest get() = spans.maxOf(SleepSpan::duration)
    internal val minutes get() = (duration / 60_000L).toInt()
    internal val uninterruptedMinutes get() = (longest / 60_000L).toInt()
    internal val sourcePriority get() = when {
        edited -> 2
        healthConnect -> 1
        else -> 0
    }

    internal fun fields() = buildMap<String, Any> {
        put("bedtime", bedtime)
        put("wakeTime", wakeTime)
        put("edited", edited)
        put("healthConnect", healthConnect)
        if (breaks.isNotEmpty()) put("breaks", breaks)
    }

    companion object {
        internal fun parse(bedtime: Any?, wakeTime: Any?, edited: Any?, healthConnect: Any? = null,
                           breaks: Any? = null): SleepSummary? {
            val start = (bedtime as? Number)?.toLong() ?: return null
            val end = (wakeTime as? Number)?.toLong() ?: return null
            val raw = when (breaks) {
                null -> emptyList<Any>()
                is List<*> -> breaks
                is JSONArray -> List(breaks.length()) { breaks.opt(it) }
                else -> return null
            }
            val times = raw.map { (it as? Number)?.toLong() ?: return null }
            if (times.size % 2 != 0 || !(listOf(start) + times + end).zipWithNext().all { (a, b) -> a < b }) return null
            return SleepSummary(start, end, edited == true, healthConnect == true, times)
        }

        internal fun combine(parts: List<SleepSpan>, edited: Boolean = false, healthConnect: Boolean = false): SleepSummary {
            val sorted = parts.sortedBy { it.start }
            var end = sorted.first().end
            val breaks = mutableListOf<Long>()
            for (span in sorted.drop(1)) {
                if (span.start > end) {
                    breaks.add(end)
                    breaks.add(span.start)
                }
                end = maxOf(end, span.end)
            }
            return SleepSummary(sorted.first().start, end, edited, healthConnect, breaks)
        }
    }
}

internal fun SleepSummary?.withPendingNight(pending: SleepSummary?): SleepSummary? =
    pending?.takeIf { canBeReplacedBy(it) } ?: this

internal fun saveSleepNight(
    confirmed: SleepSummary?,
    pending: SleepSummary?,
    next: SleepSummary,
    commit: (SleepSummary?) -> Boolean,
    sync: () -> Unit,
): Boolean {
    val current = confirmed.withPendingNight(pending)
    if (pending == null && confirmed == next) return true
    if (current != next && !current.canBeReplacedBy(next)) return false
    // SharedPreferences changes its in-memory map even when writing to disk fails.
    // Restore the previous entry so cancelling the editor cannot sync a failed edit.
    if (!commit(next)) {
        commit(pending)
        return false
    }
    sync()
    return true
}

// Resolve clock times backwards from the final wake day, including breaks before midnight.
internal fun manualNight(day: LocalDate, times: List<Pair<LocalTime, LocalTime>>, zone: ZoneId): SleepSummary? {
    if (times.isEmpty()) return null
    var date = day
    var next: LocalTime? = null
    val parts = mutableListOf<SleepSpan>()
    for ((start, end) in times.asReversed()) {
        if (start == end) return null
        if (next != null && end > next) date = date.minusDays(1)
        val wake = date.atTime(end).atZone(zone).toInstant().toEpochMilli()
        if (start > end) date = date.minusDays(1)
        val bed = date.atTime(start).atZone(zone).toInstant().toEpochMilli()
        if (bed >= wake || (parts.isNotEmpty() && wake > parts.last().start)) return null
        parts.add(SleepSpan(bed, wake))
        next = start
    }
    return SleepSummary.combine(parts, edited = true).takeIf { it.wakeTime - it.bedtime <= 16 * 3_600_000L }
}
