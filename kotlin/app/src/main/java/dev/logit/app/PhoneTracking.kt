package dev.logit.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Handler
import android.os.Looper
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.util.UUID
import java.util.concurrent.TimeUnit
import org.json.JSONArray
import org.json.JSONObject

internal data class AppLogRule(val activityId: String, val app: UsageApp, val minutes: Int, val since: Long) {
    val triggerLabel: String get() = if (minutes == 0) "Opened" else "${formatUsageMinutes(minutes)} a day"
}
internal data class ScreenLimit(
    val id: String,
    val name: String,
    val apps: Set<String>,
    val minutes: Int,
    val activityId: String?,
    val since: Long,
    val enabled: Boolean = true,
) {
    companion object {
        const val totalId = "total"
        fun newId() = UUID.randomUUID().toString()
    }
}

internal data class SleepTracking(
    val activityId: String,
    val schedule: SleepSchedule,
    val since: Long,
    val goalMinutes: Int = defaultGoalMinutes,
    val estimateFromPhone: Boolean = true,
    val uninterruptedGoal: Int? = null,
) {
    fun met(night: SleepSummary) = night.minutes >= goalMinutes &&
        (uninterruptedGoal == null || night.uninterruptedMinutes >= uninterruptedGoal)

    val goalLabel get() = formatUsageMinutes(goalMinutes) + " total" +
        (uninterruptedGoal?.let { " · ${formatUsageMinutes(it)} uninterrupted" } ?: "")

    companion object {
        const val defaultGoalMinutes = 360
        val goalRange = 60..960
    }
}
internal data class ScreenReading(val minutes: Int, val day: String, val skipped: String? = null)

internal object PhoneTracking {
    private const val periodicWork = "logit-phone-usage"
    private const val refreshWork = "logit-phone-usage-refresh"
    private const val notificationChannel = "logit-screen-time"
    private val main = Handler(Looper.getMainLooper())
    private val inFlightSleep = mutableSetOf<String>()
    private val processing = Any()
    var updated: (() -> Unit)? = null

    private fun key(owner: String, suffix: String) = "usage:$owner:$suffix"

    private fun json(owner: String, suffix: String) = runCatching {
        JSONObject(Store.prefs.getString(key(owner, suffix), "{}").orEmpty())
    }.getOrDefault(JSONObject())

    private fun array(owner: String, suffix: String) = runCatching {
        JSONArray(Store.prefs.getString(key(owner, suffix), "[]").orEmpty())
    }.getOrDefault(JSONArray())

    private data class RawEntry<T>(val raw: String?, val value: T)
    private val sleepCache = java.util.concurrent.ConcurrentHashMap<String, RawEntry<SleepTracking?>>()
    private val appRulesCache = java.util.concurrent.ConcurrentHashMap<String, RawEntry<List<AppLogRule>>>()
    private val limitsCache = java.util.concurrent.ConcurrentHashMap<String, RawEntry<List<ScreenLimit>>>()

    private fun <T> cachedJson(
        cache: java.util.concurrent.ConcurrentHashMap<String, RawEntry<T>>,
        owner: String,
        suffix: String,
        parse: (String?) -> T,
    ): T {
        val prefKey = key(owner, suffix)
        val raw = Store.prefs.getString(prefKey, null)
        val entry = cache[prefKey]
        if (entry != null && (entry.raw === raw || entry.raw == raw)) return entry.value
        val value = parse(raw)
        cache[prefKey] = RawEntry(raw, value)
        return value
    }

    fun sleep(owner: String): SleepTracking? = cachedJson(sleepCache, owner, "sleep") { raw ->
        val value = runCatching { JSONObject(raw.orEmpty()) }.getOrDefault(JSONObject())
        val habit = value.optString("activity")
        habit.takeIf(String::isNotBlank)?.let {
            SleepTracking(
                it, SleepSchedule(
                    runCatching { LocalTime.parse(value.optString("bedtime")) }.getOrDefault(LocalTime.of(23, 0)),
                    runCatching { LocalTime.parse(value.optString("wake")) }.getOrDefault(LocalTime.of(7, 0)),
                ), value.optLong("since"),
                value.optInt("goalMinutes", SleepTracking.defaultGoalMinutes)
                    .takeIf { minutes -> minutes in SleepTracking.goalRange } ?: SleepTracking.defaultGoalMinutes,
                value.optBoolean("estimateFromPhone", true),
                value.optInt("uninterruptedGoal").takeIf { minutes -> minutes in SleepTracking.goalRange },
            )
        }
    }

