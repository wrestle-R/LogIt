package dev.logit.app

import android.app.*
import android.content.*
import android.graphics.Color
import android.os.Bundle
import android.view.*
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.*
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import com.google.android.gms.auth.api.signin.*
import com.google.android.gms.common.api.ApiException
import com.google.firebase.auth.GoogleAuthProvider
import java.time.LocalDate
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.cancelChildren
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

class MainActivity : Activity() {
    private var dashboardScroll: ScrollView? = null
    private var focus: String? = null
    private var activityReorder: ActivityReorder? = null
    private var pendingOrder: Pair<String?, List<String>>? = null
    private var authBusy = false
    private var authError: String? = null
    private val healthScope = MainScope()
    private var resumed = false
    private var healthJob: Job? = null

    private companion object {
        val headerDateFormat: java.time.format.DateTimeFormatter =
            java.time.format.DateTimeFormatter.ofPattern("EEE, d MMM")
    }

    override fun onCreate(state: Bundle?) {
        val splash = installSplashScreen()
        super.onCreate(state)
        splash.setOnExitAnimationListener { view ->
            view.view.animate().alpha(0f).setDuration(220).withEndAction { view.remove() }.start()
        }
        focus = intent.getStringExtra("habit")
        Store.changed = { runOnUiThread {
            render()
            if (resumed) checkHealth()
        } }
        Store.error = { message -> runOnUiThread { toast(message) } }
        Store.listen(notify = false)
        render()
        routeLog()
    }

    override fun onResume() {
        super.onResume()
        resumed = true
        PhoneTracking.schedule()
        healthScope.launch(Dispatchers.IO) { PhoneTracking.run(applicationContext, onReturn = true) }
        PhoneTracking.syncSleep()
        AppUpdates.refresh(this) { render() }
        reviewUpdateIntent()
        if (Store.ready && Store.habits.isNotEmpty()) UpdateNotifications.offer(this)
        checkHealth(force = true)
        healthScope.launch {
            while (isActive) {
                delay(HealthTracking.foregroundIntervalMs)
                checkHealth()
                launch(Dispatchers.IO) { PhoneTracking.run(applicationContext) }
            }
        }
    }

    override fun onPause() {
        resumed = false
        healthScope.coroutineContext.cancelChildren()
        healthJob = null
        AppUpdates.pause(this)
        super.onPause()
    }

