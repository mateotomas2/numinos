package io.github.mateotomas2.numinos.launcher

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Context
import android.os.Build
import android.view.MotionEvent
import android.view.View
import android.view.ViewTreeObserver
import android.view.WindowInsets
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.SeekBar
import android.widget.TextView

/** A menu that comes up from the bottom, within reach of one hand, like those of the chat. Pull its title down, tap outside or go back to close it. */
open class Sheet(context: Context, title: String) : Dialog(context, R.style.Launcher_Sheet) {

    val rows: LinearLayout
    private var target: LinearLayout // Where the next row goes: all of them, or a group.
    protected val panel: LinearLayout
    private var isLeaving = false
    private val behind = (context as? HomeActivity)?.background // Which paints something for the menu, or changes with it.

    /** False as soon as it starts to close. */
    val isOpen get() = isShowing && !isLeaving

    init {
        Look(context).dress(getContext().theme)
        setContentView(R.layout.sheet)
        rows = findViewById(R.id.rows)
        target = rows
        panel = findViewById(R.id.panel)
        findViewById<TextView>(R.id.title).text = title
        val back = behind?.current
        if (Build.VERSION.SDK_INT >= 33 && back != null) {
            if (back.hasMenu) runCatching { MenuPaper(panel, behind!!) }.onSuccess { panel.background = it }
            if (back.knowsMenus) window!!.setDimAmount(0.15f) // To see it.
        }
        val root = findViewById<View>(R.id.sheet)
        root.setOnClickListener { dismiss() }
        findViewById<View>(R.id.header).setOnTouchListener(Pull())
        if (Build.VERSION.SDK_INT >= 30) window!!.setDecorFitsSystemWindows(false)
        root.setOnApplyWindowInsetsListener { _, insets ->
            if (Build.VERSION.SDK_INT >= 30) {
                val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout() or WindowInsets.Type.ime())
                root.setPadding(bars.left, bars.top, bars.right, 0)
                panel.setPadding(0, 0, 0, bars.bottom) // Its color goes on behind the bar.
            } else {
                @Suppress("DEPRECATION")
                insets.run {
                    root.setPadding(systemWindowInsetLeft, systemWindowInsetTop, systemWindowInsetRight, 0)
                    panel.setPadding(0, 0, 0, systemWindowInsetBottom)
                }
            }
            insets
        }
        panel.addOnLayoutChangeListener(object : View.OnLayoutChangeListener {
            override fun onLayoutChange(v: View, l: Int, t: Int, r: Int, b: Int, ol: Int, ot: Int, or: Int, ob: Int) {
                v.removeOnLayoutChangeListener(this)
                v.translationY = v.height.toFloat()
                v.animate().translationY(0f).duration = 200
            }
        })
    }

    /** Closes the sheet and then does it. */
    fun action(name: String, run: () -> Unit) = row(name).setOnClickListener {
        dismiss()
        run()
    }

    /** A setting, with what it is [now]. */
    fun value(name: String, now: String, icon: Int = 0, onTap: () -> Unit) = add<View>(R.layout.sheet_value).apply {
        if (icon != 0) findViewById<ImageView>(R.id.icon).run {
            setImageResource(icon)
            visibility = View.VISIBLE
        }
        findViewById<TextView>(R.id.label).text = name
        findViewById<TextView>(R.id.value).text = now
        setOnClickListener {
            dismiss()
            onTap()
        }
    }

    /** Something to choose. [mark] it when it is chosen. */
    fun choice(name: String, isChosen: Boolean, onTap: (View) -> Unit) = row(name).also { row ->
        mark(row, isChosen)
        row.setOnClickListener { onTap(row) }
    }

    fun mark(choice: View, isChosen: Boolean) {
        choice.isSelected = isChosen
        choice.findViewById<View>(R.id.check).visibility = if (isChosen) View.VISIBLE else View.INVISIBLE
    }

    fun heading(text: String) = add<TextView>(R.layout.sheet_heading).also { it.text = text }

    fun text(text: String) = add<TextView>(R.layout.sheet_text).also { it.text = text }

    /** The main thing to do. It also closes the sheet. */
    fun button(name: String, run: () -> Unit) {
        val button = add<TextView>(R.layout.sheet_button)
        button.text = name
        button.setOnClickListener {
            dismiss()
            run()
        }
    }

    /** [onMoved] hears every change and [onChosen] the last one. With [isSeenAlone] the rest of the sheet steps aside meanwhile, to see what changes behind it. */
    fun slider(title: Int, most: Int, now: Int, textOf: (Int) -> String, onChosen: (Int) -> Unit = {}, isSeenAlone: Boolean = false, onMoved: (Int) -> Unit) =
        slider(context.getString(title), most, now, textOf, onChosen, isSeenAlone, onMoved)

    fun slider(title: String, most: Int, now: Int, textOf: (Int) -> String, onChosen: (Int) -> Unit = {}, isSeenAlone: Boolean = false, onMoved: (Int) -> Unit): View {
        val row = add<View>(R.layout.sheet_amount)
        row.findViewById<TextView>(R.id.amount_title).text = title
        val number = row.findViewById<TextView>(R.id.number)
        number.text = textOf(now)
        row.findViewById<SeekBar>(R.id.bar).run {
            contentDescription = title
            max = most
            progress = now
            setOnSeekBarChangeListener(object : SeekBar.OnSeekBarChangeListener {
                override fun onStartTrackingTouch(bar: SeekBar) {
                    if (isSeenAlone) leaveOnly(row)
                }

                override fun onStopTrackingTouch(bar: SeekBar) {
                    if (isSeenAlone) leaveOnly(null)
                    onChosen(bar.progress)
                }

                override fun onProgressChanged(bar: SeekBar, progress: Int, fromUser: Boolean) {
                    if (!fromUser) return
                    number.text = textOf(progress)
                    onMoved(progress)
                }
            })
        }
        return row
    }

    /** Null brings everything back. */
    private fun leaveOnly(row: View?) {
        val rest = if (row == null) 1f else 0f
        for (i in 0 until rows.childCount) rows.getChildAt(i).run {
            alpha = if (this == row) 1f else rest
            if (this == row) setBackgroundResource(R.drawable.slider_alone) else if (this is LinearLayout && findViewById<View>(R.id.bar) != null) background = null
        }
        findViewById<View>(R.id.header).alpha = rest
        panel.background.mutate().alpha = (255 * rest).toInt()
    }

    /** What [fill] adds goes together, in a card of its own. */
    fun group(fill: () -> Unit) {
        target = add(R.layout.sheet_group)
        if (panel.background is MenuPaper) target.background?.mutate()?.alpha = 110 // To see what is painted there.
        fill()
        target = rows
    }

    fun <T : View> add(layout: Int): T {
        layoutInflater.inflate(layout, target, true)
        @Suppress("UNCHECKED_CAST")
        return target.getChildAt(target.childCount - 1) as T
    }

    private fun row(name: String) = add<View>(R.layout.sheet_row).also { it.findViewById<TextView>(R.id.label).text = name }

    private val follow = ViewTreeObserver.OnPreDrawListener {
        if (behind != null && panel.height > 0) {
            val (x, y) = panel.placeOn(behind)
            behind.follow(this, x, y, x + panel.width, y - panel.translationY + panel.height, (1 - panel.translationY / panel.height).coerceIn(0f, 1f))
        }
        true
    }

    override fun onStart() {
        super.onStart()
        if (behind == null) return
        window!!.decorView.viewTreeObserver.addOnPreDrawListener(follow)
        (panel.background as? MenuPaper)?.let(behind.papers::add)
    }

    override fun onStop() {
        super.onStop()
        if (behind == null) return
        window!!.decorView.viewTreeObserver.removeOnPreDrawListener(follow)
        behind.papers -= panel.background
        behind.leave(this)
    }

    override fun dismiss() {
        if (!isOpen) return
        isLeaving = true
        if (!window!!.decorView.hasWindowFocus()) return super.dismiss() // Nobody is looking, as when you come back home from another app.
        panel.animate().translationY(panel.height.toFloat()).setDuration(150).withEndAction {
            // Without its activity, Android has already taken it away.
            if (window!!.decorView.isAttachedToWindow) super.dismiss()
        }
    }

    private inner class Pull : View.OnTouchListener {
        private var startY = 0f

        @SuppressLint("ClickableViewAccessibility") // Tapping it does nothing.
        override fun onTouch(view: View, event: MotionEvent): Boolean {
            when (event.actionMasked) {
                MotionEvent.ACTION_DOWN -> startY = event.rawY
                MotionEvent.ACTION_MOVE -> panel.translationY = (event.rawY - startY).coerceAtLeast(0f)
                MotionEvent.ACTION_UP, MotionEvent.ACTION_CANCEL ->
                    if (panel.translationY > panel.height / 4) dismiss() else panel.animate().translationY(0f).duration = 150
            }
            return true
        }
    }
}
