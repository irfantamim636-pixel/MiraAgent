package com.example.mira.ui

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mira.core.Assistant
import com.example.mira.core.Prefs
import com.example.mira.core.t
import com.example.mira.data.Briefing
import com.example.mira.data.LocalStore

@Composable
private fun ItemRow(text: String, table: String, id: Long, leading: @Composable () -> Unit = {}, done: Boolean = false) {
    Card(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(start = 10.dp), verticalAlignment = Alignment.CenterVertically) {
            leading()
            Text(text, Modifier.weight(1f).padding(10.dp), textDecoration = if (done) TextDecoration.LineThrough else null)
            IconButton({ LocalStore.delete(table, id) }) { Icon(Icons.Default.Delete, t("Delete", "মুছুন", "हटाएँ")) }
        }
    }
}

@Composable
fun DailyScreen(version: Int) {
    check(version >= 0) // reading it makes this screen redraw whenever a setting changes
    var section by rememberSaveable { mutableIntStateOf(0) }
    val changes by LocalStore.changes.collectAsStateWithLifecycle()
    val names = listOf(t("Briefing", "ব্রিফিং", "ब्रीफिंग"), t("To-do", "কাজ", "काम"), t("Notes", "নোট", "नोट"), t("Expenses", "খরচ", "खर्च"), t("Flashcards", "ফ্ল্যাশকার্ড", "फ़्लैशकार्ड"))
    var first by rememberSaveable(section) { mutableStateOf("") }
    var second by rememberSaveable(section) { mutableStateOf("") }

    Column(Modifier.fillMaxSize().padding(14.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
        Text(t("Daily (works offline)", "দৈনিক (অফলাইনে চলে)", "रोज़ाना (ऑफ़लाइन)"), style = MaterialTheme.typography.titleLarge)
        ChipRow(names.indices.toList(), section, { names[it] }) { section = it }
        key(changes) {
            when (section) {
                0 -> {
                    val text = Briefing.build(Prefs.language)
                    SectionCard {
                        Text(text)
                        Button({ Assistant.speakText(text) }) { Text(t("Read aloud", "পড়ে শোনাও", "पढ़कर सुनाओ")) }
                    }
                }
                1 -> {
                    Field(first, { first = it }, t("New task", "নতুন কাজ", "नया काम"))
                    Button({ LocalStore.addTodo(first.trim()); first = "" }, enabled = first.isNotBlank()) { Text(t("Add task", "কাজ যোগ", "काम जोड़ें")) }
                    LocalStore.todos().sortedBy { it.done }.forEach { todo ->
                        ItemRow(todo.text, "todos", todo.id, { Checkbox(todo.done, { LocalStore.setDone(todo.id, it) }) }, todo.done)
                    }
                }
                2 -> {
                    Field(first, { first = it }, t("Note", "নোট", "नोट"), lines = 3)
                    Button({ LocalStore.addNote(first.trim()); first = "" }, enabled = first.isNotBlank()) { Text(t("Save note", "নোট সেভ", "नोट सेव करें")) }
                    LocalStore.notes().reversed().forEach { ItemRow(it.text.take(1000), "notes", it.id) }
                }
                3 -> {
                    SectionCard { Text(t("Today's total: ", "আজকের মোট: ", "आज का कुल: ") + Briefing.money(LocalStore.todayTotal()), style = MaterialTheme.typography.headlineSmall) }
                    Field(first, { first = it }, t("Amount", "পরিমাণ", "राशि"), number = true)
                    Field(second, { second = it }, t("What for", "কিসের জন্য", "किस लिए"))
                    val amount = first.toDoubleOrNull()?.takeIf { it > 0 && it < 1e12 }
                    Button({ LocalStore.addExpense(amount!!, second.ifBlank { "-" }); first = ""; second = "" }, enabled = amount != null) { Text(t("Log expense", "খরচ লিখুন", "खर्च दर्ज करें")) }
                    LocalStore.todayExpenses().reversed().forEach { ItemRow("${Briefing.money(it.amount)}  ·  ${it.label}", "expenses", it.id) }
                }
                4 -> {
                    Field(first, { first = it }, t("Question", "প্রশ্ন", "सवाल"))
                    Field(second, { second = it }, t("Answer", "উত্তর", "जवाब"))
                    Button({ LocalStore.addCard(first.trim(), second.trim()); first = ""; second = "" }, enabled = first.isNotBlank() && second.isNotBlank()) { Text(t("Add card", "কার্ড যোগ", "कार्ड जोड़ें")) }
                    var reveal by rememberSaveable { mutableStateOf(0L) }
                    LocalStore.currentCard()?.let { card ->
                        SectionCard {
                            Text(card.question, style = MaterialTheme.typography.titleLarge)
                            if (reveal == card.id) Text(card.answer, color = MaterialTheme.colorScheme.primary)
                            else OutlinedButton({ reveal = card.id }) { Text(t("Reveal answer", "উত্তর দেখাও", "जवाब दिखाओ")) }
                        }
                    }
                    Button({ reveal = 0; LocalStore.nextCard() }, enabled = LocalStore.cards().isNotEmpty()) { Text(t("Next card", "পরের কার্ড", "अगला कार्ड")) }
                    LocalStore.cards().reversed().forEach { ItemRow(it.question, "cards", it.id) }
                }
            }
        }
    }
}
