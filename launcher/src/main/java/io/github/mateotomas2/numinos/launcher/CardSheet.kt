package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView

/** A tall sheet for a [Board], with a bar for the thumb at the bottom. Its menus open [over] it, and [reload] runs each time it is in front again. */
class CardSheet(private val activity: Activity, private val name: String, private val reload: () -> Unit) : Sheet(activity, name) {

    /** For a [Board]. */
    val cards: ScrollView

    /** Empty. */
    val tabs: LinearLayout
    private val nothing: TextView
    private var above: Sheet? = null

    init {
        findViewById<View>(R.id.scroll).visibility = View.GONE
        layoutInflater.inflate(R.layout.card_sheet, panel, true)
        cards = findViewById(R.id.cards)
        tabs = findViewById(R.id.tabs)
        nothing = findViewById(R.id.nothing)
        val metrics = activity.resources.displayMetrics
        // Always as tall, or it would jump with each change. Its top is still within reach.
        panel.layoutParams.height = if (metrics.heightPixels < 600 * metrics.density) ViewGroup.LayoutParams.MATCH_PARENT else metrics.heightPixels * 4 / 5
    }

    /** The bar: the [main] thing to do, and [more] for what is rarely needed. */
    fun setBar(main: Int, onMain: () -> Unit, more: Sheet.() -> Unit) {
        findViewById<TextView>(R.id.main).run {
            setText(main)
            setOnClickListener { onMain() }
        }
        findViewById<View>(R.id.more).setOnClickListener {
            over(name) {
                text(activity.getString(R.string.cards_about))
                more()
            }
        }
    }

    /** How to begin, while there are no cards. Null hides it. */
    fun sayNothing(how: Int?) {
        nothing.visibility = visibleIf(how != null)
        if (how != null) nothing.setText(how)
    }

    /** Takes the place of another one that was over this. */
    fun over(title: String, fill: Sheet.() -> Unit): Sheet {
        above?.dismiss()
        return Sheet(activity, title).also {
            above = it
            it.fill()
            it.setOnDismissListener { reload() }
            it.show()
        }
    }

    /** Also back from another app. */
    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) reload()
    }

    override fun dismiss() {
        above?.dismiss()
        super.dismiss()
    }
}
