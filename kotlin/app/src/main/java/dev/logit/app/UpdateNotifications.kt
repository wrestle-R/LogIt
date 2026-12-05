package dev.logit.app

import android.Manifest
import android.app.Activity
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.provider.Settings
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequest
import androidx.work.WorkManager
import androidx.work.Worker
import androidx.work.WorkerParameters
import java.util.concurrent.TimeUnit

internal fun shouldNotifyUpdate(installed: String, available: String, lastNotified: String): Boolean =
    newerRelease(available, installed) && (lastNotified.isBlank() || newerRelease(available, lastNotified))

object UpdateNotifications {
    const val permissionRequest = 94
    private const val work = "app-update-check"
    private const val channel = "app-updates"
    private const val notificationId = 6060
    private const val enabledKey = "update-notifications-enabled"
    private const val askedKey = "update-notifications-asked"
    private const val deliveredKey = "update-notification-version"
    fun enabled() = Store.prefs.getBoolean(enabledKey, true)

    fun schedule(context: Context) {
        val manager = WorkManager.getInstance(context)
        if (!enabled()) { manager.cancelUniqueWork(work); return }
        manager.enqueueUniquePeriodicWork(work, ExistingPeriodicWorkPolicy.KEEP,
            PeriodicWorkRequest.Builder(UpdateNotificationWorker::class.java, 12, TimeUnit.HOURS)
                .setInitialDelay(12, TimeUnit.HOURS)
                .setConstraints(Constraints.Builder().setRequiredNetworkType(NetworkType.CONNECTED).build()).build())
    }

    fun offer(activity: Activity) {
        if (activity.isFinishing || !enabled() || Store.prefs.getBoolean(askedKey, false)) return
        Store.prefs.edit().putBoolean(askedKey, true).apply()
        if (Build.VERSION.SDK_INT < 33 || activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) == PackageManager.PERMISSION_GRANTED) return
        PrettyDialog.Builder(activity).setTitle("Hear about new updates?")
            .setMessage("LogIt can notify you when a newer version is ready. Updates are checked periodically while you're online.")
            .setNegativeButton("Not now", null)
            .setPositiveButton("Enable alerts") { _, _ -> activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), permissionRequest) }.show()
    }

    fun settings(activity: Activity) {
        val manager = activity.getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(NotificationChannel(channel, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
        val blocked = !manager.areNotificationsEnabled() || manager.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE
        val dialog = PrettyDialog.Builder(activity).setTitle("Update notifications")
            .setMessage(if (enabled() && blocked) "Alerts are enabled in LogIt, but Android is blocking them. Allow notifications in Android settings." else if (enabled()) "Alerts are on. LogIt checks online for newer releases about every 12 hours. Android may delay background checks." else "Alerts are off. You can still check for updates inside LogIt.")
            .setNegativeButton("Close", null)
        if (enabled() && blocked) dialog.setPositiveButton("Android settings") { _, _ ->
            activity.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName))
        } else dialog.setPositiveButton(if (enabled()) "Turn off" else "Turn on") { _, _ ->
            val next = !enabled()
            Store.prefs.edit().putBoolean(enabledKey, next).apply()
            if (!next) manager.cancel(notificationId)
            schedule(activity)
            if (next && Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED)
                activity.requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), permissionRequest)
            else if (next) AppUpdates.refresh(activity) { }
        }
        dialog.show()
    }

    fun permissionResult(activity: Activity, granted: Boolean) {
        Store.prefs.edit().putBoolean(enabledKey, granted).putBoolean(askedKey, true).apply()
        schedule(activity)
        if (granted) AppUpdates.refresh(activity) { }
    }

    @Synchronized fun publish(context: Context, installed: String, available: String?) {
        val manager = context.getSystemService(NotificationManager::class.java)
        if (available == null || !newerRelease(available, installed)) { manager.cancel(notificationId); return }
        if (!enabled() || !manager.areNotificationsEnabled()) return
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) return
        if (!shouldNotifyUpdate(installed, available, Store.prefs.getString(deliveredKey, "").orEmpty())) return
        manager.createNotificationChannel(NotificationChannel(channel, "App updates", NotificationManager.IMPORTANCE_DEFAULT))
        if (manager.getNotificationChannel(channel)?.importance == NotificationManager.IMPORTANCE_NONE) return
        val intent = Intent(context, MainActivity::class.java)
            .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP)
            .putExtra("reviewUpdate", true)
        val open = PendingIntent.getActivity(context, notificationId, intent, PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE)
        try {
            manager.notify(notificationId, Notification.Builder(context, channel).setSmallIcon(R.drawable.ic_logit_mark)
                .setContentTitle("LogIt ${available.removePrefix("v")} is available")
                .setContentText("Tap to review the update.").setContentIntent(open).setAutoCancel(true).setOnlyAlertOnce(true).build())
            Store.prefs.edit().putString(deliveredKey, available).commit()
        } catch (_: SecurityException) { /* Permission can be revoked between the check and delivery. */ }
    }
}

class UpdateNotificationWorker(context: Context, params: WorkerParameters) : Worker(context, params) {
    override fun doWork(): Result {
        if (!UpdateNotifications.enabled() || !applicationContext.getSystemService(NotificationManager::class.java).areNotificationsEnabled()) return Result.success()
        return if (AppUpdates.checkForNotification(applicationContext)) Result.success() else Result.retry()
    }
}
