package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.graphics.Bitmap

/** The covers of the books, kept small in the cache. */
object Covers {
    /** Null if it has none or can't be read. It may take a while, so call it off the main thread. */
    @Suppress("UNUSED_PARAMETER")
    fun of(context: Context, book: Book): Bitmap? = null
}
