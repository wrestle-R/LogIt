package dev.logit.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.view.View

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

internal class NightChart(context: Context, private val nights: List<Pair<Long, Long>>) : View(context) {
    private val paint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val peak = nights.maxOf { it.first }.toFloat()

    init {
        contentDescription = nights.joinToString(". ") { (total, longest) ->
            "${formatUsageMinutes((total / 60_000).toInt())} total, ${formatUsageMinutes((longest / 60_000).toInt())} longest stretch"
        }
    }

    override fun onDraw(canvas: Canvas) {
        val step = width.toFloat() / nights.size
        val bottom = height.toFloat()
        nights.forEachIndexed { index, (total, longest) ->
            val x = index * step
            fun bar(length: Long, color: Int) {
                paint.color = color
                val radius = minOf(step * .2f, height * .12f)
                canvas.drawRoundRect(x + step * .08f, bottom * (1 - length / peak), x + step * .92f,
                    bottom, radius, radius, paint)
            }
            bar(total, 0xffbaa6ec.toInt())
            bar(longest, 0xff4a3577.toInt())
        }
    }
}
