package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.util.AttributeSet
import android.view.KeyEvent
import android.widget.EditText

/** Hears Back before the keyboard does, so one press leaves the search instead of only hiding the keyboard. */
@android.annotation.SuppressLint("AppCompatCustomView") // The launcher doesn't use AppCompat.
class SearchField(context: Context, attrs: AttributeSet?) : EditText(context, attrs) {

    var onBack: () -> Unit = {}

    override fun onKeyPreIme(keyCode: Int, event: KeyEvent): Boolean {
        if (keyCode != KeyEvent.KEYCODE_BACK) return super.onKeyPreIme(keyCode, event)
        if (event.action == KeyEvent.ACTION_UP && !event.isCanceled) onBack()
        return true
    }
}
