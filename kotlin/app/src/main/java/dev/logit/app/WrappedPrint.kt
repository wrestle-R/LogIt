package dev.logit.app

import android.view.View
import android.widget.TextView

internal object WrappedPrint {
    val ink = 0xff1c1713.toInt()
    val paper = 0xfffaf0d9.toInt()
    val cobalt = 0xff233bd8.toInt()
    val orange = 0xffff5936.toInt()
    val yellow = 0xffffe38b.toInt()
    val peach = 0xffffd9c3.toInt()
}

internal fun View.wrappedDp(size: Int): Int = (size * resources.displayMetrics.density).toInt()

// Setting the variable font's axis explicitly also selects the heavy cut on Android 8.
internal fun TextView.wrappedDisplay() {
    typeface = Theme.regular
    fontVariationSettings = "'wght' 940"
    includeFontPadding = false
    letterSpacing = -.045f
}
