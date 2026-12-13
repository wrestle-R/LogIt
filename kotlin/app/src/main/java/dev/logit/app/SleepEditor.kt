package dev.logit.app

import android.app.Activity
import android.text.InputType
import android.view.Gravity
import android.view.View
import android.widget.EditText
import android.widget.LinearLayout
import androidx.core.widget.doAfterTextChanged
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter

internal val sleepInputTime = DateTimeFormatter.ofPattern("HH:mm")

internal fun readSleepTime(field: EditText): LocalTime? = runCatching {
    val raw = field.text.toString().trim()
    val text = if (raw.length in 3..4 && raw.all(Char::isDigit)) raw.dropLast(2) + ":" + raw.takeLast(2) else raw
    LocalTime.parse(text, DateTimeFormatter.ofPattern("H:mm")
        .withResolverStyle(java.time.format.ResolverStyle.STRICT))
}.getOrNull()

internal fun Activity.editSleepNight(owner: String, habitId: String, day: LocalDate, onSaved: () -> Unit = {}) {
    val habit = Store.habitsFor(owner).find { it.id == habitId } ?: return
    val schedule = PhoneTracking.sleep(owner)?.takeIf { it.activityId == habitId }?.schedule ?: return
    val current = PhoneTracking.summary(owner, habit, day.toString())
    fun formatInputTime(at: Long) = Instant.ofEpochMilli(at).atZone(Dates.zone).format(sleepInputTime)

    val form = TrackingForm(this)
    form.addView(label("Use 24-hour time, like 05:15. Add a row for each stretch, starting with the first.", 13f, Theme.muted))
    val rows = TrackingForm(this)
    form.addView(rows)
    val entries = mutableListOf<Pair<EditText, EditText>>()
    val removeButtons = mutableListOf<View>()
    val preview = label("", 14f, sleepGoalColor()).apply { typeface = Theme.semibold }
    val error = form.error()
    fun night(): SleepSummary? {
        return manualNight(day, entries.map { (bed, wake) ->
            val start = readSleepTime(bed) ?: return null
            val end = readSleepTime(wake) ?: return null
            start to end
        }, Dates.zone)
    }
    fun update() {
        if (error.text.isNotEmpty()) error.text = ""
        entries.forEachIndexed { i, (bed, wake) ->
            bed.contentDescription = "Stretch ${i + 1}, asleep"
            wake.contentDescription = "Stretch ${i + 1}, awake"
            removeButtons[i].contentDescription = "Remove stretch ${i + 1}"
        }
        preview.text = night()?.let {
            "${formatUsageMinutes(it.minutes)} total · ${formatUsageMinutes(it.uninterruptedMinutes)} uninterrupted"
        }.orEmpty()
    }
    fun addRow(start: String, end: String) {
        val row = LinearLayout(this).apply { gravity = Gravity.BOTTOM }
        fun time(title: String, initial: String): EditText {
            val column = TrackingForm(this)
            row.addView(column, LinearLayout.LayoutParams(0, -2, 1f).apply {
                if (row.childCount > 0) marginStart = dp(8)
            })
            return column.field(title, initial, maxLength = 5).apply {
                inputType = InputType.TYPE_CLASS_DATETIME or InputType.TYPE_DATETIME_VARIATION_TIME
                hint = "HH:mm"
                setHintTextColor(Theme.muted)
                setSelectAllOnFocus(true)
                setOnFocusChangeListener { _, focused ->
                    if (!focused) readSleepTime(this)?.let { setText(it.format(sleepInputTime)) }
                }
                doAfterTextChanged { update() }
            }
        }
        val entry = time("Asleep", start) to time("Awake", end)
        entries.add(entry)
        val remove = quietAction("×") {
            if (entries.size > 1) {
                removeButtons.removeAt(rows.indexOfChild(row))
                entries.remove(entry)
                rows.removeView(row)
                if (entries.size == 1) removeButtons.first().visibility = View.GONE
                update()
            }
        }.apply {
            textSize = 21f
            contentDescription = "Remove sleep stretch"
            setPadding(0, 0, 0, 0)
            visibility = if (entries.size == 1) View.GONE else View.VISIBLE
        }
        removeButtons.add(remove)
        row.addView(remove, LinearLayout.LayoutParams(dp(48), dp(48)))
        rows.addView(row)
        if (entries.size > 1) removeButtons.first().visibility = View.VISIBLE
        update()
    }
    if (current == null) addRow(schedule.bedtime.format(sleepInputTime), schedule.wakeTime.format(sleepInputTime))
    else current.spans.forEach { addRow(formatInputTime(it.start), formatInputTime(it.end)) }
    form.addView(quietAction("+ Add another stretch") {
        addRow("", "")
        entries.last().first.requestFocus()
    }, LinearLayout.LayoutParams(-1, dp(48)))
    form.addView(preview)
    form.show("Sleep for ${day.format(DateTimeFormatter.ofPattern("d MMM"))}", "Save sleep") { dialog ->
        val value = night()
        if (value == null) {
            error.text = "Use 24-hour times like 05:15. Check for overlaps or a night longer than 16 hours."
            return@show
        }
        if (value.wakeTime > System.currentTimeMillis()) {
            error.text = "Wake time must have already passed."
            return@show
        }
        if (!PhoneTracking.saveSummary(owner, habitId, day.toString(), value)) {
            error.text = "Couldn’t save sleep. Check the activity and try again."
            return@show
        }
        dialog.dismiss()
        onSaved()
    }
}
