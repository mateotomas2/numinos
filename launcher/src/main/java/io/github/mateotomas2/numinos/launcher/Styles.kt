package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** Those of NuminOS and those that the AI made for you, which one shows and how you adjusted them. Main thread only, except for [importPhoto]. */
class Styles(private val context: Context) {
    private val prefs = context.sharedPrefs("look")

    init {
        // What there was before may be damaged, which is no reason to be left without home screen.
        if (!prefs.contains("own")) runCatching { OldLook(context).run { write(styles.map { it.toJson() }, chosen) } }.onFailure { write(emptyList(), null) }
    }

    private fun write(own: List<JSONObject>, chosen: String?) = prefs.edit {
        putString("own", JSONArray(own).toString())
        if (chosen != null) putString("chosen", chosen)
    }

    private val saved get() = runCatching { JSONArray(prefs.getString("own", "[]")).objects() }.getOrDefault(emptyList())

    /** Without those that this version can't read, which stay saved. */
    val own: List<Style> get() = saved.mapNotNull { runCatching { Style.of(it) }.getOrNull() }

    /** Yours first. */
    val all get() = own + OurStyles.ALL

    var current: Style
        get() = prefs.getString("chosen", null).let { name -> OurStyles.ALL.find { it.name == name } ?: own.find { it.name == name } } ?: OurStyles.PLAIN
        set(value) {
            val before = current.name
            prefs.edit {
                putString("chosen", value.name)
                remove("trying")
                if (before != value.name) putString("before", before)
            }
        }

    /** The one that showed before, to go back to it. */
    val previous: Style? get() = prefs.getString("before", null)?.let { name -> all.find { it.name == name } }

    fun find(name: String) = all.find { it.nameIn(context).equals(name.trim(), ignoreCase = true) } ?: all.find { it.name.equals(name.trim(), ignoreCase = true) }

    /** Replaces the one with the same name. */
    fun add(one: Style) {
        pictureOf(one).delete() // It was of the one before.
        write(saved.filter { it.optString("name") != one.name } + one.toJson(), null)
    }

    /** Its photo stays if it may come back. */
    fun remove(name: String, keepsPhoto: Boolean = false) {
        val one = own.find { it.name == name } ?: return
        if (current.name == name) current = OurStyles.PLAIN
        pictureOf(one).delete()
        if (!keepsPhoto) photoOf(one).delete()
        write(saved.filter { it.optString("name") != name }, null)
        setValues(name, JSONObject())
    }

    /** What you have changed of the style with this name: its controls, by their keys, and the side of the apps. */
    fun valuesOf(name: String): JSONObject = allValues().optJSONObject(name) ?: JSONObject()

    fun setValues(name: String, values: JSONObject) = prefs.edit {
        putString("values", allValues().apply { if (values.length() == 0) remove(name) else put(name, values) }.toString())
    }

    private fun allValues() = JSONObject(prefs.getString("values", "{}")!!)

    fun valueOf(one: Style, control: Control) = valuesOf(one.name).optDouble(control.key, control.usual)

    fun valuesFor(one: Style) = one.controls.map { it to valueOf(one, it) }

    fun setValue(one: Style, control: Control, value: Double) = setValues(one.name, valuesOf(one.name).put(control.key, value))

    fun sideOf(one: Style) = valuesOf(one.name).optString(SIDE).let { word -> Side.entries.find { it.word == word } } ?: one.side

    fun setSide(one: Style, side: Side) = setValues(one.name, valuesOf(one.name).put(SIDE, side.word))

    /** The one that you chose for it, if it is there. */
    fun photoOf(one: Style) = File(context.filesDir, "styles/${idOf(one)}-photo.jpg")

    /** How it looks, once it has been seen. */
    fun pictureOf(one: Style) = File(context.filesDir, "styles/${idOf(one)}.jpg")

    private fun idOf(one: Style) = one.name.toByteArray().joinToString("") { "%02x".format(it) }.take(120)

    /** Blocks. */
    fun importPhoto(one: Style, source: Uri) {
        val folder = File(context.cacheDir, "photo")
        val taken = Media.importPhoto(context, source, folder).file
        val photo = BitmapFactory.decodeFile(taken.path)
        taken.delete()
        // The one before stays until this one is whole.
        val new = File(photoOf(one).apply { parentFile!!.mkdirs() }.path + ".new")
        val isWritten = new.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 88, it) }
        if (!isWritten || !new.renameTo(photoOf(one))) throw IOException("the photo couldn't be saved")
    }

    /**
     * Before the first frame: one that hangs the phone's graphics takes the home screen down with it, so it is written down
     * until it [worked]. The second time in a row it goes away, and this is false.
     */
    fun startTrying(): Boolean {
        val times = prefs.getInt("trying", 0)
        if (times >= 2) {
            current = OurStyles.PLAIN
            return false
        }
        prefs.edit(commit = true) { putInt("trying", times + 1) }
        return true
    }

    fun worked() = prefs.edit { remove("trying") }

    companion object {
        const val SIDE = "apps_side"
    }
}
