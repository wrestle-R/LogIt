package dev.logit.app

import android.animation.ValueAnimator
import android.content.Context
import android.text.TextUtils
import android.view.Gravity
import android.view.HapticFeedbackConstants
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.widget.Button
import android.widget.FrameLayout
import android.widget.LinearLayout
import android.widget.TextView
import androidx.core.view.ViewCompat
import androidx.core.view.isVisible

internal class WrappedActivityCard(
    context: Context,
    private val activity: String,
    private val logSummary: String,
    private val streak: String,
    private val dates: String,
    private val streakDays: Int,
) : FrameLayout(context) {
    private var flipped = false
    private val front = face(false)
    private val back = face(true)
    private val turn = ValueAnimator.ofFloat(0f, 180f).apply {
        duration = 355
        addUpdateListener {
            val angle = it.animatedValue as Float
            val showBack = angle >= 90f
            if (showBack != back.isVisible) showFace(showBack)
            front.rotationY = if (showBack) 0f else -angle
            back.rotationY = if (showBack) 180f - angle else 0f
        }
    }

    init {
        isFocusable = true
        // Both faces contribute to the size. The button remains a stationary hit target.
        addView(front, LayoutParams(-1, -1))
        addView(back, LayoutParams(-1, -1))
        showFace(false)
        setOnClickListener {
            performHapticFeedback(HapticFeedbackConstants.CONTEXT_CLICK)
            flipped = !flipped
            if (!ValueAnimator.areAnimatorsEnabled()) {
                turn.cancel()
                front.rotationY = 0f
                back.rotationY = 0f
                showFace(flipped)
            } else if (turn.isStarted || !flipped) turn.reverse() else turn.start()
        }
    }

    override fun onSizeChanged(w: Int, h: Int, oldw: Int, oldh: Int) {
        super.onSizeChanged(w, h, oldw, oldh)
        // Keep the near corner inside the margin below the heading on high-density screens.
        val distance = maxOf(w, h) * resources.displayMetrics.density * 12f
        front.cameraDistance = distance
        back.cameraDistance = distance
    }

    private fun face(streakSide: Boolean): LinearLayout {
        val ink = if (streakSide) WrappedPrint.ink else WrappedPrint.paper
        fun label(value: String, size: Float) = TextView(context).apply {
            text = value
            setTextColor(ink)
            textSize = size
            typeface = Theme.regular
            fontVariationSettings = "'wght' 750"
            includeFontPadding = false
        }
        return LinearLayout(context).apply {
            orientation = LinearLayout.VERTICAL
            importantForAccessibility = IMPORTANT_FOR_ACCESSIBILITY_NO_HIDE_DESCENDANTS
            minimumHeight = wrappedDp(192)
            background = Theme.bordered(
                if (streakSide) WrappedPrint.paper else WrappedPrint.cobalt,
                WrappedPrint.ink, 0f, wrappedDp(1),
            )
            setPadding(wrappedDp(18), wrappedDp(15), wrappedDp(18), wrappedDp(15))
            addView(LinearLayout(context).apply {
                gravity = Gravity.CENTER_VERTICAL
                addView(LinearLayout(context).apply {
                    orientation = LinearLayout.VERTICAL
                    if (streakSide) addView(label(activity, 12f).apply {
                        maxLines = 1
                        ellipsize = TextUtils.TruncateAt.END
                    })
                    addView(label(if (streakSide) "Best streak" else "Most logged", 14f))
                }, LinearLayout.LayoutParams(0, -2, 1f))
                addView(label(if (streakSide) "Logs ↻" else "Streak ↻", 12f).apply {
                    setPadding(wrappedDp(7), wrappedDp(4), wrappedDp(7), wrappedDp(4))
                    background = Theme.bordered(0x00000000, ink, wrappedDp(18).toFloat(), wrappedDp(1))
                })
            })
            addView(label(if (streakSide) streak else activity, 56f).apply {
                wrappedDisplay()
                gravity = Gravity.CENTER_VERTICAL
                if (!streakSide) {
                    maxLines = 2
                    ellipsize = TextUtils.TruncateAt.END
                }
            }, LinearLayout.LayoutParams(-1, -2, 1f).apply {
                topMargin = wrappedDp(12)
                bottomMargin = wrappedDp(12)
            })
            addView(label(if (streakSide) dates else logSummary, 16f).apply {
                fontVariationSettings = "'wght' 680"
            })
            if (streakSide) addView(LinearLayout(context).apply {
                repeat(streakDays.coerceAtMost(10)) {
                    addView(View(context).apply {
                        background = Theme.shape(WrappedPrint.cobalt, 0f)
                    }, LinearLayout.LayoutParams(wrappedDp(7), wrappedDp(7)).apply { marginEnd = wrappedDp(3) })
                }
            }, LinearLayout.LayoutParams(-1, -2).apply { topMargin = wrappedDp(7) })
        }
    }

    private fun showFace(showBack: Boolean) {
        front.visibility = if (showBack) INVISIBLE else VISIBLE
        back.visibility = if (showBack) VISIBLE else INVISIBLE
        contentDescription = if (showBack) "$activity, best streak $streak, $dates" else "$activity, $logSummary"
        ViewCompat.setStateDescription(this, if (showBack) "Showing streak" else "Showing total logs")
    }

    override fun onInitializeAccessibilityNodeInfo(info: AccessibilityNodeInfo) {
        super.onInitializeAccessibilityNodeInfo(info)
        info.className = Button::class.java.name
        info.addAction(AccessibilityNodeInfo.AccessibilityAction(
            AccessibilityNodeInfo.ACTION_CLICK, if (flipped) "Show total logs" else "Show activity streak",
        ))
    }

    override fun onDetachedFromWindow() {
        turn.cancel()
        super.onDetachedFromWindow()
    }
}
