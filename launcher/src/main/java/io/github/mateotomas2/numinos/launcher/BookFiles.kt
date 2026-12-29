package io.github.mateotomas2.numinos.launcher

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.os.ParcelFileDescriptor
import android.provider.MediaStore
import android.system.Os
import android.system.OsConstants
import android.text.Html
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.util.zip.ZipEntry
import java.util.zip.ZipFile

class BookInfo(val title: String?, val author: String, val isProtected: Boolean = false, val isPdf: Boolean = false)

class FoundBook(val path: String, val title: String, val author: String, val isProtected: Boolean, val isPdf: Boolean = false)

/** Finds EPUB and PDF files on the phone and reads just enough of each to list it. Nothing leaves the phone. */
object BookFiles {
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

    /** Every EPUB and PDF on the phone. Blocks. */
    fun search(context: Context): List<FoundBook> {
        val paths = runCatching { indexed(context) }.getOrDefault(emptySet()) + runCatching { walked() }.getOrDefault(emptySet())
        return paths.mapNotNull { describe(File(it)) }
    }

    /** Android's list of files, which is fast but can miss some. */
    private fun indexed(context: Context): Set<String> = buildSet {
        @Suppress("DEPRECATION")
        val path = MediaStore.Files.FileColumns.DATA
        context.contentResolver.query(MediaStore.Files.getContentUri("external"), arrayOf(path), "$path LIKE ? OR $path LIKE ?", arrayOf("%.epub", "%.pdf"), null)?.use {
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
                file.extension.lowercase() in setOf("epub", "pdf") -> add(file.path)
            }
        }
        @Suppress("DEPRECATION")
        walk(Environment.getExternalStorageDirectory(), 0)
    }

    private fun describe(file: File): FoundBook? {
        if (!file.isFile || !file.canRead()) return null
        val info = runCatching { read(file) }.getOrNull() ?: return null
        return FoundBook(file.path, info.title ?: file.nameWithoutExtension, info.author, info.isProtected, info.isPdf)
    }

    /** Null if it is neither an EPUB nor a PDF. */
    private fun read(file: File): BookInfo? = if (PdfInfo.isPdf(file)) PdfInfo.read(file) else ZipFile(file).use(::read)

    /** The same for a file from the picker, whose address may not say what it is. Blocks. */
    fun read(context: Context, uri: Uri): BookInfo? = open(context, uri.toString()).use { opened -> withFile(context, uri.toString(), opened, ::read) }

    /** The EPUB of [path], which can also be an address. Blocks, and throws if it can't be read. */
    fun <T> withZip(context: Context, path: String, use: (ZipFile) -> T): T =
        if (path.startsWith("content:")) open(context, path).use { withFile(context, path, it) { file -> ZipFile(file).use(use) } } else ZipFile(path).use(use)

    private fun <T> withFile(context: Context, path: String, opened: ParcelFileDescriptor, use: (File) -> T): T {
        val file = File("/proc/self/fd/${opened.fd}")
        // Android does not let everyone open the file of another app a second time.
        return if (file.canRead()) use(file) else copy(context, path).use { use(File("/proc/self/fd/${it.fd}")) }
    }

    /** The file of [path], which can also be an address. It can be read from any point. Blocks, and throws if it can't be read. */
    fun open(context: Context, path: String): ParcelFileDescriptor {
        if (!path.startsWith("content:")) return ParcelFileDescriptor.open(File(path), ParcelFileDescriptor.MODE_READ_ONLY)
        val opened = runCatching { context.contentResolver.openFileDescriptor(Uri.parse(path), "r") }.getOrNull() ?: return copy(context, path)
        if (runCatching { Os.lseek(opened.fileDescriptor, 0, OsConstants.SEEK_SET) }.isSuccess) return opened
        opened.close() // It comes bit by bit, from the internet for example.
        return copy(context, path)
    }

    /** The copy lasts until it is closed, as it is deleted while still open. */
    private fun copy(context: Context, path: String): ParcelFileDescriptor {
        val file = File.createTempFile("book", null, context.cacheDir)
        try {
            val input = context.contentResolver.openInputStream(Uri.parse(path)) ?: throw IOException(path)
            input.use { from -> file.outputStream().use(from::copyTo) }
            return ParcelFileDescriptor.open(file, ParcelFileDescriptor.MODE_READ_ONLY)
        } catch (e: SecurityException) {
            throw IOException(e) // It is no longer allowed. Reading a PDF, the other one means a password.
        } finally {
            file.delete()
        }
    }

    private fun read(zip: ZipFile): BookInfo? {
        val names = mutableListOf<String>()
        val texts = mutableMapOf<String, String>()
        for (entry in zip.entries().asSequence().take(MOST_ENTRIES)) {
            names += entry.name
            if (isWanted(entry.name)) texts[entry.name] = zip.getInputStream(entry).use(::readText)
        }
        return interpret(names, texts)
    }

    /**
     * The cover that an EPUB says it has, or else the picture that is called so. The newer ones mark it in their list of files,
     * and the older ones give its name there.
     */
    fun coverOf(zip: ZipFile): ZipEntry? {
        val list = zip.entries().asSequence().take(MOST_ENTRIES).find { it.name.endsWith(".opf", ignoreCase = true) } ?: return null
        val xml = zip.getInputStream(list).use(::readText)
        val items = tags(xml, "item")
        val named = tags(xml, "meta").find { it["name"] == "cover" }?.get("content")
        val pictures = items.filter { it["media-type"].orEmpty().startsWith("image/") }
        val cover = items.find { "cover-image" in it["properties"].orEmpty().split(" ") }
            ?: pictures.find { named != null && (it["id"] == named || it["href"] == named) }
            ?: pictures.find { "cover" in "${it["id"]} ${it["href"]}".lowercase() }
        val address = cover?.get("href") ?: return null
        val path = mutableListOf<String>()
        for (part in (list.name.substringBeforeLast('/', "") + "/" + Uri.decode(address)).split("/")) when (part) {
            "", "." -> Unit
            ".." -> path.removeLastOrNull()
            else -> path += part
        }
        return zip.getEntry(path.joinToString("/"))
    }

    /** The attributes of each one. */
    private fun tags(xml: String, name: String): List<Map<String, String>> =
        Regex("""<(?:\w+:)?$name\s([^>]*)>""").findAll(xml).map { tag ->
            Regex("""([\w:-]+)\s*=\s*(?:"([^"]*)"|'([^']*)')""").findAll(tag.groupValues[1]).associate {
                it.groupValues[1] to (it.groupValues[2] + it.groupValues[3]).replace("&amp;", "&")
            }
        }.toList()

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

    private fun interpret(names: List<String>, texts: Map<String, String>): BookInfo? {
        val about = texts.entries.find { it.key.endsWith(".opf", ignoreCase = true) }?.value ?: return null
        val encryption = Regex("""Algorithm="([^"]+)"""").findAll(texts["META-INF/encryption.xml"].orEmpty()).map { it.groupValues[1] }
        return BookInfo(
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
