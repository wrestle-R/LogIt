package dev.logit.app

import android.animation.ValueAnimator
import android.content.Context
import android.graphics.drawable.GradientDrawable
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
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
    streakDays: Int,
) : LinearLayout(context) {
    private var flipped = false
    private val eyebrow = text(14f, strong = true)
    private val contextName = text(12f, strong = true).apply {
        text = activity
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }
    private val flipChip = text(12f, strong = true)
    private val heading = text(38f, strong = true).apply { letterSpacing = -.05f }
    private val detail = text(14f)
    private val stamps = LinearLayout(context).apply {
        repeat(streakDays.coerceAtMost(10)) {
            addView(View(context).apply {
                background = Theme.shape(0xffbde885.toInt(), wrappedDp(2).toFloat())
            }, LayoutParams(wrappedDp(7), wrappedDp(7)).apply { marginEnd = wrappedDp(3) })
        }
        importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
    }

    init {
        orientation = VERTICAL
        minimumHeight = wrappedDp(166)
        isFocusable = true
        cameraDistance = wrappedDp(1400).toFloat()
        setPadding(wrappedDp(18), wrappedDp(15), wrappedDp(18), wrappedDp(15))
        addView(LinearLayout(context).apply {
            gravity = Gravity.CENTER_VERTICAL
            addView(LinearLayout(context).apply {
                orientation = VERTICAL
                addView(contextName)
                addView(eyebrow)
            }, LayoutParams(0, -2, 1f))
            addView(flipChip.apply { setPadding(wrappedDp(7), wrappedDp(4), wrappedDp(7), wrappedDp(4)) })
        })
        addView(heading, LayoutParams(-1, -2).apply { topMargin = wrappedDp(9); bottomMargin = wrappedDp(10) })
        addView(detail)
        addView(stamps, LayoutParams(-1, -2).apply { topMargin = wrappedDp(7) })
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
        val ink = if (flipped) 0xfff0f7dc.toInt() else 0xff141510.toInt()
        val colors = if (flipped) intArrayOf(0xff263b25.toInt(), 0xff111912.toInt(), 0xff253720.toInt())
            else intArrayOf(0xfffff6c9.toInt(), 0xffeef582.toInt(), 0xffd6f46b.toInt(), 0xffc0e696.toInt())
        background = GradientDrawable(GradientDrawable.Orientation.TL_BR, colors).apply {
            cornerRadius = wrappedDp(18).toFloat()
            setStroke(wrappedDp(1), if (flipped) 0xffa3c768.toInt() else 0xfffff7ce.toInt())
        }
        contextName.visibility = if (flipped) VISIBLE else GONE
        contextName.setTextColor(ink)
        eyebrow.text = if (flipped) "Best streak" else "Most logged"
        flipChip.text = if (flipped) "Logs ↻" else "Streak ↻"
        flipChip.background = Theme.bordered(0x00000000, ink, wrappedDp(18).toFloat(), wrappedDp(1))
        stamps.visibility = if (flipped) VISIBLE else INVISIBLE
        heading.maxLines = if (flipped) Int.MAX_VALUE else 2
        heading.ellipsize = if (flipped) null else TextUtils.TruncateAt.END
        heading.text = if (flipped) streak else activity
        detail.text = if (flipped) dates else logSummary
        listOf(eyebrow, flipChip, heading, detail).forEach { it.setTextColor(ink) }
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
