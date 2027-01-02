package dev.logit.app

import android.app.Activity
import android.app.Instrumentation
import android.app.NotificationManager
import android.os.Bundle

/** Exercises Android delivery on the isolated .qa package, never the user's installation. */
class UpdateNotificationDeviceTest : Instrumentation() {
    private var archiveTest = false
    private var wrappedFixture: String? = null

    override fun onCreate(arguments: Bundle?) {
        super.onCreate(arguments)
        archiveTest = arguments?.getString("archive_test") == "true"
        wrappedFixture = arguments?.getString("wrapped_fixture")
        start()
    }

    override fun callApplicationOnCreate(app: android.app.Application) {
        if (archiveTest) ArchiveDeviceTest.connect(app)
        super.callApplicationOnCreate(app)
    }

    override fun onStart() {
        val result = Bundle()
        try {
            // Instrumentation starts before Application.onCreate has returned.
            // Wait for Android's main thread to finish initializing the real app.
            waitForIdleSync()
            check(targetContext.packageName.endsWith(".qa")) { "Use the isolated device-test variant" }
            if (archiveTest) {
                ArchiveDeviceTest.run(this)
                result.putString("stream", "PASS: archive, stale retry, exact restore, stale confirmation and purge\n")
                finish(Activity.RESULT_OK, result)
                return
            }
            wrappedFixture?.let { fixture ->
                val year = WrappedDeviceFixture.seed(targetContext, fixture)
                result.putString("stream", "Seeded '$fixture' Wrapped demo for $year.\n")
                finish(Activity.RESULT_OK, result)
                return
            }
            val manager = targetContext.getSystemService(NotificationManager::class.java)
            check(manager.areNotificationsEnabled()) { "Grant notification permission before running" }
            val prefs = Store.prefs
            val keys = listOf("update-notifications-enabled", "update-notification-version")
            val original = keys.associateWith { prefs.all[it] }
            try {
                prefs.edit().putBoolean(keys[0], true).remove(keys[1]).commit()
                UpdateNotifications.publish(targetContext, "0.6.0", "v0.7.0")
                val first = awaitNotification(manager)
                check(first.notification.extras.getString("android.title") == "LogIt 0.7.0 is available")
                check(first.notification.contentIntent != null) { "Alert must open the update review" }
                manager.cancel(6060)
                Thread.sleep(150)
                UpdateNotifications.publish(targetContext, "0.6.0", "v0.7.0")
                check(manager.activeNotifications.none { it.id == 6060 }) { "A dismissed version was delivered twice" }
                prefs.edit().putBoolean(keys[0], false).commit()
                UpdateNotifications.publish(targetContext, "0.6.0", "v0.8.0")
                check(manager.activeNotifications.none { it.id == 6060 }) { "Disabled alerts were delivered" }
                prefs.edit().putBoolean(keys[0], true).commit()
                UpdateNotifications.publish(targetContext, "0.6.0", "v0.8.0")
                awaitNotification(manager)
                UpdateNotifications.publish(targetContext, "0.8.0", "v0.8.0")
                Thread.sleep(150)
                check(manager.activeNotifications.none { it.id == 6060 }) { "Installed version left a stale alert" }
            } finally {
                manager.cancel(6060)
                val editor = prefs.edit()
                original.forEach { (key, value) ->
                    when (value) {
                        null -> editor.remove(key)
                        is Boolean -> editor.putBoolean(key, value)
                        is String -> editor.putString(key, value)
                    }
                }
                editor.commit()
            }
            result.putString("stream", "PASS: delivery, review action, deduplication, opt-out, newer release, installed-version cleanup\n")
            finish(Activity.RESULT_OK, result)
        } catch (failure: Throwable) {
            result.putString("stream", "FAIL: ${failure.message}\n${failure.stackTraceToString()}")
            finish(Activity.RESULT_CANCELED, result)
        }
    }

    private fun awaitNotification(manager: NotificationManager): android.service.notification.StatusBarNotification {
        repeat(20) {
            manager.activeNotifications.firstOrNull { it.id == 6060 }?.let { return it }
            Thread.sleep(50)
        }
        error("Android did not deliver the update alert")
    }
}
