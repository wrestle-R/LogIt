package dev.logit.app

import org.junit.Assert.*
import org.junit.Test

class ScreenTimeTest {
    @Test fun strictThresholdUsesTheUnionOfSelectedApps() {
        val limit = 180 * 60_000L
        val apps = setOf("X", "Reddit", "Instagram", "Snapchat")
        for (elapsed in listOf(0L, limit - 1, limit, limit + 1)) {
            val samples = mutableListOf(UsageSample(-1, UsageSignal.ScreenOn))
            apps.forEachIndexed { index, app ->
                samples.add(UsageSample(index * elapsed / 4, UsageSignal.Foreground, app))
                samples.add(UsageSample((index + 1) * elapsed / 4, UsageSignal.Background, app))
            }
            samples.add(UsageSample(0, UsageSignal.Foreground, "Other"))
            samples.add(UsageSample(0, UsageSignal.Foreground, "X", "overlap"))
            samples.add(UsageSample(elapsed / 2, UsageSignal.Background, "X", "overlap"))
            val timeline = UsageTimeline(samples, 86400000)
            val actual = timeline.timeUsed(0, 86400000, apps)
            assertEquals(elapsed, actual)
            assertEquals(elapsed < limit, assessLimit(actual, limit, 0, 0, 0, 0,
                timeline.missingEvidence(0, 86400000)).earned)
        }
    }

    @Test fun partialDaysExplainWhyNoLogWasAwarded() {
        val reboot = UsageTimeline(listOf(UsageSample(-1, UsageSignal.ScreenOn), UsageSample(1, UsageSignal.Restart)), 5)
        val missing = UsageTimeline(emptyList(), 5)
        val cases = listOf(assessLimit(0, 1, 0, 1, 0, 0, null), assessLimit(0, 1, 0, 0, 1, 0, null),
            assessLimit(0, 1, 0, 0, 0, 1, null), assessLimit(0, 1, 0, 0, 0, 0, reboot.missingEvidence(0,5)),
            assessLimit(0, 1, 0, 0, 0, 0, missing.missingEvidence(0,5)))
        assertTrue(cases.all { !it.earned && it.skipped != null })
        assertEquals(5, cases.map { it.skipped }.distinct().size)
    }

    @Test fun durationInputsAreBounded() {
        assertEquals(180, durationMinutes("3", ""))
        assertEquals(1, durationMinutes("", "1"))
        assertEquals(1440, durationMinutes("24", "0"))
        assertNull(durationMinutes("24", "1"))
        assertNull(durationMinutes("", ""))
        assertNull(durationMinutes("1", "60"))
    }
}
