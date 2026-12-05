package dev.logit.app

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Shader
import android.view.View
import android.view.animation.PathInterpolator

internal class WrappedArtwork(
    context: Context,
    private val accent: Int,
    private val playMotion: Boolean,
    private val showTiles: Boolean,
) : View(context) {
    private val halo = Paint()
    private val tile = Paint(Paint.ANTI_ALIAS_FLAG)

    init {
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        if (w == 0 || h == 0) return
        halo.shader = RadialGradient(
            w * .5f, h * .46f, maxOf(w, h) * .58f,
            (accent and 0x00ffffff) or 0x12000000, 0, Shader.TileMode.CLAMP,
        )
    }

    override fun onDraw(canvas: Canvas) {
        canvas.drawPaint(halo)
        if (!showTiles) return
        val pitch = wrappedDp(18).toFloat()
        val size = wrappedDp(14).toFloat()
        val corner = wrappedDp(3).toFloat()
        repeat(20) { index ->
            val column = index % 5
            val row = index / 5
            val x = column * pitch
            val y = row * pitch + wrappedDp(116)
            val tileAlpha = if (index * 7 % 11 < 3) 38 else 11
            tile.color = (accent and 0x00ffffff) or (tileAlpha shl 24)
            canvas.drawRoundRect(width - x - size, y, width - x, y + size, corner, corner, tile)
            canvas.drawRoundRect(x, height - y - size, x + size, height - y, corner, corner, tile)
        }
    }

    override fun onAttachedToWindow() {
        super.onAttachedToWindow()
        if (playMotion) {
            alpha = .3f
            animate().alpha(1f).setDuration(380).setInterpolator(PathInterpolator(.23f, 1f, .32f, 1f)).start()
        }
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        super.onDetachedFromWindow()
    }
}

internal fun View.wrappedDp(size: Int): Int = (size * resources.displayMetrics.density).toInt()
