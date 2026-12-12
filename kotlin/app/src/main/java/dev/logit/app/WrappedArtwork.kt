package dev.logit.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/** Flexible artwork between the headline and the last line of a Wrapped poster. */
internal class WrappedArtwork(
    context: Context,
    private val motif: Motif,
    private val ink: Int,
    private val accent: Int,
    private val animateArt: Boolean,
    private val tiles: Int = 0,
) : View(context) {
    enum class Motif { WAVE, BURST, LOOPS, NIGHT, GAP, STREAK }

    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private var phase = 0f
    private var motion: ValueAnimator? = null

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) {
            motion?.cancel()
            motion = null
        } else if (animateArt && motion == null && ValueAnimator.areAnimatorsEnabled()) {
            motion = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = 2800
                repeatCount = ValueAnimator.INFINITE
                repeatMode = ValueAnimator.REVERSE
                addUpdateListener {
                    phase = it.animatedValue as Float
                    invalidate()
                }
                start()
            }
        }
    }

    override fun onDetachedFromWindow() {
        motion?.cancel()
        motion = null
        super.onDetachedFromWindow()
    }

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (motif == Motif.NIGHT) {
            val radius = minOf(w * .24f, h * .44f)
            val x = w * .97f
            val y = h * (.53f - .065f * phase)
            pen.color = ink
            canvas.drawCircle(x, y, radius, pen)
            pen.color = accent
            canvas.drawCircle(x + radius * .38f, y - radius * .34f, radius * .92f, pen)
            pen.color = ink
            repeat(12) { index ->
                val starX = w * ((index * 37 + 8 + phase * 8) % 100) / 100f
                val starY = h * ((index * 29 + 13) % 80 + 10) / 100f
                val pulse = (.5 + .5 * sin(index * 2.6 + phase * 5)).toFloat()
                pen.alpha = (110 + pulse * 145).toInt()
                canvas.drawCircle(starX, starY, wrappedDp(1) * (1 + pulse), pen)
            }
            return
        }
        if (motif == Motif.BURST) {
            canvas.translate(w / 2, h / 2)
            // Two offset, fluted discs leave a solid area for the number.
            for (layer in 0..1) {
                shape.rewind()
                for (i in 0 until 48) {
                    val angle = (i + layer * .65) * PI / 24 + phase * (if (layer == 0) .42 else -.32)
                    val radius = if (i % 2 == 0) 1f else .8f
                    val x = cos(angle).toFloat() * w * (.64f - layer * .08f) * radius
                    val y = sin(angle).toFloat() * h * (.5f - layer * .05f) * radius
                    if (i == 0) shape.moveTo(x, y) else shape.lineTo(x, y)
                }
                shape.close()
                pen.color = if (layer == 0) accent else ink
                canvas.drawPath(shape, pen)
            }
            return
        }
        if (motif == Motif.LOOPS) {
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = minOf(w * .034f, h * .052f)
            repeat(2) { side ->
                pen.color = if (side == 0) ink else accent
                val x = w * (.21f + side * .58f)
                val y = h * (.4f + side * .2f + phase * (if (side == 0) .11f else -.11f))
                for (i in 0..4) {
                    val rx = w * (.42f - .069f * i)
                    val ry = h * (.46f - .073f * i)
                    canvas.drawOval(x - rx, y - ry, x + rx, y + ry, pen)
                }
            }
            return
        }

        if (motif == Motif.STREAK) {
            val columns = minOf(14, tiles)
            val rows = (tiles + columns - 1) / columns
            val cell = w / columns
            val size = minOf(cell * .94f, h * .64f / rows)
            repeat(tiles) { index ->
                val x = (index % columns + .5f) * cell
                val pulse = sin(index * .57 + phase * PI * 2).toFloat()
                val y = h * (.5f + .15f * pulse) + (index / columns - (rows - 1) / 2f) * size
                val radius = size * (.41f + .06f * pulse)
                pen.color = if (index % 4 == 0) accent else ink
                for (echo in 3 downTo 0) {
                    val offset = echo * size * .24f
                    pen.alpha = 255 - 72 * echo
                    canvas.drawRect(x - radius, y - radius - offset, x + radius, y + radius - offset, pen)
                }
            }
            return
        }

        // Each column follows the same curve so neighboring tile edges line up.
        fun edge(x: Float, row: Float): Float {
            val angle = x * 2 * PI + .55 + phase * 1.8
            return h * (.5f + .21f * sin(angle).toFloat() +
                (row - .5f) * (.42f + .14f * cos(angle).toFloat()))
        }
        for (i in 0 until 16) {
            val shift = if (motif == Motif.GAP) (if (i < 8) -1 else 1) * (.03f + phase * .12f) else 0f
            val left = i / 16f + shift
            val right = (i + .94f) / 16 + shift
            for (j in 0 until 6) {
                val top = j / 6f
                val bottom = (j + .94f) / 6
                shape.rewind()
                shape.moveTo(left * w, edge(left, top))
                shape.lineTo(right * w, edge(right, top))
                shape.lineTo(right * w, edge(right, bottom))
                shape.lineTo(left * w, edge(left, bottom))
                shape.close()
                pen.color = if ((i + j) % 2 == 0) ink else accent
                canvas.drawPath(shape, pen)
            }
        }
    }
}
