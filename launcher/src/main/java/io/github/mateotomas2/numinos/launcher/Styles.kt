package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.Uri
import androidx.core.content.edit
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/** Those of NuminOS and those that the AI made for you, which one shows and how you adjusted them. Main thread only, except for [importPhoto]. */
class Styles(private val context: Context) {
    private val prefs = context.getSharedPreferences("look", Context.MODE_PRIVATE)

    init {
        if (!prefs.contains("own")) OldLook(context).run { write(styles, chosen) }
    }

    private fun write(own: List<Style>, chosen: String?) = prefs.edit {
        putString("own", JSONArray(own.map { it.toJson() }).toString())
        if (chosen != null) putString("chosen", chosen)
    }

    val own: List<Style> get() = JSONArray(prefs.getString("own", "[]")).objects().map { Style.of(it) }

    /** Yours first. */
    val all get() = own + OurStyles.ALL

    var current: Style
        get() = prefs.getString("chosen", null).let { name -> OurStyles.ALL.find { it.name == name } ?: own.find { it.name == name } } ?: OurStyles.PLAIN
        set(value) = prefs.edit {
            putString("chosen", value.name)
            remove("trying")
        }

    fun find(name: String) = all.find { it.nameIn(context).equals(name.trim(), ignoreCase = true) } ?: all.find { it.name.equals(name.trim(), ignoreCase = true) }

    /** Replaces the one with the same name. */
    fun add(one: Style) {
        pictureOf(one).delete() // It was of the one before.
        write(own.filter { it.name != one.name } + one, null)
    }

    fun remove(name: String) {
        val one = own.find { it.name == name } ?: return
        if (current.name == name) current = OurStyles.PLAIN
        pictureOf(one).delete()
        photoOf(one).delete()
        write(own.filter { it.name != name }, null)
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
        photoOf(one).apply { parentFile!!.mkdirs() }.outputStream().use { photo.compress(Bitmap.CompressFormat.JPEG, 88, it) }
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
