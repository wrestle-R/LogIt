package dev.logit.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.animation.ValueAnimator
import android.app.Activity
import android.content.res.ColorStateList
import android.graphics.Canvas
import android.util.TypedValue
import dev.logit.app.WrappedArtwork.Motif
import android.graphics.DashPathEffect
import androidx.core.graphics.ColorUtils
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.drawable.GradientDrawable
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
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.children
import androidx.core.view.doOnLayout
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
        COVER("Start", WrappedPrint.ink, WrappedPrint.paper, WrappedPrint.orange, ""),
        OVERVIEW("Logs", WrappedPrint.paper, WrappedPrint.ink, WrappedPrint.cobalt, "Start recap"),
        ACTIVITY("Guess", WrappedPrint.yellow, WrappedPrint.ink, WrappedPrint.cobalt, "Guess your top activity"),
        STREAK("Streak", WrappedPrint.ink, WrappedPrint.paper, 0xffff6949.toInt(), "See your streak"),
        MONTHS("Months", WrappedPrint.paper, WrappedPrint.ink, WrappedPrint.cobalt, "See your months"),
        WEEKDAYS("Weekdays", 0xffc7f6cd.toInt(), WrappedPrint.ink, 0xff135f49.toInt(), "See your weekdays"),
        SLEEP("Sleep", 0xff181335.toInt(), 0xfff5efff.toInt(), 0xffc3b0ff.toInt(), "See your sleep"),
        FIRST("First log", WrappedPrint.orange, WrappedPrint.ink, WrappedPrint.ink, "Where it began"),
        DUO("Double act", 0xffc7bcff.toInt(), WrappedPrint.ink, WrappedPrint.cobalt, "Meet your double act"),
        PEAK("Biggest day", WrappedPrint.cobalt, WrappedPrint.paper, WrappedPrint.yellow, "See your biggest day"),
        RHYTHM("Your rhythm", 0xffc7f6cd.toInt(), WrappedPrint.ink, 0xff135f49.toInt(), "Find your rhythm"),
        COMEBACK("Comeback", 0xffff6949.toInt(), WrappedPrint.ink, WrappedPrint.ink, "Your comeback"),
        RECAP("Recap", WrappedPrint.paper, WrappedPrint.ink, WrappedPrint.cobalt, "See your recap"),
    }

    private val surface get() = (activeSection ?: Section.OVERVIEW).surface
    private val ink get() = (activeSection ?: Section.OVERVIEW).ink
    private val muted get() = ColorUtils.blendARGB(ink, surface, .2f)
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
    private lateinit var chrome: FrameLayout
    private lateinit var footerChrome: FrameLayout
    private lateinit var sceneFrame: FrameLayout
    private lateinit var scroll: ScrollView
    private var excludedSwipeTargets = emptyList<View>()
    private var previewFactory: (Int) -> View? = { null }
    private var previewSheet: View? = null
    private var previewDirection = 0

    private data class ChapterPage(
        val sheet: FrameLayout,
        val scroll: ScrollView,
        val heading: TextView?,
        val excludedSwipeTargets: List<View>,
    )
    private val chapterAnimators = mutableListOf<Animator>()
    private val finishEntrances = mutableListOf<() -> Unit>()

    private val easing = PathInterpolator(.23f, 1f, .32f, 1f)

    private fun arrive(
        view: View, delay: Long, duration: Long, rise: Int = 0, shift: Int = 0,
        tilt: Float = 0f, scale: Float = 1f, heightScale: Float = scale,
    ) {
        val finalRotation = view.rotation
        view.alpha = 0f
        view.translationX = dp(shift).toFloat()
        view.translationY = dp(rise).toFloat()
        view.rotation = finalRotation + tilt
        view.scaleX = scale
        view.scaleY = heightScale
        finishEntrances.add {
            view.animate().cancel()
            view.alpha = 1f
            view.translationX = 0f
            view.translationY = 0f
            view.rotation = finalRotation
            view.scaleX = 1f
            view.scaleY = 1f
        }
        view.animate().alpha(1f).translationX(0f).translationY(0f).rotation(finalRotation).scaleX(1f).scaleY(1f)
            .setStartDelay(delay).setDuration(duration).setInterpolator(easing).start()
    }

    private fun finishChapterArt() {
        finishEntrances.forEach { it() }
        finishEntrances.clear()
    }

    private fun cancelMotion(view: View) {
        view.animate().cancel()
        if (view is ViewGroup) view.children.forEach(::cancelMotion)
    }

    override fun onDestroy() {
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
    }

    override fun onPause() {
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
        textSize = if (choice) 23f else 16f
        typeface = Theme.regular
        fontVariationSettings = "'wght' 780"
        letterSpacing = -.025f
        minWidth = 0
        minimumWidth = 0
        minHeight = dp(if (choice) 68 else 54)
        minimumHeight = minHeight
        setPadding(dp(10), dp(4), dp(10), dp(4))
        val coverButton = filled && section == Section.COVER
        setTextColor(if (coverButton) WrappedPrint.ink else if (filled) surface else ink)
        background = android.graphics.drawable.RippleDrawable(
            ColorStateList.valueOf(if (choice) 0x48f8d779 else if (filled) 0x40161812 else 0x30ffffff),
            if (choice) Theme.shape(WrappedPrint.paper, dp(10).toFloat())
            else Theme.bordered(if (coverButton) WrappedPrint.orange else if (filled) ink else surface,
                if (coverButton) WrappedPrint.orange else ink, dp(28).toFloat(), dp(1)),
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
            duration = 625
            startDelay = 85
            addUpdateListener {
                fill = it.animatedValue as Float
                invalidate()
            }
        }
        override fun onAttachedToWindow() {
            super.onAttachedToWindow()
            if (playMotion) {
                reveal.start()
                finishEntrances.add { reveal.end() }
            }
        }
        override fun onDetachedFromWindow() {
            reveal.cancel()
            super.onDetachedFromWindow()
        }
        private fun cell(width: Int) = ((width / 4f - dp(10)) / 7).coerceIn(1f, dp(13).toFloat())
        private fun rowHeight(width: Int) = dp(28) + cell(width) * 6
        override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
            val width = MeasureSpec.getSize(widthMeasureSpec)
            setMeasuredDimension(width, resolveSize((rowHeight(width) * 3).toInt(), heightMeasureSpec))
        }
        override fun onDraw(canvas: Canvas) {
            val size = cell(width)
            months.forEachIndexed { index, month ->
                val left = index % 4 * width / 4f
                val top = index / 4 * (height / 3f)
                val phase = ((fill * 625 - index * 22) / 335).coerceIn(0f, 1f)
                val developed = easing.getInterpolation(phase)
                canvas.save()
                canvas.translate(0f, (1f - developed) * dp(9))
                paint.color = calendarInk
                paint.alpha = (255 * developed).toInt()
                paint.typeface = Theme.semibold
                paint.textSize = dp(13).toFloat()
                canvas.drawText(month.month.getDisplayName(TextStyle.SHORT, Locale.getDefault()), left, top + dp(12), paint)
                val offset = month.dayOfWeek.value - 1
                for (i in 0 until month.lengthOfMonth()) {
                    val day = month.plusDays(i.toLong())
                    if (day > today) break
                    val count = recap.dailyTotals[day] ?: 0L
                    val shade = if (count == 0L) 0 else (86 + 169 * ceil(count.toDouble() * 4 / peak) / 4).toInt()
                    paint.color = if (count == 0L) 0xffe0d5bc.toInt() else accent
                    paint.alpha = ((if (count > 0L) shade else 255) * developed).toInt()
                    val column = (offset + i) % 7
                    val row = (offset + i) / 7
                    val x = left + column * size
                    val y = top + dp(20) + row * size
                    canvas.drawRoundRect(x, y, x + size - dp(1), y + size - dp(1), 2f, 2f, paint)
                }
                canvas.restore()
            }
        }
    }.apply { importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO }

    private fun render(announce: String? = null, direction: Int = 1, swipe: Boolean = false) {
        finishChapterArt()
        chapterAnimators.toList().forEach { it.cancel() }
        chapterAnimators.clear()
        if (::stage.isInitialized) cancelMotion(stage)
        val playMotion = ValueAnimator.areAnimatorsEnabled() && (announce != null || !::scroll.isInitialized)
        clearPreview()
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
        val departing = if (playMotion && ::sceneFrame.isInitialized && sceneFrame.isLaidOut &&
            sceneFrame.tag != (year to section)
        ) sceneFrame else null
        val outgoingBounds = departing?.let { Rect(it.left, it.top, it.right, it.bottom) }
        activeSection = section
        val guessing = section == Section.ACTIVITY && canGuess && guess == null
        fun chapterLabel(item: Section) = if (item == Section.ACTIVITY && !canGuess) "Top" else item.title
        WindowCompat.getInsetsController(window, window.decorView).apply {
            val lightSurface = ColorUtils.calculateLuminance(surface) > .25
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

        fun buildPage(section: Section, preview: Boolean): ChapterPage {
            val ink = section.ink
            val surface = section.surface
            val accent = section.accent
            val muted = ColorUtils.blendARGB(ink, surface, .18f)
            val wash = ColorUtils.blendARGB(surface, ink, .09f)
            val revealArt = playMotion && !preview && !swipe
            val excludedSwipeTargets = mutableListOf<View>()
            var slideHeading: TextView? = null
            fun control(text: String, filled: Boolean = false, choice: Boolean = false, action: () -> Unit) =
                this@WrappedActivity.control(text, filled, choice, section, action)

            val scroll = ScrollView(this).apply {
                isFillViewport = true
                clipToPadding = false
                isVerticalFadingEdgeEnabled = false
                isVerticalScrollBarEnabled = false
                isHorizontalScrollBarEnabled = false
            }
            val compact = resources.configuration.screenHeightDp <= 670
            val edge = dp(if (resources.configuration.screenWidthDp < 360) 16 else 22)
            val content = stack().apply {
                clipToPadding = false
                setPadding(edge, dp(if (compact) 8 else 20), edge, dp(12))
            }
            fun artwork(motif: Motif, first: Int, second: Int, tiles: Int = 0) =
                WrappedArtwork(this@WrappedActivity, motif, first, second, !preview, tiles).apply {
                    if (revealArt) arrive(this, 90, 590, rise = 18, scale = 1.1f)
                }
            fun artSpace(height: Int) = LinearLayout.LayoutParams(-1, dp(height), 1f).apply {
                marginStart = -edge
                marginEnd = -edge
            }
            fun wave(first: Int = accent, second: Int = ink) {
                content.addView(artwork(Motif.WAVE, first, second), artSpace(if (compact) 55 else 94))
            }
            scroll.addView(content, ViewGroup.LayoutParams(-1, -2))
            val sheet = object : FrameLayout(this) {
                override fun onInterceptTouchEvent(event: MotionEvent): Boolean =
                    preview || super.onInterceptTouchEvent(event)

                override fun onTouchEvent(event: MotionEvent): Boolean =
                    preview || super.onTouchEvent(event)
            }.apply {
                setBackgroundColor(surface)
                if (section == Section.SLEEP) {
                    addView(artwork(Motif.NIGHT, accent, surface), FrameLayout.LayoutParams(-1, dp(if (compact) 125 else 192)).apply {
                        topMargin = dp(if (compact) 20 else 34)
                    })
                }
                addView(scroll, FrameLayout.LayoutParams(-1, -1))
            }

            fun lineText(text: String, size: Float = 17f, color: Int = ink, bold: Boolean = false) {
                content.addView(label(text, size.coerceAtLeast(14f), color).apply {
                    includeFontPadding = false
                    if (bold) fontVariationSettings = "'wght' 780"
                })
            }

            fun title(text: String, size: Float = if (compact) 34f else 43f) {
                val heading = label(text, size, ink).apply {
                    wrappedDisplay()
                    setLineSpacing(0f, .84f)
                    if (Build.VERSION.SDK_INT >= 28) isAccessibilityHeading = true
                    if (revealArt) arrive(this, 45, 450, rise = 22)
                }
                slideHeading = heading
                content.addView(heading, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }

            fun hero(text: String, size: Float = if (compact) 90f else 120f) {
                content.addView(label(text, size, accent).apply {
                    wrappedDisplay()
                    setLineSpacing(0f, .9f)
                    if (revealArt) arrive(this, 145, 505, rise = 24, scale = .92f)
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

                        }, LinearLayout.LayoutParams(-1, dp(3)).apply { bottomMargin = dp(5) })
                    }
                }
            }
            when (section) {
                Section.COVER -> {
                    val coverSize = if (compact) 58f else 76f
                    title("Your year\nin logs.", if (resources.configuration.fontScale > 1.3f) coverSize * .83f else coverSize)
                    content.addView(FrameLayout(this).apply {
                        addView(artwork(Motif.LOOPS, WrappedPrint.orange, WrappedPrint.cobalt),
                            FrameLayout.LayoutParams(-1, -1))
                        addView(ImageView(context).apply {
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            scaleType = ImageView.ScaleType.FIT_XY
                            setImageResource(R.drawable.wrapped_print)
                            if (revealArt) arrive(this, 60, 650, shift = -26, scale = 1.11f)
                        }, FrameLayout.LayoutParams(-1, dp(if (compact) 180 else 245), Gravity.CENTER))
                        if (revealArt) addView(View(context).apply {
                            importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            background = GradientDrawable(GradientDrawable.Orientation.LEFT_RIGHT,
                                intArrayOf(0x00ff5936, 0x88ff5936.toInt(), 0xcaffd5a2.toInt(), 0x00ff5936))
                            alpha = .7f
                            translationX = -dp(96).toFloat()
                            doOnLayout {
                                animate().translationX((parent as View).width.toFloat()).alpha(0f)
                                    .setDuration(730).setInterpolator(easing).start()
                            }
                            finishEntrances.add { animate().cancel(); alpha = 0f }
                        }, FrameLayout.LayoutParams(dp(96), -1))
                        addView(stack().apply {
                            rotation = -6f
                            setPadding(dp(10), dp(7), dp(10), dp(7))
                            setBackgroundColor(accent)
                            addView(label(year.toString(), if (compact) 56f else 72f, WrappedPrint.ink).apply {
                                wrappedDisplay()
                            })
                            if (current) addView(label("Through ${date(today)}", 12f, WrappedPrint.ink))
                            if (revealArt) arrive(this, 530, 360, rise = -20, scale = 1.15f)
                        }, FrameLayout.LayoutParams(-2, -2, Gravity.END or Gravity.CENTER_VERTICAL).apply {
                            marginEnd = edge
                        })
                    }, artSpace(if (compact) 210 else 310))
                }
                Section.OVERVIEW -> {
                    title(if (recap.logs == 0L) "No logs in $year" else "You logged on")
                    if (recap.logs > 0) {
                        content.addView(row().apply {
                            gravity = Gravity.BOTTOM
                            addView(label(number.format(recap.days), if (compact) 80f else 113f, accent).apply {
                                wrappedDisplay()
                                if (revealArt) arrive(this, 140, 510, rise = 18, scale = .92f)
                            })
                            addView(label(if (recap.days == 1) "day" else "days", 27f, ink).apply {
                                wrappedDisplay()
                                setPadding(dp(10), 0, 0, dp(12))
                            })
                        })
                        lineText("${quantity(recap.logs, "log")} across ${quantity(recap.activities, "activity", "activities")}.", 18f)
                        lineText(if (current) "Through ${date(today)}" else "January to December $year", 14f, muted)
                        if (recap.hasStory) {
                            content.addView(calendar(recap, ink, accent, revealArt), LinearLayout.LayoutParams(-1, -2, 1f).apply { topMargin = dp(18) })
                            lineText("Darker squares mean more logs.", 14f, muted)
                        }
                        if (recap.days == 1) recap.busiestDay?.let { day ->
                            lineText(date(day.day))
                            leaderboard(recap.leaders)
                            if (recap.activities > recap.leaders.size) {
                                lineText("And ${quantity(recap.activities - recap.leaders.size, "more activity", "more activities")}.", 13f, muted)
                            }
                        }
                        if (!recap.hasStory) {
                            lineText("Includes activities you still track.", 14f, muted)
                            wave()
                        }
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
                        lineText("Choose an activity to reveal the result.", 17f, muted)
                        wave()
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
                                if (revealArt) arrive(this, 180L + index * 70, 410, shift = 42)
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
                                if (revealArt) arrive(this, 85, 440, shift = 48, tilt = 4f, scale = .97f)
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
                        content.addView(artwork(Motif.LOOPS, accent, ink), artSpace(85))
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
                    hero(number.format(streak.days), if (compact) 98f else 148f)
                    lineText("days in a row", 21f, ink, bold = true)
                    lineText(range(streak), 15f, ink, bold = true)
                    lineText("At least one log each day", 14f, muted)
                    content.addView(artwork(Motif.STREAK, accent, ink, minOf(streak.days, 28)),
                        LinearLayout.LayoutParams(-1, dp(98), 1f))
                    content.addView(stack().apply {
                        setPadding(dp(15), dp(10), dp(15), dp(10))
                        setBackgroundColor(WrappedPrint.paper)
                        if (activity.streak == streak) {
                            addView(label("${activity.name} was logged every day of this streak.", 17f, WrappedPrint.ink))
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
                    hero(if (peaks.size > 2) "${peaks.size} months tied" else peaks.joinToString(" & ") { month(it) }, if (peaks.size == 1) 62f else 44f)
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
                                    orientation = LinearLayout.VERTICAL
                                    gravity = Gravity.BOTTOM
                                    weightSum = 1f
                                    setBackgroundColor(wash)
                                    if (available && logs > 0) addView(View(this@WrappedActivity).apply {
                                        setBackgroundColor(if (index in peaks) accent else WrappedPrint.orange)
                                        if (revealArt) {
                                            doOnLayout { pivotY = height.toFloat() }
                                            arrive(this, 120L + index * 19, 490, heightScale = .06f)
                                        }
                                    }, LinearLayout.LayoutParams(-1, 0, (logs.toFloat() / peakLogs).coerceAtLeast(.01f)))
                                }, LinearLayout.LayoutParams(-1, 0, 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
                                addView(View(this@WrappedActivity).apply { setBackgroundColor(muted) }, LinearLayout.LayoutParams(-1, dp(1)))
                                monthControls.add(this)
                                addView(label(month(index, TextStyle.NARROW), 11f, muted).apply {
                                    gravity = Gravity.CENTER
                                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                }.also(monthLabels::add))
                            }, LinearLayout.LayoutParams(0, -1, 1f))
                        }
                    }, LinearLayout.LayoutParams(-1, dp(170), 1f).apply { topMargin = dp(16) })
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
                    title("Your quietest weekdays", if (compact) 31f else 38f)
                    hero(when {
                        report.quiet == 0 -> "You logged every day"
                        report.days < 14 -> "A short stretch of history"
                        report.quietest.size == 7 -> "Every weekday tied"
                        report.quietest.size == 1 -> weekday(report.quietest.single())
                        else -> "${report.quietest.size} weekdays tied"
                    }, 48f)
                    val period = if (report.start == report.end) date(report.start)
                        else "${date(report.start)} to ${date(report.end)}"
                    lineText("$period · ${quantity(report.days, "completed date")}", 13f, muted)
                    content.addView(stack().apply {
                        setPadding(0, dp(5), 0, dp(5))
                        addView(row().apply {
                            addView(label("Weekday", 12f, ink), LinearLayout.LayoutParams(0, -2, 1f))
                            addView(label("Days logged", 14f, ink))
                        })
                        report.weekdays.filter { it.dates > 0 }.forEachIndexed { index, item ->
                            addView(row().apply {
                                minimumHeight = dp(if (compact) 34 else 43)
                                val logged = item.dates - item.quiet
                                contentDescription = "${weekday(item.index)}. $logged of ${item.dates} days logged."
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
                                    if (logged > 0) addView(View(this@WrappedActivity).apply {
                                        setBackgroundColor(color)
                                        if (revealArt) {
                                            pivotX = 0f
                                            arrive(this, 110L + index * 42, 470, scale = .08f, heightScale = 1f)
                                        }
                                    }, LinearLayout.LayoutParams(0, -1, logged.toFloat()))
                                }, LinearLayout.LayoutParams(0, dp(12), 2f))
                                addView(label("$logged/${item.dates}", 14f, color).apply {
                                    gravity = Gravity.END
                                    if (peak) typeface = Theme.semibold
                                    importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                }, LinearLayout.LayoutParams(0, -2, 1f))
                            }, LinearLayout.LayoutParams(-1, -2, 1f))
                        }
                    }, LinearLayout.LayoutParams(-1, -2, 1f).apply { topMargin = dp(8); bottomMargin = dp(6) })
                    lineText("Completed dates since your first log. A missing log is not a missed activity.", 13f, muted)
                    if (report.days < 14) lineText("Quietest weekdays are ranked after two full weeks.", 13f, muted)
                }
                Section.SLEEP -> {
                    val sleep = checkNotNull(recap.sleep)
                    title(if (sleep.nights == 1) "A night for the record" else "Your nights in numbers", if (compact) 30f else 39f)
                    slideHeading?.setPadding(0, 0, dp(55), 0)
                    fun duration(minutes: Int) = formatUsageMinutes(minutes)
                    fun spoken(minutes: Int) = "${quantity(minutes / 60, "hour")} ${quantity(minutes % 60, "minute")}"
                    val same = sleep.shortest.minutes == sleep.longest.minutes
                    content.addView(android.widget.Space(this@WrappedActivity), LinearLayout.LayoutParams(-1, 0, 1f))
                    val longest = sleep.longest
                    fun recordDate(day: LocalDate, ties: Int) =
                        date(day) + if (ties > 1) " · Earliest of ${quantity(ties, "tied night")}" else ""
                    content.addView(label(if (sleep.nights == 1) "Total time asleep" else "Longest night", 14f, muted),
                        LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(15) })
                    content.addView(label(duration(longest.minutes), if (compact) 54f else 72f, accent).apply {
                        wrappedDisplay()
                        if (revealArt) arrive(this, 130, 515, rise = 18)
                        contentDescription = spoken(longest.minutes)
                    })
                    lineText(recordDate(longest.day, longest.ties), 14f, muted)
                    if (sleep.chart.size > 1) {
                        val chart = NightChart(this@WrappedActivity, sleep.chart, revealArt)
                        if (revealArt) finishEntrances.add { chart.finishReveal() }
                        content.addView(chart, LinearLayout.LayoutParams(-1, dp(if (compact) 105 else 140)).apply { topMargin = dp(10) })
                        lineText("Last ${sleep.chart.size} saved nights · Light bars show the longest stretch", 12f, muted)
                    }
                    if (sleep.nights > 1 && same) lineText("All saved nights round to this duration.", 13f, muted)
                    val best = sleep.uninterrupted
                    val details = buildList {
                        add(Triple("Longest stretch", best.minutes, recordDate(best.day, best.ties)))
                        if (sleep.nights > 1) add(Triple("Average night", sleep.averageMinutes, null))
                        if (sleep.nights > 1 && !same) add(Triple("Shortest night", sleep.shortest.minutes,
                            recordDate(sleep.shortest.day, sleep.shortest.ties)))
                    }
                    content.addView(View(this@WrappedActivity).apply { setBackgroundColor(wash) },
                        LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = dp(13); bottomMargin = dp(8) })
                    val useColumns = resources.configuration.screenWidthDp >= 360 && resources.configuration.fontScale < 1.2f
                    content.addView((if (useColumns) row().apply { gravity = Gravity.TOP } else stack()).apply {
                        details.forEach { (name, minutes, day) ->
                            addView(stack().apply {
                                addView(label(name, 14f, muted))
                                addView(label(duration(minutes), 23f, ink).apply {
                                    wrappedDisplay()
                                    contentDescription = spoken(minutes)
                                })
                                day?.let { addView(label(it, 12f, muted)) }
                            }, LinearLayout.LayoutParams(if (useColumns) 0 else -1, -2, if (useColumns) 1f else 0f).apply {
                                marginEnd = dp(6)
                                bottomMargin = dp(8)
                            })
                        }
                    })
                    if (sleep.splitNights > 0) lineText("Awake time excluded on ${quantity(sleep.splitNights, "night")}", 13f, muted)
                    val estimateNote = if (sleep.estimated > 0) " · Includes estimates" else ""
                    lineText(quantity(sleep.nights, "saved night") + estimateNote, 13f, muted)
                }
                Section.FIRST -> {
                    val first = highlights.firstMark!!
                    title("Your first mark.")
                    wave(WrappedPrint.ink, WrappedPrint.paper)
                    content.addView(stack().apply {
                        rotation = -2f
                        if (revealArt) arrive(this, 125, 435, rise = -17, scale = 1.08f)
                        setBackgroundColor(WrappedPrint.paper)
                        setPadding(dp(16), dp(18), dp(16), dp(18))
                        addView(View(context).apply { setBackgroundColor(accent) }, LinearLayout.LayoutParams(-1, dp(8)))
                        addView(label("Where this year began", 14f, ink))
                        addView(label(date(first.day), if (compact) 62f else 88f, ink).apply { wrappedDisplay() })
                        addView(label(first.names.take(2).joinToString(" + "), 26f, ink).apply { fontVariationSettings = "'wght' 760" })
                        if (first.names.size > 2) addView(label("And ${quantity(first.names.size - 2, "more activity", "more activities")}.", 14f, ink))
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(8) })
                }
                Section.DUO -> {
                    val duo = highlights.doubleAct!!
                    title("A familiar\ndouble act.")
                    lineText("Your top two activities by logs", 15f, muted)
                    hero(number.format(duo.days), if (compact) 78f else 112f)
                    lineText("days with logs for both", 22f, ink, bold = true)
                    content.addView(artwork(Motif.LOOPS, accent, WrappedPrint.paper), artSpace(105))
                    duo.names.forEachIndexed { index, name ->
                        content.addView(label(name, 34f, if (index == 0) ink else WrappedPrint.paper).apply {
                            wrappedDisplay()
                            maxLines = 2
                            ellipsize = android.text.TextUtils.TruncateAt.END
                            contentDescription = name
                            setPadding(dp(14), dp(10), dp(14), dp(10))
                            setBackgroundColor(if (index == 0) WrappedPrint.paper else accent)
                            rotation = if (index == 0) -2f else 2f
                            if (revealArt) arrive(this, 105L + index * 50, 430, shift = if (index == 0) -64 else 64)

                        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); if (index > 0) marginStart = dp(20) })
                    }
                }
                Section.PEAK -> {
                    val peakDay = highlights.peakDay!!
                    title("Most logs\nin a day", if (compact) 37f else 51f)
                    content.addView(FrameLayout(this).apply {
                        addView(artwork(Motif.BURST, WrappedPrint.yellow, WrappedPrint.orange), FrameLayout.LayoutParams(-1, -1))
                        addView(label(number.format(peakDay.logs), 180f, WrappedPrint.ink).apply {
                            wrappedDisplay()
                            gravity = Gravity.CENTER
                            maxLines = 1
                            setAutoSizeTextTypeUniformWithConfiguration(18, 215, 2, TypedValue.COMPLEX_UNIT_SP)
                            if (revealArt) arrive(this, 170, 535, rise = 28, tilt = -8f, scale = 1.25f)
                        }, FrameLayout.LayoutParams(-1, -1).apply {
                            marginStart = dp(34)
                            marginEnd = dp(34)
                            topMargin = dp(34)
                            bottomMargin = dp(34)
                        })
                    }, artSpace(if (compact) 218 else 280))
                    lineText("logs on ${date(peakDay.day)}", 34f, ink, bold = true)
                    lineText(peakDay.names.take(2).joinToString(" + "), 22f, ink)
                    if (peakDay.names.size > 2) lineText("And ${quantity(peakDay.names.size - 2, "more activity", "more activities")}.")
                    if (peakDay.ties > 1) lineText("Earliest of ${number.format(peakDay.ties)} tied dates.", 13f, muted)
                }
                Section.COMEBACK -> {
                    val comeback = highlights.comeback!!
                    title("Your longest gap between logs")
                    hero(number.format(comeback.days))
                    lineText("days without logs", 19f, ink)
                    lineText("${date(comeback.start.plusDays(1))} to ${date(comeback.end.minusDays(1))}", 16f, muted)
                    if (comeback.ties > 1) lineText("Earliest of ${number.format(comeback.ties)} equally long gaps.", 13f, muted)
                    content.addView(artwork(Motif.GAP, WrappedPrint.paper, ink), artSpace(100))
                    lineText("Next log on ${date(comeback.end)}", 32f, ink, bold = true)
                    lineText("${quantity(comeback.logs, "log")} on that date.", 17f, ink)
                }
                Section.RHYTHM -> {
                    val rhythm = highlights.rhythm!!
                    val period = checkNotNull(recap.weekdays)
                    val difference = rhythm.weekday.logged * rhythm.weekend.dates - rhythm.weekend.logged * rhythm.weekday.dates
                    val similar = abs(difference) * 50 < rhythm.weekday.dates * rhythm.weekend.dates
                    title(if (similar) "Similar logging rates" else if (difference > 0) "More often on weekdays" else "More often on weekends")
                    lineText("${date(period.start)} to ${date(period.end)} · Completed days", 14f, muted)
                    content.addView(artwork(Motif.LOOPS, accent, ink), artSpace(92))
                    listOf("Weekdays" to rhythm.weekday, "Weekends" to rhythm.weekend).forEachIndexed { index, (name, group) ->
                        lineText(name, 19f, ink, bold = true)
                        hero(NumberFormat.getPercentInstance().apply { maximumFractionDigits = 1 }.format(group.logged.toDouble() / group.dates), if (compact) 48f else 64f)
                        content.addView(LinearLayout(this).apply {
                            weightSum = group.dates.toFloat()
                            setBackgroundColor(wash)
                            addView(View(context).apply {
                                setBackgroundColor(accent)
                                pivotX = 0f
                                if (revealArt) arrive(this, 180L + 120L * index, 585, scale = .08f, heightScale = 1f)
                            }, LinearLayout.LayoutParams(0, -1, group.logged.toFloat()))
                        }, LinearLayout.LayoutParams(-1, dp(12)))
                        lineText("${number.format(group.logged)} of ${quantity(group.dates, "day")} with logs", 15f, muted)
                    }
                    lineText("Rates count days with at least one saved log.", 13f, muted)
                }
                Section.RECAP -> {
                    fun posterText(text: String, size: Float, color: Int, strong: Boolean = false) =
                        label(text, size.coerceAtLeast(13f), color).apply {
                            setPadding(0, dp(1), 0, dp(1))
                            includeFontPadding = false
                            if (strong) wrappedDisplay()
                        }
                    val poster = stack().apply {
                        setPadding(0, dp(12), 0, dp(12))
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
                        addView(posterText(year.toString(), if (resources.configuration.fontScale >= 1.35f) 39f else 80f, accent, strong = true).apply {
                            letterSpacing = -.046f
                            if (revealArt) arrive(this, 130, 380, rise = -11, scale = 1.08f)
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
                        band.addView(posterText(value, 43f, WrappedPrint.ink, strong = true).apply {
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
                                    setPadding(dp(8), dp(8), dp(8), dp(8))
                                    setBackgroundColor(wash)
                                    addView(posterText(name, 11f, WrappedPrint.ink))
                                    addView(posterText(value, 31f, WrappedPrint.ink, strong = true))
                                }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(3) })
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
                                                if (total > 0) accent else WrappedPrint.paper,
                                                accent, 0f, dp(1),
                                            )
                                            if (revealArt) arrive(this, 150L + index * 27, 330, scale = .88f)
                                        }, LinearLayout.LayoutParams(-1, dp(8)).apply { topMargin = dp(3) })
                                        addView(posterText(month(index, TextStyle.NARROW), 9f, WrappedPrint.ink).apply {
                                            gravity = Gravity.CENTER
                                            maxLines = 1
                                        })
                                    }, LinearLayout.LayoutParams(0, -2, 1f).apply { marginEnd = dp(2) })
                                }
                            })
                        })
                    }

                    content.addView(poster, LinearLayout.LayoutParams(-1, -2))
                    content.addView(ImageView(this@WrappedActivity).apply {
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        setImageResource(R.drawable.wrapped_print)
                        scaleType = ImageView.ScaleType.CENTER_CROP
                        alpha = .55f
                        if (revealArt) arrive(this, 400, 600, shift = -50)
                    }, artSpace(if (compact) 42 else 75))
                    if (revealArt) poster.children.forEachIndexed { index, view ->
                        if (index > 0 && view is ViewGroup) arrive(view, 120L + index * 38, 430, rise = 18)
                    }
                }
            }
            return ChapterPage(sheet, scroll, slideHeading, excludedSwipeTargets)
        }

        fun buildHeader(): View {
            val header = row().apply {
                setPadding(dp(18), 0, dp(12), 0)
                setBackgroundColor(surface)
                addView(row().apply {
                    sections.forEachIndexed { index, item ->
                        addView(FrameLayout(this@WrappedActivity).apply {
                            tag = "step-${item.name}"
                            isSelected = index == position
                            isFocusable = true
                            contentDescription = "${chapterLabel(item)}, step ${index + 1} of ${sections.size}"
                            val barColor = when {
                                index == position -> ink
                                index < position -> ColorUtils.blendARGB(surface, ink, .62f)
                                else -> ColorUtils.blendARGB(surface, ink, .26f)
                            }
                            addView(View(context).apply {
                                background = Theme.shape(barColor, dp(3).toFloat())
                            }, FrameLayout.LayoutParams(-1, dp(if (index == position) 6 else 3), Gravity.CENTER).apply {
                                marginStart = dp(2)
                                marginEnd = dp(2)
                            })
                            setOnClickListener { navigate(index) }
                        }, LinearLayout.LayoutParams(0, dp(44), 1f))
                    }
                }, LinearLayout.LayoutParams(0, dp(44), 1f))
                addView(headerAction(R.drawable.ic_close, "Close Wrapped", tint = ink) { finish() },
                    LinearLayout.LayoutParams(dp(44), dp(44)).apply { marginStart = dp(8) })
            }
            if (focused != null) header.findViewWithTag<View>(focused)?.requestFocus()
            return header
        }

        fun buildFooter(): View = row().apply {
            setPadding(dp(18), dp(8), dp(18), dp(4))
            if (position > 0) {
                addView(control("←", section = section) { navigate(position - 1) }.apply {
                    tag = "previous"
                    contentDescription = "Previous chapter"
                    textSize = 21f
                }, LinearLayout.LayoutParams(dp(54), -2).apply { marginEnd = dp(8) })
            }
            if (section == Section.RECAP) {
                addView(control("Replay", section = section) {
                    guess = null
                    pickedMonth = null
                    activeSection = null
                    render("Start, step 1 of ${sections.size}", direction = -1)
                }, LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(8) })
            }
            val next = sections.getOrNull(position + 1)
            val pageGuessing = section == Section.ACTIVITY && canGuess && guess == null
            val nextTitle = when {
                pageGuessing -> "Skip guess"
                next == Section.ACTIVITY && !canGuess -> "See top activities"
                else -> next?.nextLabel ?: "Done"
            }
            addView(control(nextTitle, filled = !pageGuessing, section = section) {
                when {
                    pageGuessing -> reveal("")
                    next == null -> finish()
                    else -> navigate(position + 1)
                }
            }.apply {
                tag = "next"
            }, LinearLayout.LayoutParams(0, -2, 1f))
            if (focused != null) findViewWithTag<View>(focused)?.requestFocus()
        }

        fun buildScene(section: Section, page: ChapterPage, preview: Boolean): FrameLayout {
            val frame = FrameLayout(this).apply {
                tag = year to section
                setBackgroundColor(section.surface)
                addView(page.sheet, FrameLayout.LayoutParams(-1, -1))
            }
            if (preview) {
                frame.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                frame.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                frame.isClickable = true
            }
            if (!preview && focused != null) frame.findViewWithTag<View>(focused)?.requestFocus()
            return frame
        }

        val page = buildPage(section, preview = false)
        scroll = page.scroll
        excludedSwipeTargets = page.excludedSwipeTargets
        sceneFrame = buildScene(section, page, preview = false)
        previewFactory = { direction ->
            val targetPosition = position + direction
            sections.getOrNull(targetPosition)?.let { target ->
                buildScene(target, buildPage(target, preview = true), preview = true)
            }
        }
        canSwipeBack = position > 0
        canSwipeForward = position < sections.lastIndex && !guessing
        gestureAction = { direction -> navigate(position + direction, swipeTurn = true) }
        if (!::stage.isInitialized) {
            stage = FrameLayout(this)
            chrome = FrameLayout(this)
            footerChrome = FrameLayout(this)
            val host = stack().apply {
                addView(chrome, LinearLayout.LayoutParams(-1, -2))
                addView(stage, LinearLayout.LayoutParams(-1, 0, 1f))
                addView(footerChrome, LinearLayout.LayoutParams(-1, -2))
            }
            ViewCompat.setOnApplyWindowInsetsListener(host) { view, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                view.setPadding(bars.left, bars.top + dp(6), bars.right, bars.bottom + dp(8))
                insets
            }
            setContentView(host)
        }
        stage.setBackgroundColor(surface)
        stage.removeAllViews()
        stage.addView(sceneFrame, FrameLayout.LayoutParams(-1, -1))
        chrome.removeAllViews()
        chrome.addView(buildHeader(), FrameLayout.LayoutParams(-1, -2))
        footerChrome.removeAllViews()
        footerChrome.addView(buildFooter(), FrameLayout.LayoutParams(-1, -2))
        val host = stage.parent as View
        host.setBackgroundColor(surface)
        ViewCompat.requestApplyInsets(host)
        val turnDuration = if (swipe) 280L else 460L
        val swipeOffset = if (swipe && departing != null && outgoingBounds != null) {
            direction * outgoingBounds.width() + departing.translationX
        } else null
        if (departing != null && outgoingBounds != null) {
            (departing.parent as? ViewGroup)?.removeView(departing)
            departing.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            stage.overlay.add(departing)
            departing.layout(outgoingBounds.left, outgoingBounds.top, outgoingBounds.right, outgoingBounds.bottom)
            val width = outgoingBounds.width()
            val startX = departing.translationX
            chapterAnimators.add(ValueAnimator.ofFloat(0f, 1f).apply {
                duration = turnDuration
                interpolator = easing
                addUpdateListener {
                    val progress = it.animatedValue as Float
                    departing.translationX = startX + (-direction * width - startX) * progress
                    if (!swipe) departing.alpha = 1f - .22f * progress
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        stage.overlay.remove(departing)
                    }
                })
                start()
            })
        }
        if (outgoingBounds != null) {
            sceneFrame.translationX = swipeOffset ?: direction * outgoingBounds.width() * .19f
            sceneFrame.animate().translationX(0f).setDuration(turnDuration).setInterpolator(easing).start()
        }
        val accessibility = getSystemService(AccessibilityManager::class.java)
        if (announce != null && accessibility?.isEnabled == true) sceneFrame.post {
            if (accessibility.isTouchExplorationEnabled) {
                page.heading?.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
            }
            sceneFrame.announceForAccessibility(announce)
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
                stage.addView(it, 0, FrameLayout.LayoutParams(-1, -1))
            }
            previewDirection = direction
        }
        previewSheet?.let {
            it.animate().cancel()
            it.translationX = direction * sceneFrame.width + travel
        }
    }

    private fun settleDrag() {
        if (::sceneFrame.isInitialized) {
            sceneFrame.animate().translationX(0f).setDuration(300).setInterpolator(easing).start()
            previewSheet?.let { preview ->
                preview.animate().translationX((previewDirection * sceneFrame.width).toFloat())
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
                if (scroll.containsTouch(event)) {
                    finishChapterArt()
                }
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
                        sceneFrame.animate().cancel()
                        val limit = dp(14).toFloat()
                        if (canTurn(dx)) {
                            val width = sceneFrame.width.toFloat()
                            val travel = dx.coerceIn(-width, width)
                            showPreview(if (dx < 0) 1 else -1, travel)
                            sceneFrame.translationX = travel
                        } else {
                            clearPreview()
                            sceneFrame.translationX = (dx * .2f).coerceIn(-limit, limit)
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
