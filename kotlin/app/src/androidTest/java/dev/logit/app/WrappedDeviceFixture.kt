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
            "full" -> listOf(
                activity("Reading", counts(listOf(1, 2, 3, 4, 5, 6, 7, 9, 26, 27, 28), 3) + mapOf("$year-03-12" to 12, "$year-04-14" to 2)),
                activity("Walking", counts(listOf(1, 2, 3, 4, 9, 26, 27), 2) + mapOf("$year-03-12" to 5, "$year-03-19" to 2)),
                activity("Guitar", counts(listOf(2, 5, 7, 9), 1) + mapOf("$year-03-12" to 2)),
                sleep,
            )
            "sleep" -> listOf(sleep)
            "sparse" -> listOf(activity("Reading", counts(listOf(1), 1)))
            "ties" -> (1..5).map { activity("Activity $it", counts(listOf(1, 2, 7, 8), 2)) }
            "long" -> listOf(activity("Read".repeat(60), counts(listOf(1, 2, 3, 5), 4)), activity("Walk".repeat(60), counts(listOf(1, 2, 3), 1)))
            "empty" -> emptyList()
            else -> error("Unknown Wrapped fixture: $fixture")
        }.mapIndexed { order, row -> row.put("id", "wrapped-qa-$order").put("order", order).put("color", order) }

        check(Store.prefs.edit().putBoolean("demo", true).putString("demo_habits", JSONArray(rows).toString()).commit())
        check(context.getSharedPreferences("wrapped", Context.MODE_PRIVATE).edit().remove("seen:demo:$year").commit())
        return year
    }
}
