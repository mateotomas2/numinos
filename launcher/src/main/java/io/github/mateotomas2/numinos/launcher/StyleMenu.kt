package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.util.TypedValue
import android.view.View
import android.view.ViewGroup
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread
import kotlin.math.roundToInt

/** The settings of how the home screen looks: its style and the size of the letters. It changes behind them: after [onLook] at once, and after [onLetters] the screen has to be made again, with these settings open or not. */
class StyleMenu(private val activity: Activity, private val actions: AppActions, private val onLook: () -> Unit, private val onLetters: (Boolean) -> Unit) {
    private val styles = Styles(activity)
    private val made = Look(activity).home // What the screen has.

    fun addTo(sheet: Sheet) = sheet.run {
        value(string(R.string.style), styles.current.nameIn(activity), R.drawable.ic_styles, ::showStyles)
        value(string(R.string.letter_size), activity.getString(R.string.percent, (LetterSize.of(activity) * 100).roundToInt()), R.drawable.ic_letters, ::showLetterSize)
    }

    /** All of them, to see each one behind as you tap it. */
    fun showStyles(): Unit = open(R.string.style) {
        val opened = styles.current
        val gallery = add<View>(R.layout.sheet_gallery)
        val row = gallery.findViewById<ViewGroup>(R.id.cards)
        lateinit var adjust: View
        lateinit var delete: View
        lateinit var back: View
        val cards = mutableMapOf<String, View>()
        fun update() {
            val now = styles.current
            for ((name, card) in cards) {
                card.isSelected = name == now.name
                card.findViewById<View>(R.id.check).visibility = visibleIf(name == now.name)
            }
            adjust.visibility = visibleIf(StyleCode.IS_POSSIBLE || now.code.isEmpty())
            delete.visibility = visibleIf(now.title == 0)
            val before = if (now.name != opened.name) opened else styles.previous
            back.visibility = visibleIf(before != null && before.name != now.name)
            if (before != null) back.findViewById<TextView>(R.id.label).text = activity.getString(R.string.style_back, before.nameIn(activity))
            back.setOnClickListener {
                styles.current = before ?: return@setOnClickListener
                onLook()
                update()
                cards[before.name]?.let { gallery.scrollToCard(it) }
            }
        }
        for (one in styles.all) {
            val card = layoutInflater.inflate(R.layout.style_card, row, false)
            card.findViewById<TextView>(R.id.label).text = one.nameIn(activity)
            card.findViewById<ImageView>(R.id.picture).show(one)
            card.setOnClickListener {
                styles.current = one
                onLook()
                update()
            }
            row.addView(card)
            cards[one.name] = card
        }
        back = value("", "", R.drawable.ic_undo) {}
        adjust = value(string(R.string.style_adjust), "", R.drawable.ic_settings, ::showAdjust)
        value(string(R.string.style_ask), "", R.drawable.ic_chat) { activity.startActivity(Intent(activity, ChatActivity::class.java)) }
        delete = action(string(R.string.style_delete)) {
            val one = styles.current
            open(R.string.style_delete) {
                text(activity.getString(R.string.style_delete_sure, one.name))
                button(string(R.string.delete)) {
                    styles.remove(one.name)
                    onLook()
                    showStyles()
                }
                action(string(android.R.string.cancel), ::showStyles)
            }
        }
        update()
        gallery.post { cards[styles.current.name]?.let { gallery.scrollToCard(it) } }
        // One of yours has no picture until it has been seen.
        val now = styles.current
        if (now.title == 0 && !styles.pictureOf(now).exists()) MainScope().launch {
            runCatching {
                val taken = HomePicture.take(activity.applicationContext, File(activity.cacheDir, "style"), isYours = true)
                taken.copyTo(styles.pictureOf(now), overwrite = true)
                taken.delete()
                cards[now.name]?.findViewById<ImageView>(R.id.picture)?.show(now)
            }
        }
    }

    private fun View.scrollToCard(card: View) = scrollTo(card.left - (width - card.width) / 2, 0)

