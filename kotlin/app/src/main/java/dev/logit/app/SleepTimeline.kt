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
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val peak = nights.maxOf { it.total }
    private val easing = PathInterpolator(.23f, 1f, .32f, 1f)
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
                duration = 880
                interpolator = null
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
        val step = width.toFloat() / nights.size
        paint.textSize = wrappedDp(13).toFloat()
        paint.textAlign = Paint.Align.CENTER
        paint.typeface = Theme.medium
        val showLabels = step >= wrappedDp(63)
        val bottom = height - wrappedDp(23).toFloat()
        val plotHeight = bottom - if (showLabels) wrappedDp(23) else 0
        nights.forEachIndexed { index, night ->
            val x = index * step
            val start = .4f * index / nights.size
            val fraction = easing.getInterpolation(((progress - start) / .6f).coerceIn(0f, 1f))
            fun bar(length: Long, color: Int) {
                paint.color = color
                val radius = minOf(step * .12f, wrappedDp(7).toFloat())
                canvas.drawRoundRect(x + step * .055f, bottom - plotHeight * (length.toFloat() / peak) * fraction,
                    x + step * .945f, bottom, radius, radius, paint)
            }
            bar(night.total, 0xff64538e.toInt())
            bar(night.uninterrupted, if (night.total == peak) 0xffe5d6ff.toInt() else 0xffbca2ff.toInt())
            paint.color = 0xfff5efff.toInt()
            if (showLabels) {
                canvas.drawText(totals[index], x + step / 2, bottom - plotHeight * (night.total.toFloat() / peak) * fraction - wrappedDp(5), paint)
                canvas.drawText(dates[index], x + step / 2, height - wrappedDp(5).toFloat(), paint)
            }
        }
        if (!showLabels) {
            paint.textAlign = Paint.Align.LEFT
            canvas.drawText(dates.first(), 0f, height - wrappedDp(5).toFloat(), paint)
            paint.textAlign = Paint.Align.RIGHT
            canvas.drawText(dates.last(), width.toFloat(), height - wrappedDp(5).toFloat(), paint)
        }
    }
}
