package io.github.mateotomas2.numinos.launcher

import android.content.Context
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.text.format.DateFormat
import android.view.View
import android.view.ViewGroup
import android.widget.TextView
import java.time.DayOfWeek
import java.time.LocalDate
import java.time.YearMonth
import java.time.format.DateTimeFormatter
import java.time.format.TextStyle
import java.time.temporal.WeekFields

/** A month of the journal, with a dot under the days that are [written]. The one on screen is [open]. */
class JournalDays(context: Context, private val written: Set<LocalDate>, private val open: LocalDate, private val onChosen: (LocalDate) -> Unit) : Sheet(context, "") {
    private val today = LocalDate.now()
    private val locale = context.resources.configuration.locales[0]
    private val firstDay = WeekFields.of(locale).firstDayOfWeek
    private var month = YearMonth.from(open)
    private val grid: ViewGroup
    private val next: View

    init {
        val view = add<View>(R.layout.journal_month)
        grid = view.findViewById(R.id.days)
        next = view.findViewById(R.id.next)
        next.setOnClickListener { turn(1) }
        view.findViewById<View>(R.id.previous).setOnClickListener { turn(-1) }
        view.findViewById<View>(R.id.today).setOnClickListener { choose(today) }
        fill()
    }

    private fun turn(months: Long) {
        month = month.plusMonths(months)
        fill()
    }

    private fun choose(day: LocalDate) {
        dismiss()
        onChosen(day)
    }

    /** Always six weeks, so that nothing moves under the thumb. */
    private fun fill() {
        findViewById<TextView>(R.id.title).text = month.atDay(1).format(formatter("LLLLy")).replaceFirstChar { it.uppercase(locale) }
        next.isEnabled = month < YearMonth.from(maxOf(today, written.maxOrNull() ?: today))
        next.alpha = if (next.isEnabled) 1f else 0.3f
        grid.removeAllViews()
        for (i in 0L until 7) cell().run {
            val name = firstDay.plus(i)
            text = name.getDisplayName(TextStyle.NARROW_STANDALONE, locale)
            contentDescription = name.getDisplayName(TextStyle.FULL_STANDALONE, locale)
            setTextColor(context.getColor(R.color.text_quiet))
        }
        val first = month.atDay(1)
        val start = first.minusDays(firstDay.until(first.dayOfWeek))
        for (i in 0L until 42) {
            val day = start.plusDays(i)
            val cell = cell()
            if (YearMonth.from(day) == month) fill(cell, day)
        }
    }

    private fun DayOfWeek.until(other: DayOfWeek) = ((other.value - value + 7) % 7).toLong()

    private fun fill(cell: TextView, day: LocalDate) = cell.run {
        val isWritten = day in written
        text = "%d".format(locale, day.dayOfMonth)
        val name = day.format(formatter("EEEEdMMMM"))
        contentDescription = if (isWritten) context.getString(R.string.journal_written, name) else name
        if (isWritten) compoundDrawableTintList = ColorStateList.valueOf(context.getColor(R.color.text))
        if (day == today) setTypeface(typeface, Typeface.BOLD)
        if (day == open) setBackgroundResource(R.drawable.card)
        isSelected = day == open
        if (day > today && !isWritten) alpha = 0.3f else setOnClickListener { choose(day) }
    }

    private fun cell(): TextView {
        layoutInflater.inflate(R.layout.journal_day, grid, true)
        return (grid.getChildAt(grid.childCount - 1) as TextView).also { it.compoundDrawableTintList = ColorStateList.valueOf(Color.TRANSPARENT) }
    }

    private fun formatter(parts: String) = DateTimeFormatter.ofPattern(DateFormat.getBestDateTimePattern(locale, parts), locale)
}
