package io.github.mateotomas2.numinos.launcher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.text.Html
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.InputStream
import java.util.zip.ZipFile
import java.util.zip.ZipInputStream

class EpubInfo(val title: String?, val author: String, val isProtected: Boolean)

class FoundEpub(val path: String, val title: String, val author: String, val isProtected: Boolean)

/** Finds EPUB files on the phone and reads just enough of each to list it. Nothing leaves the phone. */
object EpubFiles {
    private const val MOST_XML = 1_000_000 // Bytes.
    private const val MOST_ENTRIES = 20_000
    private const val MOST_FOLDERS = 5_000
    private const val DEEPEST = 7

    /** Encryption that only hides fonts, which doesn't stop a book from being read. */
    private val FONT_ONLY = setOf("http://www.idpf.org/2008/embedding", "http://ns.adobe.com/pdf/enc#RC")

    fun canSearch(context: Context) =
        if (Build.VERSION.SDK_INT >= 30) {
            Environment.isExternalStorageManager()
        } else {
            context.checkSelfPermission(Manifest.permission.READ_EXTERNAL_STORAGE) == PackageManager.PERMISSION_GRANTED
        }

    /** Every EPUB on the phone. Blocks. */
    fun search(context: Context): List<FoundEpub> {
        val paths = runCatching { indexed(context) }.getOrDefault(emptySet()) + runCatching { walked() }.getOrDefault(emptySet())
        return paths.mapNotNull { describe(File(it)) }
    }

    /** Android's list of files, which is fast but can miss some. */
    private fun indexed(context: Context): Set<String> = buildSet {
        @Suppress("DEPRECATION")
        val path = MediaStore.Files.FileColumns.DATA
        context.contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf(path), "$path LIKE ?", arrayOf("%.epub"), null)?.use {
            while (it.moveToNext()) it.getString(0)?.let(::add)
        }
    }

    /** Goes through the folders, for the files that are not on that list yet. */
    private fun walked(): Set<String> = buildSet {
        var folders = 0
        fun walk(folder: File, depth: Int) {
            if (depth > DEEPEST || folders++ > MOST_FOLDERS) return
            for (file in folder.listFiles().orEmpty()) when {
                file.name.startsWith(".") -> Unit
                file.isDirectory -> if (depth > 0 || file.name != "Android") walk(file, depth + 1)
                file.name.endsWith(".epub", ignoreCase = true) -> add(file.path)
            }
        }
        @Suppress("DEPRECATION")
        walk(Environment.getExternalStorageDirectory(), 0)
    }

    private fun describe(file: File): FoundEpub? {
        if (!file.isFile || !file.canRead()) return null
        val info = runCatching { read(file) }.getOrNull() ?: return null
        return FoundEpub(file.path, info.title ?: file.nameWithoutExtension, info.author, info.isProtected)
    }

    fun read(file: File): EpubInfo? = ZipFile(file).use { zip ->
        val names = mutableListOf<String>()
        val texts = mutableMapOf<String, String>()
        for (entry in zip.entries().asSequence().take(MOST_ENTRIES)) {
            names += entry.name
            if (isWanted(entry.name)) texts[entry.name] = zip.getInputStream(entry).use(::readText)
        }
        interpret(names, texts)
    }

    /** Null if it is not an EPUB. */
    fun read(stream: InputStream): EpubInfo? = ZipInputStream(stream).use { zip ->
        val names = mutableListOf<String>()
        val texts = mutableMapOf<String, String>()
        while (names.size < MOST_ENTRIES) {
            val entry = zip.nextEntry ?: break
            names += entry.name
            if (isWanted(entry.name)) texts[entry.name] = readText(zip)
        }
        interpret(names, texts)
    }

    private fun isWanted(name: String) = name.endsWith(".opf", ignoreCase = true) || name == "META-INF/encryption.xml"

    /** Only up to a point, so that a broken or hostile file can't fill the memory. */
    private fun readText(input: InputStream): String {
        val out = ByteArrayOutputStream()
        val buffer = ByteArray(8192)
        while (out.size() < MOST_XML) {
            val count = input.read(buffer)
            if (count < 0) break
            out.write(buffer, 0, count)
        }
        return out.toString("UTF-8")
    }

    private fun interpret(names: List<String>, texts: Map<String, String>): EpubInfo? {
        val about = texts.entries.find { it.key.endsWith(".opf", ignoreCase = true) }?.value ?: return null
        val encryption = Regex("""Algorithm="([^"]+)"""").findAll(texts["META-INF/encryption.xml"].orEmpty()).map { it.groupValues[1] }
        return EpubInfo(
            title = element(about, "title"),
            author = element(about, "creator").orEmpty(),
            isProtected = "META-INF/rights.xml" in names || "META-INF/license.lcpl" in names || encryption.any { it !in FONT_ONLY },
        )
    }

    private fun element(xml: String, name: String): String? =
        Regex("""<(?:\w+:)?$name\b[^>]*>(.*?)</(?:\w+:)?$name>""", RegexOption.DOT_MATCHES_ALL).find(xml)?.groupValues?.get(1)
            ?.let { Html.fromHtml(it, Html.FROM_HTML_MODE_LEGACY).toString().trim() }
            ?.takeIf { it.isNotEmpty() }
}
