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
    Steps("Steps", HealthPermission.getReadPermission(StepsRecord::class), 8000, 100000),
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

internal fun workoutMeetsTarget(
    start: Instant, end: Instant, dayStart: Instant, dayEnd: Instant, minutes: Int,
): Boolean = start >= dayStart && start < dayEnd && Duration.between(start, end) >= Duration.ofMinutes(minutes.toLong())

internal fun workoutMinutes(intervals: List<Pair<Instant, Instant>>): Long {
    var through = Instant.MIN
    var total = Duration.ZERO
    for ((start, end) in intervals.sortedBy { it.first }) {
        if (end <= through) continue
        total = total.plus(Duration.between(maxOf(start, through), end))
        through = end
    }
    return total.toMinutes()
}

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
    return sessions.asSequence().filter { summary ->
        summary.bedtime < summary.wakeTime && summary.wakeTime <= now.toEpochMilli() &&
            Instant.ofEpochMilli(summary.wakeTime).atZone(zone).toLocalDate() == day
    }.maxWithOrNull(compareBy(
        { (minOf(it.wakeTime, usualWake) - maxOf(it.bedtime, usualBedtime)).coerceAtLeast(0) },
        { it.wakeTime - it.bedtime },
        { it.wakeTime },
    ))
}

internal object HealthTracking {
    const val providerPackage = "com.google.android.apps.healthdata"
    const val backgroundPermission = HealthPermission.PERMISSION_READ_HEALTH_DATA_IN_BACKGROUND
    private const val backgroundWork = "logit-health-connect"
    private val syncLock = Mutex()
    private var lastCheck: RecentCheck? = null
    @Volatile private var lastGrants: Set<String>? = null

    private data class RecentCheck(
        val owner: String,
        val rules: Map<HealthMetric, HealthRule>,
        val day: LocalDate,
        val zone: ZoneId,
        val at: Long,
        val result: HealthCheck,
    )

    private fun key(owner: String, metric: HealthMetric) = "health-connect:$owner:${metric.name}"
    private fun readingKey(owner: String, metric: HealthMetric) = "${key(owner, metric)}:reading"

    fun todayValue(owner: String, metric: HealthMetric): Long? {
        if (lastGrants?.let { metric.permission !in it } == true) return null
        val raw = Store.prefs.getString(readingKey(owner, metric), null) ?: return null
        return runCatching {
            val value = JSONObject(raw)
            value.getLong("amount").takeIf {
                value.getString("day") == Dates.today() && value.getString("zone") == Dates.zone.id
            }
        }.getOrNull()
    }

    fun rule(owner: String, metric: HealthMetric): HealthRule? {
        val raw = Store.prefs.getString(key(owner, metric), null) ?: return null
        return runCatching {
            val value = JSONObject(raw)
            HealthRule(value.getString("activity"), value.getInt("target"), LocalDate.parse(value.getString("since")))
        }.getOrNull()
    }

