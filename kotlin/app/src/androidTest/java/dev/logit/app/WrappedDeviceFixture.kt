package dev.logit.app

import android.content.Context
import org.json.JSONArray
import org.json.JSONObject
import java.time.LocalDate
import java.time.ZoneOffset

/** Writes predictable demo data into the isolated Android test build. */
internal object WrappedDeviceFixture {
    fun seed(context: Context, fixture: String): Int {
        check(context.packageName.endsWith(".qa")) { "Use the isolated device-test variant" }
        val year = releasedWrappedYear(LocalDate.parse(Dates.today()))
        fun counts(days: List<Int>, count: Int) =
            days.associate { LocalDate.of(year, 1, it).toString() to count }

        fun night(day: String, hours: Int, source: String? = null): JSONObject {
            val wake = LocalDate.parse(day).atTime(7, 0).toInstant(ZoneOffset.UTC).toEpochMilli()
            return JSONObject().put("bedtime", wake - hours * 3_600_000L).put("wakeTime", wake).apply {
                if (source != null) put(source, true)
            }
        }

        fun activity(name: String, logs: Map<String, Int> = emptyMap(), sleep: Map<String, JSONObject> = emptyMap()) =
            JSONObject().put("name", name).put("dailyCounts", JSONObject(logs)).put("sleepSummaries", JSONObject(sleep))

        val sleep = activity("Rest", sleep = mapOf(
            "$year-01-02" to night("$year-01-02", 8, "healthConnect"),
            "$year-01-03" to night("$year-01-03", 6),
            "$year-02-13" to night("$year-02-13", 5),
            "$year-03-01" to night("$year-03-01", 8, "edited"),
        ))
        val rows = when (fixture) {
            "automations" -> listOf(activity("Social Media"), activity("Reading"), activity("Walking"))
            "full" -> listOf(
                activity("Reading", counts(listOf(1, 2, 3, 4, 5, 6, 7, 9, 26, 27, 28), 3) + mapOf("$year-03-12" to 12, "$year-04-14" to 2)),
                activity("Walking", counts(listOf(1, 2, 3, 4, 9, 26, 27), 2) + mapOf("$year-03-12" to 5, "$year-03-19" to 2)),
                activity("Guitar", counts(listOf(2, 5, 7, 9), 1) + mapOf("$year-03-12" to 2)),
                sleep,
            )
            "dense" -> {
                val logs = List(4) { mutableMapOf<String, Int>() }
                val nights = mutableMapOf<String, JSONObject>()
                val first = LocalDate.of(year, 1, 1)
                for (i in 0 until first.lengthOfYear()) {
                    if (i in 129..145) continue
                    val date = first.plusDays(i.toLong())
                    val day = date.toString()
                    val weekend = date.dayOfWeek.value >= 6
                    if (weekend && i % 5 != 2 || i % 6 == 1 || i < 12 || i % 8 == 0) logs[0][day] = i % 3 + 1
                    if (i % 5 == 1 || i % 7 == 2 || i % 11 == 2 || i < 9) logs[1][day] = 1
                    if (i % 6 == 2 || i % 11 == 1) logs[2][day] = 1
                    if (i % 8 == 3) logs[3][day] = 1
                    if (i % 3 != 2) nights[day] = night(day, 6, "edited").apply {
                        val bed = getLong("bedtime") - (i % 8) * 1_200_000L
                        put("bedtime", bed)
                        if (i % 5 == 0) put("breaks", JSONArray(listOf(bed + 3_600_000L, bed + 5_400_000L)))
                    }
                }
                logs[0]["$year-05-27"] = 15
                listOf(activity("Guitar", logs[0]), activity("Reading", logs[1]),
                    activity("Morning walks", logs[2]), activity("Cooking", logs[3]), activity("Sleep", sleep = nights))
            }
            "sleep" -> listOf(sleep)
            "sleep-card" -> {
                val today = LocalDate.parse(Dates.today())
                val recent = (1L..16L).filter { it !in listOf(3L, 7L, 10L) }
                    .associate { today.minusDays(it).toString() to 1 }
                listOf(activity("Sleep", recent, recent.keys.associateWith { night(it, 7, "edited") }),
                    activity("Guitar"), activity("Walking"), activity("Reading"))
            }
            "sparse" -> listOf(activity("Reading", counts(listOf(1), 1)))
            "ties" -> (1..5).map { activity("Activity $it", counts(listOf(1, 2, 7, 8), 2)) }
            "long" -> listOf(activity("Read".repeat(60), counts(listOf(1, 2, 3, 5), 4)), activity("Walk".repeat(60), counts(listOf(1, 2, 3), 1)))
            "empty" -> emptyList()
            else -> error("Unknown Wrapped fixture: $fixture")
        }.mapIndexed { order, row -> row.put("id", "wrapped-qa-$order").put("order", order).put("color", order) }

        val prefs = Store.prefs.edit().putBoolean("demo", true).putString("demo_habits", JSONArray(rows).toString())
        if (fixture == "automations") {
            prefs.putString("usage:demo:limits", JSONArray().put(JSONObject()
                .put("name", "Social Media").put("id", "qa-group").put("minutes", 180)
                .put("apps", JSONArray(listOf("com.android.settings", "com.android.chrome")))
                .put("since", System.currentTimeMillis()).put("enabled", true)).toString())
        } else prefs.remove("usage:demo:limits")
        if (fixture == "sleep-card") {
            prefs.putString("usage:demo:sleep", JSONObject()
                .put("activity", rows.first().getString("id")).put("estimateFromPhone", false)
                .put("bedtime", "23:15").put("wake", "06:00").put("goalMinutes", 360).toString())
        } else prefs.remove("usage:demo:sleep")
        check(prefs.commit())
        check(context.getSharedPreferences("wrapped", Context.MODE_PRIVATE).edit().remove("seen:demo:$year").commit())
        return year
    }
}
