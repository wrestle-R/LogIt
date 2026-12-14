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
import android.text.TextUtils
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
import kotlin.math.roundToInt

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
        WEEKDAYS("Weekdays", 0xffc7f6cd.toInt(), WrappedPrint.ink, 0xff135f49.toInt(), "See your week"),
        SLEEP("Sleep", 0xff181335.toInt(), 0xfff5efff.toInt(), 0xffc3b0ff.toInt(), "See your sleep"),
        FIRST("First log", WrappedPrint.orange, WrappedPrint.ink, WrappedPrint.ink, "Where it began"),
        DUO("Double act", 0xffc7bcff.toInt(), WrappedPrint.ink, WrappedPrint.cobalt, "Meet your double act"),
        PEAK("Biggest day", WrappedPrint.cobalt, WrappedPrint.paper, WrappedPrint.yellow, "See your biggest day"),
        RHYTHM("Your rhythm", WrappedPrint.peach, WrappedPrint.ink, WrappedPrint.cobalt, "Find your rhythm"),
        COMEBACK("Comeback", 0xffff6949.toInt(), WrappedPrint.ink, WrappedPrint.ink, "Between logs"),
        RECAP("Recap", WrappedPrint.paper, WrappedPrint.ink, WrappedPrint.cobalt, "See your recap"),
    }

    private val surface get() = (activeSection ?: Section.OVERVIEW).surface
    private val ink get() = (activeSection ?: Section.OVERVIEW).ink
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
    private val safeArea = Rect()
    private lateinit var sceneFrame: ChapterFrame
    private lateinit var scroll: ScrollView
    private var previewFactory: (Int) -> ChapterFrame? = { null }
    private var previewSheet: ChapterFrame? = null
    private var previewDirection = 0

    private inner class ChapterFrame(val section: Section) : FrameLayout(this@WrappedActivity) {
        val rail = FrameLayout(context)

        fun setRail(header: View) {
            rail.removeAllViews()
            rail.addView(header, LayoutParams(-1, -2))
        }

        fun moveTo(x: Float) {
            translationX = x
            // Each sheet clips the same stationary controls to its own contrasting ink.
            rail.translationX = -x
        }
    }

    private data class ChapterPage(
        val sheet: FrameLayout,
        val scroll: ScrollView,
        val heading: TextView?,
    )
    private var pageTurn: ValueAnimator? = null
    private val finishEntrances = mutableListOf<() -> Unit>()

    private val easing = PathInterpolator(.23f, 1f, .32f, 1f)

    private fun arrive(
        view: View, delay: Long, duration: Long, rise: Int = 0, shift: Int = 0,
        tilt: Float = 0f, scale: Float = 1f, heightScale: Float = scale, startAlpha: Float? = null,
    ) {
        val finalRotation = view.rotation
        // The incoming poster is already visible at the leading edge of a turn.
        view.alpha = startAlpha ?: if (::sceneFrame.isInitialized) .87f else 0f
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
        pageTurn?.cancel()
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

    private fun peakDetails(activities: List<WrappedActivityTotal>): String {
        if (activities.size == 1) return activities.first().name
        val shown = if (activities.size <= 4) activities.size else 3
        val parts = activities.take(shown).map { "${number.format(it.logs)} for ${it.name}" }.toMutableList()
        if (shown < activities.size) {
            val rest = activities.drop(shown)
            parts.add("${number.format(rest.sumOf { it.logs })} across ${rest.size} more activities")
        }
        return "${parts.dropLast(1).joinToString(", ")} and ${parts.last()}."
    }

    private fun stack() = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
    private fun row() = LinearLayout(this).apply { gravity = Gravity.CENTER_VERTICAL }

    private fun TextView.limitName() {
        contentDescription = text
        maxLines = 2
        ellipsize = TextUtils.TruncateAt.END
    }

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
        private var firstAttachment = true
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
            if (playMotion && firstAttachment) {
                firstAttachment = false
                reveal.start()
                finishEntrances.add { reveal.end() }
            }
        }
        override fun onDetachedFromWindow() {
            reveal.cancel()
            fill = 1f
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

    private fun render(announce: String? = null, direction: Int = 1, swipe: Boolean = false, choiceBounds: Rect? = null) {
        gesture = null
        draggingChapter = false
        finishChapterArt()
        pageTurn?.cancel()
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
            if (highlights.peakDay != null && !recap.peakOnReturn) add(Section.PEAK)
            if (recap.hasMonths) add(Section.MONTHS)
            if (highlights.comeback != null) add(Section.COMEBACK)
            if (recap.peakOnReturn) add(Section.PEAK)
            if (recap.hasWeekdays) add(Section.WEEKDAYS)
            if (recap.hasStreak) add(Section.STREAK)
            if (highlights.rhythm?.lead != null) add(Section.RHYTHM)
            if (recap.sleep != null) add(Section.SLEEP)
            if (recap.hasStory) add(Section.RECAP)
        }
        val position = sections.indexOf(activeSection).coerceAtLeast(0)
        val section = sections[position]
        val departing = if (playMotion && ::sceneFrame.isInitialized && sceneFrame.isLaidOut &&
            (swipe || sceneFrame.tag != (year to section))
        ) sceneFrame else null
        activeSection = section
        val guessing = section == Section.ACTIVITY && canGuess && guess == null
        val awaitingGuess = canGuess && guess == null
        fun chapterLabel(item: Section) = if (item == Section.ACTIVITY && !awaitingGuess) "Top" else item.title
        fun updateSystemBars() {
            WindowCompat.getInsetsController(window, window.decorView).apply {
                val lightSurface = ColorUtils.calculateLuminance(surface) > .25
                isAppearanceLightStatusBars = lightSurface
                isAppearanceLightNavigationBars = lightSurface
            }
            window.statusBarColor = surface
            window.navigationBarColor = surface
        }

        fun navigate(target: Int, swipeTurn: Boolean = false) {
            if (target !in sections.indices || target == position) return
            if (canGuess && guess == null && target > sections.indexOf(Section.ACTIVITY)) guess = ""
            val direction = if (target > position) 1 else -1
            activeSection = sections[target]
            render("${chapterLabel(sections[target])}, step ${target + 1} of ${sections.size}", direction, swipeTurn)
        }

        fun reveal(choice: String, from: View? = null, swipeTurn: Boolean = false) {
            scroll.performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            guess = choice
            val feedback = when (choice) {
                "" -> "Most logged"
                winner?.id -> "You got it"
                else -> "Your most logged activity"
            }
            val bounds = from?.let { view -> Rect().takeIf { view.getGlobalVisibleRect(it) } }
            render("$feedback: ${winner?.name}, ${quantity(winner?.logs ?: 0, "log")}", swipe = swipeTurn, choiceBounds = bounds)
        }

        fun buildPage(section: Section, preview: Boolean, showingGuess: Boolean): ChapterPage {
            val ink = section.ink
            val surface = section.surface
            val accent = section.accent
            val muted = ColorUtils.blendARGB(ink, surface, .18f)
            val wash = ColorUtils.blendARGB(surface, ink, .09f)
            val revealArt = playMotion && !preview && !swipe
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
                if (section == Section.ACTIVITY) clipChildren = false
                setPadding(edge, dp(if (compact) 8 else 20), edge, dp(12))
            }
            fun artwork(motif: Motif, first: Int, second: Int, tiles: Int = 0, marks: FloatArray = floatArrayOf()) =
                WrappedArtwork(this@WrappedActivity, motif, first, second, !preview, tiles, marks,
                    revealPrint = playMotion).apply {
                    if (revealArt) arrive(this, 90, 590, rise = 14, scale = 1.06f)
                    if (!preview && playMotion && (motif == Motif.GAP || motif == Motif.YEAR)) {
                        finishEntrances.add { finishReveal() }
                    }
                }

            fun columnFill(peak: Boolean, color: Int, index: Int, value: TextView? = null): View {
                val bar = if (peak) WrappedArtwork(this, Motif.STRIPES, color, surface, !preview)
                    else View(this).apply { setBackgroundColor(color) }
                if (revealArt) bar.doOnLayout {
                    val delay = 120L + index * 6
                    it.pivotY = it.height.toFloat()
                    arrive(bar, delay, 440, heightScale = .1f)
                    // Only compare values once the bars have reached their relative heights.
                    if (value != null) arrive(value, 570L + index * 14, 180, rise = 4, startAlpha = 0f)
                }
                return bar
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
                if (section == Section.SLEEP) {
                    // Keep the crescent in the title's row as enlarged text scrolls.
                    content.addView(FrameLayout(this).apply {
                        minimumHeight = dp(if (compact) 96 else 138)
                        addView(artwork(Motif.NIGHT, accent, surface), FrameLayout.LayoutParams(-1, -1))
                        addView(row().apply {
                            weightSum = 1f
                            addView(heading, LinearLayout.LayoutParams(0, -2, .62f).apply { marginStart = edge })
                        }, FrameLayout.LayoutParams(-1, -2))
                    }, LinearLayout.LayoutParams(-1, -2, 1f).apply { marginStart = -edge; marginEnd = -edge })
                } else content.addView(heading, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(8) })
            }

            fun hero(text: String, size: Float = if (compact) 90f else 120f, fit: Boolean = false) {
                content.addView(label(text, size, accent).apply {
                    wrappedDisplay()
                    if (fit) {
                        maxLines = 1
                        setAutoSizeTextTypeUniformWithConfiguration(18, size.toInt(), 1, TypedValue.COMPLEX_UNIT_SP)
                    }
                    setLineSpacing(0f, .9f)
                    if (revealArt) arrive(this, 145, 505, rise = 24, scale = .92f)
                })
            }

            fun leaderboard(leaders: List<WrappedLeader>, topLogs: Long? = null) {
                leaders.forEachIndexed { index, leader ->
                    content.addView(row().apply {
                        addView(label(leader.name, 17f, ink).apply { limitName() }, LinearLayout.LayoutParams(0, -2, 1f))
                        addView(label(quantity(leader.logs, "log"), 16f, ink).apply {
                            fontVariationSettings = "'wght' 750"
                            setPadding(dp(8), 0, 0, 0)
                        })
                        if (revealArt) arrive(this, 230L + index * 60, 380, rise = 9)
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
                            if (revealArt) {
                                pivotX = 0f
                                arrive(this, 230L + index * 60, 380, scale = .1f, heightScale = 1f)
                            }
                        }, LinearLayout.LayoutParams(-1, dp(4)).apply { bottomMargin = dp(5) })
                    }
                }
            }
            when (section) {
                Section.COVER -> {
                    val coverSize = if (compact) 58f else 76f
                    title(if (recap.logs == 0L) "Your year\nin sleep." else "Your year\nin logs.",
                        if (resources.configuration.fontScale > 1.3f) coverSize * .83f else coverSize)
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
                    if (showingGuess) {
                        title("What did you log most?")
                        lineText("Choose an activity to reveal the result.", 17f, muted)
                        wave()
                        recap.leaders.sortedBy { it.id }.forEachIndexed { index, leader ->
                            val choice = control(leader.name, choice = true) {}.apply {
                                setOnClickListener { reveal(leader.id, it) }
                                gravity = Gravity.START or Gravity.CENTER_VERTICAL
                                val tile = Theme.shape(WrappedPrint.paper, 0f).apply {
                                    setStroke(dp(1), WrappedPrint.ink)
                                    setBounds(0, 0, dp(17), dp(17))
                                }
                                setCompoundDrawablesRelative(tile, null, null, null)
                                compoundDrawablePadding = dp(11)
                                if (leader.name.length > 40) textSize = 16f
                                setSingleLine(false)
                                if (revealArt) arrive(this, 180L + index * 70, 410, shift = 42)
                            }
                            content.addView(choice, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })
                        }
                    } else {
                        val picked = recap.leaders.firstOrNull { it.id == guess }
                        title(when {
                            recap.leadersTied > 1 -> "A tie at the top."
                            picked == winner -> "You got it."
                            else -> "Your top activity."
                        })
                        if (canGuess && picked != null && picked != winner) {
                            content.addView(label("You picked ${picked.name}.", 16f, muted).apply { limitName() })
                        }
                        if (recap.leadersTied == 1) {
                            content.addView(WrappedActivityCard(
                                this, winner.name,
                                "${quantity(winner.logs, "log")} · ${share(winner.logs, recap.logs)} of your logs",
                                quantity(winner.streak.days, "day"), range(winner.streak), winner.streak.days,
                            ).apply {
                                if (revealArt && choiceBounds != null) {
                                    doOnLayout {
                                        val at = IntArray(2)
                                        getLocationOnScreen(at)
                                        val dx = choiceBounds.exactCenterX() - at[0] - width / 2f
                                        val dy = choiceBounds.exactCenterY() - at[1] - height / 2f
                                        val insetX = (width - choiceBounds.width()).coerceAtLeast(0) / 2f
                                        val insetY = (height - choiceBounds.height()).coerceAtLeast(0) / 2f
                                        translationZ = dp(1).toFloat()
                                        val clip = Rect()
                                        fun place(remaining: Float) {
                                            translationX = dx * remaining
                                            translationY = dy * remaining
                                            val x = (insetX * remaining).roundToInt()
                                            val y = (insetY * remaining).roundToInt()
                                            clip.set(x, y, width - x, height - y)
                                            clipBounds = if (remaining == 0f) null else clip
                                        }
                                        place(1f)
                                        val deal = ValueAnimator.ofFloat(1f, 0f).apply {
                                            duration = 420
                                            interpolator = PathInterpolator(.32f, .72f, 0f, 1f)
                                            addUpdateListener { place(it.animatedValue as Float) }
                                            start()
                                        }
                                        finishEntrances.add { deal.end() }
                                        supportingText.forEach { arrive(it, 210, 180, rise = 4, startAlpha = 0f) }
                                    }
                                } else if (revealArt) arrive(this, 65, 440, shift = 28, tilt = 4f, scale = .97f, startAlpha = 1f)
                            }, LinearLayout.LayoutParams(-1, -2).apply {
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
                        content.addView(artwork(Motif.SHARE, accent, ink,
                            marks = floatArrayOf(winner.logs.toFloat() / recap.logs)), artSpace(108))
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
                    content.addView(artwork(Motif.STREAK, accent, ink, streak.days),
                        LinearLayout.LayoutParams(-1, dp(98), 1f))
                    content.addView(stack().apply {
                        setPadding(dp(15), dp(10), dp(15), dp(10))
                        setBackgroundColor(WrappedPrint.paper)
                        addView(label(activity.name, 16f, WrappedPrint.ink).apply {
                            typeface = Theme.semibold
                            limitName()
                        })
                        val detail = if (activity.streak == streak) "You logged it every day of this streak."
                            else "Best streak for one activity · ${quantity(activity.streak.days, "day")} · ${range(activity.streak)}"
                        addView(label(detail, 14f, WrappedPrint.ink))
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(8) })

                }
                Section.MONTHS -> {
                    val peaks = recap.busiestMonths
                    val peakLogs = recap.months[peaks.first()]
                    title(if (peaks.size > 1) "Your busiest months" else "Your busiest month")
                    hero(if (peaks.size > 2) "${peaks.size} months tied" else peaks.joinToString(" & ") { month(it) },
                        if (peaks.size == 1) 76f else 44f, fit = peaks.size == 1)
                    lineText(quantity(peakLogs, "log") + if (peaks.size > 1) " each" else "")
                    val availableMonths = 0 until (if (current) today.monthValue else 12)
                    val initial = pickedMonth?.takeIf { it in availableMonths } ?: peaks.first()
                    fun caption(index: Int): String {
                        val count = quantity(recap.months[index], "log")
                        return "${month(index)} · $count" + if (current && index == today.monthValue - 1) " so far" else ""
                    }
                    val monthLabels = mutableListOf<TextView>()
                    val monthControls = mutableListOf<View>()
                    val tracks = mutableListOf<LinearLayout>()
                    val selection = label("", 14f, surface).apply {
                        typeface = Theme.semibold
                        gravity = Gravity.CENTER
                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                        setBackgroundColor(ink)
                        setPadding(dp(5), dp(3), dp(5), dp(3))
                        visibility = View.INVISIBLE
                    }
                    val chart = FrameLayout(this)
                    val columns = row()
                    lateinit var picker: Button
                    fun select(index: Int, tapped: Boolean = true) {
                        if (tapped && !preview) pickedMonth = index
                        picker.text = getString(R.string.wrapped_month_picker, caption(index))
                        monthControls.forEachIndexed { month, view ->
                            val chosen = month == index
                            view.isSelected = chosen
                            tracks[month].foreground = if (chosen && pickedMonth != null)
                                Theme.bordered(0x00000000, ink, 0f, dp(2)) else null
                            monthLabels[month].apply {
                                setTextColor(if (chosen) accent else muted)
                                paint.isUnderlineText = chosen
                                invalidate()
                            }
                        }
                        if (pickedMonth == null) return
                        selection.text = number.format(recap.months[index])
                        selection.visibility = View.VISIBLE
                        selection.doOnLayout {
                            val bar = monthControls[index]
                            val track = tracks[index]
                            val fill = track.getChildAt(0)?.height ?: 0
                            val x = bar.left + (bar.width - selection.width) / 2f
                            selection.translationX = x.coerceIn(0f, (chart.width - selection.width).coerceAtLeast(0).toFloat())
                            selection.translationY = (columns.top + track.height - fill - selection.height - dp(3)).toFloat()
                            if (tapped && ValueAnimator.areAnimatorsEnabled()) {
                                selection.animate().cancel()
                                selection.scaleX = .9f
                                selection.scaleY = .9f
                                selection.animate().scaleX(1f).scaleY(1f).setDuration(210).setInterpolator(easing).start()
                            }
                        }
                    }
                    recap.months.forEachIndexed { index, logs ->
                        val available = index in availableMonths
                        columns.addView(stack().apply {
                            gravity = Gravity.CENTER_HORIZONTAL
                            if (available) {
                                contentDescription = caption(index)
                                isFocusable = true
                                setOnClickListener { select(index) }
                            } else importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                            addView(LinearLayout(this@WrappedActivity).apply {
                                orientation = LinearLayout.VERTICAL
                                gravity = Gravity.BOTTOM
                                weightSum = 1f
                                setBackgroundColor(wash)
                                if (available && logs > 0) addView(
                                    columnFill(index in peaks, if (index in peaks) accent else WrappedPrint.orange, index),
                                    LinearLayout.LayoutParams(-1, 0, (logs.toFloat() / peakLogs).coerceAtLeast(.01f)),
                                )
                            }.also(tracks::add), LinearLayout.LayoutParams(-1, 0, 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
                            addView(View(this@WrappedActivity).apply { setBackgroundColor(muted) }, LinearLayout.LayoutParams(-1, dp(1)))
                            monthControls.add(this)
                            addView(label(month(index, TextStyle.SHORT), 13f, muted).apply {
                                gravity = Gravity.CENTER
                                maxLines = 1
                                typeface = Theme.semibold
                                setAutoSizeTextTypeUniformWithConfiguration(10, 13, 1, TypedValue.COMPLEX_UNIT_SP)
                                val full = text
                                doOnLayout {
                                    if (paint.measureText(full.toString()) > width) text = month(index, TextStyle.NARROW)
                                }
                                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                            }.also(monthLabels::add))
                        }, LinearLayout.LayoutParams(0, -1, 1f))
                    }
                    chart.addView(columns, FrameLayout.LayoutParams(-1, -1).apply {
                        topMargin = dp(12) + selection.lineHeight
                    })
                    chart.addView(selection, FrameLayout.LayoutParams(-2, -2))
                    content.addView(chart, LinearLayout.LayoutParams(-1, dp(190), 1f))
                    if (current) lineText("${month(today.monthValue - 1)} counted through ${date(today)}.", 13f, muted)
                    lineText("Month details", 13f, muted)
                    picker = control(caption(initial)) {
                        PrettyDialog.Builder(this)
                            .setTitle("Month details")
                            .setItems(availableMonths.map(::caption).toTypedArray()) { _, index -> select(index) }
                            .show()
                    }
                    content.addView(picker, LinearLayout.LayoutParams(-1, -2))
                    select(initial, tapped = false)
                }
                Section.WEEKDAYS -> {
                    val report = checkNotNull(recap.weekdays)
                    val busiest = report.busiest
                    fun weekday(index: Int, style: TextStyle = TextStyle.FULL) =
                        DayOfWeek.of(index + 1).getDisplayName(style, Locale.getDefault())
                    val peak = report.weekdays.maxOf { it.logged }
                    val covered = report.weekdays.count { it.logged > 0 }
                    title("Your week in logs.")
                    if (busiest.size in 1..2) {
                        val names = busiest.joinToString(" + ") { weekday(it) }
                        hero(names, if (busiest.size == 1) 68f else 46f, fit = busiest.size == 1)
                        lineText(if (busiest.size == 1) "You logged on ${number.format(peak)} of ${number.format(report.weekdays[busiest.first()].dates)}."
                            else "Tied at ${quantity(peak, "logged day")} each.")
                    } else {
                        hero("$covered of 7", if (compact) 64f else 84f, fit = true)
                        lineText("days of the week had at least one log.")
                    }
                    content.addView(row().apply {
                        report.weekdays.forEach { item ->
                            val best = item.index in busiest
                            val color = if (best) accent else ink
                            addView(stack().apply {
                                gravity = Gravity.BOTTOM or Gravity.CENTER_HORIZONTAL
                                contentDescription = "${weekday(item.index)}, ${item.logged} of ${item.dates} dates with logs"
                                importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_YES
                                fun caption(text: String, size: Float, bold: Boolean) =
                                    label(text, size, color).apply {
                                        gravity = Gravity.CENTER
                                        includeFontPadding = false
                                        if (bold) wrappedDisplay()
                                        importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO
                                        maxLines = 1
                                        setAutoSizeTextTypeUniformWithConfiguration(10, size.toInt(), 1, TypedValue.COMPLEX_UNIT_SP)
                                    }
                                addView(stack().apply {
                                    gravity = Gravity.BOTTOM
                                    weightSum = 1f
                                    val count = caption(number.format(item.logged), 24f, true)
                                    addView(count)
                                    if (item.logged > 0) addView(columnFill(best, color, item.index, count),
                                        LinearLayout.LayoutParams(-1, 0, item.logged.toFloat() / peak))
                                }, LinearLayout.LayoutParams(-1, 0, 1f))
                                addView(caption(weekday(item.index, TextStyle.SHORT), 15f, true))
                            }, LinearLayout.LayoutParams(0, -1, 1f).apply { marginStart = dp(2); marginEnd = dp(2) })
                        }
                    }, LinearLayout.LayoutParams(-1, dp(150), 1f).apply { topMargin = dp(10); bottomMargin = dp(8) })
                    val rhythm = highlights.rhythm
                    if (rhythm != null && rhythm.lead == null) {
                        content.addView(row().apply {
                            listOf("Weekdays" to rhythm.weekday, "Weekends" to rhythm.weekend).forEach { (name, group) ->
                                addView(stack().apply {
                                    addView(label(name, 15f, ink).apply { typeface = Theme.semibold })
                                    addView(label(share(group.logged.toLong(), group.dates.toLong()), 34f, accent).apply { wrappedDisplay() })
                                    addView(label("${group.logged} of ${group.dates} days", 14f, muted))
                                }, LinearLayout.LayoutParams(0, -2, 1f))
                            }
                        })
                    }
                    lineText("${date(report.start)} to ${date(report.end)} · One count per day", 14f, muted)
                }
                Section.SLEEP -> {
                    val sleep = checkNotNull(recap.sleep)
                    title(if (sleep.nights == 1) "A night for the record" else "Your average night", if (compact) 34f else 45f)
                    fun duration(minutes: Int) = formatUsageMinutes(minutes)
                    fun spoken(minutes: Int) = "${quantity(minutes / 60, "hour")} ${quantity(minutes % 60, "minute")}"
                    val same = sleep.shortest.minutes == sleep.longest.minutes
                    val longest = sleep.longest
                    val best = sleep.uninterrupted
                    val sharedRecord = best == longest
                    fun recordDate(night: WrappedSleepNight) =
                        if (night.ties > 1) "${quantity(night.ties, "night")} tied" else date(night.day)
                    content.addView(label(duration(sleep.averageMinutes), if (compact) 58f else 84f, accent).apply {
                        wrappedDisplay()
                        if (revealArt) arrive(this, 210, 515, rise = 18)
                        contentDescription = spoken(sleep.averageMinutes)
                        maxLines = 1
                        setAutoSizeTextTypeUniformWithConfiguration(30, if (compact) 58 else 84, 1, TypedValue.COMPLEX_UNIT_SP)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(16) })
                    lineText(if (sleep.nights == 1) "Asleep on ${date(longest.day)}"
                        else "Across ${number.format(sleep.nights)} saved nights in $year", 17f, ink, bold = true)
                    if (sleep.nights > 1 && sleep.splitNights > 0) {
                        val interval = (sleep.nights.toFloat() / sleep.splitNights).roundToInt()
                        val frequency = when {
                            sleep.splitNights == sleep.nights -> "Every night"
                            interval * sleep.splitNights == sleep.nights -> "1 in $interval"
                            interval >= 2 && abs(sleep.splitNights.toDouble() / sleep.nights - 1.0 / interval) <= .02 ->
                                "About 1 in $interval"
                            else -> share(sleep.splitNights.toLong(), sleep.nights.toLong()) + " of nights"
                        }
                        lineText("${quantity(sleep.splitNights, "split night")} · $frequency", 15f, muted)
                    }
                    if (sleep.nights > 1 && same) lineText("All saved nights round to this duration.", 14f, muted)
                    if (sleep.nights > 1 && !same) {
                        val gap = dp(if (compact) 9 else 16)
                        content.addView(View(this@WrappedActivity).apply { setBackgroundColor(wash) },
                            LinearLayout.LayoutParams(-1, dp(1)).apply { topMargin = gap; bottomMargin = gap })
                        val useColumns = resources.configuration.screenWidthDp / resources.configuration.fontScale >= 270
                        content.addView((if (useColumns) row().apply { gravity = Gravity.TOP } else stack()).apply {
                            fun record(name: String, night: WrappedSleepNight) {
                                addView(stack().apply {
                                    addView(label(name, 15f, muted).apply { typeface = Theme.semibold })
                                    addView(label(duration(night.minutes), if (compact) 23f else 27f, ink).apply {
                                        wrappedDisplay()
                                        contentDescription = spoken(night.minutes)
                                        includeFontPadding = false
                                    })
                                    addView(label(recordDate(night), 15f, muted))
                                }, LinearLayout.LayoutParams(if (useColumns) 0 else -1, -2, if (useColumns) 1f else 0f).apply {
                                    marginEnd = dp(4)
                                    bottomMargin = gap
                                })
                            }
                            record("Longest night", longest)
                            record("Shortest night", sleep.shortest)
                        })
                    }
                    if (!sharedRecord) lineText("Longest stretch ${duration(best.minutes)} · ${recordDate(best)}", 14f, muted)
                    if (sleep.estimated > 0) lineText("Includes estimates", 14f, muted)
                    if (sleep.chart.size > 1) {
                        lineText("Last ${sleep.chart.size} saved nights", 17f, ink, bold = true)
                        val chart = NightChart(this@WrappedActivity, sleep.chart, revealArt)
                        if (revealArt) finishEntrances.add { chart.finishReveal() }
                        content.addView(chart, LinearLayout.LayoutParams(-1, dp(if (compact) 96 else 135)).apply { topMargin = dp(6) })
                        if (sleep.chart.any { it.total > it.uninterrupted }) {
                            content.addView(row().apply {
                                fun swatch(color: Int, name: String) {
                                    addView(View(context).apply { setBackgroundColor(color) },
                                        LinearLayout.LayoutParams(dp(10), dp(10)).apply { marginEnd = dp(6) })
                                    addView(label(name, 14f, ink), LinearLayout.LayoutParams(-2, -2).apply { marginEnd = dp(16) })
                                }
                                swatch(NightChart.stretchColor, "Longest stretch")
                                swatch(NightChart.otherColor, "Other sleep")
                            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(9) })
                        }
                    }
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
                        addView(label(first.names.take(2).joinToString(" + "), 26f, ink).apply {
                            fontVariationSettings = "'wght' 760"
                            limitName()
                        })
                        if (first.names.size > 2) addView(label("And ${quantity(first.names.size - 2, "more activity", "more activities")}.", 14f, ink))
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(8) })
                }
                Section.DUO -> {
                    val duo = highlights.doubleAct!!
                    title("A familiar\ndouble act.")
                    lineText("Your top two activities by logs", 15f, muted)
                    hero(number.format(duo.days), if (compact) 78f else 112f)
                    lineText("days with logs for both", 22f, ink, bold = true)
                    content.addView(artwork(Motif.PAIR, accent, WrappedPrint.paper), artSpace(105))
                    duo.names.forEachIndexed { index, name ->
                        content.addView(label(name, 34f, if (index == 0) ink else WrappedPrint.paper).apply {
                            wrappedDisplay()
                            limitName()
                            setPadding(dp(14), dp(10), dp(14), dp(10))
                            setBackgroundColor(if (index == 0) WrappedPrint.paper else accent)
                            rotation = if (index == 0) -2f else 2f
                            if (revealArt) arrive(this, 105L + index * 50, 430, shift = if (index == 0) -64 else 64)

                        }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); if (index > 0) marginStart = dp(20) })
                    }
                }
                Section.PEAK -> {
                    val peakDay = highlights.peakDay!!
                    title(if (recap.peakOnReturn) "You came\nback with" else "Most logs\nin a day", if (compact) 37f else 51f)
                    content.addView(FrameLayout(this).apply {
                        addView(artwork(Motif.BURST, WrappedPrint.yellow, WrappedPrint.orange), FrameLayout.LayoutParams(-1, -1))
                        addView(label(number.format(peakDay.logs), 180f, WrappedPrint.ink).apply {
                            wrappedDisplay()
                            gravity = Gravity.CENTER
                            maxLines = 1
                            setAutoSizeTextTypeUniformWithConfiguration(18, 215, 2, TypedValue.COMPLEX_UNIT_SP)
                            if (revealArt) arrive(this, 335, 535, rise = 12, tilt = -8f, scale = 1.18f)
                        }, FrameLayout.LayoutParams(-1, -1).apply {
                            marginStart = dp(34)
                            marginEnd = dp(34)
                            topMargin = dp(34)
                            bottomMargin = dp(34)
                        })
                    }, artSpace(if (compact) 218 else 280))
                    lineText("logs on ${date(peakDay.day)}", 34f, ink, bold = true)
                    if (recap.peakOnReturn) lineText(
                        if (peakDay.ties > 1) "That tied your biggest day." else "Your biggest day of the year.",
                        18f, WrappedPrint.yellow, bold = true,
                    )
                    content.addView(label(peakDetails(peakDay.activities), if (peakDay.activities.size == 1) 22f else 18f, ink).apply {
                        includeFontPadding = false
                        typeface = Theme.semibold
                        if (Build.VERSION.SDK_INT >= 29) breakStrategy = android.graphics.text.LineBreaker.BREAK_STRATEGY_BALANCED
                        maxLines = 4
                        ellipsize = TextUtils.TruncateAt.END
                        if (revealArt) arrive(this, 505, 370, rise = 7, startAlpha = 0f)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(6) })
                    if (peakDay.ties > 1) lineText("Earliest of ${number.format(peakDay.ties)} tied dates.", 13f, muted)
                }
                Section.COMEBACK -> {
                    val comeback = checkNotNull(highlights.comeback)
                    title("Your longest break")
                    val count = label(number.format(comeback.days), 90f, ink).apply {
                        wrappedDisplay()
                        gravity = Gravity.CENTER
                        setPadding(0, 0, 0, 0)
                        if (revealArt) arrive(this, 300, 520, tilt = -5f, scale = 1.13f)
                    }
                    val unit = label("days", 26f, ink).apply {
                        wrappedDisplay()
                        gravity = Gravity.CENTER
                        setPadding(0, 0, 0, 0)
                    }
                    content.addView(FrameLayout(this).apply {
                        addView(artwork(Motif.GAP, ink, WrappedPrint.paper, comeback.days), FrameLayout.LayoutParams(-1, -1))
                        addView(stack().apply {
                            addView(count)
                            addView(unit)
                        }, FrameLayout.LayoutParams(-2, -2, Gravity.CENTER))
                        doOnLayout {
                            val diameter = minOf(width, height)
                            count.setTextSize(TypedValue.COMPLEX_UNIT_PX, diameter * .32f)
                            unit.setTextSize(TypedValue.COMPLEX_UNIT_PX, minOf(diameter * .08f, dp(32).toFloat()))
                        }
                    }, artSpace(if (compact) 192 else 272))
                    val interval = "${date(comeback.start.plusDays(1))} to ${date(comeback.end.minusDays(1))}"
                    content.addView(label("No logs from $interval", 18f, ink).apply {
                        typeface = Theme.semibold
                        gravity = Gravity.CENTER
                    })
                    if (comeback.ties > 1) lineText("First of ${number.format(comeback.ties)} equally long breaks.", 14f, muted)
                    content.addView(stack().apply {
                        rotation = -2f
                        setBackgroundColor(WrappedPrint.paper)
                        addView(View(context).apply { setBackgroundColor(ink) }, LinearLayout.LayoutParams(-1, dp(6)))
                        val back = if (recap.peakOnReturn) "Then came ${date(comeback.end)}." else "Back on ${date(comeback.end)}"
                        addView(label(back, if (compact) 24f else 30f, ink).apply {
                            wrappedDisplay()
                            setPadding(dp(14), dp(10), dp(14), dp(12))
                        })
                        if (!recap.peakOnReturn) {
                            val peak = recap.busiestDay
                            val tie = if (peak != null && peak.logs == comeback.logs && peak.ties > 1) " · Tied for your biggest day" else ""
                            addView(label(quantity(comeback.logs, "log") + tie, 17f, ink).apply {
                                setPadding(dp(14), 0, dp(14), dp(10))
                            })
                        }
                        if (revealArt) arrive(this, 930, 460, rise = 30, tilt = 5f, startAlpha = 0f)
                    }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = dp(12); bottomMargin = dp(8) })
                }
                Section.RHYTHM -> {
                    val rhythm = checkNotNull(highlights.rhythm)
                    val period = checkNotNull(recap.weekdays)
                    val weekdaysLead = rhythm.lead == WrappedRhythm.Lead.WEEKDAY
                    title(if (weekdaysLead) "You logged more often on weekdays." else "You logged more often on weekends.")
                    val groups = listOf("Weekdays" to rhythm.weekday, "Weekends" to rhythm.weekend)
                    val ratios = floatArrayOf(rhythm.weekday.logged.toFloat() / rhythm.weekday.dates,
                        rhythm.weekend.logged.toFloat() / rhythm.weekend.dates)
                    content.addView(artwork(Motif.RHYTHM, accent, ink, marks = ratios), artSpace(163))
                    groups.forEachIndexed { index, (name, group) ->
                        val color = if (index == 0) accent else ink
                        content.addView(row().apply {
                            addView(stack().apply {
                                addView(label(name, 19f, color).apply { wrappedDisplay() })
                                addView(label("${group.logged} of ${group.dates} days", 15f, muted))
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                            addView(label(share(group.logged.toLong(), group.dates.toLong()), 48f, color).apply {
                                wrappedDisplay()
                                gravity = Gravity.END
                                maxLines = 1
                                setAutoSizeTextTypeUniformWithConfiguration(18, 48, 1, TypedValue.COMPLEX_UNIT_SP)
                            }, LinearLayout.LayoutParams(0, -2, 1f))
                            if (revealArt) arrive(this, 170L + index * 80, 410, rise = 12)
                        }, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(12) })
                    }
                    lineText("${date(period.start)} to ${date(period.end)} · Days with at least one log", 14f, muted)
                }
                Section.RECAP -> {
                    fun posterText(text: String, size: Float, color: Int, strong: Boolean = false) =
                        label(text, size.coerceAtLeast(13f), color).apply {
                            setPadding(0, dp(1), 0, dp(1))
                            includeFontPadding = false
                            if (strong) wrappedDisplay()
                        }
                    val poster = stack().apply {
                        clipChildren = false
                        clipToPadding = false
                        setPadding(0, dp(6), 0, dp(10))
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
                        clipChildren = false
                        clipToPadding = false
                        setPadding(dp(3), dp(8), 0, dp(10))
                        addView(posterText(year.toString(), if (resources.configuration.fontScale >= 1.35f) 38f else 65f, ink, strong = true).apply {
                            letterSpacing = -.046f
                            setPadding(dp(10), 0, dp(10), 0)
                            setBackgroundColor(WrappedPrint.orange)
                            rotation = -3f
                            if (revealArt) arrive(this, 350, 425, rise = -11, scale = 1.08f)
                        })
                        val period = if (current) "Your year so far\nThrough ${date(today)}" else "Your year\nin LogIt"
                        addView(posterText(period, 14f, WrappedPrint.ink, strong = true),
                            LinearLayout.LayoutParams(0, -2, 1f).apply { marginStart = dp(16) })
                    })
                    poster.addView(rule(), LinearLayout.LayoutParams(-1, dp(1)))
                    winner?.let { leader ->
                        val tied = recap.leadersTied > 1
                        poster.addView(posterText("Most logged", 11f, WrappedPrint.ink, strong = true))
                        val value = if (tied) "${recap.leadersTied} activities tied" else leader.name
                        val duo = highlights.doubleAct
                        val total = when {
                            tied -> "${quantity(leader.logs, "log")} each"
                            duo != null -> "You logged it on ${leader.activeDays} days, ${duo.days} of them with ${duo.names[1]}."
                            leader.activeDays == recap.days -> "You logged it on all ${number.format(recap.days)} active days."
                            else -> "You logged it on ${leader.activeDays} of your ${recap.days} active days."
                        }
                        val band = stack()
                        band.addView(posterText(value, if (tied) 32f else 51f, WrappedPrint.ink, strong = true).apply {
                            limitName()
                        })
                        band.addView(posterText(total, 17f, WrappedPrint.ink).apply {
                            maxLines = 3
                            ellipsize = TextUtils.TruncateAt.END
                            contentDescription = total
                        })
                        poster.addView(band, LinearLayout.LayoutParams(-1, -2).apply { bottomMargin = dp(13) })
                        val shownTies = recap.leadersTied.coerceAtMost(2)
                        if (tied) recap.leaders.take(shownTies).forEach {
                            poster.addView(posterText(it.name, 13f, WrappedPrint.ink).apply { limitName() })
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
                    recap.busiestDay?.takeUnless { recap.peakOnReturn }?.let { day ->
                        peak("Peak day", "${quantity(day.logs, "log")} on ${date(day.day)}",
                            if (day.ties > 1) "Earliest of ${number.format(day.ties)} tied dates" else null)
                    }
                    recap.sleep?.let { sleep ->
                        val average = formatUsageMinutes(sleep.averageMinutes)
                        peak("Sleep", if (sleep.nights == 1) "$average on ${date(sleep.longest.day)}"
                            else "$average on average across ${number.format(sleep.nights)} nights", null)
                    }
                    if (recap.peakOnReturn) {
                        val back = checkNotNull(highlights.comeback)
                        val peak = checkNotNull(recap.busiestDay)
                        poster.addView(rule(), LinearLayout.LayoutParams(-1, dp(1)))
                        poster.addView(stack().apply {
                            setPadding(0, dp(8), 0, 0)
                            addView(posterText("After a ${number.format(back.days)}-day break, you logged", 16f, ink))
                            addView(posterText("${number.format(back.logs)} times on ${date(back.end)}.", 26f, accent, strong = true))
                            if (peak.ties > 1) addView(posterText("Earliest of ${peak.ties} tied peak days", 13f, ink))
                        })
                    }
                    content.addView(poster, LinearLayout.LayoutParams(-1, -2))
                    val firstDay = LocalDate.of(year, 1, 1)
                    val marks = FloatArray(if (current) today.dayOfYear else firstDay.lengthOfYear()) { i ->
                        val count = recap.dailyTotals[firstDay.plusDays(i.toLong())]
                        when {
                            count == null -> 0f
                            count == recap.busiestDay?.logs -> 2f
                            else -> 1f
                        }
                    }
                    content.addView(artwork(Motif.YEAR, ink, WrappedPrint.orange, marks = marks), artSpace(72))
                    if (revealArt) poster.children.forEachIndexed { index, view ->
                        if (index > 0 && view is ViewGroup) arrive(view, 175L + index * 38, 430, rise = 8)
                    }
                }
            }
            return ChapterPage(sheet, scroll, slideHeading)
        }

        fun buildHeader(section: Section, position: Int): View {
            val ink = section.ink
            val surface = section.surface
            val header = row().apply {
                setPadding(dp(18), 0, dp(12), 0)
                setBackgroundColor(surface)
                if (sections.size > 1) addView(Button(context).apply {
                    tag = "chapters"
                    text = getString(R.string.wrapped_chapter_position, position + 1, sections.size)
                    contentDescription = getString(R.string.wrapped_chapter_picker, position + 1, sections.size)
                    setTextColor(ink)
                    typeface = Theme.semibold
                    textSize = 14f
                    setPadding(0, 0, 0, 0)
                    setSingleLine()
                    isAllCaps = false
                    minWidth = dp(48)
                    minimumWidth = dp(48)
                    stateListAnimator = null
                    background = android.graphics.drawable.RippleDrawable(
                        ColorStateList.valueOf(ColorUtils.setAlphaComponent(ink, 36)), null,
                        Theme.shape(0xffffffff.toInt(), dp(8).toFloat()))
                    setOnClickListener {
                        PrettyDialog.Builder(this@WrappedActivity).setTitle("Chapters")
                            .setSingleChoiceItems(sections.mapIndexed { index, item ->
                                "${index + 1}   ${chapterLabel(item)}"
                            }.toTypedArray(), position) { _, index -> navigate(index) }
                            .setNegativeButton("Cancel", null).show()
                    }
                }, LinearLayout.LayoutParams(-2, dp(44)).apply { marginEnd = dp(10) })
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
            return header
        }

        fun buildFooter(section: Section, position: Int, pageGuessing: Boolean): View = row().apply {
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
            val nextTitle = when {
                pageGuessing -> "Skip guess"
                next == Section.PEAK && recap.peakOnReturn -> "See your comeback"
                next == Section.ACTIVITY && !awaitingGuess -> "See top activities"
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
        }

        fun buildScene(index: Int, page: ChapterPage, pageGuessing: Boolean, preview: Boolean): ChapterFrame {
            val item = sections[index]
            val frame = ChapterFrame(item).apply {
                tag = year to item
                setBackgroundColor(item.surface)
                setRail(buildHeader(item, position))
                setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
                addView(stack().apply {
                    addView(rail, LinearLayout.LayoutParams(-1, -2))
                    addView(page.sheet, LinearLayout.LayoutParams(-1, 0, 1f))
                    addView(buildFooter(item, index, pageGuessing), LinearLayout.LayoutParams(-1, -2))
                }, FrameLayout.LayoutParams(-1, -1))
            }
            if (preview) {
                frame.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
                frame.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
                frame.isClickable = true
            } else if (focused != null) frame.findViewWithTag<View>(focused)?.requestFocus()
            return frame
        }

        if (!::stage.isInitialized) {
            stage = FrameLayout(this)
            ViewCompat.setOnApplyWindowInsetsListener(stage) { view, insets ->
                val bars = insets.getInsets(WindowInsetsCompat.Type.systemBars() or WindowInsetsCompat.Type.displayCutout())
                safeArea.set(bars.left, bars.top + dp(6), bars.right, bars.bottom + dp(8))
                (view as ViewGroup).children.forEach {
                    it.setPadding(safeArea.left, safeArea.top, safeArea.right, safeArea.bottom)
                }
                insets
            }
            setContentView(stage)
        }
        val page = buildPage(section, preview = false, showingGuess = guessing)
        scroll = page.scroll
        sceneFrame = buildScene(position, page, guessing, preview = false)
        previewFactory = { turn ->
            val index = if (guessing && turn > 0) position else position + turn
            sections.getOrNull(index)?.let { target ->
                val prompt = target == Section.ACTIVITY && canGuess && guess == null && index != position
                buildScene(index, buildPage(target, preview = true, showingGuess = prompt), prompt, preview = true)
            }
        }
        canSwipeBack = position > 0
        canSwipeForward = position < sections.lastIndex || guessing
        gestureAction = { turn ->
            if (guessing && turn > 0) reveal("", swipeTurn = true)
            else navigate(position + turn, swipeTurn = true)
        }
        stage.setBackgroundColor(surface)
        if (departing == null) stage.removeAllViews()
        stage.addView(sceneFrame, FrameLayout.LayoutParams(-1, -1))
        ViewCompat.requestApplyInsets(stage)
        if (departing == null) {
            updateSystemBars()
        } else {
            // Keep the original views attached. Reparenting them restarts chart reveals.
            departing.importantForAccessibility = View.IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            departing.descendantFocusability = ViewGroup.FOCUS_BLOCK_DESCENDANTS
            departing.setRail(buildHeader(departing.section, position))
            val width = departing.width
            val start = departing.translationX
            val incoming = sceneFrame
            incoming.moveTo(start + direction * width)
            var switched = false
            pageTurn = ValueAnimator.ofFloat(start, -direction * width.toFloat()).apply {
                duration = if (swipe) 260L else 410L
                interpolator = PathInterpolator(.32f, .72f, 0f, 1f)
                addUpdateListener {
                    val x = it.animatedValue as Float
                    departing.moveTo(x)
                    incoming.moveTo(x + direction * width)
                    if (!switched && abs(x) >= width / 2f) {
                        switched = true
                        updateSystemBars()
                    }
                }
                addListener(object : AnimatorListenerAdapter() {
                    override fun onAnimationEnd(animation: Animator) {
                        pageTurn = null
                        stage.removeView(departing)
                        incoming.moveTo(0f)
                        if (!switched) updateSystemBars()
                    }
                })
            }.also { it.start() }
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
        previewSheet?.moveTo(direction * sceneFrame.width + travel)
    }

    private fun settleDrag() {
        draggingChapter = false
        val sheet = sceneFrame
        pageTurn = ValueAnimator.ofFloat(sheet.translationX, 0f).apply {
            duration = 300
            interpolator = easing
            addUpdateListener {
                val x = it.animatedValue as Float
                sheet.moveTo(x)
                previewSheet?.moveTo(previewDirection * sheet.width + x)
            }
            addListener(object : AnimatorListenerAdapter() {
                override fun onAnimationEnd(animation: Animator) {
                    pageTurn = null
                    sheet.moveTo(0f)
                    clearPreview()
                }
            })
        }.also { it.start() }
    }
    private fun View.containsTouch(event: MotionEvent): Boolean {
        val bounds = android.graphics.Rect()
        return getGlobalVisibleRect(bounds) && bounds.contains(event.rawX.toInt(), event.rawY.toInt())
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (!::scroll.isInitialized) return super.dispatchTouchEvent(event)
        when (event.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                pageTurn?.let { if (it.isStarted) it.end() }
                sceneFrame.moveTo(0f)
                clearPreview()
                finishChapterArt()
                draggingChapter = false
                gesture = if (scroll.containsTouch(event)) event.x to event.y else null
            }
            MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_POINTER_DOWN -> {
                gesture = null
                if (draggingChapter) {
                    settleDrag()
                    return true
                }
            }
            MotionEvent.ACTION_MOVE -> {
                val start = gesture ?: return super.dispatchTouchEvent(event)
                val dx = event.x - start.first
                val dy = event.y - start.second
                if (!draggingChapter && abs(dy) > dp(12) && abs(dy) > abs(dx)) gesture = null
                else if (!draggingChapter && abs(dx) > dp(12) && abs(dx) > abs(dy) * 1.5f) {
                    draggingChapter = true
                    // A drag can begin on a choice, chart bar or flip card. Cancel its tap
                    // even if the user reverses direction or ends below the turn threshold.
                    val cancel = MotionEvent.obtain(event)
                    cancel.action = MotionEvent.ACTION_CANCEL
                    super.dispatchTouchEvent(cancel)
                    cancel.recycle()
                }
                if (draggingChapter) {
                    if (ValueAnimator.areAnimatorsEnabled()) {
                        val limit = dp(14).toFloat()
                        if (canTurn(dx)) {
                            val width = sceneFrame.width.toFloat()
                            val travel = dx.coerceIn(-width, width)
                            showPreview(if (dx < 0) 1 else -1, travel)
                            sceneFrame.moveTo(travel)
                        } else {
                            clearPreview()
                            sceneFrame.moveTo((dx * .2f).coerceIn(-limit, limit))
                        }
                    }
                    return true
                }
            }
            MotionEvent.ACTION_UP -> {
                val start = gesture
                gesture = null
                if (start != null && draggingChapter) {
                    val dx = event.x - start.first
                    val dy = event.y - start.second
                    val swipe = abs(dx) > dp(48) && abs(dx) > abs(dy) * 1.5f
                    draggingChapter = false
                    if (swipe && canTurn(dx)) gestureAction(if (dx < 0) 1 else -1)
                    else settleDrag()
                    return true
                }
            }
        }
        return super.dispatchTouchEvent(event)
    }
}