    fun saveSleep(owner: String, settings: SleepTracking?) {
        if (Store.trackingOwner() != owner) return
        val previous = sleep(owner)
        val editor = Store.prefs.edit()
        if (settings == null) {
            HealthTracking.saveRule(owner, HealthMetric.Sleep, null)
            editor.remove(key(owner, "sleep"))
        } else {
            editor.putString(key(owner, "sleep"), JSONObject()
                .put("activity", settings.activityId).put("since", settings.since)
                .put("uninterruptedGoal", settings.uninterruptedGoal)
                .put("goalMinutes", settings.goalMinutes).put("estimateFromPhone", settings.estimateFromPhone)
                .put("bedtime", settings.schedule.bedtime.toString()).put("wake", settings.schedule.wakeTime.toString())
                .toString())
        }
        editor.remove(key(owner, "last-check")).apply()
        if (settings != null && previous?.activityId == settings.activityId && (previous.goalMinutes != settings.goalMinutes || previous.uninterruptedGoal != settings.uninterruptedGoal)) {
            val today = Dates.today()
            val habit = Store.habitsFor(owner).find { it.id == settings.activityId }
            summary(owner, habit, today)?.let { enqueueSleepGoal(owner, settings.activityId, today, it) }
        }
        schedule()
        Widgets.refresh(Store.context)
    }

    fun appRules(owner: String): List<AppLogRule> = cachedJson(appRulesCache, owner, "app-rules") { raw ->
        val array = runCatching { JSONArray(raw.orEmpty()) }.getOrDefault(JSONArray())
        (0 until array.length()).mapNotNull { index ->
            val value = array.optJSONObject(index) ?: return@mapNotNull null
            AppLogRule(value.getString("activity"), UsageApp(value.getString("app"), value.getString("label")),
                value.getInt("minutes"), value.getLong("since"))
        }
    }

    fun saveAppRules(owner: String, rules: List<AppLogRule>) {
        if (Store.trackingOwner() != owner) return
        val values = rules.map { rule -> JSONObject()
            .put("activity", rule.activityId).put("app", rule.app.id).put("label", rule.app.label)
            .put("minutes", rule.minutes).put("since", rule.since) }
        Store.prefs.edit().putString(key(owner, "app-rules"), JSONArray(values).toString())
            .remove(key(owner, "last-check")).apply()
        schedule()
        Widgets.refresh(Store.context)
    }

    fun limits(owner: String): List<ScreenLimit> = cachedJson(limitsCache, owner, "limits") { raw ->
        val array = runCatching { JSONArray(raw.orEmpty()) }.getOrDefault(JSONArray())
        (0 until array.length()).mapNotNull { index ->
            val value = array.optJSONObject(index) ?: return@mapNotNull null
            val apps = value.getJSONArray("apps")
            ScreenLimit(value.getString("id"), value.getString("name"),
                (0 until apps.length()).map { apps.getString(it) }.toSet(), value.getInt("minutes"),
                value.optString("activity").ifBlank { null }, value.getLong("since"),
                value.optBoolean("enabled", true))
        }
    }

    fun saveLimits(owner: String, limits: List<ScreenLimit>) {
        if (Store.trackingOwner() != owner) return
        val values = limits.map { limit -> JSONObject()
            .put("id", limit.id).put("name", limit.name).put("apps", JSONArray(limit.apps.toList()))
            .put("minutes", limit.minutes).put("activity", limit.activityId.orEmpty())
            .put("since", limit.since).put("enabled", limit.enabled) }
        Store.prefs.edit().putString(key(owner, "limits"), JSONArray(values).toString())
            .remove(key(owner, "last-check")).remove(key(owner, "screen-readings"))
            .remove(key(owner, "yesterday-readings")).apply()
        schedule()
        Widgets.refresh(Store.context)
    }

