package dev.logit.app

import android.view.View

internal object WrappedPrint {
    val ink = 0xff1c1713.toInt()
    val paper = 0xfffaf0d9.toInt()
    val cobalt = 0xff233bd8.toInt()
    val orange = 0xffff5936.toInt()
    val yellow = 0xffffe38b.toInt()
    val peach = 0xffffd9c3.toInt()
}

internal fun View.wrappedDp(size: Int): Int = (size * resources.displayMetrics.density).toInt()
