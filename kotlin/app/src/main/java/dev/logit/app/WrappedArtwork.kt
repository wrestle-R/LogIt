package dev.logit.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.animation.LinearInterpolator
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt

/** Flexible artwork between the headline and the last line of a Wrapped poster. */
internal class WrappedArtwork(
    context: Context,
    private val motif: Motif,
    private val ink: Int,
    private val accent: Int,
    private val animateArt: Boolean,
    private val tiles: Int = 0,
    private val marks: FloatArray = floatArrayOf(),
    private val joinGap: Boolean = false,
) : View(context) {
    enum class Motif(val cycle: Long) {
        WAVE(8400), BURST(6800), LOOPS(11200), PAIR(7400), NIGHT(12600),
        GAP(8400), STREAK(3200), SHARE(5800), RHYTHM(7400), YEAR(9800), STRIPES(3200)
    }

    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private var phase = 0f
    private var motion: ValueAnimator? = null
    private var gap = if (joinGap) .15f else 0f

    fun finishReveal() {
        gap = 0f
        invalidate()
    }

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
                duration = motif.cycle
                repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    if (gap > 0f) {
                        val join = ((currentPlayTime - 260) / 730f).coerceIn(0f, 1f)
                        gap = .075f * (1f + cos(PI * join).toFloat())
                    }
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
        val turn = phase * 2 * PI
        val drift = .5f - .5f * cos(turn).toFloat()
        if (motif == Motif.STRIPES) {
            canvas.drawColor(ink)
            val spacing = wrappedDp(16).toFloat()
            pen.color = accent
            pen.alpha = 72
            pen.strokeWidth = wrappedDp(3).toFloat()
            var y = (phase - 1) * spacing
            while (y <= h + w) {
                canvas.drawLine(0f, y, w, y - w, pen)
                y += spacing
            }
            return
        }
        if (motif == Motif.SHARE || motif == Motif.RHYTHM) {
            // A hundred punched shapes per band. Filled stamps show the share.
            val pitch = w / 20
            val band = h / marks.size
            val size = minOf(pitch, band / 6.8f)
            pen.strokeWidth = size * .085f
            marks.forEachIndexed { b, share ->
                pen.color = if (b == 0) ink else accent
                val amount = (share * 100).roundToInt()
                for (i in 0 until 100) {
                    val col = i / 5
                    val row = i % 5
                    val curve = (col / 20f + if (b == 0) -phase else phase) * 2 * PI
                    val pulse = sin(curve + row * .21).toFloat()
                    val x = (col + .5f) * pitch
                    val y = band * (b + .5f) + (row - 2) * size + pulse * (band - 5 * size) * .43f
                    val radius = size * (.39f + .044f * cos(curve).toFloat())
                    canvas.save()
                    canvas.rotate(pulse * 16.6f, x, y)
                    pen.style = if (i < amount) Paint.Style.FILL else Paint.Style.STROKE
                    canvas.drawRect(x - radius, y - radius, x + radius, y + radius, pen)
                    canvas.restore()
                }
            }
            return
        }
        if (motif == Motif.YEAR) {
            val columns = (marks.size + 6) / 7
            val pitch = minOf(w / columns, h / 8)
            val left = (w - columns * pitch) / 2
            val amplitude = minOf((h - 7 * pitch) / 2, w * .08f)
            marks.forEachIndexed { i, mark ->
                val col = i / 7
                val wave = sin(turn + col * 2 * PI / columns).toFloat()
                val x = left + col * pitch
                val y = h / 2 + amplitude * wave + (i % 7 - 3.5f) * pitch
                pen.color = if (mark == 2f) accent else ink
                pen.alpha = if (mark > 0f) 255 else 38
                canvas.drawRect(x, y, x + pitch * .86f, y + pitch * .86f, pen)
            }
            return
        }
        if (motif == Motif.NIGHT) {
            val radius = minOf(w * .24f, h * .44f)
            val x = w * .92f
            val y = h * (.52f - .07f * drift)
            pen.color = ink
            canvas.drawCircle(x, y, radius, pen)
            pen.color = accent
            canvas.drawCircle(x + radius * .38f, y - radius * .34f, radius * .92f, pen)
            pen.color = ink
            repeat(12) { index ->
                val starX = w * ((index * 37 + 8 + drift * 8) % 100) / 100f
                val starY = h * ((index * 29 + 13) % 80 + 10) / 100f
                val pulse = (.5 + .5 * sin(index * 2.6 + turn * 3)).toFloat()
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
                    val angle = (i + layer * .65) * PI / 24 + turn * (if (layer == 0) 3 else -2) / 24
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
        if (motif == Motif.LOOPS || motif == Motif.PAIR) {
            val pair = motif == Motif.PAIR
            pen.style = Paint.Style.STROKE
            pen.strokeWidth = minOf(w * .034f, h * .052f)
            // Thread the second ring through the first on the double-act poster.
            repeat(if (pair) 3 else 2) { pass ->
                val side = pass % 2
                canvas.save()
                if (pass == 2) canvas.clipRect(0f, h / 2, w, h)
                pen.color = if (side == 0) ink else accent
                val sign = if (side == 0) 1 else -1
                val x = w * (.5f - sign * (if (pair) .24f + .04f * cos(turn).toFloat() else .29f))
                val y = h * (.5f + sign * (if (pair) .05f * sin(turn).toFloat() else -.055f * cos(turn).toFloat()))
                for (i in 0..4) {
                    val rx = w * (.42f - .069f * i)
                    val ry = h * (.435f - .073f * i)
                    canvas.save()
                    if (!pair) canvas.rotate(4.6f * sin(turn + .25 * i).toFloat(), x, y)
                    canvas.drawOval(x - rx, y - ry, x + rx, y + ry, pen)
                    canvas.restore()
                }
                canvas.restore()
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
                val pulse = sin(index * .65 - turn).toFloat()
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
            val angle = (x - phase) * 2 * PI + .55
            return h * (.5f + .21f * sin(angle).toFloat() +
                (row - .5f) * (.42f + .14f * cos(angle).toFloat()))
        }
        for (i in 0 until 20) {
            val shift = if (motif == Motif.GAP) (if (i < 8) -1 else 1) * gap else -phase / 4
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
