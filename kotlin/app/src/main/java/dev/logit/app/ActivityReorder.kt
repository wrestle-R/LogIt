package dev.logit.app

import android.animation.Animator
import android.animation.AnimatorListenerAdapter
import android.graphics.Color
import android.view.HapticFeedbackConstants
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.accessibility.AccessibilityNodeInfo
import android.view.accessibility.AccessibilityManager
import android.widget.LinearLayout
import android.widget.ScrollView

internal class ActivityReorder(
    private val scroll: ScrollView,
    private val onFinish: (List<String>?, String?) -> Unit,
) {
    private val cards = mutableListOf<Pair<String, View>>()
    private val grips = mutableMapOf<String, View>()
    private var source = -1
    private var destination = -1
    private var pressY = 0f
    private var fingerY = 0f
    private var startScroll = 0
    private var settling = false
    val active get() = source >= 0

    private val edge = 56f * scroll.resources.displayMetrics.density
    private val location = IntArray(2)
    private val autoScroll = object : Runnable {
        override fun run() {
            if (!active || settling || !scroll.isAttachedToWindow) return
            scroll.getLocationOnScreen(location)
            val localY = fingerY - location[1]
            val top = scroll.paddingTop + edge
            val bottom = scroll.height - scroll.paddingBottom - edge
            val speed = ((localY - bottom).coerceAtLeast(0f) -
                (top - localY).coerceAtLeast(0f)).coerceIn(-edge, edge) / 4
            if (speed.toInt() != 0) {
                scroll.scrollBy(0, speed.toInt())
                move()
            }
            scroll.postOnAnimation(this)
        }
    }

    fun attach(id: String, card: View, grip: View) {
        val index = cards.size
        cards.add(id to card)
        grips[id] = grip
        grip.setOnLongClickListener {
            if (active || cards.size < 2) return@setOnLongClickListener false
            source = index
            destination = index
            startScroll = scroll.scrollY
            grip.parent.requestDisallowInterceptTouchEvent(true)
            card.animate().cancel()
            card.translationZ = edge / 6
            card.foreground = Theme.bordered(Color.TRANSPARENT, Theme.muted, edge * 12 / 56,
                (edge * 2 / 56).toInt().coerceAtLeast(1))
            scroll.postOnAnimation(autoScroll)
            true
        }
        grip.setOnTouchListener { _, event ->
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> {
                    pressY = event.rawY
                    fingerY = pressY
                    false
                }
                MotionEvent.ACTION_MOVE -> {
                    fingerY = event.rawY
                    if (source == index && !settling) move()
                    source == index
                }
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL -> {
                    val dragging = source == index
                    if (dragging) finish(event.actionMasked == MotionEvent.ACTION_UP)
                    // Let the view clear its pressed state and long-press callback.
                    false
                }
                else -> false
            }
        }
        grip.accessibilityDelegate = object : View.AccessibilityDelegate() {
            override fun onInitializeAccessibilityNodeInfo(host: View, info: AccessibilityNodeInfo) {
                super.onInitializeAccessibilityNodeInfo(host, info)
                info.removeAction(AccessibilityNodeInfo.AccessibilityAction.ACTION_LONG_CLICK)
                info.isLongClickable = false
                if (index > 0) info.addAction(AccessibilityNodeInfo.AccessibilityAction(moveUp, "Move up"))
                if (index < cards.lastIndex) info.addAction(AccessibilityNodeInfo.AccessibilityAction(moveDown, "Move down"))
            }

            override fun performAccessibilityAction(host: View, action: Int, args: android.os.Bundle?): Boolean {
                val target = when (action) {
                    moveUp -> index - 1
                    moveDown -> index + 1
                    else -> return super.performAccessibilityAction(host, action, args)
                }
                if (active || target !in cards.indices) return false
                onFinish(order(index, target), id)
                return true
            }
        }
        grip.setOnKeyListener { _, key, event ->
            val target = when (key) {
                KeyEvent.KEYCODE_DPAD_UP -> index - 1
                KeyEvent.KEYCODE_DPAD_DOWN -> index + 1
                else -> return@setOnKeyListener false
            }
            if (active || !event.isAltPressed || event.action != KeyEvent.ACTION_DOWN ||
                target !in cards.indices
            ) return@setOnKeyListener false
            onFinish(order(index, target), id)
            true
        }
    }

    fun restoreGripFocus(id: String, name: String, index: Int, count: Int) {
        val grip = grips[id] ?: return
        grip.post {
            if (!grip.isAttachedToWindow) return@post
            val accessibility = grip.context.getSystemService(AccessibilityManager::class.java)
            if (accessibility.isTouchExplorationEnabled) {
                grip.performAccessibilityAction(AccessibilityNodeInfo.ACTION_ACCESSIBILITY_FOCUS, null)
                grip.announceForAccessibility("Moved $name to position ${index + 1} of $count")
            } else grip.requestFocus()
        }
    }

    private fun move() {
        val dragged = cards[source].second
        val offset = fingerY - pressY + scroll.scrollY - startScroll
        val firstOffset = (cards.first().second.top - dragged.top).toFloat()
        val lastOffset = (cards.last().second.bottom - dragged.bottom).toFloat()
        dragged.translationY = offset.coerceIn(firstOffset, lastOffset)
        val middle = dragged.top + dragged.height / 2f + offset
        val target = when {
            offset < 0f && offset <= firstOffset -> 0
            offset > 0f && offset >= lastOffset -> cards.lastIndex
            else -> cards.indices.count { index ->
                val view = cards[index].second
                index != source && view.top + view.height / 2f < middle
            }
        }
        if (target != destination) {
            destination = target
            dragged.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            shiftNeighbors()
        }
    }

    private fun shiftNeighbors() {
        val dragged = cards[source].second
        val params = dragged.layoutParams as LinearLayout.LayoutParams
        val distance = (dragged.height + params.topMargin + params.bottomMargin).toFloat()
        cards.forEachIndexed { index, (_, card) ->
            if (index == source) return@forEachIndexed
            val translation = when {
                index in (source + 1)..destination -> -distance
                index in destination until source -> distance
                else -> 0f
            }
            card.animate().translationY(translation).setDuration(150).start()
        }
    }

    private fun finish(drop: Boolean) {
        if (settling) return
        settling = true
        scroll.removeCallbacks(autoScroll)
        val dragged = cards[source].second
        if (!drop) {
            destination = source
            shiftNeighbors()
        }
        val target = cards[destination].second
        val offset = when {
            destination > source -> target.bottom - dragged.bottom
            else -> target.top - dragged.top
        }
        val order = if (source == destination) null else order(source, destination)
        dragged.animate().translationY(offset.toFloat()).setDuration(150)
            .setListener(object : AnimatorListenerAdapter() {
                private var cancelled = false

                override fun onAnimationCancel(animation: Animator) {
                    cancelled = true
                }

                override fun onAnimationEnd(animation: Animator) {
                    dragged.animate().setListener(null)
                    dragged.translationZ = 0f
                    dragged.foreground = null
                    source = -1
                    settling = false
                    onFinish(order.takeUnless { cancelled }, null)
                }
            }).start()
    }

    private fun order(from: Int, to: Int): List<String> = cards.map { it.first }.toMutableList().apply {
        add(to, removeAt(from))
    }

    private companion object {
        const val moveUp = 0x01000001
        const val moveDown = 0x01000002
    }
}
