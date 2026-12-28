package com.example.mira.ui

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mira.R
import com.example.mira.core.*
import com.example.mira.data.LocalStore
import com.example.mira.speech.Pulse
import java.text.DateFormat
import java.util.Date

fun moodName(m: Mood) = when (m) {
    Mood.AGENT -> t("Agent", "এজেন্ট", "एजेंट")
    Mood.CHAT -> t("Chat", "চ্যাট", "चैट")
    Mood.COMPANION -> t("My Girlfriend", "আমার গার্লফ্রেন্ড", "मेरी गर्लफ्रेंड")
}

private fun moodHint(m: Mood) = when (m) {
    Mood.AGENT -> t("Short, direct, gets things done", "সংক্ষিপ্ত, সরাসরি, কাজের", "छोटे, सीधे, काम के जवाब")
    Mood.CHAT -> t("Casual talk with more detail", "আরও বিস্তারিত আড্ডা", "थोड़ी विस्तार से बातचीत")
    Mood.COMPANION -> t("Warm, comforting AI companion", "উষ্ণ, সান্ত্বনাদায়ী এআই সঙ্গী", "गर्मजोशी भरी AI साथी")
}

@Composable
private fun Level(modifier: Modifier) {
    // Collected here so the fast changing level only redraws the face.
    val level by Pulse.level.collectAsStateWithLifecycle()
    MiraLogo(level, modifier)
}

