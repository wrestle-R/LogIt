package dev.logit.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.graphics.Typeface
import android.graphics.DashPathEffect
import androidx.core.graphics.ColorUtils
import android.graphics.Paint
import android.graphics.Rect
import android.os.Build
import android.os.Bundle
import android.view.HapticFeedbackConstants
import android.view.Gravity
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.view.animation.PathInterpolator
import android.view.accessibility.AccessibilityManager
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.ImageButton
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import java.text.NumberFormat
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.Month
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.util.Locale
import kotlin.math.abs
import kotlin.math.ceil

class WrappedActivity : Activity() {
    private enum class Section(
        val title: String,
        val surface: Int,
        val ink: Int,
        val accent: Int,
        val nextLabel: String,
    ) {
        COVER("Start", WrappedPrint.orange, WrappedPrint.ink, WrappedPrint.ink, ""),
        OVERVIEW("Logs", WrappedPrint.paper, WrappedPrint.ink, WrappedPrint.cobalt, "Start recap"),
        ACTIVITY("Guess", WrappedPrint.yellow, WrappedPrint.ink, WrappedPrint.cobalt, "Guess your top activity"),
        STREAK("Streak", WrappedPrint.ink, WrappedPrint.paper, 0xffff7659.toInt(), "See your streak"),
        MONTHS("Months", WrappedPrint.peach, WrappedPrint.ink, 0xffa82d1a.toInt(), "See your months"),
        WEEKDAYS("Weekdays", 0xffdbe4c4.toInt(), WrappedPrint.ink, 0xff314924.toInt(), "See your weekdays"),
        SLEEP("Sleep", 0xff272151.toInt(), WrappedPrint.paper, 0xffd8c9ff.toInt(), "See your sleep"),
        FIRST("First log", 0xfff5c1a9.toInt(), WrappedPrint.ink, 0xff702b20.toInt(), "Where it began"),
        DUO("Double act", 0xffc9d4ff.toInt(), WrappedPrint.ink, WrappedPrint.cobalt, "Meet your double act"),
        PEAK("Biggest day", 0xfff8c94f.toInt(), WrappedPrint.ink, 0xff59311d.toInt(), "See your biggest day"),
        RHYTHM("Your rhythm", 0xffc8e3d5.toInt(), WrappedPrint.ink, 0xff234c3c.toInt(), "Find your rhythm"),
        COMEBACK("Comeback", 0xffff7659.toInt(), WrappedPrint.ink, WrappedPrint.ink, "Your comeback"),
        RECAP("Recap", WrappedPrint.cobalt, WrappedPrint.paper, WrappedPrint.paper, "See your recap"),
    }

    private val surface get() = (activeSection ?: Section.OVERVIEW).surface
    private val ink get() = (activeSection ?: Section.OVERVIEW).ink
    private val muted get() = ColorUtils.blendARGB(ink, surface, .2f)
    private val posterTypeface by lazy {
        if (Build.VERSION.SDK_INT >= 28) Typeface.create(Theme.regular, 900, false) else Typeface.DEFAULT_BOLD
    }

    private var musicButton: ImageButton? = null
    private var skipSongButton: ImageButton? = null
    private val soundtrack by lazy { WrappedSoundtrack(this) { updateSoundControls() } }
    private fun updateSoundControls() {
        val (icon, action) = when {
            soundtrack.failed -> R.drawable.ic_wrapped_retry to "Retry soundtrack"
            soundtrack.playing -> R.drawable.ic_wrapped_volume_on to "Mute soundtrack"
            else -> R.drawable.ic_wrapped_volume_off to "Play soundtrack"
        }
        musicButton?.apply {
            setImageResource(icon)
            contentDescription = "$action · ${soundtrack.title}"
            tooltipText = contentDescription
        }
        skipSongButton?.apply {
            contentDescription = "Next song · ${soundtrack.title}"
            tooltipText = contentDescription
        }
    }

    private var owner: String? = null
    private var pickedYear: Int? = null
    private var activeSection: Section? = null
    private var guess: String? = null
    private var pickedMonth: Int? = null
    private lateinit var today: LocalDate
    private lateinit var history: Wrapped
    private var lastHabits: List<Habit>? = null
    private var opened = false
    private val refresh: () -> Unit = { runOnUiThread { refreshHistory() } }
    private var gesture: Pair<Float, Float>? = null
    private lateinit var stage: FrameLayout
    private lateinit var chapterViewport: FrameLayout
    private lateinit var sheet: FrameLayout
    private lateinit var scroll: ScrollView
    private var excludedSwipeTargets = emptyList<View>()
    private var previewFactory: (Int) -> View? = { null }
    private var previewSheet: View? = null
    private var previewDirection = 0

    private data class ChapterPage(
        val sheet: FrameLayout,
        val scroll: ScrollView,
        val heading: TextView?,
        val hero: View?,
        val excludedSwipeTargets: List<View>,
    )
    private val chapterAnimators = mutableListOf<Animator>()

    private fun arrive(view: View, delay: Long, duration: Long, rise: Int = 14, tilt: Float = 0f, scale: Float = 1f) {
        val finalRotation = view.rotation
        view.alpha = if (activeSection == Section.COVER) .25f else 1f
        view.translationY = dp(rise).toFloat()
        view.rotation = finalRotation + tilt
        view.scaleX = scale
        view.scaleY = scale
        view.animate().alpha(1f).translationY(0f).rotation(finalRotation).scaleX(1f).scaleY(1f)
            .setStartDelay(delay).setDuration(duration)
            .setInterpolator(PathInterpolator(.23f, 1f, .32f, 1f)).start()
    }

    private fun cancelMotion(view: View) {
        view.animate().cancel()
        if (view is ViewGroup) view.children.forEach(::cancelMotion)
    }

    override fun onDestroy() {
        soundtrack.close()
        musicButton = null
        skipSongButton = null
        chapterAnimators.toList().forEach { it.cancel() }
        chapterAnimators.clear()
        if (::stage.isInitialized) cancelMotion(stage)
        super.onDestroy()
    }

    override fun onCreate(state: Bundle?) {
        super.onCreate(state)
        owner = Store.trackingOwner()
        if (owner == null || (state != null && owner != state.getString("owner"))) {
            finish()
            return
        }
        val releasedYear = releasedWrappedYear(LocalDate.parse(Dates.today()))
        pickedYear = state?.getInt("year")?.takeIf { it in 1..releasedYear }
            ?: intent.getIntExtra("wrappedYear", releasedYear).takeIf { it in 1..releasedYear } ?: releasedYear
        activeSection = Section.entries.firstOrNull { it.name == state?.getString("section") }
        guess = state?.getString("guess")
        pickedMonth = state?.getInt("month", -1)?.takeUnless { it < 0 }
        WindowCompat.setDecorFitsSystemWindows(window, false)
    }

    override fun onResume() {
        super.onResume()
        if (isFinishing) return
        Store.observers.add(refresh)
        refreshHistory()
        if (!isFinishing) soundtrack.resume()
    }

    override fun onPause() {
        soundtrack.pause()
        Store.observers.remove(refresh)
        super.onPause()
    }

