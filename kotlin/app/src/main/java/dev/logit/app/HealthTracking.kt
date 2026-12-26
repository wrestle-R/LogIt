package dev.logit.app

import android.content.Context
import android.os.SystemClock
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.HealthConnectFeatures
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.request.ReadRecordsRequest
import androidx.health.connect.client.time.TimeRangeFilter
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.text.NumberFormat
import java.util.concurrent.TimeUnit
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import org.json.JSONObject

internal enum class HealthMetric(val title: String, val permission: String, val defaultTarget: Int, val maxTarget: Int) {
    Steps("Steps", HealthPermission.getReadPermission(StepsRecord::class), 1000, 100000),
    Walking("Walking", HealthPermission.getReadPermission(ExerciseSessionRecord::class), 15, 1440),
    Running("Running", HealthPermission.getReadPermission(ExerciseSessionRecord::class), 15, 1440),
    Sleep("Sleep", HealthPermission.getReadPermission(SleepSessionRecord::class), 0, 0);

    fun matchesExercise(type: Int): Boolean = when (this) {
        Walking -> type == ExerciseSessionRecord.EXERCISE_TYPE_WALKING
        Running -> type == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING ||
            type == ExerciseSessionRecord.EXERCISE_TYPE_RUNNING_TREADMILL
        else -> false
    }
}

internal data class HealthRule(val activityId: String, val target: Int, val since: LocalDate)

internal enum class HealthCheck { CHECKED, NO_RULES, NEEDS_ACCESS, UNAVAILABLE, FAILED }

internal fun HealthMetric.formatValue(value: Long): String = when (this) {
    HealthMetric.Steps -> "${NumberFormat.getIntegerInstance().format(value)} steps"
    HealthMetric.Walking, HealthMetric.Running, HealthMetric.Sleep -> formatUsageMinutes(value.toInt())
}

internal fun longestWorkoutMinutes(
    intervals: List<Pair<Instant, Instant>>, dayStart: Instant, dayEnd: Instant,
): Long? = intervals.asSequence()
    .filter { (start, _) -> start >= dayStart && start < dayEnd }
    .maxOfOrNull { (start, end) -> Duration.between(start, end).toMinutes() }

internal fun selectHealthSleep(
    sessions: List<SleepSummary>,
    day: LocalDate,
    now: Instant,
    schedule: SleepSchedule,
    zone: ZoneId = Dates.zone,
): SleepSummary? {
    val bedtimeDay = if (schedule.bedtime >= schedule.wakeTime) day.minusDays(1) else day
    val usualBedtime = bedtimeDay.atTime(schedule.bedtime).atZone(zone).toInstant().toEpochMilli()
    val usualWake = day.atTime(schedule.wakeTime).atZone(zone).toInstant().toEpochMilli()
    val groups = mutableListOf<SleepSummary>()
    for (session in sessions.sortedBy { it.bedtime }) {
        if (session.wakeTime > now.toEpochMilli() || session.bedtime >= session.wakeTime) continue
        val last = groups.lastOrNull()
        if (last != null && session.bedtime - last.wakeTime <= sleepBreakLimit &&
            session.wakeTime - last.bedtime <= 24 * 3_600_000L) {
            groups[groups.lastIndex] = SleepSummary.combine(last.spans + session.spans, healthConnect = true)
        } else groups.add(session)
    }
    return groups.filter { summary ->
            Instant.ofEpochMilli(summary.wakeTime).atZone(zone).toLocalDate() == day
    }.maxWithOrNull(compareBy(
        { night -> night.spans.sumOf { (minOf(it.end, usualWake) - maxOf(it.start, usualBedtime)).coerceAtLeast(0) } },
        { it.duration },
        { it.wakeTime },
    ))
}

internal fun healthNight(start: Long, end: Long, awake: List<SleepSpan>): SleepSummary? {
    var cursor = start
    val parts = mutableListOf<SleepSpan>()
    for (gap in awake.sortedBy { it.start }) {
        if (gap.start >= end) break
        if (gap.start > cursor) parts.add(SleepSpan(cursor, gap.start))
        cursor = maxOf(cursor, gap.end)
    }
    if (cursor < end) parts.add(SleepSpan(cursor, end))
    return if (parts.isEmpty()) null else SleepSummary.combine(parts, healthConnect = true)
}

internal object HealthTracking {
    const val providerPackage = "com.google.android.apps.healthdata"
    const val backgroundPermission = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
    const val foregroundIntervalMs = 60_000L
    private const val backgroundWork = "logit-health-connect"
    private val syncLock = Mutex()
    private var lastCheck: RecentCheck? = null
    @Volatile private var lastGrants: Set<String>? = null
    val grantedPermissions: Set<String>? get() = lastGrants