    fun automatedActivities(owner: String): Set<String> = buildSet {
        sleep(owner)?.let { add(it.activityId) }
        addAll(appRules(owner).map { it.activityId })
        addAll(limits(owner).filter { it.enabled }.mapNotNull { it.activityId })
        addAll(HealthMetric.entries.mapNotNull { HealthTracking.rule(owner, it)?.activityId })
    }

    fun openOnlyActivities(owner: String): Set<String> {
        val rules = appRules(owner)
        val measured = buildSet {
            sleep(owner)?.let { add(it.activityId) }
            addAll(limits(owner).filter { it.enabled }.mapNotNull { it.activityId })
            addAll(HealthMetric.entries.mapNotNull { HealthTracking.rule(owner, it)?.activityId })
            addAll(rules.filter { it.minutes > 0 }.map { it.activityId })
        }
        return rules.mapTo(mutableSetOf()) { it.activityId } - measured
    }

    fun reading(owner: String, limitId: String, yesterday: Boolean = false): ScreenReading? {
        if (Store.prefs.getString(key(owner, "reading-zone"), null) != Dates.zone.id) return null
        val value = json(owner, if (yesterday) "yesterday-readings" else "screen-readings")
            .optJSONObject(limitId) ?: return null
        return ScreenReading(value.getInt("minutes"), value.getString("day"), value.optString("skipped").ifBlank { null })
    }

    fun automaticEnabled(owner: String) = Store.prefs.getBoolean(key(owner, "automatic"), false)

    fun setAutomatic(owner: String, enabled: Boolean) {
        Store.prefs.edit().putBoolean(key(owner, "automatic"), enabled)
            .remove(key(owner, "access-since"))
            .remove(key(owner, "last-check"))
            .remove(key(owner, "screen-readings"))
            .remove(key(owner, "yesterday-readings"))
            .apply()
        schedule()
        Widgets.refresh(Store.context)
    }

    fun syncSleep() {
        val owner = Store.trackingOwner() ?: return
        sleep(owner)?.let { syncSummaries(owner, it.activityId) }
    }

    fun schedule() {
        val owner = Store.trackingOwner()
        val manager = WorkManager.getInstance(Store.context)
        if (owner == null || !automaticEnabled(owner) || (sleep(owner)?.estimateFromPhone != true && appRules(owner).isEmpty() && limits(owner).none { it.enabled })) {
            manager.cancelUniqueWork(periodicWork)
            manager.cancelUniqueWork(refreshWork)
            return
        }
        manager.enqueueUniquePeriodicWork(periodicWork, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequestBuilder<PhoneUsageWorker>(15, TimeUnit.MINUTES).build())
        refresh()
    }

    fun refresh() {
        val owner = Store.trackingOwner() ?: return
        if (!automaticEnabled(owner) || (sleep(owner)?.estimateFromPhone != true && appRules(owner).isEmpty() && limits(owner).none { it.enabled })) return
        WorkManager.getInstance(Store.context).enqueueUniqueWork(refreshWork, ExistingWorkPolicy.KEEP,
            OneTimeWorkRequestBuilder<PhoneUsageWorker>().build())
    }

    fun removeActivity(owner: String, id: String) {
        if (Store.trackingOwner() != owner) return
        HealthTracking.removeActivity(owner, id)
        if (sleep(owner)?.activityId == id) saveSleep(owner, null)
        Store.prefs.edit().remove(key(owner, "pending-sleep:$id")).apply()
        val rules = appRules(owner)
        if (rules.any { it.activityId == id }) saveAppRules(owner, rules.filterNot { it.activityId == id })
        val limits = limits(owner)
        if (limits.any { it.activityId == id }) {
            saveLimits(owner, limits.map { if (it.activityId == id) it.copy(activityId = null) else it })
        }
    }

    fun reconcileActivities(owner: String, ids: Set<String>) {
        // Include paused limits so they become explicitly unlinked too.
        val references = automatedActivities(owner) + limits(owner).mapNotNull { it.activityId }
        for (id in references - ids) removeActivity(owner, id)
    }

