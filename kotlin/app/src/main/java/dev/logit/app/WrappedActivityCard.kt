package dev.logit.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.view.HapticFeedbackConstants
import android.view.accessibility.AccessibilityNodeInfo
import android.view.animation.PathInterpolator
import android.widget.Button
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat

internal class WrappedActivityCard(
    context: Context,
    private val activity: String,
    private val logSummary: String,
    private val streak: String,
    private val dates: String,
) : LinearLayout(context) {
    private var flipped = false
    private val eyebrow = text(14f, strong = true)
    private val heading = text(38f, strong = true).apply { letterSpacing = -.05f }
    private val detail = text(15f)

    init {
        orientation = VERTICAL
        minimumHeight = wrappedDp(142)
        isFocusable = true
        cameraDistance = wrappedDp(900).toFloat()
        setPadding(wrappedDp(18), wrappedDp(15), wrappedDp(18), wrappedDp(15))
        addView(eyebrow)
        addView(heading, LayoutParams(-1, -2).apply { topMargin = wrappedDp(9); bottomMargin = wrappedDp(8) })
        addView(detail)
        showFace()
        setOnClickListener { flip() }
    }

    private fun text(size: Float, strong: Boolean = false) = TextView(context).apply {
        textSize = size
        typeface = if (strong) Theme.semibold else Theme.medium
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO
        includeFontPadding = false
    }

    private fun showFace() {
        val ink = if (flipped) 0xfff4f7b5.toInt() else 0xff23241a.toInt()
        val colors = if (flipped) intArrayOf(0xff34382b.toInt(), 0xff1d261c.toInt())
            else intArrayOf(0xffffdf90.toInt(), 0xfff2f48f.toInt(), 0xffccd981.toInt())
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            cornerRadius = wrappedDp(18).toFloat()
            setStroke(wrappedDp(1), if (flipped) 0xffcddc7d.toInt() else 0xfffff1bc.toInt())
        }
        eyebrow.text = if (flipped) "Best streak  ↻" else "Most logged  ↻"
        heading.text = if (flipped) streak else activity
        detail.text = if (flipped) dates else logSummary
        listOf(eyebrow, heading, detail).forEach { it.setTextColor(ink) }
        contentDescription = if (flipped) "$activity, best streak $streak, $dates" else "$activity, $logSummary"
        ViewCompat.setStateDescription(this, if (flipped) "Showing streak" else "Showing total logs")
    }

    private fun flip() {
        animate().cancel()
        performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
        // Retain room for either face so long activity names do not move the controls on a flip.
        minimumHeight = maxOf(minimumHeight, height)
        flipped = !flipped
        if (!ValueAnimator.areAnimatorsEnabled()) {
            rotationY = 0f
            showFace()
            return
        }
        val edge = if (flipped) -88f else 88f
        animate().rotationY(edge).setDuration(165).setInterpolator(PathInterpolator(.77f, 0f, .175f, 1f))
            .withEndAction {
                showFace()
                rotationY = -edge
                animate().rotationY(0f).setDuration(240).setInterpolator(PathInterpolator(.23f, 1f, .32f, 1f)).start()
            }.start()
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(
            AccessibilityNodeInfo.ACTION_CLICK, if (flipped) "Show total logs" else "Show activity streak",
        ))
    }

    override fun onDetachedFromWindow() {
        animate().cancel()
        super.onDetachedFromWindow()
    }
}
