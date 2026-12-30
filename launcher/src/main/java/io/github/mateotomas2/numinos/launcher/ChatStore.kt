package io.github.mateotomas2.numinos.launcher

import android.util.AtomicFile
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.IOException

/** The saved chats. Each is a file, with its title in the first line, and a folder with its photos and videos. */
class ChatStore(private val folder: File) {

    data class Summary(val id: String, val title: String, val changedAt: Long)

    init {
        folder.mkdirs()
    }

    fun list(): List<Summary> = folder.listFiles { file -> file.extension == "json" }.orEmpty()
        .map { Summary(it.nameWithoutExtension, it.useLines { lines -> lines.firstOrNull() }.orEmpty(), it.lastModified()) }
        .sortedByDescending { it.changedAt }

    fun read(id: String): List<JSONObject> = JSONArray(AtomicFile(fileOf(id)).readFully().decodeToString().substringAfter('\n')).objects()

    @Throws(IOException::class)
    fun write(id: String, title: String, messages: List<JSONObject>) {
        val file = AtomicFile(fileOf(id))
        val stream = file.startWrite()
        try {
            stream.write("${title.replace('\n', ' ')}\n${JSONArray(messages)}".toByteArray())
            file.finishWrite(stream)
        } catch (e: IOException) {
            file.failWrite(stream)
            throw e
        }
    }

    fun delete(id: String) {
        fileOf(id).delete()
        mediaOf(id).deleteRecursively()
    }

    fun mediaOf(id: String) = File(folder, id)

    private fun fileOf(id: String) = File(folder, "$id.json")
}