@Composable
fun TalkScreen(version: Int) {
    check(version >= 0) // reading it makes this screen redraw whenever a setting changes
    var history by rememberSaveable { mutableStateOf(false) }
    if (history) { HistoryScreen { history = false }; return }

    val feed by Assistant.feed.collectAsStateWithLifecycle()
    val status by Assistant.status.collectAsStateWithLifecycle()
    val partial by Assistant.partial.collectAsStateWithLifecycle()
    val pending by Assistant.pending.collectAsStateWithLifecycle()
    val live by Assistant.live.collectAsStateWithLifecycle()
    var input by rememberSaveable { mutableStateOf("") }
    var chooseMood by remember { mutableStateOf(false) }
    val list = rememberLazyListState()
    LaunchedEffect(feed.size) { if (feed.isNotEmpty()) list.animateScrollToItem(feed.lastIndex) }

    fun send() { Assistant.handle(input, false); input = "" }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        Row(Modifier.fillMaxWidth().padding(vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Level(Modifier.size(52.dp))
            Column(Modifier.weight(1f).padding(start = 10.dp)) {
                Text("Mira Agent", style = MaterialTheme.typography.titleLarge)
                val state = when {
                    live.active && !live.connected -> t("Connecting Live…", "লাইভ সংযোগ হচ্ছে…", "लाइव जुड़ रहा है…")
                    live.active -> t("Live", "লাইভ", "लाइव")
                    status == Status.LISTENING -> t("Listening…", "শুনছি…", "सुन रही हूँ…")
                    status == Status.THINKING -> t("Thinking…", "ভাবছি…", "सोच रही हूँ…")
                    status == Status.SPEAKING -> t("Speaking…", "বলছি…", "बोल रही हूँ…")
                    !Prefs.masterOn -> t("Phone control off", "ফোন নিয়ন্ত্রণ বন্ধ", "फ़ोन कंट्रोल बंद")
                    else -> t("Ready", "প্রস্তুত", "तैयार")
                }
                Text(state, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
            }
            TextButton({ history = true }) { Text(t("History", "ইতিহাস", "इतिहास")) }
        }
        ChipRow(Mood.entries.toList(), Prefs.mood, ::moodName) { Prefs.mood = it }
        ChipRow(Lang.entries.toList(), Prefs.language, { it.native }) { Prefs.language = it }

        if (live.active) {
            Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                Level(Modifier.padding(16.dp).size(190.dp))
                Text(moodName(Prefs.mood), style = MaterialTheme.typography.titleMedium)
                if (live.user.isNotBlank()) SectionCard(Modifier.padding(top = 12.dp)) {
                    Text(t("You", "আপনি", "आप"), style = MaterialTheme.typography.labelSmall); Text(live.user)
                }
                if (live.mira.isNotBlank()) SectionCard(Modifier.padding(top = 8.dp)) {
                    Text("Mira", style = MaterialTheme.typography.labelSmall); Text(live.mira)
                }
                Text(t("Phone control is not available during Live.", "লাইভ চলাকালীন ফোন নিয়ন্ত্রণ নেই।", "लाइव के दौरान फ़ोन कंट्रोल उपलब्ध नहीं है।"),
                    Modifier.padding(12.dp), style = MaterialTheme.typography.bodySmall)
            }
            Button({ Assistant.stopLive() }, Modifier.fillMaxWidth().padding(vertical = 10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)) {
                Text(t("Stop Live", "লাইভ বন্ধ করুন", "लाइव बंद करें"))
            }
        } else {
            if (feed.isEmpty()) {
                Column(Modifier.weight(1f).fillMaxWidth().verticalScroll(rememberScrollState()), horizontalAlignment = Alignment.CenterHorizontally) {
                    Level(Modifier.padding(top = 8.dp).size(130.dp))
                    Text(t("Hi! What can I do for you?", "হ্যালো! কী করতে পারি?", "नमस्ते! मैं क्या करूँ?"), style = MaterialTheme.typography.titleMedium, textAlign = TextAlign.Center)
                    Text(moodHint(Prefs.mood), style = MaterialTheme.typography.bodySmall)
                    listOf(
                        t("good morning", "সুপ্রভাত", "सुप्रभात"), t("what can you say", "তুমি কী করতে পারো", "तुम क्या कर सकती हो"),
                        t("turn on flashlight", "টর্চ জ্বালাও", "टॉर्च जलाओ"), t("my tasks", "আমার কাজ", "मेरे काम")
                    ).forEach { SuggestionChip({ Assistant.handle(it, false) }, { Text(it) }) }
                }
            } else LazyColumn(Modifier.weight(1f).fillMaxWidth(), list, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(feed, key = { it.id }) { m ->
                    Box(Modifier.fillMaxWidth(), if (m.fromUser) Alignment.CenterEnd else Alignment.CenterStart) {
                        Surface(shape = MaterialTheme.shapes.large, modifier = Modifier.widthIn(max = 310.dp),
                            color = if (m.fromUser) MaterialTheme.colorScheme.primaryContainer else MaterialTheme.colorScheme.surfaceVariant) {
                            Column(Modifier.padding(12.dp)) {
                                SelectionContainer { Text(m.text) }
                                if (m.provider.isNotEmpty()) Text(m.provider, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.primary)
                            }
                        }
                    }
                }
            }
            pending?.let {
                SectionCard(Modifier.padding(top = 6.dp)) {
                    Text(t("Confirmation needed", "নিশ্চিত করুন", "पुष्टि चाहिए"), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.secondary)
                    Text(it.prompt)
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button({ Assistant.resolve(true) }) { Text(t("Yes", "হ্যাঁ", "हाँ")) }
                        OutlinedButton({ Assistant.resolve(false) }) { Text(t("No", "না", "नहीं")) }
                    }
                }
            }
            if (partial.isNotBlank()) Text(partial, color = MaterialTheme.colorScheme.primary)
            Row(Modifier.fillMaxWidth().padding(top = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                OutlinedTextField(input, { input = it }, Modifier.weight(1f), maxLines = 3,
                    placeholder = { Text(t("Type a command or question", "কমান্ড বা প্রশ্ন লিখুন", "कमांड या सवाल लिखें")) })
                if (input.isNotBlank()) FilledIconButton(::send, Modifier.padding(start = 8.dp).size(52.dp)) {
                    Icon(Icons.AutoMirrored.Filled.Send, t("Send", "পাঠান", "भेजें"))
                } else FilledIconButton({ if (status == Status.IDLE) Assistant.startListening() else Assistant.cancelAll() }, Modifier.padding(start = 8.dp).size(52.dp)) {
                    if (status == Status.IDLE) Icon(painterResource(R.drawable.ic_mic), t("Speak", "বলুন", "बोलें"))
                    else Icon(Icons.Default.Close, t("Stop", "থামান", "रोकें"))
                }
            }
            Row(Modifier.fillMaxWidth(), Arrangement.spacedBy(8.dp)) {
                FilledTonalButton({ chooseMood = true }, Modifier.weight(1f)) { Text(t("Start Live voice", "লাইভ ভয়েস শুরু", "लाइव आवाज़ शुरू")) }
                if (feed.isNotEmpty()) TextButton({ Assistant.clearFeed() }) { Text(t("Clear", "মুছুন", "साफ़ करें")) }
            }
        }
    }

    if (chooseMood) AlertDialog(
        onDismissRequest = { chooseMood = false },
        title = { Text(t("Choose a mood for Live", "লাইভের মুড বেছে নিন", "लाइव के लिए मूड चुनें")) },
        text = {
            Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp)) {
                Mood.entries.forEach { m ->
                    OutlinedButton({ chooseMood = false; Assistant.startLive(m) }, Modifier.fillMaxWidth()) {
                        Column(horizontalAlignment = Alignment.CenterHorizontally) {
                            Text(moodName(m)); Text(moodHint(m), style = MaterialTheme.typography.bodySmall, textAlign = TextAlign.Center)
                        }
                    }
                }
            }
        },
        confirmButton = { TextButton({ chooseMood = false }) { Text(t("Cancel", "বাতিল", "रद्द करें")) } }
    )
}

