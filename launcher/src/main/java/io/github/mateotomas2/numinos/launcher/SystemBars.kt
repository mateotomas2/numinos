package io.github.mateotomas2.numinos.launcher

import android.os.Build
import android.view.View
import android.view.WindowInsets

/** Pads a screen's outer view so nothing sits under the system bars or the keyboard. */
fun View.keepClearOfSystemBars() = setOnApplyWindowInsetsListener { view, insets ->
    if (Build.VERSION.SDK_INT >= 30) {
        val bars = insets.getInsets(
            WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime(),
        )
        view.setPadding(bars.left, bars.top, bars.right, bars.bottom)
        WindowInsets.CONSUMED
    } else {
        @Suppress("DEPRECATION")
        insets.run {
            view.setPadding(systemWindowInsetLeft, systemWindowInsetTop, systemWindowInsetRight, systemWindowInsetBottom)
            consumeSystemWindowInsets()
        }
    }
}

fun visibleIf(condition: Boolean) = if (condition) View.VISIBLE else View.GONE
