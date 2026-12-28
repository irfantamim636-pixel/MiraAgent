package com.example.mira.ui

import android.app.DatePickerDialog
import android.app.TimePickerDialog
import android.content.Context
import android.media.MediaPlayer
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import com.example.mira.ai.*
import com.example.mira.core.*
import com.example.mira.phone.PhoneControl
import com.example.mira.security.SecureStore
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

@Composable
fun CreateScreen(version: Int) {
    check(version >= 0) // reading it makes this screen redraw whenever a setting changes
    var section by rememberSaveable { mutableIntStateOf(0) }
    val names = listOf(t("Description", "বিবরণ", "विवरण"), t("Scheduler", "শিডিউলার", "शेड्यूलर"), t("Text to Voice", "লেখা থেকে ভয়েস", "टेक्स्ट से आवाज़"))
    var caption by rememberSaveable { mutableStateOf("") }
    Column(Modifier.fillMaxSize().padding(14.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
        Text(t("Create", "তৈরি করুন", "बनाएँ"), style = MaterialTheme.typography.titleLarge)
        ChipRow(names.indices.toList(), section, { names[it] }) { section = it }
        when (section) {
            0 -> Describe(caption, { caption = it }) { section = 1 }
            1 -> Scheduler(caption) { caption = it }
            else -> VoiceStudio()
        }
    }
}

@Composable
private fun Describe(caption: String, onCaption: (String) -> Unit, schedule: () -> Unit) {
    val scope = rememberCoroutineScope()
    var topic by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var error by remember { mutableStateOf("") }
    Field(topic, { topic = it }, t("What is the video about?", "ভিডিওটি কী নিয়ে?", "वीडियो किस बारे में है?"), lines = 2)
    Button({
        busy = true; error = ""
        scope.launch {
            try {
                val lang = Lang.detect(topic, Prefs.language)
                onCaption(Router.ask("You write social video descriptions. Output a catchy description followed by 8 to 12 relevant hashtags, in ${lang.english}. No preamble.", "Video topic: $topic").text)
            } catch (e: CancellationException) { throw e } catch (e: Exception) { error = e.message.orEmpty() } finally { busy = false }
        }
    }, enabled = !busy && topic.isNotBlank()) { Text(t("Generate description & hashtags", "বিবরণ ও হ্যাশট্যাগ তৈরি", "विवरण और हैशटैग बनाएँ")) }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
    if (caption.isNotEmpty()) {
        Field(caption, onCaption, t("Review and edit", "দেখে সম্পাদনা করুন", "देखें और बदलें"), lines = 6)
        Button({ Assistant.approvePaste(caption) }) { Text(t("Approve & paste", "অনুমোদন ও পেস্ট", "मंज़ूर करें और पेस्ट")) }
        Text(t("Mira only pastes. You always tap Publish yourself.", "মিরা শুধু পেস্ট করে। Publish সবসময় আপনি চাপবেন।", "मीरा सिर्फ़ पेस्ट करती है। Publish हमेशा आप दबाएँ।"), style = MaterialTheme.typography.bodySmall)
        OutlinedButton(schedule) { Text(t("Use in scheduler", "শিডিউলারে ব্যবহার", "शेड्यूलर में इस्तेमाल करें")) }
    }
}

private val networkNames = listOf("facebook", "instagram", "tiktok", "youtube")

@Composable
private fun Scheduler(caption: String, onCaption: (String) -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var link by rememberSaveable { mutableStateOf("") }
    var whenText by rememberSaveable { mutableStateOf("") }
    var networks by rememberSaveable { mutableStateOf("facebook") }
    var auto by rememberSaveable { mutableStateOf(false) }
    var confirm by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    var result by remember { mutableStateOf("") }
    val zone = ZoneId.systemDefault()
    val ready = SecureStore.has(SecureStore.METRICOOL_TOKEN) && SecureStore.has(SecureStore.METRICOOL_USER) && SecureStore.has(SecureStore.METRICOOL_BLOG)
    val time = runCatching { LocalDateTime.parse(whenText) }.getOrNull()
    val chosen = networks.split(',').filter { it.isNotEmpty() }

    fun pick() {
        val now = LocalDateTime.now().plusHours(1)
        DatePickerDialog(context, { _, y, m, d ->
            TimePickerDialog(context, { _, h, min -> whenText = LocalDateTime.of(y, m + 1, d, h, min).toString() }, now.hour, 0, false).show()
        }, now.year, now.monthValue - 1, now.dayOfMonth).show()
    }

    Text(t("Metricool scheduler (needs a plan with API access)", "Metricool শিডিউলার (API সহ প্ল্যান লাগে)", "Metricool शेड्यूलर (API वाला प्लान चाहिए)"), style = MaterialTheme.typography.titleMedium)
    if (!ready) Text(t("Add token, userId and blogId in Settings › Connectors & AI.", "সেটিংস › কানেক্টর ও এআই-তে token, userId, blogId দিন।", "सेटिंग्स › कनेक्टर और AI में token, userId, blogId जोड़ें।"), color = MaterialTheme.colorScheme.error)
    Field(link, { link = it }, t("Public video link (https)", "পাবলিক ভিডিও লিংক (https)", "सार्वजनिक वीडियो लिंक (https)"))
    Field(caption, onCaption, t("Caption", "ক্যাপশন", "कैप्शन"), lines = 4)
    Row(Modifier.horizontalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
        networkNames.forEach { n ->
            FilterChip(n in chosen, { networks = (if (n in chosen) chosen - n else chosen + n).joinToString(",") }, { Text(n.replaceFirstChar { it.uppercase() }) })
        }
    }
    OutlinedButton(::pick) {
        Text(time?.format(DateTimeFormatter.ofPattern("dd MMM yyyy, HH:mm"))?.plus(" (${zone.id})") ?: t("Pick date and time", "তারিখ ও সময় বাছুন", "तारीख और समय चुनें"))
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        Switch(auto, { auto = it })
        Text("  " + t("Auto-publish at that time", "ঐ সময়ে অটো-পাবলিশ", "उस समय ऑटो-पब्लिश"))
    }
    Button({
        result = when {
            !link.startsWith("https://") -> t("Enter an https video link", "https ভিডিও লিংক দিন", "https वीडियो लिंक दें")
            chosen.isEmpty() -> t("Choose a network", "নেটওয়ার্ক বাছুন", "नेटवर्क चुनें")
            time == null || !time.atZone(zone).toInstant().isAfter(java.time.Instant.now()) -> t("Pick a future time", "ভবিষ্যতের সময় বাছুন", "आगे का समय चुनें")
            else -> { confirm = true; "" }
        }
    }, enabled = ready && !busy && caption.isNotBlank()) { Text(t("Schedule…", "শিডিউল…", "शेड्यूल…")) }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    Text(result)

    if (confirm && time != null) AlertDialog(
        onDismissRequest = { confirm = false },
        title = { Text(t("Send to Metricool?", "Metricool-এ পাঠাবেন?", "Metricool पर भेजें?")) },
        text = { Column(Modifier.verticalScroll(rememberScrollState())) { Text("${time}\n${zone.id}\n${chosen.joinToString()}\nAuto-publish: $auto\n\n$link\n\n$caption") } },
        confirmButton = {
            Button({
                confirm = false; busy = true
                scope.launch {
                    result = try {
                        Metricool.schedule(link.trim(), caption, time.format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss")), zone.id, chosen, auto)
                        t("Scheduled. Check the Metricool planner.", "শিডিউল হয়েছে। Metricool প্ল্যানার দেখুন।", "शेड्यूल हो गया। Metricool प्लानर देखें।")
                    } catch (e: CancellationException) { throw e } catch (e: Exception) { e.message.orEmpty() }
                    busy = false
                }
            }) { Text(t("Confirm", "নিশ্চিত", "पुष्टि करें")) }
        },
        dismissButton = { TextButton({ confirm = false }) { Text(t("Cancel", "বাতিল", "रद्द करें")) } }
    )
}

private fun audioDir(context: Context) = File(context.filesDir, "voice").apply { mkdirs() }

@Composable
private fun VoiceStudio() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var multi by rememberSaveable { mutableStateOf(false) }
    var script by rememberSaveable { mutableStateOf("") }
    var voice by rememberSaveable { mutableStateOf("Kore") }
    var busy by remember { mutableStateOf("") }
    var message by remember { mutableStateOf("") }
    var files by remember { mutableStateOf(audioDir(context).listFiles().orEmpty().sortedByDescending { it.name }) }
    var playing by remember { mutableStateOf<String?>(null) }
    val player = remember { MediaPlayer() }
    DisposableEffect(Unit) { onDispose { player.release() } }
    var exporting by remember { mutableStateOf<File?>(null) }
    val export = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument("audio/wav")) { uri ->
        val source = exporting
        if (uri != null && source != null) scope.launch(Dispatchers.IO) {
            runCatching { context.contentResolver.openOutputStream(uri)?.use { out -> source.inputStream().use { it.copyTo(out) } } }
        }
    }

    ChipRow(listOf(false, true), multi, { if (it) t("Dialogue (2–5)", "সংলাপ (২–৫)", "संवाद (2–5)") else t("Single voice", "একক ভয়েস", "एक आवाज़") }) { multi = it }
    if (!multi) ChipRow(listOf("Kore", "Aoede", "Leda", "Puck", "Charon"), voice, { it }) { voice = it }
    Field(script, { script = it }, if (multi) "Name: line" else t("Text", "লেখা", "टेक्स्ट"), lines = 6)
    if (multi) Text("Riya: Did you see this?\nArun: Yes, it looks great!", style = MaterialTheme.typography.bodySmall)
    Button({
        if (multi && Gemini.dialogue(script) == null) {
            message = t("Use 2 to 5 speakers, one \"Name: line\" per row.", "২ থেকে ৫ জন বক্তা, প্রতি লাইনে \"Name: line\"।", "2 से 5 वक्ता, हर पंक्ति \"Name: line\"।")
            return@Button
        }
        busy = "…"; message = ""
        scope.launch {
            try {
                val wav = Gemini.speech(script, voice, multi) { i, n -> busy = "$i / $n" }
                withContext(Dispatchers.IO) { File(audioDir(context), "mira_${System.currentTimeMillis()}.wav").writeBytes(wav) }
                files = audioDir(context).listFiles().orEmpty().sortedByDescending { it.name }
                message = t("Saved as WAV.", "WAV হিসেবে সেভ হয়েছে।", "WAV के रूप में सेव हुआ।")
            } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message.orEmpty() } finally { busy = "" }
        }
    }, enabled = busy.isEmpty() && script.isNotBlank()) { Text(t("Generate voice", "ভয়েস তৈরি করুন", "आवाज़ बनाएँ")) }
    if (busy.isNotEmpty()) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(busy) }
    Text(message)

    files.forEach { f ->
        SectionCard {
            Text(f.name)
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                TextButton({
                    if (playing == f.name) { player.reset(); playing = null } else runCatching {
                        player.reset(); player.setDataSource(f.path); player.prepare(); player.start(); playing = f.name
                        player.setOnCompletionListener { playing = null }
                    }.onFailure { message = it.message.orEmpty() }
                }) { Text(if (playing == f.name) t("Stop", "থামান", "रोकें") else t("Play", "চালান", "चलाएँ")) }
                TextButton({ exporting = f; export.launch(f.name) }) { Text(t("Export", "এক্সপোর্ট", "एक्सपोर्ट")) }
                TextButton({ PhoneControl.share(context, FileProvider.getUriForFile(context, "${context.packageName}.files", f), "audio/wav") }) { Text(t("Share", "শেয়ার", "शेयर")) }
                TextButton({ if (playing == f.name) { player.reset(); playing = null }; f.delete(); files = files - f }) { Text(t("Delete", "মুছুন", "हटाएँ")) }
            }
        }
    }
}
