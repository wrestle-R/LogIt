package dev.logit.app

import java.time.LocalDate

internal fun releasedWrappedYear(today: LocalDate) = today.year - if (today < LocalDate.of(today.year, 12, 25)) 1 else 0

private fun packToday(today: LocalDate): Int = when {
    today.year < 0 -> -1
    today.year > 9999 -> Int.MAX_VALUE
    else -> (today.year shl 9) or (today.monthValue shl 5) or today.dayOfMonth
}

private fun matchesYear(key: String, y0: Char, y1: Char, y2: Char, y3: Char): Boolean =
    key.length == 10 && key[3] == y3 && key[4] == '-' && key[7] == '-' &&
        key[2] == y2 && key[1] == y1 && key[0] == y0

private fun parseYearPrefix(key: String): Int {
    if (key.length != 10 || key[4] != '-') return -1
    val y0 = key[0] - '0'
    val y1 = key[1] - '0'
    val y2 = key[2] - '0'
    val y3 = key[3] - '0'
    if (y0 !in 0..9 || y1 !in 0..9 || y2 !in 0..9 || y3 !in 0..9) return -1
    return y0 * 1000 + y1 * 100 + y2 * 10 + y3
}

private fun parseRecordDate(key: String, todayPacked: Int, year: Int = parseYearPrefix(key)): Int {
    if (year < 0 || todayPacked < 0 || key[7] != '-') return -1
    val m0 = key[5] - '0'
    val m1 = key[6] - '0'
    val d0 = key[8] - '0'
    val d1 = key[9] - '0'
    if (m0 !in 0..9 || m1 !in 0..9 || d0 !in 0..9 || d1 !in 0..9) return -1
    val month = m0 * 10 + m1
    if (month !in 1..12) return -1
    val day = d0 * 10 + d1
    val maxDay = when (month) {
        2 -> if (year % 4 == 0 && (year % 100 != 0 || year % 400 == 0)) 29 else 28
        4, 6, 9, 11 -> 30
        else -> 31
    }
    if (day !in 1..maxDay) return -1
    val packed = (year shl 9) or (month shl 5) or day
    return if (packed <= todayPacked) packed else -1
}

private fun sleepDuration(summary: SleepSummary): Long {
    val breaks = summary.breaks
    if (breaks.isEmpty()) return summary.wakeTime - summary.bedtime
    if (breaks.size and 1 != 0) return summary.duration
    var total = 0L
    var start = summary.bedtime
    var i = 0
    while (i < breaks.size) {
        total += breaks[i] - start
        start = breaks[i + 1]
        i += 2
    }
    return total + (summary.wakeTime - start)
}

private class SleepCandidate(val packedDay: Int, val summary: SleepSummary, val duration: Long)

private fun selectSleepCandidates(
    activities: List<Habit>,
    todayPacked: Int,
    nowMillis: Long,
    minYear: Int,
    maxYear: Int,
): List<SleepCandidate> {
    if (todayPacked < 0 || minYear > maxYear) return emptyList()
    var candidates: ArrayList<SleepCandidate>? = null
    var matchedTarget = false
    for (activity in activities) {
        val summaries = activity.sleepSummaries
        if (summaries.isEmpty()) continue
        for ((key, summary) in summaries) {
            val year = parseYearPrefix(key)
            if (year < 0) continue
            val packed = parseRecordDate(key, todayPacked, year)
            if (packed < 0) continue
            if (summary.bedtime <= 0 || summary.wakeTime <= summary.bedtime || summary.wakeTime > nowMillis) continue
            val outer = summary.wakeTime - summary.bedtime
            if (outer !in 60_000L..86_400_000L) continue
            val duration = sleepDuration(summary)
            if (duration < 60_000L) continue
            if (year in minYear..maxYear) matchedTarget = true
            val list = candidates ?: ArrayList<SleepCandidate>().also { candidates = it }
            list.add(SleepCandidate(packed, summary, duration))
        }
    }
    if (!matchedTarget) return emptyList()
    val list = candidates ?: return emptyList()
    if (list.size > 1) {
        list.sortWith(compareByDescending<SleepCandidate> { it.summary.sourcePriority }.thenBy { it.packedDay }
            .thenByDescending { it.duration }.thenBy { it.summary.bedtime })
    }
    val days = HashSet<Int>(list.size * 2)
    val intervals = HashSet<Pair<Long, Long>>(list.size * 2)
    return list.filter { candidate ->
        val summary = candidate.summary
        val interval = summary.bedtime to summary.wakeTime
        if (!days.add(candidate.packedDay)) false
        else if (!intervals.add(interval)) {
            days.remove(candidate.packedDay)
            false
        } else true
    }
}

internal fun hasWrappedData(
    habits: List<Habit>,
    year: Int,
    today: LocalDate = LocalDate.now(),
    now: Long = System.currentTimeMillis(),
): Boolean {
    if (habits.isEmpty() || year !in 0..9999) return false
    val todayPacked = packToday(today)
    if (todayPacked < 0) return false
    if (year in 1000..9999) {
        val y0 = ('0' + year / 1000)
        val y1 = ('0' + (year / 100) % 10)
        val y2 = ('0' + (year / 10) % 10)
        val y3 = ('0' + year % 10)
        for (habit in habits) {
            for (day in habit.completions) {
                if (matchesYear(day, y0, y1, y2, y3) && parseRecordDate(day, todayPacked, year) >= 0) return true
            }
            for ((day, count) in habit.counts) {
                if (count > 0 && matchesYear(day, y0, y1, y2, y3) && parseRecordDate(day, todayPacked, year) >= 0) return true
            }
        }
    }
    return selectSleepCandidates(habits, todayPacked, now, year, year).any { (it.packedDay ushr 9) == year }
}

internal fun wrappedReplayYear(habits: List<Habit>, today: LocalDate, now: Long = System.currentTimeMillis()): Int? {
    val released = releasedWrappedYear(today)
    val todayPacked = packToday(today)
    if (habits.isEmpty() || todayPacked < 0 || released < 1) return null
    var newest: Int? = null
    fun considerKey(key: String) {
        val prefix = parseYearPrefix(key)
        if (prefix <= (newest ?: 0) || prefix > released) return
        if (parseRecordDate(key, todayPacked, prefix) >= 0) newest = prefix
    }
    for (habit in habits) {
        for (day in habit.completions) considerKey(day)
        for ((day, count) in habit.counts) {
            if (count > 0) considerKey(day)
        }
    }
    if (newest == released) return newest
    val minYear = (newest ?: 0) + 1
    selectSleepCandidates(habits, todayPacked, now, minYear, released).forEach { candidate ->
        val year = candidate.packedDay ushr 9
        if (year > (newest ?: 0) && year <= released) newest = year
    }
    return newest
}

internal fun wrappedRecordDay(key: String, today: LocalDate): LocalDate? {
    val packed = parseRecordDate(key, packToday(today))
    if (packed < 0) return null
    return LocalDate.of(packed ushr 9, (packed ushr 5) and 0xF, packed and 0x1F)
}

internal data class WrappedNight(val day: LocalDate, val summary: SleepSummary) {
    val duration get() = summary.duration
}

internal fun wrappedSleepNights(activities: List<Habit>, today: LocalDate, nowMillis: Long): List<WrappedNight> =
    selectSleepCandidates(activities, packToday(today), nowMillis, 0, 9999).map { candidate ->
        val packed = candidate.packedDay
        WrappedNight(LocalDate.of(packed ushr 9, (packed ushr 5) and 0xF, packed and 0x1F), candidate.summary)
    }