    private fun refreshHistory() {
        if (isFinishing || isDestroyed) return
        val account = owner
        if (account == null || account != Store.trackingOwner()) {
            finish()
            return
        }
        val day = LocalDate.parse(Dates.today())
        val habits = Store.habitsFor(account)
        if (::today.isInitialized && day == today && habits == lastHabits) return
        today = day
        lastHabits = habits
        history = Wrapped(habits, day)
        val year = pickedYear ?: releasedWrappedYear(day)
        val recap = history.recap(year)
        if (!opened && recap.logs == 0L && recap.sleep == null) {
            finish()
            return
        }
        render()
        if (!opened) {
            opened = true
            getSharedPreferences("wrapped", MODE_PRIVATE).edit().putBoolean("seen:$account:$year", true).apply()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        outState.putString("owner", owner)
        pickedYear?.let { outState.putInt("year", it) }
        outState.putString("section", activeSection?.name)
        outState.putString("guess", guess)
        pickedMonth?.let { outState.putInt("month", it) }
        super.onSaveInstanceState(outState)
    }

    private val number get() = NumberFormat.getIntegerInstance()
    private fun share(part: Long, total: Long) = NumberFormat.getPercentInstance().apply {
        maximumFractionDigits = 1
    }.format(part.toDouble() / total)
    private fun date(day: LocalDate) = day.format(DateTimeFormatter.ofPattern("MMM\u00a0d"))
    private fun range(streak: WrappedStreak) =
        if (streak.start == streak.end) date(streak.start) else "${date(streak.start)} – ${date(streak.end)}"
    private fun month(index: Int, style: TextStyle = TextStyle.FULL) =
        Month.of(index + 1).getDisplayName(style, Locale.getDefault())
    private fun quantity(value: Number, noun: String, plural: String = noun + "s") =
        "${number.format(value)} ${if (value.toLong() == 1L) noun else plural}"

    private fun stack() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun control(
        text: String,
        filled: Boolean = false,
        choice: Boolean = false,
        section: Section = activeSection ?: Section.OVERVIEW,
        action: () -> Unit,
    ) = Button(this).apply {
        val ink = section.ink
        val surface = section.surface
        this.text = text
        isAllCaps = false
        textSize = 14f
        typeface = Theme.medium
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(48)
        minimumHeight = dp(48)
        setPadding(dp(10), dp(4), dp(10), dp(4))
        val paperButton = section == Section.COVER || section == Section.RECAP
        setTextColor(if (filled && paperButton) WrappedPrint.paper else if (filled) surface else ink)
        background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(if (choice) 0x48f8d779 else if (filled) 0x40161812 else 0x30ffffff),
            if (choice) Theme.bordered(WrappedPrint.paper, ink, 0f, dp(1))
            else Theme.bordered(if (filled && paperButton) WrappedPrint.ink else if (filled) ink else surface, ink, dp(24).toFloat(), dp(1)),
            null,
        )
        setOnClickListener { action() }
    }

