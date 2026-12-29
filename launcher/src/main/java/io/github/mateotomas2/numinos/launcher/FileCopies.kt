package io.github.mateotomas2.numinos.launcher

import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.DocumentsContract
import android.widget.Toast
import java.io.IOException
import java.time.LocalDate
import kotlin.concurrent.thread

/**
 * Saves copies of the [files], a name and the Markdown of each, in a new folder that starts with [name], inside the one you
 * choose. Then it says how many are [done], or that it [failed]. The activity hands over its results for the [request].
 */
class FileCopies(
    private val activity: Activity,
    private val request: Int,
    private val name: String,
    private val done: Int,
    private val failed: Int,
    private val files: () -> List<Pair<String, String>>,
) {
    fun chooseFolder() {
        try {
            @Suppress("DEPRECATION")
            activity.startActivityForResult(Intent(Intent.ACTION_OPEN_DOCUMENT_TREE), request)
        } catch (_: ActivityNotFoundException) {
            say(activity.getString(failed))
        }
    }

    fun onResult(request: Int, data: Intent?) {
        val tree = data?.data ?: return
        if (request != this.request) return
        val files = files()
        thread {
            val isDone = runCatching { save(activity.applicationContext, tree, "$name ${LocalDate.now()}", files) }.isSuccess
            activity.runOnUiThread {
                say(if (isDone) activity.resources.getQuantityString(done, files.size, files.size) else activity.getString(failed))
            }
        }
    }

    private fun save(context: Context, tree: Uri, name: String, files: List<Pair<String, String>>) {
        val resolver = context.contentResolver
        val root = DocumentsContract.buildDocumentUriUsingTree(tree, DocumentsContract.getTreeDocumentId(tree))
        val folder = DocumentsContract.createDocument(resolver, root, DocumentsContract.Document.MIME_TYPE_DIR, name) ?: throw IOException()
        for ((file, markdown) in files) {
            val uri = DocumentsContract.createDocument(resolver, folder, "text/markdown", file) ?: throw IOException() // It numbers those with the same name.
            resolver.openOutputStream(uri)?.use { it.write(markdown.toByteArray()) } ?: throw IOException()
        }
    }

    private fun say(message: String) = Toast.makeText(activity, message, Toast.LENGTH_LONG).show()
}