    private data class RecentCheck(
        val owner: String,
        val rules: Map<HealthMetric, HealthRule>,
        val day: LocalDate,
        val zone: ZoneId,
        val at: Long,
        val result: HealthCheck,
    )

    private fun key(owner: String, metric: HealthMetric) = "health-connect:$owner:${metric.name}"
    private fun lastCheckedKey(owner: String) = "health-connect:$owner:last-checked"

    fun lastCheckedAt(owner: String): Long? =
        Store.prefs.getLong(lastCheckedKey(owner), 0L).takeIf { it > 0L }

    private fun readingKey(owner: String, metric: HealthMetric) = when (metric) {
        HealthMetric.Walking, HealthMetric.Running -> "${key(owner, metric)}:longest-session"
        else -> "${key(owner, metric)}:reading"
    }

    private data class RawEntry<T>(val raw: String?, val value: T)
    private data class ReadingEntry(val raw: String?, val day: String, val zoneId: String, val amount: Long)
    private val ruleCache = java.util.concurrent.ConcurrentHashMap<String, RawEntry<HealthRule?>>()
    private val readingCache = java.util.concurrent.ConcurrentHashMap<String, ReadingEntry?>()

    fun todayValue(owner: String, metric: HealthMetric): Long? {
        if (lastGrants?.let { metric.permission !in it } == true) return null
        val pref = readingKey(owner, metric)
        val raw = Store.prefs.getString(pref, null) ?: return null
        val today = Dates.today()
        val zoneId = Dates.zone.id
        val cached = readingCache[pref]
        if (cached != null && (cached.raw === raw || cached.raw == raw)) {
            return cached.amount.takeIf { cached.day == today && cached.zoneId == zoneId }
        }
        val parsed = runCatching {
            val value = JSONObject(raw)
            ReadingEntry(raw, value.getString("day"), value.getString("zone"), value.getLong("amount"))
        }.getOrNull()
        if (parsed != null) readingCache[pref] = parsed else readingCache.remove(pref)
        return parsed?.amount?.takeIf { parsed.day == today && parsed.zoneId == zoneId }
    }

    fun rule(owner: String, metric: HealthMetric): HealthRule? {
        val pref = key(owner, metric)
        val raw = Store.prefs.getString(pref, null)
        val cached = ruleCache[pref]
        if (cached != null && (cached.raw === raw || cached.raw == raw)) return cached.value
        val value = if (raw == null) null else runCatching {
            val obj = JSONObject(raw)
            HealthRule(obj.getString("activity"), obj.getInt("target"), LocalDate.parse(obj.getString("since")))
        }.getOrNull()
        ruleCache[pref] = RawEntry(raw, value)
        return value
    }

    fun saveRule(owner: String, metric: HealthMetric, rule: HealthRule?) {
        if (Store.trackingOwner() != owner) return
        val previous = rule(owner, metric)
        if (previous == rule) return
        val pref = key(owner, metric)
        val editor = Store.prefs.edit()
        if (previous?.activityId != rule?.activityId) editor.remove(readingKey(owner, metric))
        if (rule == null) editor.remove(pref)
        else editor.putString(pref, JSONObject().put("activity", rule.activityId).put("target", rule.target)
            .put("since", rule.since.toString()).toString())
        editor.apply()
        lastCheck = null
        scheduleBackground(Store.context, lastGrants.orEmpty())
        Widgets.refresh(Store.context)
    }

    fun removeActivity(owner: String, id: String) {
        for (metric in HealthMetric.entries) {
            if (rule(owner, metric)?.activityId == id) saveRule(owner, metric, null)
        }
    }

    fun status(context: Context): Int = HealthConnectClient.getSdkStatus(context)

    fun supportsBackground(context: Context): Boolean = runCatching {
        status(context) == HealthConnectClient.SDK_AVAILABLE &&
            HealthConnectClient.getOrCreate(context).features
                .getFeatureStatus(HealthConnectFeatures.FEATURE_READ_HEALTH_DATA_IN_BACKGROUND) ==
            HealthConnectFeatures.FEATURE_STATUS_AVAILABLE
    }.getOrDefault(false)

    private fun scheduleBackground(context: Context, grants: Set<String>) {
        val owner = Store.trackingOwner()
        val manager = WorkManager.getInstance(context)
        if (owner != null && backgroundPermission in grants && supportsBackground(context) &&
            rules(owner, PhoneTracking.sleep(owner)).keys.any { it.permission in grants }) {
            manager.enqueueUniquePeriodicWork(backgroundWork, ExistingPeriodicWorkPolicy.KEEP,
                PeriodicWorkRequestBuilder<HealthTrackingWorker>(15, TimeUnit.MINUTES).build())
        } else manager.cancelUniqueWork(backgroundWork)
    }

