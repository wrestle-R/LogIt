package dev.logit.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.health.connect.HealthConnectManager
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.text.format.DateUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.WindowInsets
import android.view.WindowInsetsController
import android.widget.EditText
import android.widget.BaseAdapter
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ListView
import android.widget.ScrollView
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.core.widget.doAfterTextChanged
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import kotlinx.coroutines.Job
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

class PhoneTrackingActivity : ComponentActivity() {
    private val screen get() = intent.getStringExtra("trackingScreen") ?: "apps"
    private var selectedDay: LocalDate? = null
    private var scroll: ScrollView? = null
    private val timeLabel = DateTimeFormatter.ofPattern("h:mm a")
    private val healthScope = MainScope()
    private val healthAccess get() = HealthTracking.grantedPermissions
    private var healthResult: HealthCheck? = null
    private var checkingHealth = false
    private var healthJob: Job? = null
    private var healthPoll: Job? = null
    private val refreshPage: () -> Unit = { runOnUiThread { if (!isDestroyed && !isFinishing) render() } }
    private val healthPermission = registerForActivityResult(PermissionController.createRequestPermissionResultContract()) {
        refreshHealth(force = true, announce = false)
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        val widgetOwner = intent.getStringExtra("widgetOwner")
        if (widgetOwner == null || Store.trackingOwner() == widgetOwner) {
            selectedDay = (state?.getString("day") ?: intent.getStringExtra("sleepDay"))?.let(LocalDate::parse)
        }
    }

    override fun onSaveInstanceState(state: Bundle) {
        state.putString("day", selectedDay?.toString())
        super.onSaveInstanceState(state)
    }

    override fun onResume() {
        super.onResume()
        PhoneTracking.updated = refreshPage
        Store.observers.add(refreshPage)
        PhoneTracking.schedule()
        healthScope.launch(Dispatchers.IO) { PhoneTracking.run(applicationContext, onReturn = true) }
        PhoneTracking.syncSleep()
        render()
        val account = Store.trackingOwner()
        val target = intent.getStringExtra("activityId")
        if (account != null) {
            intent.getStringExtra("editLimit")?.let { id ->
                intent.removeExtra("editLimit")
                PhoneTracking.limits(account).find { it.id == id && it.activityId == target }?.let {
                    limitEditor(account, it, it.id == ScreenLimit.totalId)
                }
            }
            if (intent.getBooleanExtra("editRule", false)) {
                intent.removeExtra("editRule")
                PhoneTracking.appRules(account).singleOrNull { it.activityId == target }?.let {
                    appRuleEditor(account, it, target)
                }
            }
        }
        intent.getBooleanExtra("editSleepGoal", false).takeIf { it }?.let {
            intent.removeExtra("editSleepGoal")
            val owner = Store.trackingOwner()
            if (owner != null) PhoneTracking.sleep(owner)?.let { sleepSetup(owner, it) }
        }
        if (screen == "sleep" && intent.getStringExtra("activityName") != null) {
            val owner = Store.trackingOwner()
            if (owner != null && PhoneTracking.sleep(owner) == null) sleepSetup(owner, null)
            intent.removeExtra("activityName")
        }
        if (screen != "health" && screen != "sleep") {
            healthPoll = healthScope.launch {
                while (isActive) {
                    delay(60_000L)
                    withContext(Dispatchers.IO) { PhoneTracking.run(applicationContext) }
                }
            }
        }
        if (screen == "health" || screen == "sleep") {
            if (checksHealth()) refreshHealth(force = true, announce = false)
            healthPoll = healthScope.launch {
                while (isActive) {
                    delay(HealthTracking.foregroundIntervalMs)
                    if (checksHealth()) refreshHealth()
                }
            }
        }
        val metric = intent.getStringExtra("editHealthGoal")
        if (metric != null) {
            intent.removeExtra("editHealthGoal")
            val owner = Store.trackingOwner()
            val goal = HealthMetric.entries.firstOrNull { it.name == metric && it != HealthMetric.Sleep }
            if (owner != null && goal != null) {
                val rule = HealthTracking.rule(owner, goal)
                if (rule?.activityId == intent.getStringExtra("activityId")) healthRuleEditor(owner, goal, rule)
            }
        }
    }

    override fun onPause() {
        PhoneTracking.updated = null
        Store.observers.remove(refreshPage)
        healthPoll?.cancel()
        healthJob?.cancel()
        healthJob = null
        checkingHealth = false
        super.onPause()
    }

    override fun onDestroy() {
        healthScope.cancel()
        super.onDestroy()
    }