    private fun now() = System.currentTimeMillis()
    private fun startOf(day: LocalDate, zone: ZoneId) = Dates.startOfDay(day, zone).toEpochMilli()
    private fun minutes(milliseconds: Long) = TimeUnit.MILLISECONDS.toMinutes(milliseconds).toInt()

    fun run(context: Context, onReturn: Boolean = false) = synchronized(processing) {
        val owner = Store.trackingOwner() ?: return@synchronized
        if (!automaticEnabled(owner)) return@synchronized
        val sleep = sleep(owner)?.takeIf { it.estimateFromPhone }
        val rules = appRules(owner)
        val limits = limits(owner).filter { it.enabled }
        if (sleep == null && rules.isEmpty() && limits.isEmpty()) return@synchronized
        val zone = Dates.zone
        val last = Store.prefs.getLong(key(owner, "last-check"), 0)
        val end = now()
        if (!onReturn && Store.prefs.getString(key(owner, "reading-zone"), null) == zone.id &&
            end - last in 0 until 10_000L) return@synchronized
        if (!AndroidUsage.allowed(context)) {
            // A day with a known break in access does not qualify as an under-limit day.
            Store.prefs.edit().remove(key(owner, "access-since")).apply()
            main.post { Store.notifyChanged() }
            return@synchronized
        }
        val instant = Instant.ofEpochMilli(end)
        val today = instant.atZone(zone).toLocalDate()
        val automaticSince = Dates.automaticSince(owner, "phone", zone, instant).toEpochMilli()
        val historyStart = today.minusDays(3)
        val timeline = AndroidUsage.read(context, startOf(historyStart, zone), end)
        if (timeline == null) {
            Store.prefs.edit().remove(key(owner, "screen-readings")).remove(key(owner, "yesterday-readings")).apply()
            main.post { Store.notifyChanged() }
            return@synchronized
        }
        val accessSince = Store.prefs.getLong(key(owner, "access-since"), end)
        Store.prefs.edit().putLong(key(owner, "access-since"), accessSince)
            .putLong(key(owner, "last-check"), end).apply()

        val readings = JSONObject()
        val yesterday = JSONObject()
        for (daysAgo in 2L downTo 0L) {
            if (Store.trackingOwner() != owner || !automaticEnabled(owner) || !AndroidUsage.allowed(context)) return@synchronized
            val day = today.minusDays(daysAgo)
            val start = startOf(day, zone)
            val stop = minOf(startOf(day.plusDays(1), zone), end)
            val dayKey = day.toString()
            for (rule in rules) {
                val ruleStart = maxOf(start, rule.since, accessSince, automaticSince)
                if (ruleStart < stop && timeline.meetsAppRule(rule.app.id, rule.minutes, ruleStart, stop)) {
                    main.post {
                        if (Dates.zone == zone && automaticEnabled(owner) && rule in appRules(owner)) enqueueLog(owner, rule.activityId, dayKey)
                    }
                }
            }
            for (limit in limits) {
                if (limit.apps.isEmpty() && !AndroidUsage.screenEventsSupported) continue
                val time = timeline.timeUsed(start, stop, limit.apps)
                val threshold = TimeUnit.MINUTES.toMillis(limit.minutes.toLong())
                if (daysAgo == 0L) {
                    readings.put(limit.id, JSONObject().put("day", dayKey).put("minutes", minutes(time)))
                    if (time >= threshold && Dates.zone == zone) notifyAtLimit(context, owner, dayKey, limit)
                } else {
                    val result = assessLimit(time, threshold, start, limit.since, accessSince, automaticSince,
                        timeline.missingEvidence(start, stop))
                    if (daysAgo == 1L) {
                        yesterday.put(limit.id, JSONObject().put("day", dayKey).put("minutes", minutes(time))
                            .put("skipped", result.skipped.orEmpty()))
                    }
                    if (result.earned) limit.activityId?.let { activity ->
                        main.post {
                            if (Dates.zone == zone && automaticEnabled(owner) && limit in limits(owner)) enqueueLog(owner, activity, dayKey)
                        }
                    }
                }
            }
            if (sleep != null && AndroidUsage.screenEventsSupported) {
                // Sleep has its own opt-in window. The screen-time permission baseline
                // can start at this check even when Android has last night's events.
                val summary = timeline.sleep(day, sleep.schedule, zone, maxOf(sleep.since, automaticSince))
                if (summary != null) {
                    main.post {
                        if (Dates.zone == zone && Store.trackingOwner() == owner && automaticEnabled(owner) && sleep(owner) == sleep)
                            saveSummary(owner, sleep.activityId, dayKey, summary)
                    }
                }
            }
        }
        if (owner != Store.trackingOwner() || !automaticEnabled(owner) || Dates.zone != zone ||
            limits != limits(owner).filter { it.enabled }) return@synchronized
        val changed = Store.prefs.getString(key(owner, "screen-readings"), null) != readings.toString() ||
            Store.prefs.getString(key(owner, "yesterday-readings"), null) != yesterday.toString()
        Store.prefs.edit().putString(key(owner, "reading-zone"), zone.id)
            .putString(key(owner, "screen-readings"), readings.toString())
            .putString(key(owner, "yesterday-readings"), yesterday.toString()).apply()
        main.post {
            val active = sleep(owner)
            if (active != null && Store.trackingOwner() == owner) syncSummaries(owner, active.activityId)
            if (changed) Store.notifyChanged() else updated?.invoke()
        }
    }