    override fun onRequestPermissionsResult(requestCode: Int, permissions: Array<String>, results: IntArray) {
        super.onRequestPermissionsResult(requestCode, permissions, results)
        if (requestCode == UpdateNotifications.permissionRequest) UpdateNotifications.permissionResult(this, results.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
        if (requestCode == GoalReminders.permissionRequest) {
            GoalReminders.setEnabled(this, results.firstOrNull() == android.content.pm.PackageManager.PERMISSION_GRANTED)
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        focus = intent.getStringExtra("habit")
        render()
        routeLog()
        reviewUpdateIntent()
    }

    override fun onDestroy() {
        healthScope.cancel()
        Store.changed = null
        Store.error = null
        super.onDestroy()
    }

    private fun checkHealth(force: Boolean = false) {
        val owner = Store.trackingOwner() ?: return
        if (healthJob?.isActive == true || HealthMetric.entries.none { HealthTracking.rule(owner, it) != null }) return
        healthJob = healthScope.launch {
            HealthTracking.check(applicationContext, owner, force)
        }
    }

    private fun routeLog() {
        if (intent.getBooleanExtra("log", false)) {
            intent.removeExtra("log")
            startActivity(
                Intent(this, LogActivity::class.java)
                    .putExtra("habit", intent.getStringExtra("habit"))
            )
        }
    }

    private fun toast(s: String) {
        Toast.makeText(this, s, Toast.LENGTH_LONG).show()
    }

    fun render() {
        if (activityReorder?.active == true) return
        window.statusBarColor = Theme.bg
        window.navigationBarColor = Theme.bg
        if (android.os.Build.VERSION.SDK_INT >= 30) {
            val flags =
                android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS or
                    android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS
            window.decorView.windowInsetsController?.setSystemBarsAppearance(
                if (Theme.light()) flags else 0,
                flags,
            )
        }
        val previousScroll = dashboardScroll?.scrollY ?: 0
        val root = column().apply { background = null }
        root.setPadding(dp(18), dp(8), dp(18), dp(16))
        val scroll =
            ScrollView(this).apply {
                background = Theme.dashboardBackground()
                isFillViewport = true
            }
        scroll.addView(root)
        dashboardScroll = scroll
        setContentView(scroll)
        scroll.post { scroll.scrollTo(0, previousScroll) }
        scroll.setOnApplyWindowInsetsListener { view, insets ->
            if (android.os.Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(android.view.WindowInsets.Type.systemBars())
                view.setPadding(0, bars.top, 0, bars.bottom)
            } else {
                view.setPadding(0, insets.systemWindowInsetTop, 0, insets.systemWindowInsetBottom)
            }
            insets
        }
        fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }
        fun icon(text: String, description: String, bordered: Boolean = false, action: () -> Unit) =
            button(text, action).apply {
                background =
                    if (bordered) Theme.bordered(Theme.card, Theme.controlBorder, dp(22).toFloat(), dp(1))
                    else Theme.shape(Theme.card, dp(24).toFloat())
                setTextColor(Theme.text)
                textSize = 20f
                stateListAnimator = null
                elevation = 0f
                contentDescription = description
                tooltipText = description
                minWidth = 0
                minimumWidth = 0
                setPadding(0, 0, 0, 0)
            }
        val header = row()
        header.addView(
            ImageView(this).apply {
                setImageResource(R.drawable.ic_logit_mark)
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            },
            LinearLayout.LayoutParams(dp(28), dp(28)).apply { marginEnd = dp(8) },
        )
        header.addView(
            label("LogIt", 22f).apply {
                typeface = Theme.semibold
                maxLines = 1
                ellipsize = android.text.TextUtils.TruncateAt.END
            },
            LinearLayout.LayoutParams(0, -2, 1f),
        )
        header.addView(
            ThemeToggle(this) {
                Store.prefs
                    .edit()
                    .putString("theme", if (Theme.light()) "dark" else "light")
                    .apply()
                Widgets.refresh(this)
                render()
            },
            LinearLayout.LayoutParams(dp(80), dp(44)),
        )
        if (Store.ready) {
            val more = icon("⋯", "Settings", bordered = true) { settings() }
            header.addView(more, LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(6) })
        }
        root.addView(header)
        AppUpdates.availableVersion(this)?.let { version -> addUpdateBanner(root, version) }
        if (!Store.ready) {
            root.addView(loginView(authBusy, authError) { signIn() })
            return
        }
        val today = Dates.todayDate()
        val todayKey = today.toString()
        val habits = Store.habits
        val section = row()
        section.setPadding(0, dp(10), 0, dp(8))
        val heading =
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                addView(label("Your activities", 21f).apply { typeface = Theme.semibold })
                addView(
                    label(
                        today.format(headerDateFormat) +
                            " · ${habits.size} ${if (habits.size == 1) "activity" else "activities"}",
                        12f,
                        Theme.muted,
                    )
                )
            }
        section.addView(heading, LinearLayout.LayoutParams(0, -2, 1f))
        val addButton = button("+ Add") { add() }
                .apply {
                    textSize = 14f
                    setPadding(dp(14), 0, dp(14), 0)
                    stateListAnimator = null
                }
        addButton.contentDescription = "Add activity"
        section.addView(addButton, LinearLayout.LayoutParams(-2, -2))
        root.addView(section)
        val wrappedYear = releasedWrappedYear(today)
        val wrappedOwner = Store.trackingOwner() ?: "demo"
        val wrappedSeen = getSharedPreferences("wrapped", MODE_PRIVATE).getBoolean("seen:$wrappedOwner:$wrappedYear", false)
        if (!wrappedSeen && hasWrappedData(habits, wrappedYear, today)) root.addView(row().apply {
            setPadding(dp(14), dp(10), dp(14), dp(10))
            background = Theme.shape(WrappedPrint.orange, dp(12).toFloat())
            isFocusable = true
            contentDescription = "Open your $wrappedYear Wrapped"
            setOnClickListener { startActivity(Intent(this@MainActivity, WrappedActivity::class.java)) }
            addView(label("Your $wrappedYear Wrapped", 17f, WrappedPrint.ink).apply {
                typeface = Theme.semibold
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(label("↗", 20f, WrappedPrint.ink).apply {
                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
            })
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
        Store.trackingOwner()?.let { account ->
            for (habit in habits) {
                val issue = Store.archiveIssue(account, habit.id) ?: continue
                val pending = Store.archiving(account, habit.id)
                val verb = if (Store.demo) "Deleting" else "Archiving"
                root.addView(label(if (pending) "$verb ${habit.name}…" else "${habit.name} · $issue", 14f, Theme.text).apply {
                    accessibilityLiveRegion = View.ACCESSIBILITY_LIVE_REGION_POLITE
                })
                if (!pending) root.addView(row().apply {
                    addView(quietAction("Retry") { if (Store.trackingOwner() == account) confirmDelete(habit) })
                    addView(quietAction("Dismiss") { Store.clearArchiveIssue(account, habit.id); render() })
                })
            }
        }
        val last = Store.lastLog()
        val tools = row().apply { setPadding(0, 0, 0, dp(8)) }
        val cardPadding = dp(10)
        val periods = intArrayOf(0, 4, 8, 16, 26, 52)
        val selectedPeriod = periods.indexOf(Store.prefs.getInt("historyWeeksV2", 0)).coerceAtLeast(0)
        val historyWeeks = periods[selectedPeriod].takeIf { it > 0 } ?: 52
        val historyPicker = ChoiceView(
            this,
            periods.map { if (it == 0) "Fit screen" else "$it weeks" }.toTypedArray(),
            selectedPeriod,
            pickerTitle = "Activity history",
        ).apply {
            onChange = {
                Store.prefs.edit().putInt("historyWeeksV2", periods[selectedItemPosition]).apply()
                render()
            }
        }
        root.addOnLayoutChangeListener { _, left, _, right, _, _, _, _, _ ->
            val graphWidth = right - left - root.paddingStart - root.paddingEnd - 2 * cardPadding
            if (graphWidth > 0) {
                val visible = HeatmapLayout.fit(graphWidth, resources.displayMetrics.density, historyWeeks).weeks
                val label = if (visible == 1) "1 week" else "$visible weeks"
                historyPicker.setDisplayedLabel(label)
                historyPicker.contentDescription = "Activity history timeframe, $label"
            }
        }
        tools.addView(
            historyPicker,
            LinearLayout.LayoutParams(0, dp(44), 1f).apply { marginEnd = dp(12) },
        )
        val redo = Store.lastRedo()
        fun historyAction(title: String, available: LogOp?, apply: (String, (String?) -> Unit) -> Unit) =
            button(title) {
                available?.let { apply(it.id) { error -> toast(error ?: "Last log ${if (title == "Undo") "undone" else "redone"}") } }
            }.apply {
                textSize = 13f
                setPadding(dp(8), 0, dp(8), 0)
                val surface = if (available == null) Theme.track else Theme.card
                val border = if (available == null) Theme.cardBorder else Theme.controlBorder
                background = Theme.bordered(surface, border, dp(10).toFloat(), dp(1))
                setTextColor(if (available == null) Theme.muted else Theme.text)
                stateListAnimator = null
                isEnabled = available != null
                minimumWidth = 0
                minWidth = 0
            }
        tools.addView(historyAction("Undo", last, Store::undoLast), LinearLayout.LayoutParams(dp(64), dp(44)).apply {
            marginEnd = dp(8)
        })
        tools.addView(historyAction("Redo", redo, Store::redoLast), LinearLayout.LayoutParams(dp(64), dp(44)))
        val pendingCount = OfflineLogQueue.pendingCount()
        if (habits.isNotEmpty()) root.addView(tools)
        if (!Store.demo && Store.syncStatus != "Synced") {
            root.addView(quietAction(Store.syncStatus) { openTracking("diagnostics") }.apply {
                minimumHeight = dp(48)
                contentDescription = "${Store.syncStatus}. Open sync diagnostics"
            })
        }
        if (pendingCount > 0)
            root.addView(
                label(
                    "$pendingCount logs saved on this device · waiting to sync",
                    12f,
                    Theme.muted,
                )
            )
        if (habits.isEmpty()) {
            addButton.visibility = View.GONE
            val emptyCard = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                background = Theme.bordered(Theme.card, Theme.cardBorder, dp(12).toFloat(), dp(1))
                setPadding(dp(16), dp(18), dp(16), dp(18))
                addView(label("No activities yet", 17f).apply { typeface = Theme.semibold })
                addView(label("Try reading, a walk, or a glass of water. You can add a goal later.", 13f, Theme.muted))
                addView(button("+ Add activity") { add() }.apply {
                    textSize = 13f
                    stateListAnimator = null
                    background = Theme.shape(Theme.text, dp(10).toFloat())
                    setPadding(dp(16), 0, dp(16), 0)
                }, LinearLayout.LayoutParams(-2, dp(42)).apply { topMargin = dp(10) })
            }
            root.addView(emptyCard, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(4) })
        }
        var firstActivityOptions: View? = null
        var firstGraph: View? = null
        val owner = Store.trackingOwner()
        val habitIds = habits.map(Habit::id)
        val habitIdSet = habitIds.toSet()
        val order = pendingOrder?.takeIf { (account, ids) ->
            account == owner && ids.toSet() == habitIdSet && ids != habitIds
        }?.second
        if (order == null) pendingOrder = null
        val byId = habits.associateBy(Habit::id)
        val reorder = ActivityReorder(scroll) { ids, movedByKeyboardOrAccessibility ->
            if (ids == null || Store.trackingOwner() != owner || Store.habits.map(Habit::id).toSet() != ids.toSet()) {
                render()
            } else {
                val request = owner to ids
                pendingOrder = request
                render()
                Store.reorder(ids) { error ->
                    if (error != null && !isDestroyed) {
                        if (pendingOrder === request) pendingOrder = null
                        render()
                        toast(error)
                    }
                }
                movedByKeyboardOrAccessibility?.let { id ->
                    activityReorder?.restoreGripFocus(id, byId.getValue(id).name, ids.indexOf(id), ids.size)
                }
            }
        }
        activityReorder = reorder
        val automatedActivities = owner?.let(PhoneTracking::automatedActivities).orEmpty()
        val openOnlyActivities = owner?.let(PhoneTracking::openOnlyActivities).orEmpty()
        val missingHealthAccess = owner?.let(HealthTracking::activitiesNeedingAccess).orEmpty()
        val appRules = owner?.let(PhoneTracking::appRules).orEmpty().groupBy { it.activityId }
        val linkedLimits = owner?.let(PhoneTracking::limits).orEmpty().filter { it.enabled && it.activityId != null }
        val limits = linkedLimits.mapNotNull { it.activityId }.toSet()
        val usageAllowed = if (appRules.isNotEmpty() || limits.isNotEmpty()) AndroidUsage.allowed(this) else false
        val usageEnabled = owner?.let(PhoneTracking::automaticEnabled) == true
        val sleepId = owner?.let(PhoneTracking::sleep)?.activityId
        val yesterdayKey = today.minusDays(1).toString()
        (order?.map(byId::getValue) ?: habits).forEach { h ->
            val automated = h.id in automatedActivities
            val rules = appRules[h.id].orEmpty()
            val openedOnly = h.id in openOnlyActivities
            val todayCount = h.count(todayKey)
            val completedToday = todayCount > 0
            val goals = owner?.let { h.healthGoals(it, todayKey) }.orEmpty()
            val needsUsage = rules.isNotEmpty() || h.id in limits
            val appRule = rules.singleOrNull()
            val status = when {
                !automated -> null
                h.id in missingHealthAccess -> "Health access needed"
                h.id in limits -> null
                needsUsage && !usageAllowed -> "Usage access needed"
                needsUsage && !usageEnabled -> "Automatic tracking paused"
                goals.isNotEmpty() || (openedOnly && completedToday) -> null
                completedToday -> "Done today"
                appRule?.minutes == 0 -> "Waiting for ${appRule.app.label} to open"
                appRule != null -> "Waiting for ${formatUsageMinutes(appRule.minutes)} of ${appRule.app.label} today"
                rules.isNotEmpty() -> "Waiting for a linked app"
                else -> null
            }
            val subtitle = when {
                !automated -> h.goalLabel(today) ?: "$todayCount today"
                openedOnly && completedToday -> "Opened today"
                else -> null
            }
            val isSleep = h.id == sleepId
            val captions = goals.map { goal ->
                if (isSleep && goal.metric == HealthMetric.Sleep && !goal.uninterrupted && goal.amount == null)
                    "${goal.progressLabel} · Hold to log"
                else goal.progressLabel
            } + listOfNotNull(subtitle, status)
            val card =
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    background = Theme.bordered(Theme.card, Theme.cardBorder, dp(12).toFloat(), dp(1))
                    setPadding(cardPadding, cardPadding, cardPadding, cardPadding)
                    tag = h.id
                }
            if (isSleep && owner != null) {
                card.isFocusable = true
                card.contentDescription = (listOf(h.name) + captions).joinToString(", ")
                card.background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Theme.muted and 0x00ffffff or 0x22000000),
                    card.background, null,
                )
                card.setOnClickListener { openTracking("sleep", h.id) }
                card.setOnLongClickListener {
                    editSleepNight(owner, h.id, Dates.todayDate())
                    true
                }
                card.accessibilityDelegate = object : View.AccessibilityDelegate() {
                    override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                        super.onInitializeAccessibilityNodeInfo(host, info)
                        info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                            AccessibilityNodeInfo.ACTION_CLICK, "Open sleep dashboard",
                        ))
                        info.addAction(AccessibilityNodeInfo.AccessibilityAction(
                            AccessibilityNodeInfo.ACTION_LONG_CLICK, "Log last night’s sleep",
                        ))
                    }
                }
            }
            val top = row()
            top.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.VERTICAL
                    if (isSleep) importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    setPadding(0, 0, dp(4), 0)
                    addView(label(h.name, 19f).apply {
                        typeface = Theme.semibold
                        includeFontPadding = false
                        setPadding(0, 0, 0, 0)
                    })
                    for (caption in captions) {
                        addView(label(caption, 13f, Theme.muted).apply {
                            includeFontPadding = false
                            setPadding(0, dp(3), 0, 0)
                        })
                    }
                },
                LinearLayout.LayoutParams(0, -2, 1f),
            )
            val options = icon("⋯", "Options for ${h.name}") { activityOptions(h, openedOnly) }.apply {
                val pill = Theme.bordered(Theme.track, Theme.cardBorder, dp(10).toFloat(), dp(1))
                background = android.graphics.drawable.InsetDrawable(pill, dp(4), dp(6), dp(4), dp(6))
                setTextColor(Theme.muted)
                textSize = 18f
                tooltipText = "Activity options"
            }
            if (firstActivityOptions == null) firstActivityOptions = options
            top.addView(options, LinearLayout.LayoutParams(dp(44), dp(44)))
            if (habits.size > 1) {
                val grip = label("⠿", 21f, Theme.muted).apply {
                    gravity = Gravity.CENTER
                    includeFontPadding = false
                    setPadding(0, 0, 0, 0)
                    contentDescription = "Reorder ${h.name}"
                    background = android.graphics.drawable.RippleDrawable(
                        android.content.res.ColorStateList.valueOf(Theme.muted and 0x00ffffff or 0x22000000),
                        null, Theme.shape(Color.WHITE, dp(12).toFloat()),
                    )
                    isFocusable = true
                }
                top.addView(grip, LinearLayout.LayoutParams(dp(48), dp(48)))
                reorder.attach(h.id, card, grip)
            }
            card.addView(top)
            if (isSleep && owner != null) card.addView(quietAction("Edit sleep") {
                editSleepNight(owner, h.id, Dates.todayDate())
            }.apply { minimumHeight = dp(48) })
            if (owner != null) for (limit in linkedLimits.filter { it.activityId == h.id }) {
                val reading = limit.progress(owner)
                val description = listOfNotNull(if (limit.name == h.name) null else limit.name, reading.detail, reading.yesterday)
                    .joinToString("\n")
                card.addView(label(description, 14f, Theme.text).apply {
                    minimumHeight = dp(48)
                    isFocusable = true
                    contentDescription = "$description. Edit ${limit.name} limit"
                    setOnClickListener { openTracking("limits", h.id, editLimit = limit.id) }
                })
                reading.used?.let { used ->
                    card.addView(ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal).apply {
                        max = limit.minutes
                        this.progress = used.coerceAtMost(max)
                        progressTintList = android.content.res.ColorStateList.valueOf(
                            if (used >= max) Theme.destructive else Theme.colors[h.color.coerceIn(Theme.colors.indices)])
                        contentDescription = "${limit.name} · ${reading.detail}"
                    }, LinearLayout.LayoutParams(-1, dp(10)))
                }
            }
            card.addView(
                HeatmapView(this, h, historyWeeks, binary = automated).apply {
                    if (firstGraph == null) firstGraph = this
                    contentDescription = if (automated) "${h.name} history"
                    else "${h.name} history, $todayCount today, ${h.count(yesterdayKey)} yesterday"
                    if (isSleep) {
                        // Let the card handle taps and holds over the entire graph.
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        return@apply
                    }
                    if (openedOnly) return@apply
                    setOnClickListener { backdate(h, includeToday = true) }
                    contentDescription = "$contentDescription. Hold or double-tap to choose a date."
                    val graph = this
                    val gesture = GestureDetector(this@MainActivity, object : GestureDetector.SimpleOnGestureListener() {
                        override fun onDown(event: MotionEvent) = true

                        override fun onDoubleTap(event: MotionEvent): Boolean = graph.performClick()

                        override fun onLongPress(event: MotionEvent) {
                            graph.performClick()
                        }
                    })
                    setOnTouchListener { _, event ->
                        gesture.onTouchEvent(event)
                        true
                    }
                },
                LinearLayout.LayoutParams(-1, dp(116)).apply {
                    topMargin = dp(5)
                    bottomMargin = if (isSleep) 0 else dp(5)
                },
            )
            if (!automated) {
                val actions = row()
                actions.addView(
                    quietAction("Log another day") { backdate(h) }.apply {
                        gravity = Gravity.CENTER
                        minHeight = dp(44)
                        minimumHeight = dp(44)
                        setPadding(dp(8), dp(4), dp(8), dp(4))
                        val surface = Theme.bordered(Theme.track, Theme.controlBorder, dp(8).toFloat(), dp(1))
                        background = android.graphics.drawable.InsetDrawable(surface, 0, dp(4), 0, dp(4))
                        setTextColor(Theme.text)
                        textSize = 12f
                        contentDescription = "Log ${h.name} for another day"
                    },
                    LinearLayout.LayoutParams(0, -1, 1f).apply { marginEnd = dp(8) },
                )
                actions.addView(
                    button("+ Log today") {
                            Store.log(h.id, 1) { error -> if (error != null) toast(error) }
                        }
                        .apply {
                            textSize = 13f
                            minHeight = dp(44)
                            minimumHeight = dp(44)
                            minimumWidth = 0
                            minWidth = 0
                            stateListAnimator = null
                            val surface = Theme.shape(Theme.text, dp(8).toFloat())
                            background = android.graphics.drawable.InsetDrawable(surface, 0, dp(4), 0, dp(4))
                            gravity = Gravity.CENTER
                            setPadding(dp(8), dp(4), dp(8), dp(4))
                            contentDescription = "Log ${h.name} for today"
                        },
                    LinearLayout.LayoutParams(0, -1, 1f),
                )
                card.addView(actions)
            }
            root.addView(card, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(10) })
        }
        focus?.let { id ->
            root.findViewWithTag<View>(id)?.let { card ->
                scroll.post { scroll.scrollTo(0, card.top) }
                focus = null
            }
        }
        Introduction.show(this, "home", addButton, firstActivityOptions, firstGraph ?: tools)
    }

    @Deprecated("Handled by Android for normal navigation")
    override fun onBackPressed() {
        if (!Introduction.dismiss(this, "home")) super.onBackPressed()
    }

    private fun addUpdateBanner(root: LinearLayout, version: String) {
        val banner = LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            background = Theme.bordered(Theme.card, Theme.controlBorder, dp(12).toFloat(), dp(1))
            setPadding(dp(12), dp(6), dp(6), dp(6))
        }
        banner.addView(LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            addView(label("Update available", 14f).apply { typeface = Theme.semibold })
            addView(label("LogIt $version", 12f, Theme.muted))
        }, LinearLayout.LayoutParams(0, -2, 1f))
        banner.addView(button("Update") { AppUpdates.update(this) }.apply {
            background = Theme.shape(Theme.text, dp(8).toFloat())
            minimumWidth = 0
            minWidth = 0
            stateListAnimator = null
            setPadding(dp(12), 0, dp(12), 0)
        }, LinearLayout.LayoutParams(-2, dp(44)))
        root.addView(banner, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
    }

    private fun activityOptions(habit: Habit, openedOnly: Boolean) {
        val colorIdx = habit.color.coerceIn(0, Theme.colors.lastIndex)
        val owner = Store.trackingOwner()
        val sleep = owner?.let(PhoneTracking::sleep)?.takeIf { it.activityId == habit.id }
        val automated = owner?.let(PhoneTracking::automatedActivities)?.contains(habit.id) == true
        val healthGoals = owner?.let { habit.healthGoals(it) }.orEmpty()
        val goalSummary = healthGoals.joinToString(" · ") { it.targetLabel }.ifEmpty {
            habit.goal?.let { "${it.target} ${if (it.period == "weekly") "per week" else "per day"}" } ?: "No goal set"
        }
        lateinit var dialog: PrettyDialog

        fun optionRow(title: String, subtitle: String, swatchColor: Int? = null, destructive: Boolean = false, action: () -> Unit) =
            LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(dp(12), dp(7), dp(12), dp(7))
                background = android.graphics.drawable.RippleDrawable(
                    android.content.res.ColorStateList.valueOf(Theme.muted and 0x00ffffff or 0x22000000),
                    null,
                    Theme.shape(Color.WHITE, dp(8).toFloat()),
                )
                isClickable = true
                isFocusable = true
                contentDescription = "$title, $subtitle"
                val textCol = LinearLayout(this@MainActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(label(title, 15f, if (destructive) Theme.destructive else Theme.text).apply {
                        typeface = Theme.semibold
                        setPadding(0, 0, 0, 0)
                    })
                    val subRow = LinearLayout(this@MainActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        gravity = Gravity.CENTER_VERTICAL
                    }
                    swatchColor?.let {
                        subRow.addView(View(this@MainActivity).apply {
                            background = Theme.shape(it, dp(5).toFloat())
                        }, LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(6) })
                    }
                    subRow.addView(label(subtitle, 13f, Theme.muted).apply { setPadding(0, 0, 0, 0) })
                    addView(subRow, LinearLayout.LayoutParams(-2, -2).apply { topMargin = dp(2) })
                }
                addView(textCol, LinearLayout.LayoutParams(0, -2, 1f))
                setOnClickListener {
                    dialog.dismiss()
                    action()
                }
            }

        val list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        fun addOption(row: View) {
            if (list.childCount > 0) {
                list.addView(themedDivider(), LinearLayout.LayoutParams(-1, dp(1)).apply {
                    marginStart = dp(12)
                    marginEnd = dp(12)
                })
            }
            list.addView(row, LinearLayout.LayoutParams(-1, -2))
        }
        addOption(optionRow("Edit activity", goalSummary) { editActivity(habit) })
        addOption(optionRow("Activity colour", Theme.names[colorIdx], Theme.colors[colorIdx]) {
            activityColourPicker(habit)
        })
        if (automated && !openedOnly && sleep == null) {
            addOption(optionRow("Log manually", "Choose today or yesterday") { backdate(habit, includeToday = true) })
        }
        if (owner != null) {
            for (limit in PhoneTracking.limits(owner).filter { it.activityId == habit.id }) {
                addOption(optionRow("Edit limit", limit.name) { openTracking("limits", habit.id, editLimit = limit.id) })
            }
        }
        if (sleep != null) {
            addOption(optionRow("Sleep history", "Review and edit your sleep") { openTracking("sleep") })
        } else if (owner != null && automated) {
            val (route, source) = when {
                healthGoals.isNotEmpty() -> "health" to "Health Connect"
                PhoneTracking.appRules(owner).any { it.activityId == habit.id } -> "apps" to "App automations"
                else -> "limits" to "Screen time"
            }
            if (route != "limits") addOption(optionRow("Edit automation", source) {
                if (healthGoals.size == 1) editHealthGoal(habit.id, healthGoals.single().metric)
                else openTracking(route, habit.id, editRule = true)
            })
        }
        list.addView(optionRow(if (Store.demo) "Delete activity" else "Archive activity",
            if (Store.demo) "Permanently removes its history" else "Restore or permanently delete from Settings", destructive = true) {
            confirmDelete(habit)
        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })

        dialog = PrettyDialog.Builder(this)
            .setTitle(habit.name)
            .setCompact()
            .setView(list)
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun confirmDelete(habit: Habit) {
        val account = Store.trackingOwner() ?: return
        val demo = Store.demo
        val verb = if (demo) "Delete" else "Archive"
        val dialog = PrettyDialog.Builder(this)
            .setTitle("$verb ${habit.name}?")
            .setMessage(if (demo) "This permanently deletes the local activity and its history."
                else "History stays in Settings → Archived activities. The activity disappears from widgets. Phone automations are removed and limits stay unlinked. Restore won’t recreate those rules.")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("$verb activity", null)
            .create()
        dialog.setOnShowListener {
            val confirm = dialog.getButton(-1)
            confirm.background = Theme.shape(Theme.destructive, dp(10).toFloat())
            confirm.setTextColor(if (Theme.light()) 0xffffffff.toInt() else 0xff18181b.toInt())
            confirm.setOnClickListener {
                confirm.isEnabled = false
                dialog.dismiss()
                dashboardScroll?.scrollTo(0, 0)
                Store.delete(account, habit.id) { problem ->
                    if (!isDestroyed) toast(problem ?: if (demo) "Activity deleted" else "Activity archived")
                }
            }
        }
        dialog.show()
    }

    private fun activityColourPicker(habit: Habit) {
        val grid = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        lateinit var dialog: PrettyDialog
        val activeColor = habit.color.coerceIn(0, Theme.colors.lastIndex)

        var row: LinearLayout? = null
        Theme.names.forEachIndexed { index, name ->
            if (index % 2 == 0) {
                row = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
                grid.addView(row, LinearLayout.LayoutParams(-1, -2).apply {
                    if (index > 0) topMargin = dp(8)
                })
            }
            val selected = index == activeColor
            val chip = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                minimumHeight = dp(48)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = Theme.bordered(
                    if (selected) Theme.card else Theme.bg,
                    if (selected) Theme.text else Theme.controlBorder,
                    dp(10).toFloat(),
                    dp(if (selected) 2 else 1),
                )
                isClickable = true
                isFocusable = true
                contentDescription = if (selected) "$name, selected" else name
                addView(View(this@MainActivity).apply {
                    background = Theme.shape(Theme.colors[index], dp(8).toFloat())
                }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(10) })
                addView(label(name, 14f, Theme.text).apply {
                    typeface = if (selected) Theme.semibold else Theme.regular
                    setPadding(0, 0, 0, 0)
                }, LinearLayout.LayoutParams(0, -2, 1f))
                if (selected) {
                    addView(label("✓", 14f, Theme.text).apply {
                        typeface = Theme.semibold
                        setPadding(dp(4), 0, 0, 0)
                    })
                }
                setOnClickListener {
                    Store.color(habit.id, index)
                    dialog.dismiss()
                }
            }
            row!!.addView(chip, LinearLayout.LayoutParams(0, dp(48), 1f).apply {
                if (index % 2 == 0) marginEnd = dp(8)
            })
        }

        dialog = PrettyDialog.Builder(this)
            .setTitle("Activity colour")
            .setView(grid)
            .setNegativeButton("Cancel", null)
            .show()
    }

    private fun add() = editActivity(reveal = { id ->
        focus = id
        render()
    })

    private fun reviewUpdateIntent() {
        if (!intent.getBooleanExtra("reviewUpdate", false)) return
        intent.removeExtra("reviewUpdate")
        window.decorView.post { if (resumed && !isFinishing) AppUpdates.show(this) }
    }

    private fun settings(more: Boolean = false) {
        val menu = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        val dialog = PrettyDialog.Builder(this).setView(menu).setCompact().create()
        menu.addView(LinearLayout(this).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(dp(12), 0, 0, 0)
            if (more) addView(quietAction("‹") {
                dialog.dismiss()
                settings()
            }.apply {
                contentDescription = "Back to settings"
                setPadding(0, 0, 0, 0)
                textSize = 22f
                setTextColor(Theme.text)
            }, LinearLayout.LayoutParams(dp(44), dp(44)))
            addView(label(if (more) "More options" else "Settings", 21f).apply {
                typeface = Theme.semibold
                setPadding(0, 0, 0, 0)
                if (android.os.Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(iconAction(R.drawable.ic_close, "Close settings") { dialog.dismiss() },
                LinearLayout.LayoutParams(dp(44), dp(44)))
        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(4) })

        val options = buildList<Pair<String, () -> Unit>> {
            if (more) {
                add("Update notifications" to { UpdateNotifications.settings(this@MainActivity) })
                add("Take a tour" to { Introduction.start(); render() })
                add("Sign out" to { confirmSignOut() })
            } else {
                add("Automations" to { openTracking("tracking") })
                if (!Store.demo) add("Archived activities" to { showArchive() })
                add("Sync & diagnostics" to { openTracking("diagnostics") })
                add("Goal reminders" to { openDetails("reminders") })
                add("Widgets" to { openDetails("widgets") })
                add("Statistics" to { openDetails("statistics") })
                val replayYear = wrappedReplayYear(Store.habits, Dates.todayDate())
                if (replayYear != null) add("Replay $replayYear Wrapped" to {
                    startActivity(Intent(this@MainActivity, WrappedActivity::class.java).putExtra("wrappedYear", replayYear))
                })
                add("More options" to { settings(more = true) })
            }
        }
        options.forEachIndexed { index, (title, action) ->
            if (index > 0) menu.addView(themedDivider(), LinearLayout.LayoutParams(-1, dp(1)).apply {
                marginStart = dp(12)
                marginEnd = dp(12)
            })
            menu.addView(quietAction(title) {
                dialog.dismiss()
                action()
            }.apply {
                gravity = Gravity.CENTER_VERTICAL or Gravity.START
                minimumHeight = dp(48)
                setPadding(dp(12), dp(8), dp(12), dp(8))
                setTextColor(Theme.text)
                textSize = 15f
                if (title == "Sign out") {
                    setCompoundDrawablesRelativeWithIntrinsicBounds(0, 0, R.drawable.ic_sign_out, 0)
                    compoundDrawableTintList = android.content.res.ColorStateList.valueOf(Theme.muted)
                }
            }, LinearLayout.LayoutParams(-1, -2))
        }
        if (more) dialog.setOnCancelListener { settings() }
        dialog.show()
    }

    private fun confirmSignOut() {
        PrettyDialog.Builder(this)
            .setTitle("Sign out?")
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Sign out") { _, _ ->
                if (Store.demo) Store.leaveDemo() else Store.auth.signOut()
                GoalReminders.schedule(this)
                render()
            }
            .show()
    }

    private fun openDetails(screen: String) =
        startActivity(Intent(this, DetailsActivity::class.java).putExtra("screen", screen))

    @Suppress("DEPRECATION")
    private fun signIn() {
        if (authBusy) return
        if (!Store.configured) {
            toast("Sign-in is unavailable: Firebase configuration is missing.")
            return
        }
        val rid = resources.getIdentifier("default_web_client_id", "string", packageName)
        if (rid == 0) {
            toast("OAuth client missing from google-services.json")
            return
        }
        val options =
            GoogleSignInOptions.Builder(GoogleSignInOptions.DEFAULT_SIGN_IN)
                .requestIdToken(getString(rid))
                .requestEmail()
                .build()
        authBusy = true
        authError = null
        render()
        val client = GoogleSignIn.getClient(this, options)
        // Firebase sign-out does not clear Google's last selected account. Clear only
        // this app's Google session before an explicit sign-in, so the user can choose.
        client.signOut().addOnCompleteListener(this) { cleared ->
            if (!cleared.isSuccessful) {
                authBusy = false
                authError = "Could not open account selection. Please try again."
                render()
                return@addOnCompleteListener
            }
            android.util.Log.i("LogItAuth", "Opening Google account chooser after session clear")
            try {
                startActivityForResult(client.signInIntent, 42)
            } catch (e: Exception) {
                android.util.Log.w(
                    "LogItAuth",
                    "Account chooser launch failed: ${e.javaClass.simpleName}",
                )
                authBusy = false
                authError = "Could not open Google sign-in. Please try again."
                render()
            }
        }
    }

    @Deprecated("Legacy Google sign-in result")
    override fun onActivityResult(request: Int, result: Int, data: Intent?) {
        super.onActivityResult(request, result, data)
        when (request) {
            AppUpdates.INSTALL_PERMISSION_REQUEST -> AppUpdates.resumeInstall(this)
            AppUpdates.INSTALL_PACKAGE_REQUEST -> AppUpdates.installFinished(this, result)
        }
        if (request == 42) {
            android.util.Log.i("LogItAuth", "Account chooser returned result=$result")
            try {
                val account =
                    GoogleSignIn.getSignedInAccountFromIntent(data)
                        .getResult(ApiException::class.java)
                val token = account.idToken ?: error("Google returned no token")
                Store.auth
                    .signInWithCredential(GoogleAuthProvider.getCredential(token, null))
                    .addOnSuccessListener(this) {
                        android.util.Log.i("LogItAuth", "Firebase sign-in completed")
                        authBusy = false
                        render()
                    }
                    .addOnFailureListener(this) {
                        android.util.Log.w(
                            "LogItAuth",
                            "Firebase sign-in failed: ${it.javaClass.simpleName}",
                        )
                        authBusy = false
                        authError = "Sign-in failed. Please check your connection and try again."
                        render()
                    }
            } catch (e: Exception) {
                val status = (e as? ApiException)?.statusCode
                android.util.Log.w(
                    "LogItAuth",
                    "Google sign-in result: status=$status type=${e.javaClass.simpleName}",
                )
                authBusy = false
                if (status != GoogleSignInStatusCodes.SIGN_IN_CANCELLED) {
                    authError =
                        "Google sign-in failed${status?.let { " (code $it)" } ?: ""}. Please try again."
                }
                render()
            }
        }
    }
}
