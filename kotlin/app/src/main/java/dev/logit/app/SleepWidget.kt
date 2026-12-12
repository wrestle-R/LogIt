package dev.logit.app

import android.app.PendingIntent
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.util.TypedValue
import android.view.View
import android.widget.RemoteViews
import java.time.Instant
import java.time.LocalDate
import java.time.format.DateTimeFormatter

class SleepWidget : BaseWidget() {
    companion object {
        fun refresh(context: Context) {
            val manager = AppWidgetManager.getInstance(context)
            manager.getAppWidgetIds(ComponentName(context, SleepWidget::class.java))
                .forEach { Widgets.update(context, manager, it) }
        }

        private fun historyChart(nights: List<Int?>, goal: Int?, width: Int, height: Int, density: Float, accent: Int, muted: Int): Bitmap {
            val chartWidth = width.coerceIn(96, 400)
            val bitmap = Bitmap.createBitmap((chartWidth * density).toInt(), (height * density).toInt(),
                Bitmap.Config.ARGB_8888)
            val canvas = Canvas(bitmap)
            canvas.scale(density, density)
            val paint = Paint(Paint.ANTI_ALIAS_FLAG)
            val peak = maxOf(goal ?: 1, nights.filterNotNull().maxOrNull() ?: 0) * 1.08f
            if (goal != null) {
                val mark = height - goal / peak * height
                paint.color = muted
                paint.alpha = 110
                canvas.drawRect(0f, mark, chartWidth.toFloat(), mark + 1f, paint)
            }
            val lastRecorded = nights.indexOfLast { it != null }
            val slot = chartWidth.toFloat() / nights.size
            val bar = (slot - 4f).coerceAtMost(24f)
            nights.forEachIndexed { index, minutes ->
                val left = slot * index + (slot - bar) / 2
                val barHeight = if (minutes == null) 2f else (minutes.toFloat() / peak * height).coerceAtLeast(3f)
                paint.color = when {
                    minutes == null -> muted
                    goal != null && minutes >= goal -> accent
                    index == lastRecorded -> accent
                    else -> muted
                }
                canvas.drawRoundRect(left, height - barHeight, left + bar, height.toFloat(), 3f, 3f, paint)
            }
            return bitmap
        }

        fun render(context: Context, id: Int, width: Int, height: Int, owner: String?, config: org.json.JSONObject): RemoteViews {
            val longest = config.optBoolean("longest")
            val light = config.optString("theme").let { if (it.isEmpty() || it == "app") Theme.light() else it == "light" }
            val muted = if (light) 0xff52525b.toInt() else 0xffb5b6be.toInt()
            val foreground = if (light) 0xff18181b.toInt() else 0xfffafafa.toInt()
            val sleep = owner?.let(PhoneTracking::sleep)
            val habit = owner?.let(Store::habitsFor)?.find { it.id == sleep?.activityId }
            val today = LocalDate.parse(Dates.today())
            val dates = (6L downTo 0L).map(today::minusDays)
            val records = dates.map { date ->
                if (owner == null || habit == null) null
                else PhoneTracking.summary(owner, habit, date.toString())
            }
            val nights = records.map { if (longest) it?.uninterruptedMinutes else it?.minutes }
            val latest = nights.indexOfLast { it != null }
            val recordedMinutes = nights.getOrNull(latest)
            val openIntent = if (owner == null) Intent(context, MainActivity::class.java)
                else Intent(context, PhoneTrackingActivity::class.java)
                    .putExtra("trackingScreen", "sleep")
                    .putExtra("sleepDay", dates.getOrNull(latest)?.toString())
                    .putExtra("widgetOwner", owner)
            val open = if (id == AppWidgetManager.INVALID_APPWIDGET_ID) null else PendingIntent.getActivity(context, id,
                openIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TOP),
                PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val metrics = context.resources.displayMetrics
            val configuration = context.resources.configuration
            val fontScale = configuration.fontScale
            // Launchers have different row heights. Reserve details for a wider widget
            // or a height that uses more than a typical single row of this screen.
            val detailHeight = maxOf(86 * fontScale, configuration.screenHeightDp * 0.17f)
            val dateFormat = DateTimeFormatter.ofPattern("d MMM")
            val goal = if (longest) sleep?.uninterruptedGoal else sleep?.goalMinutes
            val accent = if (light) 0xff51469f.toInt() else 0xffbcafff.toInt()
            val date = dates.getOrNull(latest)
            val metric = if (longest) "Longest stretch" else "Sleep"
            val title = if (date == null || date == today) metric else "$metric · ${date.format(dateFormat)}"
            val value = when {
                owner == null -> "Sign in to LogIt"
                habit == null -> "Set up Sleep"
                recordedMinutes == null -> "No entry yet"
                else -> formatUsageMinutes(recordedMinutes)
            }
            val timeFormat = DateTimeFormatter.ofPattern("h:mm a").withZone(Dates.zone)
            val interval = records.getOrNull(latest)?.let { night ->
                when {
                    longest -> "${formatUsageMinutes(night.minutes)} total"
                    night.breaks.isNotEmpty() -> "${formatUsageMinutes(night.uninterruptedMinutes)} longest"
                    else -> "${timeFormat.format(Instant.ofEpochMilli(night.bedtime))} – ${timeFormat.format(Instant.ofEpochMilli(night.wakeTime))}"
                }
            } ?: if (owner == null) "Open LogIt to sign in"
                else if (habit == null) "Tap to get started" else if (goal != null) "${formatUsageMinutes(goal)} goal" else "No goal set"
            val goalStatus = if (goal != null && recordedMinutes != null && recordedMinutes >= goal) "goal met"
                else if (goal != null) "${formatUsageMinutes(goal)} goal" else "No goal set"

            val chart = !config.optBoolean("simple") && recordedMinutes != null && width >= 128 &&
                height >= maxOf(detailHeight, 77 * fontScale + 39) &&
                (width >= 208 || height >= 2.05 * width)
            val wide = !chart && width >= 240 * fontScale && height >= 62 * fontScale
            val showInterval = wide || height >= maxOf(98 * fontScale, 100f)
            val tight = !wide && height < 56 * fontScale
            val valueSize = when {
                tight || recordedMinutes == null -> 15f
                wide || height >= 76 * fontScale -> 27f
                else -> 21f
            }
            // A new layout ID forces launchers to reinflate the background when the theme changes.
            val layout = when {
                wide && light -> R.layout.widget_sleep_wide_light
                wide -> R.layout.widget_sleep_wide
                light -> R.layout.widget_sleep_light
                else -> R.layout.widget_sleep
            }
            return RemoteViews(context.packageName, layout).apply {
                setTextViewText(R.id.sleep_widget_title, title)
                setContentDescription(R.id.sleep_widget_title, title)
                setTextColor(R.id.sleep_widget_title, accent)
                setViewVisibility(R.id.sleep_widget_title, if (tight) View.GONE else View.VISIBLE)
                setTextViewText(R.id.sleep_widget_duration, if (tight && recordedMinutes != null) if (longest) "Best $value" else "Sleep $value" else value)
                setContentDescription(R.id.sleep_widget_duration,
                    if (recordedMinutes != null) "$title, $value, $goalStatus" else "$title, $value")
                setTextColor(R.id.sleep_widget_duration, foreground)
                setTextViewTextSize(R.id.sleep_widget_duration, TypedValue.COMPLEX_UNIT_SP, valueSize)
                setTextViewText(R.id.sleep_widget_status,
                    if (chart && goal != null && width > 245 * fontScale) "$interval · ${formatUsageMinutes(goal)} goal" else interval)
                setTextColor(R.id.sleep_widget_status, muted)
                setViewVisibility(R.id.sleep_widget_status, if (showInterval) View.VISIBLE else View.GONE)
                val showProgress = recordedMinutes != null && goal != null && showInterval
                setViewVisibility(R.id.sleep_widget_progress, if (showProgress) View.VISIBLE else View.GONE)
                if (showProgress && recordedMinutes != null && goal != null) {
                    setProgressBar(R.id.sleep_widget_progress, goal, recordedMinutes.coerceIn(0, goal), false)
                    setContentDescription(R.id.sleep_widget_progress,
                        "${formatUsageMinutes(recordedMinutes)} of ${formatUsageMinutes(goal)} goal")
                }
                if (!wide) {
                    setViewVisibility(R.id.sleep_widget_chart, if (chart) View.VISIBLE else View.GONE)
                    setViewVisibility(R.id.sleep_widget_history, if (chart) View.VISIBLE else View.GONE)
                    setTextColor(R.id.sleep_widget_history, muted)
                    if (chart) {
                        val chartHeight = (height - 76 * fontScale - 42).toInt().coerceIn(20, 240)
                        setImageViewBitmap(R.id.sleep_widget_chart, historyChart(nights, goal, width - 24, chartHeight, metrics.density.coerceAtMost(2f), accent, muted))
                        setContentDescription(R.id.sleep_widget_chart, dates.zip(nights).joinToString(", ") { (day, minutes) ->
                            "${day.format(dateFormat)}, ${minutes?.let(::formatUsageMinutes) ?: "no entry"}"
                        })
                    }
                }
                if (open != null) setOnClickPendingIntent(R.id.sleep_widget_root, open)
            }
        }
    }
}

internal fun sleepGoalColor(): Int = if (Theme.light()) 0xff356458.toInt() else 0xff9bc8b7.toInt()
