package dev.logit.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View
import android.view.animation.PathInterpolator
import java.time.format.DateTimeFormatter

/** Each bar is time asleep. The gaps keep their real position and length. */
internal class SleepTimeline(context: Context, night: SleepSummary, private val color: Int) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val parts = night.spans.map {
        val length = (night.wakeTime - night.bedtime).toFloat()
        (it.start - night.bedtime) / length to (it.end - night.bedtime) / length
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onDraw(canvas: Canvas) {
        val h = height.toFloat()
        val r = h / 3
        paint.color = color
        paint.alpha = 38
        canvas.drawRoundRect(0f, 0f, width.toFloat(), h, r, r, paint)
        paint.color = color
        for ((left, right) in parts) {
            canvas.drawRoundRect(left * width, 0f, right * width, h, r, r, paint)
        }
    }
}

internal class NightChart(
    context: Context,
    private val nights: List<WrappedChartNight>,
    private val animateBars: Boolean,
) : View(context) {
    companion object {
        val stretchColor = 0xffd2beff.toInt()
        val otherColor = 0xff8973bc.toInt()
    }
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val peak = nights.maxOf { it.total }
    // Two equal intervals, rounded up to whole hours or half hours for short nights.
    private val interval = if (peak <= 3_600_000L) 1_800_000L else
        ((peak + 7_200_000L - 1) / 7_200_000L) * 3_600_000L
    private val ticks = listOf(duration(interval), duration(2 * interval))
    private val date = DateTimeFormatter.ofPattern("MMM d")
    private val dates = nights.map { it.day.format(date) }
    private fun duration(time: Long) = formatUsageMinutes(((time + 30_000L) / 60_000L).toInt())
    private val totals = nights.map { duration(it.total) }
    private var reveal: ValueAnimator? = null
    private var progress = if (animateBars) 0f else 1f

    init {
        contentDescription = nights.mapIndexed { index, night ->
            "${dates[index]}, ${totals[index]} total, ${duration(night.uninterrupted)} longest stretch"
        }.joinToString(". ")
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (progress < 1f && ValueAnimator.areAnimatorsEnabled()) {
            reveal = ValueAnimator.ofFloat(0f, 1f).apply {
                startDelay = 140
                duration = 430
                interpolator = PathInterpolator(.23f, 1f, .32f, 1f)
                addUpdateListener {
                    progress = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        } else progress = 1f
    }

    fun finishReveal() {
        reveal?.end()
        progress = 1f
        invalidate()
    }

    override fun onDetachedFromWindow() {
        reveal?.cancel()
        reveal = null
        progress = 1f
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        paint.textSize = wrappedDp(13).toFloat()
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Theme.medium
        val showLabels = width / nights.size >= wrappedDp(63)
        val left = if (showLabels) 0f else ticks.maxOf { paint.measureText(it) } + wrappedDp(7)
        val step = (width - left) / nights.size
        val bottom = height - wrappedDp(23).toFloat()
        val plotHeight = bottom - wrappedDp(if (showLabels) 23 else 9)
        val scale = if (showLabels) peak else 2 * interval
        if (!showLabels) {
            paint.textAlign = Paint.Align.RIGHT
            ticks.forEachIndexed { i, tick ->
                val y = bottom - plotHeight * (i + 1) / 2
                paint.color = 0x55f5efff
                paint.strokeWidth = wrappedDp(1).toFloat()
                canvas.drawLine(left, y, width.toFloat(), y, paint)
                paint.color = 0xffdbd4ef.toInt()
                canvas.drawText(tick, left - wrappedDp(7), y - (paint.ascent() + paint.descent()) / 2, paint)
            }
        }
        // Fade the chart at its real heights. A moving wave of short bars reads
        // as a drop in sleep, especially when all 30 nights are visible.
        val opacity = (72 + 183 * progress).toInt()
        nights.forEachIndexed { index, night ->
            val x = left + index * step
            fun bar(length: Long, color: Int) {
                paint.color = color
                paint.alpha = opacity
                val radius = minOf(step * .12f, wrappedDp(7).toFloat())
                canvas.drawRoundRect(x + step * .08f, bottom - plotHeight * (length.toFloat() / scale),
                    x + step * .92f, bottom, radius, radius, paint)
            }
            if (night.total > night.uninterrupted) bar(night.total, otherColor)
            bar(night.uninterrupted, stretchColor)
            paint.color = 0xfff5efff.toInt()
            if (showLabels) {
                canvas.drawText(totals[index], x + step / 2, bottom - plotHeight * (night.total.toFloat() / peak) - wrappedDp(5), paint)
                canvas.drawText(dates[index], x + step / 2, height - wrappedDp(5).toFloat(), paint)
            }
        }
        if (!showLabels) {
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(dates.first(), left, height - wrappedDp(5).toFloat(), paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(dates.last(), width.toFloat(), height - wrappedDp(5).toFloat(), paint)
        }
    }
}
