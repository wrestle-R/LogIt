package dev.logit.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import android.view.animation.LinearInterpolator
import androidx.core.graphics.withRotation
import androidx.core.graphics.withSave
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.roundToInt

// Stay to the right of the title even when the text wraps.
private val nightStars = floatArrayOf(.72f, .15f, .82f, .06f, .97f, .11f, .94f, .36f,
    .74f, .86f, .69f, .72f, .98f, .55f, .88f, .96f)

/** Flexible artwork between the headline and the last line of a Wrapped poster. */
internal class WrappedArtwork(
    context: Context,
    private val motif: Motif,
    private val ink: Int,
    private val accent: Int,
    private val animateArt: Boolean,
    private val tiles: Int = 0,
    private val marks: FloatArray = floatArrayOf(),
    private val revealPrint: Boolean = false,
) : View(context) {
    enum class Motif(val cycle: Long) {
        WAVE(8400), BURST(6800), LOOPS(11200), PAIR(7400), NIGHT(12600),
        GAP(810), STREAK(5800), SHARE(11200), RHYTHM(12600), YEAR(940), STRIPES(3200)
    }

    private val pen = Paint(Paint.ANTI_ALIAS_FLAG)
    private val shape = Path()
    private val printOnce = motif == Motif.GAP || motif == Motif.YEAR
    private var phase = if (printOnce && !revealPrint) 1f else 0f
    private var settling = if (revealPrint && animateArt) 0f else 1f
    private var motion: ValueAnimator? = null

    fun finishReveal() {
        motion?.cancel()
        phase = 1f
        invalidate()
    }

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onVisibilityAggregated(isVisible: Boolean) {
        super.onVisibilityAggregated(isVisible)
        if (!isVisible) {
            if (motion != null && printOnce) phase = 1f
            motion?.cancel()
            motion = null
        } else if (animateArt && motion == null && ValueAnimator.areAnimatorsEnabled()) {
            if (printOnce && phase == 1f) return
            motion = ValueAnimator.ofFloat(0f, 1f).apply {
                duration = motif.cycle
                if (printOnce) startDelay = 320 else repeatCount = ValueAnimator.INFINITE
                interpolator = LinearInterpolator()
                addUpdateListener {
                    phase = it.animatedValue as Float
                    if (settling < 1f) settling = (it.currentPlayTime / 940f).coerceAtMost(1f)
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
            val amplitude = .33f + .10f * cos(settling * PI).toFloat()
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
                    val y = band * (b + .5f) + (row - 2) * size + pulse * (band - 5 * size) * amplitude
                    val radius = size * (.39f + .044f * cos(curve).toFloat())
                    canvas.withRotation(pulse * 16.6f, x, y) {
                        pen.style = if (i < amount) Paint.Style.FILL else Paint.Style.STROKE
                        drawRect(x - radius, y - radius, x + radius, y + radius, pen)
                    }
                }
            }
            return
        }
        if (motif == Motif.GAP) {
            // One mark for every date between the last log and the return.
            val radius = minOf(w, h) * .48f
            val step = 360f * .82f / tiles
            val outer = radius * .855f
            val inner = radius * .663f
            pen.style = Paint.Style.STROKE
            canvas.translate(w / 2, h / 2)
            repeat(tiles) { index ->
                val start = 360f * .34f + step * (index + .05f)
                val fill = ((phase * (tiles + 2) - index) / 3f).coerceIn(0f, 1f)
                pen.color = accent
                pen.strokeWidth = radius * .265f
                canvas.drawArc(-outer, -outer, outer, outer, start, step * .9f, false, pen)
                if (fill > 0f) {
                    pen.color = ink
                    pen.strokeWidth = radius * .265f * fill
                    canvas.drawArc(-outer, -outer, outer, outer, start, step * .9f, false, pen)
                }
                pen.color = accent
                pen.strokeWidth = radius * .048f
                canvas.drawArc(-inner, -inner, inner, inner, start, step * .9f, false, pen)
            }
            return
        }
        if (motif == Motif.YEAR) {
            val columns = (marks.size + 6) / 7
            val pitch = minOf(w / columns, h / 10)
            val left = (w - columns * pitch) / 2
            val amplitude = minOf((h - 9 * pitch) / 2, w * .095f)
            val settle = (1f - cos(phase * PI).toFloat()) / 2
            repeat(columns) { col ->
                val x = left + col * pitch
                val u = (col + .5f) / columns
                val wave = sin(turn + u * PI * 2).toFloat()
                val y = h / 2 + amplitude * (wave * (1 - settle) + (1 - 2 * u) * settle)
                pen.color = ink
                canvas.drawRect(x, y - pitch * 4.5f, x + pitch + .6f, y + pitch * 4.5f, pen)
                for (row in 0..6) {
                    val mark = marks.getOrNull(col * 7 + row) ?: break
                    pen.color = if (mark == 2f) accent else WrappedPrint.paper
                    pen.alpha = if (mark > 0f) 255 else 48
                    val top = y + (row - 3.42f) * pitch
                    canvas.drawRect(x + pitch * .08f, top, x + pitch * .92f, top + pitch * .84f, pen)
                }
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
            repeat(nightStars.size / 2) { index ->
                val starX = w * nightStars[2 * index]
                val starY = h * nightStars[2 * index + 1]
                val pulse = (.5 + .5 * sin(index * 2.6 + turn * 3)).toFloat()
                pen.alpha = (110 + pulse * 145).toInt()
                if (index % 3 == 0) {
                    val size = radius * (.05f + .055f * pulse)
                    shape.rewind()
                    shape.moveTo(starX, starY - size)
                    shape.quadTo(starX, starY, starX + size, starY)
                    shape.quadTo(starX, starY, starX, starY + size)
                    shape.quadTo(starX, starY, starX - size, starY)
                    shape.quadTo(starX, starY, starX, starY - size)
                    canvas.drawPath(shape, pen)
                } else canvas.drawCircle(starX, starY, wrappedDp(1) * (1 + pulse), pen)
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
                canvas.withSave {
                    val side = pass % 2
                    if (pass == 2) clipRect(0f, h / 2, w, h)
                    pen.color = if (side == 0) ink else accent
                    val sign = if (side == 0) 1 else -1
                    val x = w * (.5f - sign * (if (pair) .24f + .04f * cos(turn).toFloat() else .29f))
                    val y = h * (.5f + sign * (if (pair) .05f * sin(turn).toFloat() else -.055f * cos(turn).toFloat()))
                    for (i in 0..4) {
                        val rx = w * (.42f - .069f * i)
                        val ry = h * (.435f - .073f * i)
                        withRotation(if (pair) 0f else 4.6f * sin(turn + .25 * i).toFloat(), x, y) {
                            drawOval(x - rx, y - ry, x + rx, y + ry, pen)
                        }
                    }
                }
            }
            return
        }

        if (motif == Motif.STREAK) {
            val columns = when {
                tiles <= 14 -> tiles
                tiles <= 28 -> 7
                tiles <= 84 -> 14
                else -> 28
            }
            val rows = (tiles + columns - 1) / columns
            val cell = w / columns
            val size = minOf(cell * .94f, h * .64f / rows)
            repeat(tiles) { index ->
                val x = (index % columns + .5f) * cell
                val pulse = sin((index % columns) * .65 - turn).toFloat()
                val y = h * (.5f + .15f * pulse) + (index / columns - (rows - 1) / 2f) * size
                val radius = size * (.41f + .06f * pulse)
                pen.color = if (index % 7 == 6 || index == tiles - 1) accent else ink
                for (echo in (if (rows == 1) 3 else 0) downTo 0) {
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
            val shift = -phase / 4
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