    private fun rememberGrants(context: Context, grants: Set<String>) {
        scheduleBackground(context, grants)
        if (grants == lastGrants) return
        lastGrants = grants
        Store.notifyChanged()
    }

    fun activitiesNeedingAccess(owner: String): Set<String> {
        val grants = lastGrants ?: return emptySet()
        return HealthMetric.entries.filterNot { it.permission in grants }
            .mapNotNullTo(mutableSetOf()) { rule(owner, it)?.activityId }
    }

    private fun rules(owner: String, sleep: SleepTracking?): Map<HealthMetric, HealthRule> {
        val activities = Store.habits.mapTo(mutableSetOf()) { it.id }
        return HealthMetric.entries.mapNotNull { metric ->
            val rule = rule(owner, metric) ?: return@mapNotNull null
            if (rule.activityId !in activities || (metric == HealthMetric.Sleep && rule.activityId != sleep?.activityId)) {
                return@mapNotNull null
            }
            metric to rule
        }.toMap()
    }

    suspend fun check(
        context: Context, owner: String, force: Boolean = false, background: Boolean = false,
    ): HealthCheck = syncLock.withLock {
        if (Store.trackingOwner() != owner) return@withLock HealthCheck.NO_RULES
        val sleep = PhoneTracking.sleep(owner)
        val rules = rules(owner, sleep)
        val now = Instant.now()
        val zone = Dates.zone
        val today = now.atZone(zone).toLocalDate()
        val timestamp = SystemClock.elapsedRealtime()
        val recent = lastCheck
        if (!force && recent != null && recent.owner == owner && recent.rules == rules && recent.day == today && recent.zone == zone &&
            timestamp - recent.at < 30_000L
        ) return@withLock recent.result

        if (status(context) != HealthConnectClient.SDK_AVAILABLE) {
            rememberGrants(context, emptySet())
            return@withLock HealthCheck.UNAVAILABLE
        }
        val client = readOrNull { HealthConnectClient.getOrCreate(context) } ?: return@withLock HealthCheck.FAILED
        val grants = readOrNull { client.permissionController.getGrantedPermissions() } ?: return@withLock HealthCheck.FAILED
        if (Store.trackingOwner() != owner) return@withLock HealthCheck.NO_RULES
        rememberGrants(context, grants)
        if (background && backgroundPermission !in grants) return@withLock HealthCheck.NEEDS_ACCESS
        if (rules.isEmpty()) return@withLock HealthCheck.NO_RULES
        val eligible = rules.filterKeys { it.permission in grants }
        if (eligible.isEmpty()) return@withLock HealthCheck.NEEDS_ACCESS

        val readings = mutableMapOf<HealthMetric, Long?>()
        val result = readAndLog(client, owner, eligible, sleep, now, today, zone, readings)
        lastCheck = RecentCheck(owner, rules, today, zone, timestamp, result)
        if (Store.trackingOwner() == owner && Dates.zone == zone) {
            var changed = false
            val edit = Store.prefs.edit()
            for ((metric, amount) in readings) {
                if (rule(owner, metric) != rules[metric] || todayValue(owner, metric) == amount) continue
                val key = readingKey(owner, metric)
                if (amount == null) edit.remove(key)
                else edit.putString(key, JSONObject().put("day", today.toString())
                    .put("zone", zone.id).put("amount", amount).toString())
                changed = true
            }
            if (result == HealthCheck.CHECKED) edit.putLong(lastCheckedKey(owner), System.currentTimeMillis())
            if (changed || result == HealthCheck.CHECKED) edit.apply()
            if (changed) Store.notifyChanged()
        }
        result
    }