    private fun enqueueLog(owner: String, activity: String, day: String) {
        val habit = Store.habitsFor(owner).firstOrNull { it.id == activity } ?: return
        if (OfflineLogQueue.automaticOp(owner, habit, day).id !in habit.appliedOps) {
            Store.logAutomatic(activity, day, owner) { }
        }
    }

    fun hasPendingSleep(owner: String, id: String) = pending(owner, id).length() > 0
    fun lastCheck(owner: String) = Store.prefs.getLong(key(owner, "last-check"), 0)
    private fun pending(owner: String, id: String) = json(owner, "pending-sleep:$id")
    private fun pendingSummary(owner: String, id: String, day: String): SleepSummary? =
        pending(owner, id).night(day)

    private fun JSONObject.night(day: String): SleepSummary? =
        optJSONObject(day)?.let {
            SleepSummary.parse(it.opt("bed"), it.opt("wake"), it.opt("edited"), it.opt("healthConnect"), it.opt("breaks"))
        }

    // Keep a single view of unsynced edits for this render, even as sync finishes.
    fun sleepSnapshot(owner: String, habit: Habit): (String) -> SleepSummary? {
        val edits = pending(owner, habit.id)
        return { day -> habit.sleepSummaries[day].withPendingNight(edits.night(day)) }
    }

    fun summary(owner: String, habit: Habit?, day: String): SleepSummary? {
        if (habit == null) return null
        return habit.sleepSummaries[day].withPendingNight(pendingSummary(owner, habit.id, day))
    }

    fun saveSummary(owner: String, id: String, day: String, value: SleepSummary): Boolean {
        if (Store.archiving(owner, id)) return false
        if (Store.trackingOwner() != owner || sleep(owner)?.activityId != id) return false
        val habit = Store.habits.find { it.id == id } ?: return false
        val queued = pending(owner, id)
        return saveSleepNight(habit.sleepSummaries[day], pendingSummary(owner, id, day), value, commit = { entry ->
            if (entry == null) queued.remove(day)
            else queued.put(day, JSONObject()
                .put("bed", entry.bedtime).put("wake", entry.wakeTime).put("edited", entry.edited)
                .put("healthConnect", entry.healthConnect).put("breaks", JSONArray(entry.breaks)))
            Store.prefs.edit().putString(key(owner, "pending-sleep:$id"), queued.toString()).commit()
        }) {
            syncSummaries(owner, id)
            Store.notifyChanged()
        }
    }

