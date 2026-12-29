package io.github.mateotomas2.numinos.launcher

/**
 * What the model has to ask for, once in each chat, before it can see or change it. The [question] is for you, and the model
 * knows it as its [key]. Without a [section], it is about the apps.
 */
enum class Access(val key: String, val label: Int, val question: Int, private val section: Section?) {
    APPS("apps", R.string.settings_apps, R.string.ask_apps, null),
    USAGE("screen time", R.string.share_usage, R.string.ask_usage, null),
    NOTES("notes", R.string.notes, R.string.ask_notes, Section.NOTES),
    BOOKS("books", R.string.books, R.string.ask_books, Section.BOOKS),
    VIDEOS("videos", R.string.videos, R.string.ask_videos, Section.VIDEOS),
    JOURNAL("journal", R.string.journal, R.string.ask_journal, Section.JOURNAL),
    QUESTIONS("journal questions", R.string.journal_your_questions, R.string.ask_questions, Section.QUESTIONS),
    CHATS("other chats", R.string.chats_other, R.string.ask_chats, Section.CHATS),
    HOME("home screen", R.string.home_look, R.string.ask_home, Section.HOME);

    /** Without the search there is nothing to use the others chats for. */
    val isUseful get() = this != CHATS || Search.isUsed

    companion object {
        fun of(tool: String): Access {
            if (tool == CategoryTools.USAGE) return USAGE
            val section = Section.of(tool) ?: return APPS
            return entries.first { it.section == section }
        }
    }
}