    private fun render() {
        val y = scroll?.scrollY ?: 0
        val root = column().apply {
            background = null
            setPadding(dp(16), dp(8), dp(16), dp(20))
        }
        val container = ScrollView(this).apply {
            background = Theme.dashboardBackground()
            isFillViewport = true
            addView(root)
        }
        scroll = container
        setContentView(container)
        container.post { container.scrollTo(0, y) }
        container.setOnApplyWindowInsetsListener { view, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars())
                view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
            } else {
                @Suppress("DEPRECATION")
                view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            }
            insets
        }
        window.statusBarColor = Theme.bg
        window.navigationBarColor = Theme.bg
        if (Build.VERSION.SDK_INT >= 30) {
            val flags = WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.decorView.windowInsetsController?.setSystemBarsAppearance(if (Theme.light()) flags else 0, flags)
        }
        val title = when (screen) {
            "diagnostics" -> "Sync & diagnostics"
            "tracking", "limits", "apps" -> "Automations"
            "sleep" -> "Sleep"
            "health" -> "Health Connect"
            else -> "App automations"
        }
        root.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(quietAction("‹") { finish() }.apply {
                textSize = 22f
                setTextColor(Theme.text)
                gravity = Gravity.CENTER
                setPadding(0, 0, 0, 0)
                background = Theme.bordered(Theme.card, Theme.controlBorder, dp(12).toFloat(), dp(1))
                contentDescription = "Back"
            }, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginEnd = dp(12) })
            addView(label(title, 22f).apply { typeface = Theme.semibold },
                LinearLayout.LayoutParams(0, -2, 1f))
            if (screen == "sleep") {
                val owner = Store.trackingOwner()
                val settings = owner?.let(PhoneTracking::sleep)
                if (owner != null && settings != null) {
                    addView(quietAction("Settings") { sleepSettings(owner, settings) }.apply {
                        minimumHeight = dp(44)
                        setTextColor(Theme.text)
                        background = Theme.bordered(Theme.card, Theme.controlBorder, dp(10).toFloat(), dp(1))
                        setPadding(dp(12), 0, dp(12), 0)
                        contentDescription = "Sleep settings"
                    }, LinearLayout.LayoutParams(-2, -2))
                }
            }
        })

        val owner = Store.trackingOwner()
        if (owner == null) {
            root.addView(label("Sign in to manage tracking.", 14f, Theme.muted))
            return
        }
        when (screen) {
            "diagnostics" -> {
                showDiagnostics(root, owner)
                return
            }
            "sleep" -> {
                showSleep(root, owner)
                Introduction.show(this, screen, root.getChildAt(1))
                return
            }
            "health" -> {
                showHealth(root, owner)
                Introduction.show(this, screen, root.getChildAt(1))
                return
            }
            else -> {
                showTracking(root, owner)
                val needsSetup = !AndroidUsage.allowed(this) || !PhoneTracking.automaticEnabled(owner)
                if (needsSetup) root.addCard(permissionCard(owner))
                if (screen == "apps") showAppRules(root, owner)
                showLimits(root, owner)
                if (screen != "apps") showAppRules(root, owner)
                if (!needsSetup) root.addCard(permissionCard(owner))
            }
        }
        Introduction.show(this, screen, root.getChildAt(1))
    }

    @Deprecated("Handled by Android for normal navigation")
    override fun onBackPressed() {
        if (!Introduction.dismiss(this, screen)) super.onBackPressed()
    }

    private fun checksHealth(): Boolean =
        screen == "health" || Store.trackingOwner()?.let { HealthTracking.rule(it, HealthMetric.Sleep) } != null

    private fun refreshHealth(force: Boolean = false, announce: Boolean = force) {
        val owner = Store.trackingOwner() ?: return
        if (healthJob?.isActive == true) return
        checkingHealth = true
        if (force || healthAccess == null) render()
        healthJob = healthScope.launch {
            val result = HealthTracking.check(applicationContext, owner, force)
            checkingHealth = false
            if (Store.trackingOwner() != owner) return@launch
            healthResult = result
            render()
            if (announce) toast(when (result) {
                HealthCheck.CHECKED -> "Health data checked."
                HealthCheck.NEEDS_ACCESS -> "Allow access to check health data."
                HealthCheck.NO_RULES -> "Set up a health rule first."
                HealthCheck.UNAVAILABLE -> "Health Connect is unavailable."
                HealthCheck.FAILED -> "Some health data couldn't be read. Try again."
            })
        }
    }

    private fun showHealth(root: LinearLayout, owner: String) {
        val status = HealthTracking.status(this)
        if (status != HealthConnectClient.SDK_AVAILABLE) {
            val update = status == HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED
            root.addCard(card().apply {
                addView(label(if (update) "Install or update Health Connect to continue."
                    else "Health Connect is unavailable on this device.", 14f, Theme.muted))
                if (update && Build.VERSION.SDK_INT < 34) addAction("Open Google Play") {
                    startActivity(Intent(Intent.ACTION_VIEW, android.net.Uri.parse(
                        "https://play.google.com/store/apps/details?id=${HealthTracking.providerPackage}",
                    )))
                }
            })
            return
        }

        val habits = Store.habitsFor(owner).associateBy { it.id }
        val sleep = PhoneTracking.sleep(owner)?.takeIf { it.activityId in habits }
        val configured = HealthMetric.entries.associateWith { HealthTracking.rule(owner, it) }
        root.addCard(card().apply {
            HealthMetric.entries.forEachIndexed { index, metric ->
                if (index > 0) addView(themedDivider(), LinearLayout.LayoutParams(-1, dp(1)))
                val rule = configured[metric]
                val habit = habits[rule?.activityId]
                val allowed = metric.permission in healthAccess.orEmpty()
                val state = when {
                    rule == null -> "Not set up"
                    habit == null -> "Activity unavailable"
                    checkingHealth && healthAccess == null -> "Checking access…"
                    healthAccess == null -> "Couldn’t check access"
                    !allowed -> "Access needed"
                    else -> "On"
                }
                val target = when {
                    rule == null -> null
                    metric == HealthMetric.Sleep -> sleep?.goalLabel
                    else -> HealthGoal(metric, rule.target, null).targetLabel
                }
                val amount = HealthTracking.todayValue(owner, metric).takeIf { allowed }
                val details = listOfNotNull(habit?.name, target.takeIf { amount == null }).joinToString(" · ")
                addView(LinearLayout(this@PhoneTrackingActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    val summary = column().apply {
                        background = null
                        setPadding(0, dp(8), dp(8), dp(8))
                        addView(title(metric.title))
                        addView(label(state, 14f, if (state == "Access needed") Theme.destructive else Theme.muted))
                        if (details.isNotEmpty()) addView(label(details, 14f, Theme.muted))
                        if (allowed && (amount != null || !checkingHealth) && rule != null && metric != HealthMetric.Sleep) {
                            val summary = if (amount != null) HealthGoal(metric, rule.target, amount).progressLabel
                                else if (metric == HealthMetric.Steps) "No step data today"
                                else "No ${if (metric == HealthMetric.Walking) "walk" else "run"} recorded today"
                            addView(label(summary, 14f, Theme.text))
                        }
                        if (state == "Access needed") {
                            addView(action("Allow access") { requestHealthAccess(metric) }.apply {
                                contentDescription = "Allow ${metric.title.lowercase(java.util.Locale.ROOT)} access"
                                minimumHeight = dp(48)
                            }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6) })
                        }
                    }
                    addView(summary, LinearLayout.LayoutParams(0, -2, 1f))
                    addView(action(if (rule == null) "Set up" else "Edit") {
                        if (metric == HealthMetric.Sleep) healthSleepEditor(owner, sleep, rule)
                        else healthRuleEditor(owner, metric, rule)
                    }.apply {
                        contentDescription = if (rule == null) "Set up ${metric.title}" else "Edit ${metric.title}"
                        minimumHeight = dp(48)
                    })
                }, LinearLayout.LayoutParams(-1, -2))
            }
        })
        if (!checkingHealth && healthResult == HealthCheck.FAILED) {
            root.addView(label("Some health data couldn’t be synced. Check again.", 13f, Theme.muted))
        }
        HealthTracking.lastCheckedAt(owner)?.let { checkedAt ->
            val date = DateUtils.formatDateTime(this, checkedAt,
                DateUtils.FORMAT_SHOW_DATE or DateUtils.FORMAT_SHOW_TIME or DateUtils.FORMAT_ABBREV_MONTH)
            root.addView(label("Last checked $date", 13f, Theme.muted))
        }
        root.addAction("Manage health access") { openHealthAccess() }
        if (healthAccess != null && configured.any { (metric, rule) ->
                rule != null && rule.activityId in habits && metric.permission in healthAccess.orEmpty()
            } && HealthTracking.supportsBackground(this)) {
            if (HealthTracking.backgroundPermission in healthAccess.orEmpty()) {
                root.addView(label("Background sync is on", 13f, Theme.muted))
            } else root.addAction("Allow background sync") {
                requestHealthPermission(HealthTracking.backgroundPermission)
            }
        }
        if (healthAccess == null || configured.any { (metric, rule) -> rule != null &&
                rule.activityId in habits && metric.permission in healthAccess.orEmpty() }) {
            val caption = when {
                checkingHealth -> "Syncing…"
                healthAccess == null -> "Retry access check"
                else -> "Sync health data"
            }
            root.addView(action(caption) { refreshHealth(force = true) }.apply {
                isEnabled = !checkingHealth
                if (!isEnabled) setTextColor(Theme.muted)
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
        }
        root.addView(label("LogIt reads health records on this phone and syncs activity logs and sleep summaries to your account.", 13f, Theme.muted),
            LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
    }

    private fun addHealthPermission(form: LinearLayout, metric: HealthMetric) {
        if (metric.permission in healthAccess.orEmpty()) return
        form.addAction("Allow ${metric.title.lowercase(java.util.Locale.ROOT)} access") {
            requestHealthAccess(metric)
        }
    }

    private fun requestHealthAccess(metric: HealthMetric) {
        requestHealthPermission(metric.permission)
    }

    private fun requestHealthPermission(permission: String) {
        runCatching { healthPermission.launch(setOf(permission)) }
            .onFailure { toast("Couldn’t open health permissions.") }
    }

    private fun healthSleepEditor(owner: String, sleep: SleepTracking?, rule: HealthRule?) {
        val form = form()
        val habit = Store.habitsFor(owner).find { it.id == sleep?.activityId }
        form.addView(label(habit?.let { "Import up to seven recent nights into ${it.name}." }
            ?: "Set up a Sleep activity before importing sleep records.", 15f, Theme.muted))
        if (rule != null) addHealthPermission(form, HealthMetric.Sleep)
        showForm("Sleep import", form, when {
            habit == null -> "Set up Sleep"
            rule == null -> "Turn on import"
            else -> "Done"
        }, rule?.let {
            { HealthTracking.saveRule(owner, HealthMetric.Sleep, null); render() }
        }, removeLabel = "Turn off import") { dialog ->
            dialog.dismiss()
            if (habit == null) sleepSetup(owner, null)
            else if (rule == null) enableSleepImport(owner, habit.id)
        }
    }

    private fun enableSleepImport(owner: String, habitId: String) {
        HealthTracking.saveRule(owner, HealthMetric.Sleep, HealthRule(habitId, 0, LocalDate.parse(Dates.today())))
        render()
        syncOrRequestHealthAccess(HealthMetric.Sleep)
    }

    private fun syncOrRequestHealthAccess(metric: HealthMetric) {
        if (metric.permission in healthAccess.orEmpty()) {
            // A check already in progress may be using the rule before this edit.
            healthJob?.cancel()
            healthJob = null
            refreshHealth(force = true, announce = false)
        } else if (HealthTracking.status(this) == HealthConnectClient.SDK_AVAILABLE) requestHealthAccess(metric)
    }

    private fun openHealthAccess() {
        if (Build.VERSION.SDK_INT >= 34) {
            val permissions = Intent(HealthConnectManager.ACTION_MANAGE_HEALTH_PERMISSIONS)
                .putExtra(Intent.EXTRA_PACKAGE_NAME, packageName)
            if (runCatching { startActivity(permissions) }.isSuccess) return
        }
        runCatching { startActivity(Intent(HealthConnectClient.ACTION_HEALTH_CONNECT_SETTINGS)) }
            .onFailure { toast("Couldn't open Health Connect settings.") }
    }

    private fun healthRuleEditor(owner: String, metric: HealthMetric, existing: HealthRule?) {
        val form = form()
        val named = Store.habitsFor(owner).firstOrNull { it.name.equals(intent.getStringExtra("activityName"), ignoreCase = true) }
        val activity = activityChoice(form, owner, existing?.activityId ?: intent.getStringExtra("activityId") ?: named?.id,
            optional = false)
        val target = form.field(when (metric) {
            HealthMetric.Steps -> "Steps per day"
            HealthMetric.Walking -> "Minutes per walk"
            else -> "Minutes per run"
        },
            (existing?.target ?: metric.defaultTarget).toString(), number = true, maxLength = 6)
        val error = form.error()
        addHealthPermission(form, metric)
        showForm("${metric.title} goal", form, "Save goal", existing?.let {
            { HealthTracking.saveRule(owner, metric, null); render() }
        }) { dialog ->
            val habit = activity()
            val count = target.text.toString().toIntOrNull()
            if (habit == null || count == null || count !in 1..metric.maxTarget) {
                error.text = "Choose an activity and enter a target from 1 to ${metric.maxTarget}."
                return@showForm
            }
            val since = if (existing?.activityId == habit.id && existing.target == count) existing.since
                else LocalDate.parse(Dates.today())
            HealthTracking.saveRule(owner, metric, HealthRule(habit.id, count, since))
            dialog.dismiss()
            render()
            syncOrRequestHealthAccess(metric)
        }
    }

    private fun card() = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(14), dp(12), dp(14), dp(12))
        background = Theme.bordered(Theme.card, Theme.cardBorder, dp(14).toFloat(), dp(1))
    }

    private fun LinearLayout.addCard(panel: View) {
        addView(panel, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
    }

    private fun title(text: String) = label(text, 16f).apply { typeface = Theme.semibold }

    private fun action(text: String, primary: Boolean = false, onClick: () -> Unit) =
        (if (primary) button(text, onClick) else quietAction(text, onClick)).apply {
            textSize = 14f
            minHeight = dp(44)
            minimumHeight = dp(44)
            setPadding(dp(10), dp(10), dp(10), dp(10))
            if (!primary) {
                setTextColor(Theme.text)
                background = Theme.bordered(Theme.bg, Theme.controlBorder, dp(8).toFloat(), dp(1))
            }
        }

    private fun LinearLayout.addAction(text: String, primary: Boolean = false, onClick: () -> Unit) =
        addView(action(text, primary, onClick), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

    private fun pickerButton(text: String, onClick: () -> Unit) = action(text, onClick = onClick).apply {
        gravity = Gravity.START or Gravity.CENTER_VERTICAL
        val chevron = getDrawable(R.drawable.ic_chevron_down)!!.mutate().apply { setTint(Theme.muted) }
        setCompoundDrawablesRelativeWithIntrinsicBounds(null, null, chevron, null)
        compoundDrawablePadding = dp(8)
    }

    private fun permissionCard(owner: String) = card().apply {
        val automatic = PhoneTracking.automaticEnabled(owner)
        val allowed = AndroidUsage.allowed(this@PhoneTrackingActivity)
        val active = automatic && allowed
        addView(title(if (active) "Automatic tracking is on" else "Automatic tracking"))
        addView(label(when {
            active -> "This phone measures usage locally."
            allowed -> "Tracking is paused. Turn it on to measure usage and log activities."
            else -> "Enable Usage Access on your primary phone to measure phone and app time."
        }, 13f, Theme.muted))
        if (active) {
            addAction("Pause automatic tracking") {
                PhoneTracking.setAutomatic(owner, false)
                render()
            }
        } else addAction(if (allowed) "Turn on automatic tracking" else "Open Usage Access settings") {
            PhoneTracking.setAutomatic(owner, true)
            if (allowed) render()
            else runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                .onFailure {
                    PhoneTracking.setAutomatic(owner, false)
                    toast("Usage Access settings are unavailable on this device.")
                }
        }
        if (active && PhoneTracking.limits(owner).isNotEmpty() &&
            Build.VERSION.SDK_INT >= 33 &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            addAction("Enable limit alerts") { requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), 410) }
        }
    }

    private fun showDiagnostics(root: LinearLayout, owner: String) {
        fun stamp(at: Long) = if (at == 0L) "No successful check yet" else
            java.text.DateFormat.getDateTimeInstance(java.text.DateFormat.MEDIUM, java.text.DateFormat.SHORT)
                .format(java.util.Date(at))
        root.addCard(card().apply {
            addView(title("Activity sync"))
            addView(label(Store.syncStatus, 14f))
            addView(label("Last server sync · ${stamp(Store.lastSync(owner))}", 14f, Theme.muted))
            addView(label("${OfflineLogQueue.pendingCount()} logs waiting to sync", 14f, Theme.muted))
            addAction("Retry sync") { Store.listen(); OfflineLogQueue.schedule(); PhoneTracking.syncSleep() }
        })
        root.addCard(card().apply {
            addView(title("On this phone"))
            val restricted = Build.VERSION.SDK_INT >= 28 &&
                getSystemService(android.app.ActivityManager::class.java).isBackgroundRestricted
            val power = getSystemService(android.os.PowerManager::class.java).isPowerSaveMode
            val notifications = getSystemService(android.app.NotificationManager::class.java).areNotificationsEnabled()
            for (line in listOf(
                "Usage access · " + if (AndroidUsage.allowed(this@PhoneTrackingActivity)) "Allowed" else "Missing",
                "Usage check · ${stamp(PhoneTracking.lastCheck(owner))}",
                "Health check · ${stamp(HealthTracking.lastCheckedAt(owner) ?: 0)}",
                "Health background access · " + when {
                    healthAccess == null -> "Open Health Connect to check"
                    HealthTracking.backgroundPermission in healthAccess.orEmpty() -> "Allowed"
                    else -> "Not granted"
                },
                "Background processing · " + when {
                    restricted -> "Restricted by Android"
                    power -> "Battery saver may delay checks"
                    else -> "No Android restriction detected"
                },
                "Notifications · " + if (notifications) "Allowed" else "Blocked",
            )) addView(label(line, 14f, Theme.muted))
            addAction("Health Connect") { openTracking("health") }
            addAction("Check usage now") {
                healthScope.launch {
                    withContext(Dispatchers.IO) { PhoneTracking.run(applicationContext, onReturn = true) }
                    render()
                }
            }
        })
        root.addCard(permissionCard(owner))
    }

    private fun showTracking(root: LinearLayout, owner: String) {
        val sleep = PhoneTracking.sleep(owner)
        val id = intent.getStringExtra("activityId")
        val total = PhoneTracking.limits(owner).firstOrNull { it.id == ScreenLimit.totalId }
        root.addCard(card().apply {
            addView(title("When should LogIt log an activity?"))
            addView(trackingRow("Open an app", "Once per day on first open") { appRuleEditor(owner, null, id, 0) })
            addView(trackingRow("Use an app for at least…", "Set a daily minimum") { appRuleEditor(owner, null, id) })
            if (AndroidUsage.screenEventsSupported) {
                addView(trackingRow("Stay under combined app usage", "One daily limit across selected apps") {
                    limitEditor(owner, null, false)
                })
                addView(trackingRow("Stay under total phone usage", "All screen time on this phone") {
                    limitEditor(owner, total, true)
                })
            } else addView(label("Full-day limits require Android 9 or later.", 14f, Theme.muted))
        })
        root.addCard(card().apply {
            addView(trackingRow("Sleep", sleep?.goalLabel ?: "Set a sleep goal and view your nights") {
                openTracking("sleep", id, intent.getStringExtra("activityName"))
            })
            addView(trackingRow("Health Connect", "Import steps, workouts, and sleep") {
                openTracking("health", id, intent.getStringExtra("activityName"))
            })
        })
    }

    private fun trackingRow(
        heading: String,
        detail: String,
        trailing: String = "›",
        trailingColor: Int = Theme.muted,
        action: () -> Unit,
    ) =
        LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            minimumHeight = dp(52)
            setPadding(0, dp(6), 0, dp(6))
            background = android.graphics.drawable.RippleDrawable(
                android.content.res.ColorStateList.valueOf(Theme.muted and 0x00ffffff or 0x22000000),
                null, Theme.shape(android.graphics.Color.WHITE, dp(8).toFloat()),
            )
            addView(form().apply {
                addView(label(heading, 14f).apply { typeface = Theme.semibold })
                addView(label(detail, 12f, Theme.muted))
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label(trailing, if (trailing == "›") 19f else 15f, trailingColor).apply {
                typeface = Theme.semibold
                setPadding(dp(8), 0, 0, 0)
                if (trailing == "›") importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
            isFocusable = true
            setOnClickListener { action() }
        }

    private fun showSleep(root: LinearLayout, owner: String) {
        val settings = PhoneTracking.sleep(owner)
        val habit = Store.habits.find { it.id == settings?.activityId }
        if (settings == null || habit == null) {
            root.addCard(card().apply {
                addView(title("Set a sleep goal"))
                addView(label("See how long you slept. LogIt completes your Sleep activity on nights that reach your minimum.", 14f, Theme.muted))
                addAction("Set up Sleep", true) { sleepSetup(owner, null) }
            })
            return
        }

        val today = LocalDate.parse(Dates.today())
        val importEnabled = HealthTracking.rule(owner, HealthMetric.Sleep)?.activityId == habit.id
        val canEstimate = settings.estimateFromPhone && PhoneTracking.automaticEnabled(owner) && AndroidUsage.allowed(this)
        val night = PhoneTracking.sleepSnapshot(owner, habit)
        val history = (0L..6L).map { offset ->
            val date = today.minusDays(offset)
            date to night(date.toString())
        }
        val day = selectedDay ?: today
        val record = night(day.toString())
        fun editNight(date: LocalDate) {
            editSleepNight(owner, habit.id, date) {
                selectedDay = date
                render()
            }
        }
        val dateLabel = DateTimeFormatter.ofPattern("EEE, d MMM")
        val accent = sleepGoalColor()
        val missingSleepAccess = healthAccess?.let { HealthMetric.Sleep.permission !in it } == true
        root.addCard(card().apply {
            addView(label(if (day == today) "Last night" else day.format(dateLabel), 14f, Theme.muted))
            if (record != null) {
                addView(label(formatUsageMinutes(record.minutes), 34f).apply { typeface = Theme.semibold })
                addView(SleepTimeline(context, record, accent), LinearLayout.LayoutParams(-1, dp(14)).apply {
                    topMargin = dp(6)
                    bottomMargin = dp(6)
                })
                val awake = ((record.wakeTime - record.bedtime - record.duration) / 60_000L).toInt()
                val range = "${formatTime(record.bedtime)} – ${formatTime(record.wakeTime)}"
                addView(label(range + if (awake > 0) " · ${formatUsageMinutes(awake)} awake" else "", 13f, Theme.muted))
                fun metric(name: String, minutes: Int, target: Int?) {
                    val value = formatUsageMinutes(minutes)
                    val status = if (target == null) value else "$value / ${formatUsageMinutes(target)}" +
                        if (minutes >= target) "  ✓" else ""
                    addView(LinearLayout(context).apply {
                        gravity = Gravity.CENTER_VERTICAL
                        addView(label(name, 14f), LinearLayout.LayoutParams(0, -2, 1f))
                        addView(label(status, 14f, if (target != null && minutes >= target) accent else Theme.text)
                            .apply { typeface = Theme.semibold })
                    })
                }
                metric("Total sleep", record.minutes, settings.goalMinutes)
                metric("Uninterrupted", record.uninterruptedMinutes, settings.uninterruptedGoal)
                val source = when {
                    record.edited -> "Manual entry"
                    record.healthConnect -> "Health Connect"
                    else -> "Phone estimate"
                }
                val status = when {
                    settings.met(record) -> if (settings.uninterruptedGoal != null) "Both goals met" else "Goal met"
                    settings.uninterruptedGoal != null && record.minutes >= settings.goalMinutes -> "Total goal met"
                    else -> "Saved to history"
                }
                addView(label("$source · $status", 13f, Theme.muted))
            } else {
                addView(label("No sleep recorded", 22f).apply { typeface = Theme.semibold })
                addView(label("Sleep goal · ${settings.goalLabel}", 13f, Theme.muted))
                val detail = when {
                    importEnabled && checkingHealth -> "Checking Health Connect…"
                    importEnabled && healthResult == HealthCheck.UNAVAILABLE -> "Health Connect is unavailable on this phone."
                    importEnabled && missingSleepAccess -> "Allow Sleep access in Health Connect."
                    importEnabled && healthResult == HealthCheck.FAILED -> "Couldn't check Health Connect. Try again."
                    canEstimate -> "Phone estimates appear after overnight inactivity and morning phone use."
                    settings.estimateFromPhone && !AndroidUsage.allowed(this@PhoneTrackingActivity) ->
                        "Phone estimates need Usage Access."
                    settings.estimateFromPhone -> "Phone estimates are paused."
                    importEnabled -> "Waiting for a completed sleep session from a connected app."
                    else -> "Enter your times below. You can connect a sleep source in Settings."
                }
                addView(label(detail, 13f, Theme.muted))
            }
            addAction(if (record == null) "Add sleep" else "Edit sleep", true) {
                editNight(day)
            }
            if (day != today) addAction("Last night") { selectedDay = today; render() }
            if (importEnabled && !checkingHealth && healthResult != HealthCheck.UNAVAILABLE) {
                when {
                    missingSleepAccess -> addAction("Allow sleep access") { requestHealthAccess(HealthMetric.Sleep) }
                    healthResult == HealthCheck.FAILED -> addAction("Sync sleep again") { refreshHealth(force = true) }
                }
            }
        })

        root.addCard(card().apply {
            addView(title("Recent nights"))
            val recorded = history.mapNotNull { (date, night) -> night?.let { date to it } }
            if (recorded.isEmpty()) {
                addView(label("Your nights will appear here as you add or import them.", 13f, Theme.muted))
            }
            recorded.forEachIndexed { index, (date, night) ->
                if (index > 0) addView(themedDivider(), LinearLayout.LayoutParams(-1, dp(1)))
                addView(trackingRow(date.format(dateLabel),
                    if (night.breaks.isEmpty()) "${formatTime(night.bedtime)} – ${formatTime(night.wakeTime)}"
                    else "${night.spans.size} stretches · ${formatUsageMinutes(night.uninterruptedMinutes)} longest",
                    trailing = formatUsageMinutes(night.minutes),
                    trailingColor = if (settings.met(night)) accent else Theme.text,
                ) { editNight(date) })
            }
            addAction("Choose another date") {
                showThemedDatePicker(day, today) { date ->
                    editNight(date)
                }
            }
        })
        root.addCard(trackingRow("Add Sleep widget", "See your sleep goal on the home screen") { pinWidget() })
    }

    private fun sleepSettings(owner: String, settings: SleepTracking) {
        val form = form()
        lateinit var dialog: PrettyDialog
        form.addView(trackingRow("Sleep goals", settings.goalLabel) {
            dialog.dismiss()
            sleepSetup(owner, settings)
        })
        val importRule = HealthTracking.rule(owner, HealthMetric.Sleep)?.takeIf { it.activityId == settings.activityId }
        val sources = listOfNotNull(
            "Health Connect".takeIf { importRule != null },
            "Phone estimates".takeIf { settings.estimateFromPhone },
        )
        form.addView(trackingRow("Sleep sources", sources.joinToString(" · ").ifEmpty { "Manual entry" }) {
            dialog.dismiss()
            sleepSources(owner, settings, importRule)
        })
        form.addView(trackingRow("Usual bedtime and wake time",
            "${settings.schedule.bedtime.format(timeLabel)} – ${settings.schedule.wakeTime.format(timeLabel)}") {
            dialog.dismiss()
            editSleepSchedule(owner, settings)
        })
        form.addView(themedDivider(), LinearLayout.LayoutParams(-1, dp(1)))
        form.addView(trackingRow("Stop Sleep tracking", "Turns off estimates and imports. Keeps your history.") {
            dialog.dismiss()
            PrettyDialog.Builder(this).setTitle("Stop Sleep tracking?")
                .setMessage("Your sleep history and activity completions will stay.")
                .setNegativeButton("Cancel", null).setPositiveButton("Stop tracking") { _, _ ->
                    PhoneTracking.saveSleep(owner, null)
                    render()
                }.show()
        })
        dialog = PrettyDialog.Builder(this).setTitle("Sleep settings").setView(form)
            .setPositiveButton("Done", null).create()
        dialog.show()
    }

    private fun sleepSources(owner: String, settings: SleepTracking, importRule: HealthRule?) {
        val form = form()
        lateinit var dialog: PrettyDialog
        form.addView(label("Manual entry is always available.", 13f, Theme.muted))
        form.addView(trackingRow("Health Connect", if (importRule == null) "Import from a watch or another app" else "Import enabled") {
            dialog.dismiss()
            if (HealthTracking.status(this) == HealthConnectClient.SDK_AVAILABLE) {
                healthSleepEditor(owner, settings, importRule)
            } else openTracking("health")
        })
        if (AndroidUsage.screenEventsSupported) {
            val canEstimate = AndroidUsage.allowed(this) && PhoneTracking.automaticEnabled(owner)
            val estimating = settings.estimateFromPhone && canEstimate
            val detail = if (estimating) "On · uses overnight phone inactivity" else "Off · estimates from overnight phone inactivity"
            form.addView(trackingRow("Phone sleep estimates", detail) {
                dialog.dismiss()
                setSleepEstimates(owner, settings, !estimating)
            })
        }
        dialog = PrettyDialog.Builder(this).setTitle("Sleep sources").setView(form)
            .setPositiveButton("Done", null).create()
        dialog.show()
    }

    private fun setSleepEstimates(owner: String, settings: SleepTracking, enabled: Boolean) {
        val recentStart = Dates.startOfDay(LocalDate.parse(Dates.today()).minusDays(1), Dates.zone).toEpochMilli()
        PhoneTracking.saveSleep(owner, settings.copy(
            estimateFromPhone = enabled,
            since = if (enabled && !settings.estimateFromPhone) recentStart else settings.since,
        ))
        if (enabled) {
            if (!PhoneTracking.automaticEnabled(owner)) PhoneTracking.setAutomatic(owner, true)
            if (!AndroidUsage.allowed(this)) {
                runCatching { startActivity(Intent(Settings.ACTION_USAGE_ACCESS_SETTINGS)) }
                    .onFailure { toast("Usage Access settings are unavailable on this device.") }
            }
        }
        render()
    }

    private fun editSleepSchedule(owner: String, settings: SleepTracking) {
        val form = form()
        val bed = form.field("Usual bedtime (24-hour)", settings.schedule.bedtime.format(sleepInputTime))
        val wake = form.field("Usual wake time (24-hour)", settings.schedule.wakeTime.format(sleepInputTime))
        form.addView(label("Used for phone estimates.", 13f, Theme.muted))
        val error = form.error()
        showForm("Usual sleep hours", form, "Save hours") { dialog ->
            val start = readSleepTime(bed)
            val end = readSleepTime(wake)
            if (start == null || end == null || overnightMinutes(start, end) !in 180..960) {
                error.text = "Enter a window between 3 and 16 hours using HH:mm."
                return@showForm
            }
            val schedule = SleepSchedule(start, end)
            if (schedule != settings.schedule) {
                PhoneTracking.saveSleep(owner, settings.copy(schedule = schedule, since = System.currentTimeMillis()))
            }
            dialog.dismiss()
            render()
        }
    }

    private fun sleepSetup(owner: String, settings: SleepTracking?) {
        val form = form()
        val linked = Store.habitsFor(owner).find { it.id == intent.getStringExtra("activityId") }
        val initialName = linked?.name ?: intent.getStringExtra("activityName").orEmpty().ifBlank { "Sleep" }
        val name = if (settings == null) form.field("Activity name", initialName, capitalize = true) else null
        val initialGoal = settings?.goalMinutes ?: SleepTracking.defaultGoalMinutes
        fun goalFields(title: String, initial: Int): Pair<LinearLayout, () -> Int?> {
            val group = form()
            group.addView(label(title, 14f).apply { typeface = Theme.semibold })
            val row = LinearLayout(this)
            group.addView(row)
            fun input(unit: String, value: Int): EditText {
                val column = form()
                row.addView(column, LinearLayout.LayoutParams(0, -2, 1f).apply {
                    if (row.childCount > 0) marginStart = dp(10)
                })
                return column.field(unit, value.toString(), number = true, maxLength = 2).apply {
                    contentDescription = "$title, $unit"
                    setSelectAllOnFocus(true)
                }
            }
            val h = input("Hours", initial / 60)
            val m = input("Minutes", initial % 60)
            form.addView(group, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
            return group to {
                val hours = h.text.toString().toIntOrNull()
                val minutes = m.text.toString().toIntOrNull()
                if (hours == null || minutes == null || minutes !in 0..59) null
                else (hours * 60 + minutes).takeIf { it in SleepTracking.goalRange }
            }
        }
        val (_, readTotal) = goalFields("Total sleep", initialGoal)
        val toggle = quietAction("") {}.apply { setTextColor(Theme.text) }
        form.addView(toggle, LinearLayout.LayoutParams(-1, dp(48)))
        val (second, readSecond) = goalFields("Longest uninterrupted stretch", settings?.uninterruptedGoal ?: initialGoal)
        val hint = label("", 13f, Theme.muted)
        form.addView(hint)
        fun showSecond(enabled: Boolean) {
            second.visibility = if (enabled) View.VISIBLE else View.GONE
            toggle.text = if (enabled) "Remove uninterrupted goal" else "+ Add uninterrupted goal"
            hint.text = if (enabled) "Meet both goals to log the night once. Awake time doesn’t count."
                else "All stretches count toward your total. Shorter nights stay in history."
        }
        showSecond(settings?.uninterruptedGoal != null)
        toggle.setOnClickListener { showSecond(second.visibility != View.VISIBLE) }
        val source = if (settings == null && HealthTracking.status(this) == HealthConnectClient.SDK_AVAILABLE) {
            form.addView(label("Sleep source", 13f, Theme.muted))
            ChoiceView(this, arrayOf("Manual entry", "Health Connect"), 0, pickerTitle = "Sleep source").also {
                form.addView(it, LinearLayout.LayoutParams(-1, dp(48)))
            }
        } else null
        val error = form.error()
        showForm(if (settings == null) "Set up Sleep" else "Sleep goals", form,
            if (settings == null) "Set up Sleep" else "Save goals") { dialog ->
            val title = name?.text?.toString()?.trim().orEmpty()
            val goal = readTotal()
            val uninterrupted = if (second.visibility == View.VISIBLE) readSecond() else null
            if (name != null && title.isBlank()) {
                error.text = "Enter an activity name."
                return@showForm
            }
            if (goal == null || (second.visibility == View.VISIBLE && uninterrupted == null)) {
                error.text = "Enter a goal between 1 and 16 hours. Minutes must be between 0 and 59."
                return@showForm
            }
            val save: (String) -> Unit = { id ->
                PhoneTracking.saveSleep(owner, settings?.copy(goalMinutes = goal, uninterruptedGoal = uninterrupted) ?:
                    SleepTracking(id, SleepSchedule(), System.currentTimeMillis(), goal, estimateFromPhone = false, uninterruptedGoal = uninterrupted))
                dialog.dismiss()
                render()
                if (source?.selectedItemPosition == 1) enableSleepImport(owner, id)
            }
            val current = settings?.activityId ?: Store.habitsFor(owner)
                .firstOrNull { it.name.equals(title, ignoreCase = true) }?.id
            if (current != null) save(current)
            else {
                dialog.getButton(-1).isEnabled = false
                Store.addActivity(title) { id, problem ->
                    if (id != null && Store.trackingOwner() == owner) save(id)
                    else {
                        dialog.getButton(-1).isEnabled = true
                        error.text = problem ?: "Could not create the Sleep activity."
                    }
                }
            }
        }
    }

    private fun pinWidget() {
        startActivity(Intent(this, WidgetConfigActivity::class.java).putExtra("pinKind", "sleep"))
    }

    private fun showAppRules(root: LinearLayout, owner: String) {
        val rules = PhoneTracking.appRules(owner)
        val habits = Store.habits.associateBy { it.id }
        for (rule in rules) {
            val habit = habits[rule.activityId]
            root.addCard(card().apply {
                addView(title(habit?.name ?: "Activity unavailable"))
                addView(label("${rule.app.label} · ${rule.triggerLabel}", 14f, Theme.muted))
                addAction("Edit rule") { appRuleEditor(owner, rule, null) }
            })
        }
    }

    private fun appRuleEditor(owner: String, rule: AppLogRule?, preselected: String?, initialMinutes: Int = 5) {
        val form = form()
        val target = activityChoice(form, owner, rule?.activityId ?: preselected, optional = false)
        var selectedApp = rule?.app
        form.addView(label("App to track", 13f, Theme.muted))
        lateinit var appButton: android.widget.Button
        appButton = pickerButton(selectedApp?.label ?: "Choose an app") {
            pickApps(selectedApp?.let(::listOf).orEmpty(), multi = false) {
                selectedApp = it.firstOrNull()
                appButton.text = selectedApp?.label ?: "Choose an app"
            }
        }
        form.addView(appButton, LinearLayout.LayoutParams(-1, -2))
        val presetMinutes = listOf(0, 1, 5, 10, 15, 30, 60)
        val currentMinutes = rule?.minutes ?: initialMinutes
        form.addView(label("Log when", 13f, Theme.muted))
        val trigger = ChoiceView(this, (presetMinutes.map { minutes ->
            when (minutes) {
                0 -> "Opened"
                60 -> "1 hour"
                else -> "$minutes min"
            }
        } + "Custom duration").toTypedArray(), presetMinutes.indexOf(currentMinutes).takeIf { it >= 0 } ?: presetMinutes.size, pickerTitle = "When to log")
        form.addView(trigger, LinearLayout.LayoutParams(-1, dp(48)))
        val custom = form().apply { visibility = if (currentMinutes in presetMinutes) View.GONE else View.VISIBLE }
        val minimum = durationFields(custom, currentMinutes.coerceAtLeast(1))
        form.addView(custom)
        val triggerHelp = label("", 13f, Theme.muted).apply { setPadding(0, dp(6), 0, 0) }
        form.addView(triggerHelp)
        fun describeTrigger() {
            val minutes = presetMinutes.getOrNull(trigger.selectedItemPosition)
            custom.visibility = if (minutes == null) View.VISIBLE else View.GONE
            triggerHelp.text = when (minutes) {
                null -> "Log once per day when total app use reaches the time you enter."
                0 -> "Log the first time you open this app each day."
                else -> "Log once per day after using this app for $minutes ${if (minutes == 1) "minute" else "minutes"} in total."
            }
        }
        trigger.onChange = ::describeTrigger
        describeTrigger()
        val error = form.error()
        showForm("App rule", form, "Save rule", rule?.let {
            { PhoneTracking.saveAppRules(owner, PhoneTracking.appRules(owner).filterNot { current -> current == rule }); render() }
        }) { dialog ->
            val app = selectedApp
            val count = presetMinutes.getOrNull(trigger.selectedItemPosition) ?: minimum()
            val activity = target()?.id
            if (activity == null) { error.text = "Choose or create an activity."; return@showForm }
            if (app == null) { error.text = "Choose an app to track."; return@showForm }
            if (count == null || count !in 0..1440 || (count == 0 && trigger.selectedItemPosition != 0)) {
                error.text = "Use 1 minute to 24 hours. Minutes must be below 60."
                return@showForm
            }
            val next = AppLogRule(activity, app, count, System.currentTimeMillis())
            val others = PhoneTracking.appRules(owner).filterNot { it == rule || it.activityId == activity && it.app.id == app.id }
            PhoneTracking.saveAppRules(owner, others + next)
            dialog.dismiss()
            render()
        }
    }

    private fun showLimits(root: LinearLayout, owner: String) {
        val limits = PhoneTracking.limits(owner)
        val activities = Store.habitsFor(owner).associateBy { it.id }
        for (limit in limits) {
            val linked = activities[limit.activityId]
            val state = limit.progress(owner)
            root.addCard(card().apply {
                addView(title(limit.name))
                if (limit.apps.isNotEmpty()) showSelectedApps(this, limit.apps)
                addView(label(linked?.let { "Logs ${it.name}" } ?: "Tracking only", 14f, Theme.muted))
                addView(label(state.detail, 14f, Theme.text))
                state.used?.let { used ->
                    addView(android.widget.ProgressBar(this@PhoneTrackingActivity, null,
                        android.R.attr.progressBarStyleHorizontal).apply {
                        max = limit.minutes
                        progress = used.coerceAtMost(max)
                        progressTintList = android.content.res.ColorStateList.valueOf(
                            if (used >= max) Theme.destructive else Theme.text)
                        contentDescription = state.detail
                    }, LinearLayout.LayoutParams(-1, dp(10)))
                }
                state.yesterday?.let { addView(label(it, 13f, Theme.muted)) }
                addAction(if (linked == null) "Edit or link activity" else "Edit limit") {
                    limitEditor(owner, limit, total = limit.id == ScreenLimit.totalId)
                }
            })
        }
        if (limits.isNotEmpty()) root.addView(label("Daily limits reset at midnight on this phone.", 12f, Theme.muted))
    }

    private fun showSelectedApps(parent: LinearLayout, ids: Set<String>) {
        if (ids.isEmpty()) return
        val rows = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        parent.addView(rows)
        healthScope.launch {
            val selected = withContext(Dispatchers.IO) {
                val catalog = runCatching { AndroidUsage.launchableApps(applicationContext) }.getOrDefault(emptyList()).associateBy { it.id }
                ids.map { id ->
                    val app = catalog[id]
                    (app?.label ?: "$id (unavailable)") to app?.let { AndroidUsage.loadIcon(applicationContext, it) }
                }
            }
            for ((name, icon) in selected) rows.addView(label(name, 14f, Theme.muted).apply {
                compoundDrawablePadding = dp(8)
                val drawable = icon?.newDrawable(resources)?.apply { setBounds(0, 0, dp(22), dp(22)) }
                setCompoundDrawablesRelative(drawable, null, null, null)
            })
        }
    }

    private fun durationFields(form: TrackingForm, initial: Int): () -> Int? {
        val fields = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        val left = TrackingForm(this)
        val right = TrackingForm(this)
        val hours = left.field("Hours", (initial / 60).toString(), number = true, maxLength = 2)
        val minutes = right.field("Minutes", (initial % 60).toString(), number = true, maxLength = 2)
        fields.addView(left, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(8) })
        fields.addView(right, LinearLayout.LayoutParams(0, -2, 1f))
        form.addView(fields)
        return { durationMinutes(hours.text.toString(), minutes.text.toString()) }
    }

    private fun limitEditor(owner: String, existing: ScreenLimit?, total: Boolean) {
        val form = form()
        val name = if (total) null else form.field("Group name", existing?.name ?: intent.getStringExtra("activityName").orEmpty())
        val nameError = name?.let { form.error() }
        val available = AndroidUsage.cachedApps().orEmpty().associateBy { it.id }
        var apps = existing?.apps.orEmpty().map { available[it] ?: UsageApp(it, "Unavailable app") }
        var appsError: android.widget.TextView? = null
        if (!total) {
            form.addView(label("Apps in group", 13f, Theme.muted))
            val preview = LinearLayout(this)
            fun refreshSelection() {
                preview.removeAllViews()
                showSelectedApps(preview, apps.mapTo(linkedSetOf()) { it.id })
            }
            lateinit var choose: android.widget.Button
            choose = pickerButton(if (apps.isEmpty()) "Choose apps" else "${apps.size} apps selected") {
                pickApps(apps, multi = true) {
                    apps = it
                    refreshSelection()
                    choose.text = if (it.isEmpty()) "Choose apps" else "${it.size} apps selected"
                    if (it.isNotEmpty()) appsError?.text = ""
                }
            }
            form.addView(choose, LinearLayout.LayoutParams(-1, -2))
            form.addView(preview)
            refreshSelection()
            appsError = form.error()
        }
        form.addView(label("Daily limit", 15f))
        val maximum = durationFields(form, existing?.minutes ?: if (total) 360 else 180)
        val minutesError = form.error()
        name?.doAfterTextChanged { nameError?.text = "" }
        val initial = if (existing == null) intent.getStringExtra("activityId") else existing.activityId
        val target = activityChoice(form, owner, initial, optional = true, matchingName = name)
        form.addView(label("Only time strictly under the limit counts. New or changed rules start with the next full day. LogIt checks after midnight. Without a link, you only get usage and alerts.", 13f, Theme.muted))
        val enabled = android.widget.CheckBox(this).apply {
            text = "Limit enabled"
            textSize = 15f
            setTextColor(Theme.text)
            buttonTintList = android.content.res.ColorStateList.valueOf(Theme.text)
            minimumHeight = dp(48)
            isChecked = existing?.enabled ?: true
        }
        form.addView(enabled)
        showForm(if (total) "Total phone limit" else "App group limit", form, "Save limit", existing?.let {
            {
                PrettyDialog.Builder(this).setTitle("Delete ${existing.name}?")
                    .setMessage("This removes the limit. The linked activity and its log history stay in LogIt.")
                    .setNegativeButton("Cancel", null).setPositiveButton("Delete limit") { _, _ ->
                        PhoneTracking.saveLimits(owner, PhoneTracking.limits(owner).filterNot { it.id == existing.id })
                        render()
                    }.show()
            }
        }, removeLabel = "Delete limit") { dialog ->
            val count = maximum()
            val title = if (total) "Total phone use" else name?.text.toString().trim()
            val missingApps = !total && apps.isEmpty()
            val validMinutes = count != null && count in 1..1440
            nameError?.text = if (title.isBlank()) "Give this group a name." else ""
            appsError?.text = if (missingApps) "Choose at least one app." else ""
            minutesError.text = if (validMinutes) "" else "Use 1 minute to 24 hours. Minutes must be below 60."
            if (title.isBlank() || missingApps || count == null || !validMinutes) return@showForm
            val id = existing?.id ?: if (total) ScreenLimit.totalId else ScreenLimit.newId()
            if (Store.trackingOwner() != owner) return@showForm
            val previous = PhoneTracking.limits(owner)
            val current = previous.find { it.id == id }
            if (existing != current) {
                minutesError.text = "This limit changed. Close this editor and open it again."
                return@showForm
            }
            val next = ScreenLimit(id, title, apps.mapTo(mutableSetOf()) { it.id }, count, target()?.id,
                existing?.since ?: System.currentTimeMillis(), enabled.isChecked)
            val saved = if (next != existing?.copy(name = next.name)) next.copy(since = System.currentTimeMillis()) else next
            PhoneTracking.saveLimits(owner, if (existing == null) previous + saved
                else previous.map { if (it.id == id) saved else it })
            dialog.dismiss()
            render()
        }
    }

    private fun activityChoice(form: LinearLayout, owner: String, id: String?, optional: Boolean, matchingName: EditText? = null): () -> Habit? {
        val choices = form()
        form.addView(choices)
        var selectedId = id
        var updateSuggestion: () -> Unit = {}
        fun populate() {
            choices.removeAllViews()
            val habits = Store.habitsFor(owner)
            if (habits.isEmpty()) return
            val options = listOf<Habit?>(null) + habits
            choices.addView(label(if (optional) "Activity to log when under limit" else "Activity to log", 13f, Theme.muted))
            val choice = ChoiceView(this, options.map { it?.name ?: if (optional) "No activity linked" else "Choose an activity" }.toTypedArray(),
                options.indexOfFirst { it?.id == selectedId }.coerceAtLeast(0),
                options.map { it?.let { habit -> Theme.colors[habit.color.coerceIn(0, Theme.colors.lastIndex)] } ?: 0 }
                    .toIntArray(), "Choose an activity").apply {
                background = Theme.bordered(Theme.bg, Theme.controlBorder, dp(10).toFloat(), dp(1))
            }
            choices.addView(choice, LinearLayout.LayoutParams(-1, dp(48)))
            choice.onChange = { selectedId = options[choice.selectedItemPosition]?.id; updateSuggestion() }
        }
        populate()
        if (matchingName != null) {
            val suggestion = action("") { }
            fun suggest() {
                val match = Store.habitsFor(owner).singleOrNull {
                    it.name.equals(matchingName.text.toString().trim(), ignoreCase = true)
                }
                suggestion.visibility = if (match != null && selectedId == null) View.VISIBLE else View.GONE
                if (match != null) {
                    suggestion.text = "Link existing activity · ${match.name}"
                    suggestion.setOnClickListener {
                        selectedId = match.id
                        populate()
                        suggest()
                    }
                }
            }
            updateSuggestion = ::suggest
            matchingName.doAfterTextChanged { suggest() }
            form.addView(suggestion)
            suggest()
        }
        form.addView(action("+ Create activity") {
            if (Store.trackingOwner() == owner) {
                editActivity(initialName = matchingName?.text?.toString() ?: intent.getStringExtra("activityName").orEmpty()) { createdId ->
                    selectedId = createdId
                    updateSuggestion()
                    intent.removeExtra("activityName")
                    populate()
                }
            }
        }.apply {
            setTextColor(Theme.text)
            gravity = Gravity.START or Gravity.CENTER_VERTICAL
            minHeight = dp(44)
            minimumHeight = dp(44)
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(6); bottomMargin = dp(6) })
        return { Store.habitsFor(owner).find { it.id == selectedId } }
    }

    private fun pickApps(selected: List<UsageApp>, multi: Boolean, onDone: (List<UsageApp>) -> Unit) {
        val pickerScope = kotlinx.coroutines.CoroutineScope(
            healthScope.coroutineContext + SupervisorJob(healthScope.coroutineContext[Job]),
        )
        var apps = selected
        var loading = true
        var failed = false
        val chosen = selected.associateByTo(linkedMapOf()) { it.id }
        val form = form().apply { isFocusableInTouchMode = true }
        val search = form.field("Search installed apps", "", showLabel = false).apply {
            hint = contentDescription
            setHintTextColor(Theme.muted)
        }
        val status = label("", 12f, Theme.muted).apply { accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE }
        form.addView(status)
        val retry = action("Retry") { }.apply { visibility = View.GONE }
        form.addView(retry)
        val list = object : ListView(this) {
            override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
                val cap = minOf(dp(360), resources.displayMetrics.heightPixels / 2)
                val size = if (MeasureSpec.getMode(heightMeasureSpec) == MeasureSpec.UNSPECIFIED) cap
                    else minOf(cap, MeasureSpec.getSize(heightMeasureSpec))
                super.onMeasure(widthMeasureSpec, MeasureSpec.makeMeasureSpec(size, MeasureSpec.EXACTLY))
            }
        }.apply {
            divider = null
            dividerHeight = 0
        }
        form.addView(list, LinearLayout.LayoutParams(-1, -2, 1f))
        lateinit var dialog: PrettyDialog
        var repeatedLabels = emptySet<String>()
        var matches = apps
        val adapter = object : BaseAdapter() {
            override fun getCount() = matches.size
            override fun getItem(position: Int) = matches[position]
            override fun getItemId(position: Int) = position.toLong()
            override fun getView(position: Int, convertView: View?, parent: ViewGroup): View {
                val row = convertView as? LinearLayout ?: LinearLayout(this@PhoneTrackingActivity).apply {
                    gravity = Gravity.CENTER_VERTICAL
                    minimumHeight = dp(48)
                    setPadding(dp(10), dp(4), dp(10), dp(4))
                    addView(ImageView(this@PhoneTrackingActivity).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                    }, LinearLayout.LayoutParams(dp(28), dp(28)))
                    addView(label("", 14f), LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(10) })
                    addView(label("✓", 15f).apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO })
                }
                val app = getItem(position)
                val checked = app.id in chosen
                val image = row.getChildAt(0) as ImageView
                (image.tag as? Job)?.cancel()
                val cached = AndroidUsage.cachedIcon(app)
                image.setImageDrawable(cached?.newDrawable(resources))
                image.tag = if (cached == null) pickerScope.launch {
                    val icon = withContext(Dispatchers.IO) { AndroidUsage.loadIcon(applicationContext, app) }
                    image.setImageDrawable(icon?.newDrawable(resources))
                } else null
                val name = if (app.label in repeatedLabels) "${app.label}\n${app.id}" else app.label
                (row.getChildAt(1) as android.widget.TextView).text = name
                row.getChildAt(2).visibility = if (checked) View.VISIBLE else View.GONE
                row.isActivated = checked
                row.contentDescription = if (checked) "$name, selected" else name
                row.background = if (checked) Theme.bordered(Theme.bg, Theme.controlBorder, dp(8).toFloat(), dp(1)) else null
                return row
            }
        }
        fun updateStatus() {
            status.text = when {
                failed -> "Couldn’t load installed apps."
                loading -> "Loading installed apps…"
                matches.isEmpty() -> "No apps found"
                multi -> "${chosen.size} selected"
                else -> "Select one app"
            }
        }
        list.adapter = adapter
        list.setOnItemClickListener { _, _, position, _ ->
            val app = adapter.getItem(position)
            if (!multi) {
                onDone(listOf(app))
                dialog.dismiss()
            } else {
                if (app.id in chosen) chosen.remove(app.id) else chosen[app.id] = app
                adapter.notifyDataSetChanged()
                updateStatus()
            }
        }
        fun filterApps() {
            val query = search.text.toString().trim()
            matches = if (query.isEmpty()) apps else apps.filter { app ->
                app.label.contains(query, true) || app.id.contains(query, true)
            }
            adapter.notifyDataSetChanged()
            list.setSelection(0)
            updateStatus()
        }
        fun loadApps() {
            loading = true
            failed = false
            retry.visibility = View.GONE
            updateStatus()
            pickerScope.launch {
                try {
                    val catalog = AndroidUsage.cachedApps() ?: withContext(Dispatchers.IO) {
                        AndroidUsage.launchableApps(applicationContext)
                    }
                    apps = (catalog + selected).distinctBy(UsageApp::id)
                    repeatedLabels = apps.groupingBy { it.label }.eachCount().filterValues { it > 1 }.keys
                } catch (cancelled: CancellationException) {
                    throw cancelled
                } catch (_: Exception) {
                    failed = true
                    retry.visibility = View.VISIBLE
                } finally {
                    loading = false
                }
                filterApps()
            }
        }
        search.doAfterTextChanged { filterApps() }
        retry.setOnClickListener { loadApps() }
        updateStatus()
        val builder = PrettyDialog.Builder(this).setTitle(if (multi) "Choose apps" else "Choose an app")
            .setCompact().setView(form, scroll = false).setNegativeButton("Cancel", null)
        if (multi) builder.setPositiveButton("Done") { _, _ -> onDone(chosen.values.toList()) }
        dialog = builder.create()
        dialog.setOnDismissListener { pickerScope.cancel() }
        form.requestFocus()
        dialog.show()
        loadApps()
    }

    private fun showForm(title: String, form: TrackingForm, save: String, remove: (() -> Unit)? = null,
        removeLabel: String = "Remove rule", onSave: (PrettyDialog) -> Unit) {
        lateinit var dialog: PrettyDialog
        if (remove != null) form.addView(action(removeLabel) {
            dialog.dismiss()
            remove()
        }.apply {
            setTextColor(Theme.destructive)
            minimumHeight = dp(48)
        }, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(10) })
        dialog = form.show(title, save, onSave)
    }

    private fun form() = TrackingForm(this)

    private fun overnightMinutes(bed: LocalTime, wake: LocalTime): Int =
        ((wake.toSecondOfDay() - bed.toSecondOfDay() + 86400) % 86400) / 60

    private fun formatTime(at: Long) = Instant.ofEpochMilli(at).atZone(Dates.zone).format(timeLabel)
    private fun toast(text: String) = Toast.makeText(this, text, Toast.LENGTH_LONG).show()
}

internal fun Activity.openTracking(screen: String, habitId: String? = null, activityName: String? = null, editLimit: String? = null, editRule: Boolean = false) {
    startActivity(Intent(this, PhoneTrackingActivity::class.java)
        .putExtra("editLimit", editLimit).putExtra("editRule", editRule)
        .putExtra("trackingScreen", screen).putExtra("activityId", habitId).putExtra("activityName", activityName))
}

internal fun Activity.editHealthGoal(habitId: String, metric: HealthMetric) {
    val sleep = metric == HealthMetric.Sleep
    startActivity(Intent(this, PhoneTrackingActivity::class.java)
        .putExtra("trackingScreen", if (sleep) "sleep" else "health")
        .putExtra("activityId", habitId)
        .putExtra("editSleepGoal", sleep)
        .putExtra("editHealthGoal", metric.name.takeUnless { sleep }))
}