    private fun enqueueSleepGoal(owner: String, id: String, day: String, summary: SleepSummary): Boolean {
        val settings = sleep(owner)?.takeIf { it.activityId == id } ?: return true
        if (!settings.met(summary)) return true
        if (summary.healthConnect) {
            val rule = HealthTracking.rule(owner, HealthMetric.Sleep)?.takeIf { it.activityId == id } ?: return true
            if (day < rule.since.toString()) return true
        }
        var queued = false
        Store.logAutomatic(id, day, owner) { queued = it == null }
        return queued
    }

    private fun syncSummaries(owner: String, id: String) {
        if (Store.trackingOwner() != owner || Store.habits.none { it.id == id }) return
        val days = pending(owner, id).keys().asSequence().toList()
        for (day in days) {
            val value = pendingSummary(owner, id, day) ?: continue
            val operation = "$owner:$id:$day"
            if (!inFlightSleep.add(operation)) continue
            // Queue offline first. A pending summary can safely retry the same daily log after a restart.
            if (!enqueueSleepGoal(owner, id, day, value)) {
                inFlightSleep.remove(operation)
                continue
            }
            Store.saveSleepSummary(id, day, value, owner) { problem ->
                inFlightSleep.remove(operation)
                if (problem == null && pendingSummary(owner, id, day) != value) {
                    // An edit or the second half of a night arrived while the first write was running.
                    syncSummaries(owner, id)
                } else if (problem == null) {
                    val saved = pending(owner, id).apply { remove(day) }
                    Store.prefs.edit().putString(key(owner, "pending-sleep:$id"), saved.toString()).commit()
                    SleepWidget.refresh(Store.context)
                    updated?.invoke()
                }
            }
        }
    }

    private fun notifyAtLimit(context: Context, owner: String, day: String, limit: ScreenLimit) {
        if (Store.trackingOwner() != owner || !automaticEnabled(owner) || limit !in limits(owner)) return
        val manager = context.getSystemService(NotificationManager::class.java)
        val ledger = key(owner, "notified:${limit.id}")
        val delivered = Store.prefs.getString(ledger, null)
        if ((delivered != null && delivered >= day) || !manager.areNotificationsEnabled()) return
        manager.createNotificationChannel(NotificationChannel(notificationChannel, "Screen-time limits",
            NotificationManager.IMPORTANCE_DEFAULT))
        val open = PendingIntent.getActivity(context, 410, Intent(context, PhoneTrackingActivity::class.java)
            .putExtra("trackingScreen", "limits"), PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
        manager.notify("$owner:${limit.id}:$day", 410, Notification.Builder(context, notificationChannel)
            .setSmallIcon(R.drawable.ic_logit_mark).setContentTitle("${limit.name} limit reached")
            .setContentText("You've reached your ${formatUsageMinutes(limit.minutes)} daily limit.")
            .setContentIntent(open).setOnlyAlertOnce(true).setAutoCancel(true).build())
        Store.prefs.edit().putString(ledger, day).commit()
    }
}

internal fun formatUsageMinutes(minutes: Int) = when {
    minutes < 60 -> "${minutes}m"
    minutes % 60 == 0 -> "${minutes / 60}h"
    else -> "${minutes / 60}h ${minutes % 60}m"
}

internal fun Habit.trackedTodayLabels(owner: String, compact: Boolean = false): List<String> = buildList {
    val today = Dates.today()
    PhoneTracking.limits(owner).firstOrNull { it.enabled && it.activityId == id }?.let {
        add(it.progress(owner).compact)
    }
    val dayLabel = if (compact) "" else " today"
    if (PhoneTracking.sleep(owner)?.activityId == id) {
        PhoneTracking.summary(owner, this@trackedTodayLabels, today)?.let {
            add("${formatUsageMinutes(it.minutes)}$dayLabel")
        }
    }
    for (metric in HealthMetric.entries) {
        if (metric != HealthMetric.Sleep && HealthTracking.rule(owner, metric)?.activityId == id) {
            HealthTracking.todayValue(owner, metric)?.let {
                val kind = if (compact || metric == HealthMetric.Steps) "" else " ${metric.title.lowercase(java.util.Locale.ROOT)}"
                add("${metric.formatValue(it)}$kind$dayLabel")
            }
        }
    }
}

class PhoneUsageWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        PhoneTracking.run(applicationContext)
        return Result.success()
    }
}