    private fun ImageView.show(one: Style) {
        clipToOutline = true
        if (one.picture != 0) return setImageResource(one.picture)
        val file = styles.pictureOf(one)
        if (file.exists()) setImageBitmap(BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = 2 }))
    }

    /** The side of the apps, the photo and what the style lets you change. A color has a slider for each side of it. */
    private fun showAdjust(): Unit = open(R.string.style_adjust) {
        val one = styles.current
        for (control in one.controls) {
            fun set(value: Double) {
                styles.setValue(one, control, value)
                onLook()
            }
            if (!control.isColor) {
                val now = (styles.valueOf(one, control) - control.least) / (control.most - control.least)
                slider(control.nameIn(activity), 100, (now * 100).roundToInt(), { activity.getString(R.string.percent, it) }, isSeenAlone = true) {
                    set(control.least + (control.most - control.least) * it / 100)
                }
                continue
            }
            val parts = FloatArray(3).also { Color.colorToHSV(styles.valueOf(one, control).toInt(), it) }
            slider(control.nameIn(activity), 360, parts[0].roundToInt(), { "$it" }, isSeenAlone = true) {
                parts[0] = it.toFloat()
                set(Color.HSVToColor(parts).toDouble())
            }
        }
        if (one.hasPhoto) {
            action(string(R.string.style_photo_choose)) {
                @Suppress("DEPRECATION")
                activity.startActivityForResult(Intent(Intent.ACTION_GET_CONTENT).setType("image/*").addCategory(Intent.CATEGORY_OPENABLE), PHOTO)
            }
            text(string(R.string.style_photo_about))
        }
        heading(string(R.string.apps_side))
        val names = mapOf(Side.LEFT to R.string.side_left, Side.CENTER to R.string.side_center, Side.RIGHT to R.string.side_right)
        pills(names.mapValues { string(it.value) }, styles.sideOf(one)) {
            styles.setSide(one, it)
            onLook()
        }
        if (one.hasPhoto && styles.photoOf(one).exists()) action(string(R.string.style_photo_remove)) {
            styles.photoOf(one).delete()
            styles.pictureOf(one).delete()
            onLook()
            showAdjust()
        }
        action(string(R.string.look_reset)) {
            styles.setValues(one.name, JSONObject())
            onLook()
            showAdjust()
        }
    }

    fun onResult(request: Int, data: Intent?) {
        val uri = data?.data ?: return
        if (request != PHOTO) return
        val one = styles.current
        thread {
            val isRead = runCatching { styles.importPhoto(one, uri) }.isSuccess
            activity.runOnUiThread {
                if (activity.isDestroyed) return@runOnUiThread
                if (isRead) {
                    styles.pictureOf(one).delete()
                    onLook()
                } else {
                    Toast.makeText(activity, R.string.style_photo_failed, Toast.LENGTH_LONG).show()
                }
            }
        }
    }

    /** It waits until you lift the finger, with a sample meanwhile. */
    fun showLetterSize(): Unit = open(R.string.letter_size) {
        val sample = text(string(R.string.letters_sample))
        val size = sample.textSize
        val current = (LetterSize.of(activity) * 100).roundToInt()
        slider(R.string.letter_size, LetterSize.MOST - LetterSize.LEAST, current - LetterSize.LEAST, { activity.getString(R.string.percent, LetterSize.LEAST + it) }, onChosen = {
            if (it + LetterSize.LEAST != current) {
                LetterSize.set(activity, (LetterSize.LEAST + it) / 100f)
                onLetters(true)
            }
        }) { sample.setTextSize(TypedValue.COMPLEX_UNIT_PX, size * (LetterSize.LEAST + it) / current) }
    }

    /** Without darkening the home screen, to see how it changes. What needs it made again waits until this closes. */
    private fun open(title: Int, fill: Sheet.() -> Unit) = actions.show(string(title)) {
        window!!.setDimAmount(0f)
        fill()
        setOnDismissListener { if (Look(activity).home != made && !activity.isDestroyed && actions.sheet?.isOpen != true) onLetters(false) }
    }

    private fun string(id: Int) = activity.getString(id)

    private companion object {
        const val PHOTO = 3 // The books use 1 and the notes 2.
    }
}