    private suspend fun readAndLog(
        client: HealthConnectClient, owner: String, eligible: Map<HealthMetric, HealthRule>, sleep: SleepTracking?,
        now: Instant, today: LocalDate, zone: ZoneId, readings: MutableMap<HealthMetric, Long?>,
    ): HealthCheck {
        val days = listOf(today.minusDays(1), today)
        val since = Dates.automaticSince(owner, "health", zone, now)
        if (since >= now) return HealthCheck.CHECKED
        val range = TimeRangeFilter.between(maxOf(Dates.startOfDay(today.minusDays(2), zone), since), now)
        val exercises = if (eligible.keys.any { it == HealthMetric.Walking || it == HealthMetric.Running }) {
            readOrNull { readAll<ExerciseSessionRecord>(client, range) }
        } else emptyList()
        var failed = exercises == null
        val sleepRule = eligible[HealthMetric.Sleep]
        if (sleepRule != null && sleep != null) {
            val sleepStart = maxOf(Dates.startOfDay(today.minusDays(7), zone), since)
            val records = readOrNull { readAll<SleepSessionRecord>(client, TimeRangeFilter.between(sleepStart, now)) }
            if (records == null) failed = true
            else {
                val awake = setOf(SleepSessionRecord.STAGE_TYPE_AWAKE, SleepSessionRecord.STAGE_TYPE_OUT_OF_BED,
                    SleepSessionRecord.STAGE_TYPE_AWAKE_IN_BED)
                val sessions = records.filter { it.startTime >= since && it.endTime <= now }.mapNotNull { record ->
                    healthNight(record.startTime.toEpochMilli(), record.endTime.toEpochMilli(),
                        record.stages.filter { it.stage in awake }.map { SleepSpan(it.startTime.toEpochMilli(), it.endTime.toEpochMilli()) })
                }
                for (offset in 6L downTo 0L) {
                    if (Dates.zone != zone || PhoneTracking.sleep(owner) != sleep ||
                        currentActivity(owner, HealthMetric.Sleep, sleepRule) == null) break
                    val day = today.minusDays(offset)
                    val summary = selectHealthSleep(sessions, day, now, sleep.schedule, zone) ?: continue
                    PhoneTracking.saveSummary(owner, sleepRule.activityId, day.toString(), summary)
                }
            }
            if (Store.trackingOwner() == owner) PhoneTracking.syncSleep()
        }
        for ((metric, rule) in eligible) {
            if (metric == HealthMetric.Sleep) continue
            for (day in days.filter { it >= rule.since }) {
                if (Dates.zone != zone) return HealthCheck.CHECKED
                val start = maxOf(Dates.startOfDay(day, zone), since)
                val stop = minOf(Dates.startOfDay(day.plusDays(1), zone), now)
                if (start >= stop) continue
                val met = when (metric) {
                    HealthMetric.Steps -> {
                        val total = readOrNull { steps(client, start, stop) }
                        if (total == null) failed = true
                        if (total != null && day == today) readings[metric] = total[StepsRecord.COUNT_TOTAL]
                        (total?.get(StepsRecord.COUNT_TOTAL) ?: 0L) >= rule.target
                    }
                    HealthMetric.Walking, HealthMetric.Running -> {
                        val workouts = exercises.orEmpty().filter {
                            it.endTime <= now && metric.matchesExercise(it.exerciseType)
                        }
                        val minutes = longestWorkoutMinutes(workouts.map { it.startTime to it.endTime }, start, stop)
                        if (exercises != null && day == today) readings[metric] = minutes
                        minutes != null && minutes >= rule.target
                    }
                    HealthMetric.Sleep -> false
                }
                if (met && Dates.zone == zone) {
                    val habit = currentActivity(owner, metric, rule) ?: continue
                    val date = day.toString()
                    if (OfflineLogQueue.automaticOp(owner, habit, date).id !in habit.appliedOps) {
                        Store.logAutomatic(habit.id, date, owner) { if (it != null) failed = true }
                    }
                }
            }
        }
        return if (failed) HealthCheck.FAILED else HealthCheck.CHECKED
    }

    private fun currentActivity(owner: String, metric: HealthMetric, rule: HealthRule): Habit? {
        if (Store.trackingOwner() != owner || rule(owner, metric) != rule) return null
        return Store.habits.find { it.id == rule.activityId }
    }

    private suspend fun steps(client: HealthConnectClient, start: Instant, stop: Instant) =
        client.aggregate(AggregateRequest(setOf(StepsRecord.COUNT_TOTAL), TimeRangeFilter.between(start, stop)))

    private suspend inline fun <reified T : Record> readAll(
        client: HealthConnectClient, range: TimeRangeFilter,
    ): List<T> = buildList {
        var page: String? = null
        do {
            val result = client.readRecords(ReadRecordsRequest(T::class, range, pageToken = page))
            addAll(result.records)
            page = result.pageToken
        } while (page != null)
    }

    private suspend inline fun <T> readOrNull(block: () -> T): T? = try {
        block()
    } catch (cancelled: CancellationException) {
        throw cancelled
    } catch (_: Exception) {
        null
    }
}

class HealthTrackingWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result = withContext(Dispatchers.Main) {
        val owner = Store.trackingOwner() ?: return@withContext Result.success()
        if (HealthTracking.check(applicationContext, owner, background = true) == HealthCheck.FAILED) Result.retry()
        else Result.success()
    }
}