    fun saveRule(owner: String, metric: HealthMetric, rule: HealthRule?) {
        if (Store.trackingOwner() != owner) return
        val pref = key(owner, metric)
        val editor = Store.prefs.edit().remove(readingKey(owner, metric))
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

    suspend fun grants(context: Context): Set<String>? = readOrNull {
        if (status(context) == HealthConnectClient.SDK_AVAILABLE) {
            HealthConnectClient.getOrCreate(context).permissionController.getGrantedPermissions()
        } else emptySet()
    }.also { rememberGrants(context, it) }

    private fun rememberGrants(context: Context, grants: Set<String>?) {
        if (grants == null) return
        scheduleBackground(context, grants)
        if (grants == lastGrants) return
        lastGrants = grants
        Widgets.refresh(context)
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

    suspend fun check(context: Context, owner: String, force: Boolean = false): HealthCheck = syncLock.withLock {
        if (Store.trackingOwner() != owner) return@withLock HealthCheck.NO_RULES
        val sleep = PhoneTracking.sleep(owner)
        val rules = rules(owner, sleep)
        if (rules.isEmpty()) return@withLock HealthCheck.NO_RULES
        val now = Instant.now()
        val zone = Dates.zone
        val today = now.atZone(zone).toLocalDate()
        val timestamp = SystemClock.elapsedRealtime()
        val recent = lastCheck
        if (!force && recent != null && recent.owner == owner && recent.rules == rules && recent.day == today && recent.zone == zone &&
            timestamp - recent.at < 30_000L
        ) return@withLock recent.result

        val readings = mutableMapOf<HealthMetric, Long?>()
        val result = readAndLog(context, owner, rules, sleep, now, today, zone, readings)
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
            if (changed) {
                edit.apply()
                Store.notifyChanged()
            }
        }
        result
    }

    private suspend fun readAndLog(
        context: Context, owner: String, rules: Map<HealthMetric, HealthRule>, sleep: SleepTracking?,
        now: Instant, today: LocalDate, zone: ZoneId, readings: MutableMap<HealthMetric, Long?>,
    ): HealthCheck {
        if (status(context) != HealthConnectClient.SDK_AVAILABLE) return HealthCheck.UNAVAILABLE
        val client = readOrNull { HealthConnectClient.getOrCreate(context) } ?: return HealthCheck.FAILED
        val grants = readOrNull { client.permissionController.getGrantedPermissions() } ?: return HealthCheck.FAILED
        rememberGrants(context, grants)
        val eligible = rules.filterKeys { it.permission in grants }
        if (eligible.isEmpty()) return HealthCheck.NEEDS_ACCESS
        val days = listOf(today.minusDays(1), today)
        val since = Dates.automaticSince(owner, "health", zone, now)
        if (since >= now) return HealthCheck.CHECKED
        val range = TimeRangeFilter.between(maxOf(Dates.startOfDay(today.minusDays(2), zone), since), now)
        val exercises = if (eligible.keys.any { it == HealthMetric.Walking || it == HealthMetric.Running }) {
            readOrNull { readAll<ExerciseSessionRecord>(client, range) }
        } else emptyList()
        val sessions = if (HealthMetric.Sleep in eligible && eligible.getValue(HealthMetric.Sleep).since <= today) {
            val firstWakeDay = maxOf(today.minusDays(6), eligible.getValue(HealthMetric.Sleep).since)
            val sleepStart = maxOf(Dates.startOfDay(firstWakeDay.minusDays(1), zone), since)
            readOrNull { readAll<SleepSessionRecord>(client, TimeRangeFilter.between(sleepStart, now)) }
                ?.filter { it.startTime >= since }?.map {
                    SleepSummary(it.startTime.toEpochMilli(), it.endTime.toEpochMilli(), healthConnect = true)
                }
        } else emptyList()
        var failed = exercises == null || sessions == null
        for ((metric, rule) in eligible) {
            val checkDays = if (metric == HealthMetric.Sleep) (6L downTo 0L).map(today::minusDays) else days
            for (day in checkDays.filter { it >= rule.since }) {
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
                            it.endTime <= now && metric.matchesExercise(it.exerciseType) &&
                                workoutMeetsTarget(it.startTime, it.endTime, start, stop, 0)
                        }
                        if (exercises != null && day == today) {
                            readings[metric] = workouts.takeIf { it.isNotEmpty() }?.let {
                                workoutMinutes(it.map { session -> session.startTime to session.endTime })
                            }
                        }
                        workouts.any { workoutMeetsTarget(it.startTime, it.endTime, start, stop, rule.target) }
                    }
                    HealthMetric.Sleep -> {
                        val imported = sleep?.let { selectHealthSleep(sessions.orEmpty(), day, now, it.schedule, zone) }
                        if (imported != null && currentActivity(owner, metric, rule) != null && PhoneTracking.sleep(owner) == sleep) {
                            PhoneTracking.saveSummary(owner, rule.activityId, day.toString(), imported)
                        }
                        false
                    }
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
        val grants = HealthTracking.grants(applicationContext) ?: return@withContext Result.retry()
        if (HealthTracking.backgroundPermission !in grants) return@withContext Result.success()
        if (HealthTracking.check(applicationContext, owner, force = true) == HealthCheck.FAILED) Result.retry()
        else Result.success()
    }
}