@Composable
fun HistoryScreen(close: () -> Unit) {
    val changes by LocalStore.changes.collectAsStateWithLifecycle()
    val sessions = remember(changes) { LocalStore.sessions() }
    var open by rememberSaveable { mutableStateOf(0L) }
    val selected = sessions.firstOrNull { it.id == open }
    BackHandler { if (selected != null) open = 0 else close() }
    val format = DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT)

    Column(Modifier.fillMaxSize().padding(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton({ if (selected != null) open = 0 else close() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, t("Back", "পেছনে", "पीछे")) }
            Text(t("Chat history", "চ্যাট ইতিহাস", "चैट इतिहास"), Modifier.weight(1f), style = MaterialTheme.typography.titleLarge)
            TextButton({ LocalStore.startFreshSession(); Assistant.clearFeed(); close() }) { Text(t("New conversation", "নতুন কথোপকথন", "नई बातचीत")) }
        }
        LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
            if (selected != null) items(selected.lines) { line ->
                SectionCard {
                    Text(if (line.role == "User") t("You", "আপনি", "आप") else "Mira", style = MaterialTheme.typography.labelSmall)
                    SelectionContainer { Text(line.text) }
                }
            } else {
                if (sessions.none { it.lines.isNotEmpty() }) item {
                    Text(t("No saved conversations yet. Live conversations appear here.", "এখনও কোনো সেভ করা কথোপকথন নেই। লাইভ কথোপকথন এখানে থাকবে।",
                        "अभी कोई सेव बातचीत नहीं। लाइव बातचीत यहाँ दिखेगी।"), Modifier.padding(12.dp))
                }
                items(sessions.filter { it.lines.isNotEmpty() }, key = { it.id }) { s ->
                    Card({ open = s.id }, Modifier.fillMaxWidth()) {
                        Row(Modifier.padding(14.dp), verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(s.lines.first().text.take(60))
                                Text("${format.format(Date(s.lines.first().time))} · ${runCatching { moodName(Mood.valueOf(s.mood)) }.getOrDefault(s.mood)} · ${s.lines.size}",
                                    style = MaterialTheme.typography.labelSmall)
                            }
                            IconButton({ LocalStore.delete("sessions", s.id) }) { Icon(Icons.Default.Delete, t("Delete", "মুছুন", "हटाएँ")) }
                        }
                    }
                }
            }
        }
    }
}
