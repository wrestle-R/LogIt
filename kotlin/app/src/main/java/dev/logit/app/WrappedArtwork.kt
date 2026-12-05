package dev.logit.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.Canvas
import android.graphics.LinearGradient
import android.graphics.Paint
import android.graphics.Shader
import android.view.View
import android.view.animation.PathInterpolator
import android.widget.FrameLayout
import kotlin.math.min

internal class WrappedArtwork(
    context: Context,
    colors: IntArray,
    accent: Int,
    private val cover: Boolean,
    private val angle: Float,
) : FrameLayout(context) {
    private val upper = Orbit(context, colors, accent, cover)
    private val lower = Orbit(context, colors, accent, cover)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
        addView(upper)
        addView(lower)
        clipChildren = false
    }

    override fun onMeasure(widthMeasureSpec: Int, heightMeasureSpec: Int) {
        val w = MeasureSpec.getSize(widthMeasureSpec)
        val h = MeasureSpec.getSize(heightMeasureSpec)
        setMeasuredDimension(w, h)
        val orbitWidth = min((w * if (cover) 1.18f else .98f).toInt(), (h * .87f).toInt())
        val widthSpec = MeasureSpec.makeMeasureSpec(orbitWidth, MeasureSpec.EXACTLY)
        val heightSpec = MeasureSpec.makeMeasureSpec((orbitWidth * .68f).toInt(), MeasureSpec.EXACTLY)
        upper.measure(widthSpec, heightSpec)
        lower.measure(widthSpec, heightSpec)
    }

    override fun onLayout(changed: Boolean, left: Int, top: Int, right: Int, bottom: Int) {
        val w = upper.measuredWidth
        val h = upper.measuredHeight
        val x = width - (w * .63f).toInt()
        val y = height - (h * .78f).toInt()
        upper.layout(x, -(h * .14f).toInt(), x + w, (h * .86f).toInt())
        lower.layout(-(w * .36f).toInt(), y, (w * .64f).toInt(), y + h)
        if (!ValueAnimator.areAnimatorsEnabled()) {
            upper.rotation = angle
            lower.rotation = angle - 8f
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        enter(upper, angle, 1f, 0)
        enter(lower, angle - 8f, -1f, 75)
    }

    private fun enter(orbit: Orbit, tilt: Float, direction: Float, delay: Long) {
        orbit.rotation = tilt
        if (!ValueAnimator.areAnimatorsEnabled()) return
        orbit.alpha = 0f
        orbit.rotation = tilt + 27f
        orbit.scaleX = .78f
        orbit.scaleY = .78f
        orbit.translationX = dp(56) * direction
        orbit.translationY = dp(30).toFloat()
        orbit.animate().alpha(1f).rotation(tilt).scaleX(1f).scaleY(1f)
            .translationX(0f).translationY(0f).setStartDelay(delay).setDuration(1280)
            .setInterpolator(PathInterpolator(.23f, 1f, .32f, 1f)).start()
    }

    override fun onDetachedFromWindow() {
        upper.animate().cancel()
        lower.animate().cancel()
        super.onDetachedFromWindow()
    }

    private class Orbit(context: Context, colors: IntArray, accent: Int, private val cover: Boolean) : View(context) {
        private val spectrum = intArrayOf(colors[0], colors[1], colors[2], accent, colors[1], colors[0])
        private val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply { style = Paint.Style.STROKE }

        override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
            if (w == 0 || h == 0) return
            paint.shader = LinearGradient(0f, h.toFloat(), w.toFloat(), 0f, spectrum, null, Shader.TileMode.CLAMP)
            paint.strokeWidth = min(w * .021f, dp(10).toFloat())
            paint.alpha = if (cover) 235 else 145
        }

        override fun onDraw(canvas: Canvas) {
            val edge = paint.strokeWidth
            repeat(4) { index ->
                val x = edge + width * index * .105f
                val y = edge + height * index * .105f
                val radius = (height - 2 * y) * .39f
                canvas.drawRoundRect(x, y, width - x, height - y, radius, radius, paint)
            }
        }
    }
}
