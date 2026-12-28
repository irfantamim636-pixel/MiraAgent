package com.example.mira.data

import com.example.mira.core.Lang
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

object Briefing {
    fun money(v: Double): String = if (v == v.toLong().toDouble()) v.toLong().toString() else String.format(Locale.US, "%.2f", v)

    fun build(lang: Lang): String {
        val now = LocalDateTime.now()
        val locale = Locale.forLanguageTag(lang.tag)
        val date = now.format(DateTimeFormatter.ofLocalizedDate(FormatStyle.FULL).withLocale(locale))
        val time = now.format(DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(locale))
        val open = LocalStore.todos().filter { !it.done }
        val tasks = if (open.isEmpty()) lang.pick("none", "কিছু নেই", "कोई नहीं")
        else "${open.size} — " + open.take(5).joinToString { it.text }
        val note = LocalStore.notes().lastOrNull()?.text?.take(140) ?: lang.pick("none", "কিছু নেই", "कोई नहीं")
        val total = money(LocalStore.todayTotal())
        return lang.pick(
            "Today is $date, $time.\nOpen tasks: $tasks\nSpent today: $total\nLatest note: $note",
            "আজ $date, সময় $time।\nবাকি কাজ: $tasks\nআজকের খরচ: $total\nসর্বশেষ নোট: $note",
            "आज $date है, समय $time।\nबाकी काम: $tasks\nआज का खर्च: $total\nनया नोट: $note"
        )
    }
}
