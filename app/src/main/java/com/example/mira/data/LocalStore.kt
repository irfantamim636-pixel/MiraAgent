package com.example.mira.data

import android.content.Context
import android.util.AtomicFile
import kotlinx.coroutines.flow.MutableStateFlow
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

data class Todo(val id: Long, val text: String, val done: Boolean)
data class Note(val id: Long, val text: String)
data class Expense(val id: Long, val amount: Double, val label: String)
data class Card(val id: Long, val question: String, val answer: String)
data class ChatLine(val role: String, val text: String, val time: Long)
data class ChatSession(val id: Long, val mood: String, val lines: List<ChatLine>)
data class Doc(val id: Long, val name: String, val path: String, val mime: String, val textPath: String, val chars: Int)

/** Small offline database persisted as one atomically written JSON file. */
object LocalStore {
    private lateinit var file: AtomicFile
    private var root = JSONObject()
    val changes = MutableStateFlow(0)
    var onChanged: () -> Unit = {}

    fun init(context: Context) {
        file = AtomicFile(File(context.filesDir, "store.json"))
        root = runCatching { JSONObject(String(file.readFully())) }.getOrDefault(JSONObject())
    }

    private fun arr(name: String): JSONArray = root.optJSONArray(name) ?: JSONArray().also { root.put(name, it) }

    private fun items(name: String): List<JSONObject> = arr(name).let { a -> (0 until a.length()).map { a.getJSONObject(it) } }

    private fun save() {
        val out = file.startWrite()
        try {
            out.write(root.toString().toByteArray())
            file.finishWrite(out)
        } catch (e: Exception) {
            file.failWrite(out)
        }
        changes.value++
        onChanged()
    }

    private fun nextId(): Long {
        val n = root.optLong("seq", 0) + 1
        root.put("seq", n)
        return n
    }

    private fun add(name: String, obj: JSONObject): Long {
        val id = nextId()
        arr(name).put(obj.put("id", id).put("time", System.currentTimeMillis()))
        save()
        return id
    }

    @Synchronized
    fun delete(name: String, id: Long) {
        val kept = JSONArray()
        items(name).filter { it.getLong("id") != id }.forEach { kept.put(it) }
        root.put(name, kept)
        save()
    }

    // To-dos
    @Synchronized fun todos() = items("todos").map { Todo(it.getLong("id"), it.getString("text"), it.optBoolean("done")) }
    @Synchronized fun addTodo(text: String) = add("todos", JSONObject().put("text", text))
    @Synchronized fun setDone(id: Long, done: Boolean) {
        items("todos").firstOrNull { it.getLong("id") == id }?.put("done", done)
        save()
    }

    /** Completes by 1-based position in the open list or by text match. */
    @Synchronized fun completeTodo(ref: String): Todo? {
        val open = todos().filter { !it.done }
        val n = ref.trim().toIntOrNull()
        val hit = if (n != null) open.getOrNull(n - 1)
        else open.firstOrNull { it.text.equals(ref.trim(), true) } ?: open.firstOrNull { ref.isNotBlank() && it.text.contains(ref.trim(), true) }
        hit?.let { setDone(it.id, true) }
        return hit
    }

    // Notes
    @Synchronized fun notes() = items("notes").map { Note(it.getLong("id"), it.getString("text")) }
    @Synchronized fun addNote(text: String) = add("notes", JSONObject().put("text", text))

    // Expenses
    @Synchronized fun addExpense(amount: Double, label: String) = add("expenses", JSONObject().put("amount", amount).put("label", label))
    @Synchronized fun todayExpenses(): List<Expense> {
        val today = LocalDate.now()
        return items("expenses")
            .filter { Instant.ofEpochMilli(it.optLong("time")).atZone(ZoneId.systemDefault()).toLocalDate() == today }
            .map { Expense(it.getLong("id"), it.getDouble("amount"), it.optString("label")) }
    }
    fun todayTotal() = todayExpenses().sumOf { it.amount }

    // Flashcards
    @Synchronized fun cards() = items("cards").map { Card(it.getLong("id"), it.getString("q"), it.getString("a")) }
    @Synchronized fun addCard(q: String, a: String) = add("cards", JSONObject().put("q", q).put("a", a))
    @Synchronized fun nextCard(): Card? {
        val all = cards()
        if (all.isEmpty()) return null
        val i = root.optInt("cardPos", 0) % all.size
        root.put("cardPos", i + 1).put("currentCard", all[i].id)
        save()
        return all[i]
    }
    @Synchronized fun currentCard(): Card? = cards().firstOrNull { it.id == root.optLong("currentCard") }

    // Chat history (live conversations only)
    private fun session(o: JSONObject): ChatSession {
        val lines = o.getJSONArray("lines")
        return ChatSession(o.getLong("id"), o.optString("mood"), (0 until lines.length()).map {
            val l = lines.getJSONObject(it)
            ChatLine(l.getString("role"), l.getString("text"), l.optLong("time"))
        })
    }

    @Synchronized fun sessions() = items("sessions").map(::session).reversed()
    @Synchronized fun newSession(mood: String): Long {
        val id = add("sessions", JSONObject().put("mood", mood).put("lines", JSONArray()))
        root.put("currentSession", id)
        save()
        return id
    }

    @Synchronized fun currentSessionId(): Long = root.optLong("currentSession", 0)
        .takeIf { id -> items("sessions").any { it.getLong("id") == id } } ?: 0

    @Synchronized fun startFreshSession() { root.put("currentSession", 0); save() }

    @Synchronized fun addLine(mood: String, role: String, text: String) {
        if (text.isBlank()) return
        val id = currentSessionId().takeIf { it != 0L } ?: newSession(mood)
        items("sessions").first { it.getLong("id") == id }.getJSONArray("lines")
            .put(JSONObject().put("role", role).put("text", text.trim()).put("time", System.currentTimeMillis()))
        save()
    }

    // Document library
    @Synchronized fun docs() = items("docs").map {
        Doc(it.getLong("id"), it.getString("name"), it.getString("path"), it.optString("mime"), it.optString("textPath"), it.optInt("chars"))
    }.reversed()

    @Synchronized fun addDoc(name: String, path: String, mime: String, textPath: String, chars: Int) =
        add("docs", JSONObject().put("name", name).put("path", path).put("mime", mime).put("textPath", textPath).put("chars", chars))

    @Synchronized fun removeDoc(doc: Doc) {
        File(doc.path).delete()
        if (doc.textPath.isNotEmpty()) File(doc.textPath).delete()
        delete("docs", doc.id)
    }
}