    private fun headerAction(resource: Int, description: String, tint: Int = ink, action: () -> Unit) =
        iconAction(resource, description, action = action).apply {
            setColorFilter(tint)
            background = android.graphics.drawable.RippleDrawable(
                ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 36)),
                null,
                Theme.shape(0xffffffff.toInt(), dp(8).toFloat()),
            )
        }

    private fun calendar(recap: WrappedRecap, ink: Int, accent: Int, playMotion: Boolean) = object : View(this) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        private val months = (1..12).map { LocalDate.of(recap.year, it, 1) }
        private val peak = recap.busiestDay?.logs ?: 1L
        private val calendarInk = ink
        private var fill = if (playMotion) 0f else 1f
        private val reveal = ValueAnimator.ofFloat(0f, 1f).apply {
            duration = 500
            startDelay = 60
            interpolator = PathInterpolator(.23f, 1f, .32f, 1f)
            addUpdateListener {
                fill = it.animatedValue as Float
                invalidate()
            }
        }
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (playMotion) reveal.start()
        }
        override fun onDetachedFromWindow() {
            reveal.cancel()
            super.onDetachedFromWindow()
        }
        private fun cell(width: Int) = ((width / 4f - dp(10)) / 7).coerceIn(1f, dp(13).toFloat())
        private fun rowHeight(width: Int) = dp(21) + cell(width) * 6
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            setMeasuredDimension(width, (rowHeight(width) * 3).toInt())
        }
        override fun onDraw(canvas: Canvas) {
            val size = cell(width)
            months.forEachIndexed { index, month ->
                val left = index % 4 * width / 4f
                val top = index / 4 * rowHeight(width)
                paint.color = calendarInk
                paint.typeface = Theme.semibold
                paint.textSize = dp(11).toFloat()
                canvas.drawText(month.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()), left, top + dp(12), paint)
                val offset = month.dayOfWeek.value - 1
                for (i in 0 until month.lengthOfMonth()) {
                    val day = month.plusDays(i.toLong())
                    if (day > today) break
                    val count = recap.dailyTotals[day] ?: 0L
                    val shade = if (count == 0L) 0 else (86 + 169 * ceil(count.toDouble() * 4 / peak) / 4).toInt()
                    paint.color = if (count == 0L) 0xffe0d5bc.toInt() else accent
                    if (count > 0L) {
                        val wave = ((fill * 470 - index * 20 - i * 3) / 100).coerceIn(.42f, 1f)
                        paint.alpha = (shade * wave).toInt()
                    }
                    val column = (offset + i) % 7
                    val row = (offset + i) / 7
                    val x = left + column * size
                    val y = top + dp(17) + row * size
                    canvas.drawRoundRect(x, y, x + size - 1, y + size - 1, 2f, 2f, paint)
                }
            }
        }
    }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

    private fun chapterPrint(color: Int, circular: Boolean) = object : View(this) {
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = color
            alpha = 20
            style = Paint.Style.STROKE
        }
        override fun onDraw(canvas: Canvas) {
            canvas.save()
            canvas.translate(width + dp(20).toFloat(), dp(95).toFloat())
            repeat(3) { index ->
                canvas.save()
                canvas.rotate(if (index == 1) -8f else 6f)
                val radius = dp(100 + index * 35).toFloat()
                paint.strokeWidth = dp(5 + index * 5).toFloat()
                if (circular) canvas.drawArc(-radius, -radius, radius, radius, 0f, 270f, false, paint)
                else canvas.drawRect(-radius, -radius, radius, radius, paint)
                canvas.restore()
            }
            canvas.restore()
        }
    }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

    private fun render(announce: String? = null, direction: Int = 1, swipe: Boolean = false) {
        chapterAnimators.toList().forEach { it.cancel() }
        chapterAnimators.clear()
        if (::stage.isInitialized) cancelMotion(stage)
        val playMotion = ValueAnimator.areAnimatorsEnabled() && (announce != null || !::scroll.isInitialized)
        clearPreview()
        val departing = if (playMotion && ::sheet.isInitialized && sheet.isLaidOut) sheet else null
        val outgoingBounds = departing?.let { Rect(it.left, it.top, it.right, it.bottom) }
        val focused = currentFocus?.tag as? String
        val year = pickedYear ?: releasedWrappedYear(today)
        val recap = history.recap(year)
        val current = year == today.year
        val winner = recap.leaders.firstOrNull()
        val canGuess = recap.hasGuess
        val highlights = recap.highlights
        val sections = buildList {
            if (recap.hasStory || (recap.sleep?.nights ?: 0) >= 2) add(Section.COVER)
            if (recap.logs > 0 || recap.sleep == null) add(Section.OVERVIEW)
            if (highlights.firstMark != null) add(Section.FIRST)
            if (recap.hasStory) add(Section.ACTIVITY)
            if (highlights.doubleAct != null) add(Section.DUO)
            if (highlights.peakDay != null) add(Section.PEAK)
            if (recap.hasMonths) add(Section.MONTHS)
            if (highlights.rhythm != null) add(Section.RHYTHM)
            if (recap.hasWeekdays) add(Section.WEEKDAYS)
            if (highlights.comeback != null) add(Section.COMEBACK)
            if (recap.hasStreak) add(Section.STREAK)
            if (recap.sleep != null) add(Section.SLEEP)
            if (recap.hasStory) add(Section.RECAP)
        }
        val position = sections.indexOf(activeSection).coerceAtLeast(0)
        val section = sections[position]
        activeSection = section
        val guessing = section == Section.ACTIVITY && canGuess && guess == null
        fun chapterLabel(item: Section) = if (item == Section.ACTIVITY && !canGuess) "Top" else item.title
        WindowCompat.getInsetsController(window, window.decorView).apply {
            val lightSurface = section != Section.STREAK && section != Section.RECAP && section != Section.SLEEP
            isAppearanceLightStatusBars = lightSurface
            isAppearanceLightNavigationBars = lightSurface
        }
        window.statusBarColor = surface
        window.navigationBarColor = surface

        fun navigate(target: Int, swipeTurn: Boolean = false) {
            if (target !in sections.indices || target == position) return
            if (canGuess && guess == null && target > sections.indexOf(Section.ACTIVITY)) guess = ""
            val direction = if (target > position) 1 else -1
            activeSection = sections[target]
            render("${chapterLabel(sections[target])}, step ${target + 1} of ${sections.size}", direction, swipeTurn)
        }

        fun reveal(choice: String) {
            scroll.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            guess = choice
            val feedback = when (choice) {
                "" -> "Most logged"
                winner?.id -> "You got it"
                else -> "Your most logged activity"
            }
            render("$feedback: ${winner?.name}, ${quantity(winner?.logs ?: 0, "log")}")
        }

        val root = stack()
        val frame = FrameLayout(this).apply {
            setBackgroundColor(surface)
            addView(root, FrameLayout.LayoutParams(-1, -1))
        }
        ViewCompat.setOnApplyWindowInsetsListener(root) { view, insets ->
            val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
            view.setPadding(bars.left + dp(16), bars.top + dp(6), bars.right + dp(16), bars.bottom + dp(8))
            insets
        }
        if (sections.size > 1) {
            root.addView(row().apply {
                sections.forEachIndexed { index, item ->
                    val currentSection = index == position
                    addView(FrameLayout(this@WrappedActivity).apply {
                        tag = "step-${item.name}"
                        isSelected = currentSection
                        isFocusable = true
                        contentDescription = "${chapterLabel(item)}, step ${index + 1} of ${sections.size}"
                        val barColor = when {
                            currentSection -> ink
                            index < position -> ColorUtils.blendARGB(surface, ink, .62f)
                            else -> ColorUtils.blendARGB(surface, ink, .26f)
                        }
                        addView(View(context).apply {
                            background = Theme.shape(barColor, if (currentSection) dp(3).toFloat() else 0f)
                        }, FrameLayout.LayoutParams(-1, dp(if (currentSection) 6 else 3), Gravity.CENTER).apply {
                            marginStart = dp(2)
                            marginEnd = dp(2)
                        })
                        setOnClickListener { navigate(index) }
                    }, LinearLayout.LayoutParams(0, dp(48), 1f))
                }
            })
        }

        root.addView(row().apply {
            addView(stack().apply {
                addView(label("LogIt Wrapped", 17f, ink).apply {
                    typeface = Theme.semibold
                    setPadding(0, 0, 0, 0)
                })
                if (sections.size > 1) addView(label("${position + 1}/${sections.size}", 11f, muted).apply {
                    setPadding(0, 0, 0, 0)
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                })
            }, LinearLayout.LayoutParams(0, -2, 1f))
            addView(row().apply {
                musicButton = headerAction(R.drawable.ic_wrapped_volume_off, "Play soundtrack") { soundtrack.toggle() }
                addView(musicButton, LinearLayout.LayoutParams(dp(44), dp(48)))
                skipSongButton = headerAction(R.drawable.ic_wrapped_next, "Next song") { soundtrack.next() }
                addView(skipSongButton, LinearLayout.LayoutParams(dp(44), dp(48)))
            })
            updateSoundControls()
            addView(headerAction(R.drawable.ic_close, "Close Wrapped", tint = muted) { finish() },
                LinearLayout.LayoutParams(dp(48), dp(48)).apply { marginStart = dp(8) })
        })

        fun buildPage(section: Section, preview: Boolean): ChapterPage {
            val animateContents = playMotion && !swipe && !preview
            val ink = section.ink
            val surface = section.surface
            val accent = section.accent
            val muted = ColorUtils.blendARGB(ink, surface, .2f)
            val wash = ColorUtils.blendARGB(surface, ink, .09f)
            val excludedSwipeTargets = mutableListOf<View>()
            var slideHeading: TextView? = null
            var heroStat: View? = null
            fun control(text: String, filled: Boolean = false, choice: Boolean = false, action: () -> Unit) =
                this@WrappedActivity.control(text, filled, choice, section, action)

            val scroll = ScrollView(this).apply {
                isFillViewport = true
                clipToPadding = false
                isVerticalFadingEdgeEnabled = true
                setFadingEdgeLength(dp(9))
                scrollBarSize = dp(2)
            }
            val content = stack().apply {
                gravity = if (section == Section.COVER) Gravity.TOP else Gravity.CENTER_VERTICAL
                setPadding(dp(4), dp(if (section == Section.COVER) 16 else 12), dp(4), dp(12))
            }
            scroll.addView(content, ViewGroup.LayoutParams(-1, -2))
            val sheet = object : FrameLayout(this) {
                override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
                    preview || super.onInterceptTouchEvent(event)

                override fun onTouchEvent(event: MotionEvent): Boolean =
                    preview || super.onTouchEvent(event)
            }.apply {
                setBackgroundColor(surface)
                if (section != Section.COVER) addView(
                    chapterPrint(accent, section == Section.STREAK || section == Section.SLEEP).apply {
                        if (animateContents) arrive(this, 0L, 420L, rise = 8)
                    },
                    FrameLayout.LayoutParams(-1, -1),
                )
                addView(scroll, FrameLayout.LayoutParams(-1, -1))
            }

            fun lineText(text: String, size: Float = 16f, color: Int = ink, bold: Boolean = false) {
                content.addView(label(text, size, color).apply {
                    if (bold) typeface = Theme.semibold
                })
            }
            fun title(text: String, size: Float = 30f) {
                content.addView(label(text, size, ink).apply {
                    typeface = posterTypeface
                    letterSpacing = -.048f
                    includeFontPadding = false
                    if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
                    slideHeading = this
                })
            }
            fun hero(text: String, size: Float = 55f) {
                content.addView(label(text, size, accent).apply {
                    typeface = posterTypeface
                    letterSpacing = -.065f
                    includeFontPadding = false
                    heroStat = this
                })
            }
            fun leaderboard(leaders: List<WrappedLeader>, topLogs: Long? = null) {
                leaders.forEach { leader ->
                    content.addView(row().apply {
                        addView(label(leader.name, 15f, ink), LinearLayout.LayoutParams(0, -2, 1f))
                        addView(label(quantity(leader.logs, "log"), 14f, muted).apply { setPadding(dp(8), 0, 0, 0) })
                    })
                    if (topLogs != null) {
                        content.addView(object : View(this) {
                            private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
                            override fun onDraw(canvas: Canvas) {
                                paint.color = wash
                                canvas.drawRoundRect(0f, 0f, width.toFloat(), height.toFloat(), height / 2f, height / 2f, paint)
                                paint.color = WrappedPrint.cobalt
                                val extent = (leader.logs.toDouble() / topLogs * width).toFloat()
                                canvas.drawRoundRect(0f, 0f, extent, height.toFloat(), height / 2f, height / 2f, paint)
                            }
                        }.apply {
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            if (animateContents) {
                                pivotX = 0f
                                scaleX = .12f
                                animate().scaleX(1f).setDuration(400).setStartDelay(130)
                                    .setInterpolator(PathInterpolator(.23f, 1f, .32f, 1f)).start()
                            }
                        }, LinearLayout.LayoutParams(-1, dp(3)).apply { bottomMargin = dp(5) })
                    }
                }
            }
            if (section == Section.OVERVIEW) {
                lineText(if (current) "Year to date · Through ${date(today)}" else "January to December $year", 13f, muted)
            }
            when (section) {
                Section.COVER -> {
                    val compact = resources.configuration.screenHeightDp <= 650
                    val coverSize = if (compact) 47f else 59f
                    title("Your year\nin logs.", if (resources.configuration.fontScale > 1.3f) coverSize * .83f else coverSize)
                    content.addView(FrameLayout(this).apply {
                        tag = "story-art"
                        addView(ImageView(context).apply {
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            scaleType = ImageView.ScaleType.CENTER_CROP
                            setImageResource(R.drawable.wrapped_print)
                            if (animateContents) {
                                translationX = -dp(64).toFloat()
                                arrive(this, 90, 1150, rise = 64, tilt = -9f, scale = 1.14f)
                                animate().translationX(0f)
                            }
                        }, FrameLayout.LayoutParams(-1, -1))
                        addView(stack().apply {
                            rotation = -6f
                            setPadding(dp(10), dp(7), dp(10), dp(7))
                            setBackgroundColor(WrappedPrint.ink)
                            addView(label(year.toString(), if (compact) 47f else 59f, WrappedPrint.paper).apply {
                                typeface = posterTypeface
                                includeFontPadding = false
                                letterSpacing = -.07f
                            })
                            if (current) addView(label("Through ${date(today)}", 12f, WrappedPrint.paper))
                            if (animateContents) arrive(this, 480, 700, rise = -24, tilt = 9f, scale = 1.15f)
                        }, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                            marginEnd = dp(8)
                        })
                    }, LinearLayout.LayoutParams(-1, dp(if (compact) 252 else 318)).apply { topMargin = dp(10) })
                }
                Section.OVERVIEW -> {
                    title(if (recap.logs == 0L) "No logs in $year" else "You logged on")
                    if (recap.logs > 0) {
                        hero(number.format(recap.days), if (resources.configuration.screenHeightDp <= 650) 58f else 76f)
                        lineText(if (recap.days == 1) "day" else "days", 19f, ink, bold = true)
                        lineText("${quantity(recap.logs, "log")} across ${quantity(recap.activities, "activity", "activities")}.")
                        if (recap.hasStory) {
                            content.addView(calendar(recap, ink, accent, animateContents), LinearLayout.LayoutParams(-1, -2).apply {
                                topMargin = dp(10)
                            })
                            lineText("Brighter squares mean more logs.", 12f, muted)
                        }
                        if (recap.days == 1) recap.busiestDay?.let { day ->
                            lineText(date(day.day))
                            leaderboard(recap.leaders)
                            if (recap.activities > recap.leaders.size) {
                                lineText("And ${quantity(recap.activities - recap.leaders.size, "more activity", "more activities")}.", 13f, muted)
                            }
                        }
                        if (!recap.hasStory) lineText("Includes activities you still track.", 13f, muted)
                    } else if (history.years.any { it < year }) {
                        val previous = history.years.first { it < year }
                        content.addView(control("View $previous recap") {
                            pickedYear = previous
                            activeSection = null
                            guess = null
                            pickedMonth = null
                            render("$previous recap")
                        })
                    } else {
                        lineText("Log an activity to start building your recap.")
                    }
                }
                Section.ACTIVITY -> if (winner != null) {
                    if (canGuess && guess == null) {
                        title("What did you log most?")
                        lineText("Choose an activity to reveal the result.", 15f, muted)
                        recap.leaders.sortedBy { it.id }.forEachIndexed { index, leader ->
                            content.addView(control(leader.name, choice = true) { reveal(leader.id) }.apply {
                                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                                val tile = Theme.shape(WrappedPrint.paper, 0f).apply {
                                    setStroke(dp(1), WrappedPrint.ink)
                                    setBounds(0, 0, dp(17), dp(17))
                                }
                                setCompoundDrawablesRelative(tile, null, null, null)
                                compoundDrawablePadding = dp(11)
                                contentDescription = leader.name
                                tag = "story-art"
                                if (animateContents) arrive(this, 40L + index * 36L, 300, rise = 9, tilt = 2f)
                            }.also(excludedSwipeTargets::add), LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                        }
                    } else {
                        title("Your most-logged activity")
                        if (canGuess && !guess.isNullOrEmpty()) {
                            val picked = recap.leaders.firstOrNull { it.id == guess }
                            if (picked != null) lineText(if (picked.id == winner.id) "You got it." else "You picked ${picked.name}.", 15f, muted)
                        }
                        if (recap.leadersTied == 1) {
                            content.addView(WrappedActivityCard(
                                this, winner.name,
                                "${quantity(winner.logs, "log")} · ${share(winner.logs, recap.logs)} of your logs",
                                quantity(winner.streak.days, "day"), range(winner.streak), winner.streak.days,
                            ).apply {
                                tag = "story-art"
                                if (animateContents) {
                                    cameraDistance = dp(1400).toFloat()
                                    rotationY = -22f
                                    arrive(this, 75, 460, rise = 22, tilt = -4f, scale = .96f)
                                    animate().rotationY(0f)
                                }
                            }.also(excludedSwipeTargets::add), LinearLayout.LayoutParams(-1, -2).apply {
                                topMargin = dp(12)
                                bottomMargin = dp(10)
                            })
                        } else {
                            content.addView(stack().apply {
                                setPadding(dp(15), dp(10), dp(15), dp(10))
                                background = Theme.bordered(WrappedPrint.cobalt, WrappedPrint.ink, 0f, dp(1))
                                addView(label("${recap.leadersTied} activities tied", 30f, WrappedPrint.paper).apply {
                                    typeface = Theme.semibold
                                })
                                addView(label("${quantity(winner.logs, "log")} each", 15f, WrappedPrint.paper))
                            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(10) })
                        }
                        leaderboard(recap.leaders.drop(if (recap.leadersTied > 1) 0 else 1), winner.logs)
                        if (recap.leadersTied > recap.leaders.size) {
                            val remaining = quantity(recap.leadersTied - recap.leaders.size, "more activity", "more activities")
                            lineText("And $remaining tied.", 13f, muted)
                        }
                    }
                }
                Section.STREAK -> {
                    val streak = checkNotNull(recap.streak)
                    val activity = checkNotNull(recap.activityStreak)
                    title("Longest streak")
                    val compact = resources.configuration.screenHeightDp <= 650
                    hero(number.format(streak.days), if (compact) 64f else 78f)
                    lineText("days in a row", 21f, ink, bold = true)
                    lineText(range(streak), 15f, ink, bold = true)
                    lineText("At least one log each day", 14f, muted)
                    val stamps = minOf(streak.days, 28)
                    val stampsPerRow = if (stamps > 14) 14 else stamps
                    for (start in 0 until stamps step stampsPerRow) {
                        content.addView(row().apply {
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                            setPadding(0, dp(2), 0, 0)
                            tag = "story-art"
                            for (index in start until minOf(start + stampsPerRow, stamps)) {
                                addView(View(this@WrappedActivity).apply {
                                    setBackgroundColor(if (index % 4 == 0) WrappedPrint.paper else accent)
                                    if (animateContents) {
                                        arrive(this, 70L + index * 7L, 360, rise = -12, tilt = -7f, scale = .9f)
                                    }
                                }, LinearLayout.LayoutParams(dp(16), dp(16)).apply { marginEnd = dp(4) })
                            }
                        })
                    }
                    content.addView(stack().apply {
                        setPadding(dp(9), dp(4), dp(9), dp(4))
                        setBackgroundColor(WrappedPrint.paper)
                        if (activity.streak == streak) {
                            addView(label("${activity.name} was logged every day of this streak.", 14f, WrappedPrint.ink))
                        } else {
                            addView(label(activity.name, 16f, WrappedPrint.ink).apply { typeface = Theme.semibold })
                            addView(label("Best streak for one activity · ${quantity(activity.streak.days, "day")} · ${range(activity.streak)}", 13f, WrappedPrint.ink))
                        }
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

                }
                Section.MONTHS -> {
                    val peaks = recap.busiestMonths
                    val peakLogs = recap.months[peaks.first()]
                    title(if (peaks.size > 1) "Months tied for most logs" else "Most logged month")
                    hero(if (peaks.size > 2) "${peaks.size} months tied" else peaks.joinToString(" & ") { month(it) }, 40f)
                    lineText(quantity(peakLogs, "log") + if (peaks.size > 1) " each" else "")
                    val availableMonths = 0 until (if (current) today.monthValue else 12)
                    val initial = pickedMonth?.takeIf { it in availableMonths } ?: peaks.first()
                    fun caption(index: Int): String {
                        val count = quantity(recap.months[index], "log")
                        return "${month(index)} · $count" + if (current && index == today.monthValue - 1) " so far" else ""
                    }
                    val monthLabels = mutableListOf<TextView>()
                    val monthControls = mutableListOf<View>()
                    lateinit var picker: Button
                    fun select(index: Int) {
                        if (!preview) pickedMonth = index
                        picker.text = "${caption(index)}  ⌄"
                        monthControls.forEachIndexed { month, view -> view.isSelected = month == index }
                        monthLabels.forEachIndexed { month, view ->
                            view.setTextColor(if (month == index) accent else muted)
                            view.paint.isUnderlineText = month == index
                            view.invalidate()
                        }
                    }
                    content.addView(row().apply {
                        recap.months.forEachIndexed { index, logs ->
                            val available = index in availableMonths
                            addView(stack().apply {
                                gravity = Gravity.CENTER_HORIZONTAL
                                if (available) {
                                    contentDescription = caption(index)
                                    isFocusable = true
                                    setOnClickListener { select(index) }
                                    excludedSwipeTargets.add(this)
                                } else importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                                addView(LinearLayout(this@WrappedActivity).apply {
                                    gravity = Gravity.BOTTOM
                                    if (available && logs > 0) addView(View(this@WrappedActivity).apply {
                                        setBackgroundColor(if (index in peaks) accent else 0xffc77960.toInt())
                                        if (animateContents) {
                                            scaleY = .25f
                                            addOnLayoutChangeListener { view, _, _, _, _, _, _, _, _ ->
                                                view.pivotY = view.height.toFloat()
                                            }
                                            animate().scaleY(1f).setDuration(420)
                                                .setStartDelay(40L + index * 16L)
                                                .setInterpolator(PathInterpolator(.23f, 1f, .32f, 1f)).start()
                                        }
                                    }, LinearLayout.LayoutParams(-1, dp((64.0 * logs / peakLogs).toInt().coerceAtLeast(2))))
                                }, LinearLayout.LayoutParams(-1, dp(64)).apply { marginStart = dp(1); marginEnd = dp(1) })
                                addView(View(this@WrappedActivity).apply { setBackgroundColor(muted) }, LinearLayout.LayoutParams(-1, dp(1)))
                                monthControls.add(this)
                                addView(label(month(index, TextStyle.NARROW), 11f, muted).apply {
                                    gravity = Gravity.CENTER
                                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                }.also(monthLabels::add))
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                        }
                    })
                    if (current) lineText("${month(today.monthValue - 1)} counted through ${date(today)}.", 13f, muted)
                    lineText("Month details", 13f, muted)
                    picker = control(caption(initial)) {
                        PrettyDialog.Builder(this)
                            .setTitle("Month details")
                            .setItems(availableMonths.map(::caption).toTypedArray()) { _, index -> select(index) }
                            .show()
                    }.also(excludedSwipeTargets::add)
                    content.addView(picker, LinearLayout.LayoutParams(-1, -2))
                    select(initial)
                }
                Section.WEEKDAYS -> {
                    val report = requireNotNull(recap.weekdays)
                    fun weekday(index: Int) = DayOfWeek.of(index + 1).getDisplayName(TextStyle.FULL, Locale.getDefault())
                    title("Your quietest weekdays", 17f)
                    hero(when {
                        report.quiet == 0 -> "You logged every day"
                        report.days < 14 -> "A short stretch of history"
                        report.quietest.size == 7 -> "Every weekday tied"
                        report.quietest.size == 1 -> weekday(report.quietest.single())
                        else -> "${report.quietest.size} weekdays tied"
                    }, 33f)
                    val period = if (report.start == report.end) date(report.start)
                        else "${date(report.start)} to ${date(report.end)}"
                    lineText("$period · ${quantity(report.days, "completed date")}", 13f, muted)
                    content.addView(stack().apply {
                        setPadding(dp(10), dp(4), dp(10), dp(4))
                        setBackgroundColor(WrappedPrint.paper)
                        addView(row().apply {
                            addView(label("Weekday", 12f, ink), LinearLayout.LayoutParams(0, -2, 1f))
                            addView(label("Dates without logs", 12f, ink))
                        })
                        report.weekdays.filter { it.dates > 0 }.forEachIndexed { index, item ->
                            addView(row().apply {
                                minimumHeight = dp(26)
                                contentDescription = "${weekday(item.index)}. ${item.quiet} of ${item.dates} dates without logs."
                                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                                val peak = item.index in report.quietest
                                val color = if (peak) accent else ink
                                addView(label(weekday(item.index), 14f, color).apply {
                                    if (peak) typeface = Theme.semibold
                                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                }, LinearLayout.LayoutParams(0, -2, 2f))
                                addView(LinearLayout(this@WrappedActivity).apply {
                                    setBackgroundColor(0x201c1713)
                                    weightSum = item.dates.toFloat()
                                    if (item.quiet > 0) addView(View(this@WrappedActivity).apply {
                                        setBackgroundColor(color)
                                        if (animateContents) {
                                            pivotX = 0f
                                            scaleX = .22f
                                            animate().scaleX(1f).setStartDelay(60L + index * 24L).setDuration(360).start()
                                        }
                                    }, LinearLayout.LayoutParams(0, -1, item.quiet.toFloat()))
                                }, LinearLayout.LayoutParams(0, dp(6), 2f))
                                addView(label("${item.quiet}/${item.dates}", 14f, color).apply {
                                    gravity = Gravity.END
                                    if (peak) typeface = Theme.semibold
                                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                }, LinearLayout.LayoutParams(0, -2, 1f))
                            })
                        }
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8); bottomMargin = dp(6) })
                    lineText("Completed dates since your first log. A missing log is not a missed activity.", 13f, muted)
                    if (report.days < 14) lineText("Quietest weekdays are ranked after two full weeks.", 13f, muted)
                }
                Section.SLEEP -> {
                    val sleep = checkNotNull(recap.sleep)
                    title(if (sleep.nights == 1) "A night for the record" else "The long and short of sleep")
                    fun duration(minutes: Int) = "${minutes / 60}h ${minutes % 60}m"
                    fun spoken(minutes: Int) = "${quantity(minutes / 60, "hour")} ${quantity(minutes % 60, "minute")}"
                    val same = sleep.shortest.minutes == sleep.longest.minutes
                    content.addView(stack().apply {
                        tag = "story-art"
                        setPadding(dp(16), dp(16), dp(16), dp(16))
                        setBackgroundColor(WrappedPrint.paper)
                        addView(label(if (sleep.nights == 1) "Your one recorded night" else "Longest recorded sleep", 14f, WrappedPrint.ink))
                        addView(label(duration(sleep.longest.minutes), 52f, 0xff4a3577.toInt()).apply {
                            typeface = posterTypeface
                            contentDescription = spoken(sleep.longest.minutes)
                        })
                        addView(label("${date(sleep.longest.day)}${if (sleep.longest.ties > 1) " · Earliest of ${quantity(sleep.longest.ties, "tied night")}" else ""}", 14f, WrappedPrint.ink))
                        if (sleep.nights > 1 && same) addView(label("All saved nights round to this duration.", 14f, WrappedPrint.ink))
                        if (animateContents) arrive(this, 60L, 380, rise = 12, tilt = -2f)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
                    if (sleep.nights > 1 && !same) content.addView(stack().apply {
                        tag = "story-art"
                        setPadding(dp(16), dp(12), dp(16), dp(12))
                        setBackgroundColor(WrappedPrint.orange)
                        addView(label("Shortest recorded sleep", 14f, WrappedPrint.ink))
                        addView(label(duration(sleep.shortest.minutes), 34f, WrappedPrint.ink).apply {
                            typeface = posterTypeface; contentDescription = spoken(sleep.shortest.minutes)
                        })
                        addView(label("${date(sleep.shortest.day)}${if (sleep.shortest.ties > 1) " · Earliest of ${quantity(sleep.shortest.ties, "tied night")}" else ""}", 13f, WrappedPrint.ink))
                        if (animateContents) arrive(this, 135L, 380, rise = 9, tilt = 2f)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12) })
                    if (sleep.nights > 1) lineText("Average saved duration · ${duration(sleep.averageMinutes)}", 17f, ink, bold = true)
                    val estimateNote = if (sleep.estimated > 0) " · Includes estimates" else ""
                    lineText(quantity(sleep.nights, "saved night") + estimateNote, 13f, muted)
                }
                Section.FIRST -> {
                    val first = highlights.firstMark!!
                    title("Your first mark.")
                    lineText("Where this year began", 15f, muted)
                    hero(date(first.day), 52f)
                    lineText(first.names.take(2).joinToString(" + "), 23f, ink, bold = true)
                    if (first.names.size > 2) lineText("And ${quantity(first.names.size - 2, "more activity", "more activities")}.")
                }
                Section.DUO -> {
                    val duo = highlights.doubleAct!!
                    title("A familiar double act.")
                    lineText("Your top two activities by logs", 15f, muted)
                    lineText("${quantity(duo.days, "day")} with logs for both", 21f, ink, bold = true)
                    duo.names.forEachIndexed { index, name ->
                        content.addView(label(name, 22f, if (index == 0) ink else surface).apply {
                            tag = "story-art"
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            contentDescription = name
                            setPadding(dp(14), dp(10), dp(14), dp(10))
                            setBackgroundColor(if (index == 0) WrappedPrint.paper else accent)
                            if (animateContents) arrive(this, 70L + index * 75L, 350, rise = 12, tilt = if (index == 0) -2f else 2f)
                        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); if (index > 0) marginStart = dp(20) })
                    }
                }
                Section.PEAK -> {
                    val peakDay = highlights.peakDay!!
                    title("Most logs in a day")
                    hero(number.format(peakDay.logs), 78f)
                    lineText("logs on ${date(peakDay.day)}", 22f, ink, bold = true)
                    lineText(peakDay.names.take(2).joinToString(" + "), 18f, ink)
                    if (peakDay.names.size > 2) lineText("And ${quantity(peakDay.names.size - 2, "more activity", "more activities")}.")
                    if (peakDay.ties > 1) lineText("Earliest of ${number.format(peakDay.ties)} tied dates.", 13f, muted)
                }
                Section.COMEBACK -> {
                    val comeback = highlights.comeback!!
                    title("Your longest gap between logs")
                    hero(comeback.days.toString(), 72f)
                    lineText("days without logs", 19f, ink)
                    lineText("${date(comeback.start.plusDays(1))} to ${date(comeback.end.minusDays(1))}", 16f, muted)
                    if (comeback.ties > 1) lineText("Earliest of ${number.format(comeback.ties)} equally long gaps.", 13f, muted)
                    lineText("Next log on ${date(comeback.end)}", 25f, ink, bold = true)
                    lineText("${quantity(comeback.logs, "log")} on that date.", 17f, ink)
                }
                Section.RHYTHM -> {
                    val rhythm = highlights.rhythm!!
                    val period = checkNotNull(recap.weekdays)
                    val difference = rhythm.weekday.logged * rhythm.weekend.dates - rhythm.weekend.logged * rhythm.weekday.dates
                    val similar = abs(difference) * 50 < rhythm.weekday.dates * rhythm.weekend.dates
                    title(if (similar) "Similar logging rates" else if (difference > 0) "More often on weekdays" else "More often on weekends")
                    lineText("${date(period.start)} to ${date(period.end)} · Completed days", 14f, muted)
                    listOf("Weekdays" to rhythm.weekday, "Weekends" to rhythm.weekend).forEach { (name, group) ->
                        lineText(name, 19f, ink, bold = true)
                        hero(NumberFormat.getPercentInstance().apply { maximumFractionDigits = 1 }.format(group.logged.toDouble() / group.dates), 56f)
                        lineText("${number.format(group.logged)} of ${quantity(group.dates, "day")} with logs", 15f, muted)
                    }
                    lineText("Rates count days with at least one saved log.", 13f, muted)
                }
                Section.RECAP -> {
                    fun posterText(text: String, size: Float, color: Int, strong: Boolean = false) =
                        label(text, size, color).apply {
                            setPadding(0, dp(1), 0, dp(1))
                            includeFontPadding = false
                            if (strong) typeface = posterTypeface
                        }
                    val poster = stack().apply {
                        tag = "story-art"
                        setBackgroundColor(WrappedPrint.paper)
                        setPadding(dp(12), dp(10), dp(12), dp(10))
                    }
                    fun rule() = object : View(this) {
                        private val pen = Paint().apply {
                            color = 0x8048392c.toInt()
                            strokeWidth = dp(1).toFloat()
                            pathEffect = DashPathEffect(floatArrayOf(dp(4).toFloat(), dp(3).toFloat()), 0f)
                        }
                        override fun onDraw(canvas: Canvas) {
                            val middle = height / 2f
                            canvas.drawLine(0f, middle, width.toFloat(), middle, pen)
                        }
                    }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }
                    poster.addView(row().apply {
                        addView(posterText(year.toString(), if (resources.configuration.fontScale >= 1.35f) 39f else 52f, WrappedPrint.ink, strong = true).apply {
                            typeface = posterTypeface
                            letterSpacing = -.085f
                        }, LinearLayout.LayoutParams(0, -2, 1f))
                        val period = if (current) "Your year so far\nThrough ${date(today)}" else "Your year\nin LogIt"
                        addView(posterText(period, 13f, WrappedPrint.ink, strong = true))
                    })
                    poster.addView(rule(), LinearLayout.LayoutParams(-1, dp(1)))
                    winner?.let { leader ->
                        val tied = recap.leadersTied > 1
                        poster.addView(posterText("Most logged", 11f, WrappedPrint.ink, strong = true))
                        val value = if (tied) "${recap.leadersTied} activities tied" else leader.name
                        val total = quantity(leader.logs, "log") + if (tied) " each" else ""
                        val showInline = resources.configuration.fontScale < 1.35f && !tied
                        val band = if (showInline) row() else stack()
                        band.addView(posterText(value, 30f, WrappedPrint.ink, strong = true).apply {
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                        },
                            LinearLayout.LayoutParams(if (showInline) 0 else -1, -2, if (showInline) 1f else 0f))
                        band.addView(posterText(total, 12f, WrappedPrint.ink, strong = true).apply {
                            setPadding(dp(6), dp(3), dp(6), dp(3))

                        }, LinearLayout.LayoutParams(-2, -2))
                        poster.addView(band, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
                        val shownTies = recap.leadersTied.coerceAtMost(2)
                        if (tied) recap.leaders.take(shownTies).forEach {
                            poster.addView(posterText(it.name, 13f, WrappedPrint.ink))
                        }
                        if (recap.leadersTied > shownTies) {
                            val remaining = quantity(recap.leadersTied - shownTies, "more activity", "more activities")
                            poster.addView(posterText("And $remaining tied.", 12f, WrappedPrint.ink))
                        }
                    }
                    listOf(
                        "Days logged" to number.format(recap.days),
                        "Total logs" to number.format(recap.logs),
                        "Longest streak" to quantity(checkNotNull(recap.streak).days, "day"),
                        "Activities logged" to number.format(recap.activities),
                    ).chunked(2).forEach { pair ->
                        poster.addView(rule(), LinearLayout.LayoutParams(-1, dp(1)))
                        poster.addView(row().apply {
                            gravity = Gravity.TOP
                            pair.forEach { (name, value) ->
                                addView(stack().apply {
                                    setPadding(0, dp(5), dp(6), dp(5))
                                    addView(posterText(name, 11f, WrappedPrint.ink))
                                    addView(posterText(value, 22f, WrappedPrint.ink, strong = true))
                                }, LinearLayout.LayoutParams(0, -2, 1f))
                            }
                        })
                    }
                    fun peak(label: String, value: String, note: String?) {
                        poster.addView(rule(), LinearLayout.LayoutParams(-1, dp(1)))
                        poster.addView(stack().apply {
                            setPadding(0, dp(5), 0, dp(4))
                            addView(posterText(label, 11f, WrappedPrint.ink))
                            addView(posterText(value, 14f, WrappedPrint.ink, strong = true))
                            note?.let { addView(posterText(it, 11f, WrappedPrint.ink)) }
                        })
                    }
                    val peaks = recap.busiestMonths
                    if (peaks.isNotEmpty()) {
                        val names = if (peaks.size > 2) "${peaks.size} months tied" else peaks.joinToString(" & ") { month(it) }
                        val label = if (peaks.size > 1) "Peak months" else "Peak month"
                        val count = quantity(recap.months[peaks.first()], "log") + if (peaks.size > 1) " each" else ""
                        peak(label, names, count)
                    }
                    recap.busiestDay?.let { day ->
                        peak("Peak day", "${quantity(day.logs, "log")} on ${date(day.day)}",
                            if (day.ties > 1) "Earliest of ${number.format(day.ties)} tied dates" else null)
                    }
                    if (resources.configuration.fontScale < 1.35f) {
                        poster.addView(rule(), LinearLayout.LayoutParams(-1, dp(1)))
                        poster.addView(stack().apply {
                            val filledMonths = recap.months.indices.filter { recap.months[it] > 0 }
                            contentDescription = "Months with logs: ${filledMonths.joinToString { month(it) }}"
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                            setPadding(0, dp(5), 0, 0)
                            addView(posterText("Months with logs", 10f, WrappedPrint.ink).apply {
                                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            })
                            addView(row().apply {
                                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                                recap.months.take(if (current) today.monthValue else 12).forEachIndexed { index, total ->
                                    addView(stack().apply {
                                        addView(View(context).apply {
                                            background = Theme.bordered(
                                                if (total > 0) WrappedPrint.ink else WrappedPrint.paper,
                                                WrappedPrint.ink, 0f, dp(1),
                                            )
                                        }, LinearLayout.LayoutParams(-1, dp(4)).apply { topMargin = dp(3) })
                                        addView(posterText(month(index, TextStyle.NARROW), 9f, WrappedPrint.ink).apply {
                                            gravity = Gravity.CENTER
                                            maxLines = 1
                                        })
                                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(2) })
                                }
                            })
                        })
                    }
                    if (animateContents) {
                        arrive(poster, 0, 480, rise = -14, tilt = 1f)
                        poster.rotationX = -12f
                        poster.cameraDistance = dp(1400).toFloat()
                        poster.animate().rotationX(0f)
                        poster.children.forEachIndexed { index, view ->
                            if (view !is TextView && view !is LinearLayout) return@forEachIndexed
                            arrive(view, 95L + index.coerceAtMost(12) * 14L, 300, rise = 5)
                        }
                    }
                    content.addView(poster, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                }
            }
            return ChapterPage(sheet, scroll, slideHeading, heroStat, excludedSwipeTargets)
        }

        val page = buildPage(section, preview = false)
        sheet = page.sheet
        scroll = page.scroll
        excludedSwipeTargets = page.excludedSwipeTargets
        chapterViewport = FrameLayout(this).apply {
            addView(sheet, FrameLayout.LayoutParams(-1, -1))
        }
        root.addView(chapterViewport, LinearLayout.LayoutParams(-1, 0, 1f))
        previewFactory = { direction ->
            sections.getOrNull(position + direction)?.let { target ->
                buildPage(target, preview = true).sheet.apply {
                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                    descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                }
            }
        }

        root.addView(row().apply {
            setPadding(0, dp(5), 0, 0)
            if (position > 0) {
                addView(control("←") { navigate(position - 1) }.apply {
                    tag = "previous"
                    contentDescription = "Previous chapter"
                    textSize = 21f
                }, LinearLayout.LayoutParams(dp(48), -2).apply { marginEnd = dp(8) })
            }
            if (section == Section.RECAP) {
                addView(control("Replay") {
                    guess = null
                    pickedMonth = null
                    activeSection = null
                    render("Start, step 1 of ${sections.size}")
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            }
            val next = sections.getOrNull(position + 1)
            val label = when {
                guessing -> "Skip guess"
                next == Section.ACTIVITY && !canGuess -> "See top activities"
                else -> next?.nextLabel ?: "Done"
            }
            addView(control(label, filled = !guessing) {
                when {
                    guessing -> reveal("")
                    next == null -> finish()
                    else -> navigate(position + 1)
                }
            }.apply {
                tag = "next"
                if (section == Section.COVER) setPadding(dp(22), dp(4), dp(22), dp(4))
            }, if (section == Section.COVER) LinearLayout.LayoutParams(-2, -2) else LinearLayout.LayoutParams(0, -2, 1f))
        })
        canSwipeBack = position > 0
        canSwipeForward = position < sections.lastIndex && !guessing
        gestureAction = { direction -> navigate(position + direction, swipeTurn = true) }
        if (!::stage.isInitialized) {
            stage = FrameLayout(this)
            setContentView(stage)
        }
        stage.removeAllViews()
        stage.addView(frame, FrameLayout.LayoutParams(-1, -1))
        val turnDuration = if (swipe) 280L else 320L
        val swipeOffset = if (swipe && departing != null && outgoingBounds != null) {
            direction * outgoingBounds.width() + departing.translationX
        } else null
        if (departing != null && outgoingBounds != null) {
            (departing.parent as? ViewGroup)?.removeView(departing)
            departing.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            chapterViewport.overlay.add(departing)
            departing.layout(outgoingBounds.left, outgoingBounds.top, outgoingBounds.right, outgoingBounds.bottom)
            val width = outgoingBounds.width()
            val startX = departing.translationX
            chapterAnimators.add(ValueAnimator.ofFloat(0f, 1f).apply {
                duration = turnDuration
                interpolator = PathInterpolator(.23f, 1f, .32f, 1f)
                addUpdateListener {
                    val progress = it.animatedValue as Float
                    departing.translationX = startX + (-direction * width - startX) * progress
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        chapterViewport.overlay.remove(departing)
                    }
                })
                start()
            })
        }
        ViewCompat.requestApplyInsets(root)
        if (focused != null) root.findViewWithTag<View>(focused)?.requestFocus()
        if (playMotion) {
            sheet.translationX = swipeOffset ?: (dp(48).toFloat() * direction)
            sheet.animate().translationX(0f).setDuration(turnDuration)
                .setInterpolator(PathInterpolator(.23f, 1f, .32f, 1f)).start()
            if (!swipe && section != Section.COVER) {
                page.hero?.let { arrive(it, 0, 280, rise = 4, scale = .97f) }
            }
        }
        val accessibility = getSystemService(AccessibilityManager::class.java)
        if (announce != null && accessibility?.isEnabled == true) root.post {
            if (accessibility.isTouchExplorationEnabled) {
                page.heading?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
            }
            root.announceForAccessibility(announce)
        }
    }

    private var gestureAction: (Int) -> Unit = {}
    private var canSwipeBack = false
    private var canSwipeForward = false
    private fun canTurn(dx: Float): Boolean = if (dx < 0) canSwipeForward else canSwipeBack
    private var draggingChapter = false
    private fun clearPreview() {
        val preview = previewSheet ?: return
        previewSheet = null
        previewDirection = 0
        preview.animate().cancel()
        (preview.parent as? ViewGroup)?.removeView(preview)
    }

    private fun showPreview(direction: Int, travel: Float) {
        if (previewDirection != direction) {
            clearPreview()
            previewSheet = previewFactory(direction)?.also {
                chapterViewport.addView(it, 0, FrameLayout.LayoutParams(-1, -1))
            }
            previewDirection = direction
        }
        previewSheet?.let {
            it.animate().cancel()
            it.translationX = direction * sheet.width + travel
        }
    }

    private fun settleDrag() {
        if (::sheet.isInitialized) {
            val easing = PathInterpolator(.23f, 1f, .32f, 1f)
            sheet.animate().translationX(0f).setDuration(300).setInterpolator(easing).start()
            previewSheet?.let { preview ->
                preview.animate().translationX((previewDirection * sheet.width).toFloat())
                    .setDuration(300).setInterpolator(easing).withEndAction {
                        if (previewSheet === preview && !draggingChapter) clearPreview()
                    }.start()
            }
        }
        draggingChapter = false
    }
    private fun View.containsTouch(event: MotionEvent): Boolean {
        val bounds = android.graphics.Rect()
        return getGlobalVisibleRect(bounds) && bounds.contains(event.rawX.toInt(), event.rawY.toInt())
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!::scroll.isInitialized) return super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                draggingChapter = false
                gesture = if (scroll.containsTouch(event) && excludedSwipeTargets.none { it.containsTouch(event) }) event.x to event.y else null
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> { gesture = null; settleDrag() }
            MotionEvent.ACTION_MOVE -> {
                val start = gesture
                if (start != null) {
                    val dx = event.x - start.first
                    val dy = event.y - start.second
                    if (!draggingChapter && abs(dy) > dp(12) && abs(dy) > abs(dx)) gesture = null
                    else if (abs(dx) > dp(12) && abs(dx) > abs(dy) * 1.5f) draggingChapter = true
                    if (draggingChapter && ValueAnimator.areAnimatorsEnabled()) {
                        sheet.animate().cancel()
                        val limit = dp(14).toFloat()
                        if (canTurn(dx)) {
                            val width = sheet.width.toFloat()
                            val travel = dx.coerceIn(-width, width)
                            showPreview(if (dx < 0) 1 else -1, travel)
                            sheet.translationX = travel
                        } else {
                            clearPreview()
                            sheet.translationX = (dx * .2f).coerceIn(-limit, limit)
                        }
                    }
                }
            }
            MotionEvent.ACTION_UP -> {
                val start = gesture
                gesture = null
                if (start != null) {
                    val dx = event.x - start.first
                    val dy = event.y - start.second
                    val swipe = abs(dx) > dp(48) && abs(dx) > abs(dy) * 1.5f
                    if (swipe && draggingChapter && canTurn(dx)) {
                        val cancel = MotionEvent.obtain(event)
                        cancel.action = MotionEvent.ACTION_CANCEL
                        super.dispatchTouchEvent(cancel)
                        cancel.recycle()
                        val forward = dx < 0
                        val previous = scroll
                        gestureAction(if (forward) 1 else -1)
                        if (previous === scroll) settleDrag()
                        draggingChapter = false
                        return true
                    }
                }
                if (draggingChapter) settleDrag()
            }
        }
        return super.dispatchTouchEvent(event)
    }
}
