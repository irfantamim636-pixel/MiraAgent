package com.example.mira.ui

import android.net.Uri
import android.webkit.MimeTypeMap
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mira.ai.CloudFile
import com.example.mira.ai.Supabase
import com.example.mira.core.t
import com.example.mira.data.Doc
import com.example.mira.data.LocalStore
import com.example.mira.files.Library
import com.example.mira.phone.PhoneControl
import com.example.mira.services.ScanActivity
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

@Composable
fun FilesScreen(version: Int) {
    check(version >= 0) // reading it makes this screen redraw whenever a setting changes
    var section by rememberSaveable { mutableIntStateOf(0) }
    val names = listOf(t("My Files", "আমার ফাইল", "मेरी फ़ाइलें"), t("Cloud files", "ক্লাউড ফাইল", "क्लाउड फ़ाइलें"), t("Private notes", "ব্যক্তিগত নোট", "निजी नोट"))
    Column(Modifier.fillMaxSize().padding(14.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(10.dp)) {
        ChipRow(names.indices.toList(), section, { names[it] }) { section = it }
        when (section) { 0 -> Local(); 1 -> Cloud(version); else -> PrivateNotes(version) }
    }
}

@Composable
private fun Local() {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val changes by LocalStore.changes.collectAsStateWithLifecycle()
    val docs = remember(changes) { LocalStore.docs() }
    var busy by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    var question by rememberSaveable { mutableStateOf("") }
    var answers by remember { mutableStateOf<List<Pair<String, String>>?>(null) }
    var preview by remember { mutableStateOf<Pair<String, String>?>(null) }

    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenMultipleDocuments()) { uris: List<Uri> ->
        if (uris.isNotEmpty()) scope.launch {
            busy = true
            for (uri in uris.take(20)) {
                try {
                    val d = Library.import(context.applicationContext, uri)
                    message = if (d.chars > 0) "✓ ${d.name}" else t("${d.name}: saved, but no text found", "${d.name}: সেভ হয়েছে, লেখা পাওয়া যায়নি", "${d.name}: सेव हुआ, टेक्स्ट नहीं मिला")
                } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message.orEmpty() }
            }
            busy = false
        }
    }

    Text(t("Offline: PDF, images, text, Word, Excel", "অফলাইন: PDF, ছবি, টেক্সট, Word, Excel", "ऑफ़लाइन: PDF, चित्र, टेक्स्ट, Word, Excel"), style = MaterialTheme.typography.titleMedium)
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({
            picker.launch(arrayOf("application/pdf", "image/*", "text/*", "audio/*", "video/*",
                "application/vnd.openxmlformats-officedocument.wordprocessingml.document",
                "application/vnd.openxmlformats-officedocument.spreadsheetml.sheet"))
        }, enabled = !busy) { Text(t("Add files", "ফাইল যোগ", "फ़ाइल जोड़ें")) }
        OutlinedButton({ PhoneControl.start(context, android.content.Intent(context, ScanActivity::class.java)) }) { Text(t("Camera scan", "ক্যামেরা স্ক্যান", "कैमरा स्कैन")) }
    }
    if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (message.isNotEmpty()) Text(message)
    Field(question, { question = it }, t("Ask your files", "ফাইল থেকে প্রশ্ন করুন", "फ़ाइलों से पूछें"))
    Button({ scope.launch { answers = withContext(Dispatchers.IO) { Library.answer(question) } } }, enabled = question.isNotBlank()) { Text(t("Find answer", "উত্তর খুঁজুন", "जवाब खोजें")) }
    answers?.let { list ->
        if (list.isEmpty()) Text(t("Nothing matched in your files.", "ফাইলে কিছু মেলেনি।", "फ़ाइलों में कुछ नहीं मिला।"))
        list.forEach { (name, passage) -> SectionCard { Text(name, style = MaterialTheme.typography.labelMedium); SelectionContainer { Text(passage) } } }
    }
    docs.forEach { d: Doc ->
        SectionCard {
            Text(d.name, style = MaterialTheme.typography.titleSmall)
            Text(t("${d.chars} characters", "${d.chars} অক্ষর", "${d.chars} अक्षर"), style = MaterialTheme.typography.labelSmall)
            Row {
                if (d.textPath.isNotEmpty()) TextButton({
                    preview = d.name to runCatching { File(d.textPath).bufferedReader().use { r -> val b = CharArray(8000); val n = r.read(b); String(b, 0, maxOf(n, 0)) } }.getOrDefault("")
                }) { Text(t("View text", "লেখা দেখুন", "टेक्स्ट देखें")) }
                TextButton({ PhoneControl.share(context, FileProvider.getUriForFile(context, "${context.packageName}.files", File(d.path)), d.mime) }) { Text(t("Share", "শেয়ার", "शेयर")) }
                TextButton({ LocalStore.removeDoc(d) }) { Text(t("Delete", "মুছুন", "हटाएँ")) }
            }
        }
    }
    preview?.let { (name, text) ->
        AlertDialog({ preview = null }, confirmButton = { TextButton({ preview = null }) { Text("OK") } }, title = { Text(name) },
            text = { SelectionContainer(Modifier.verticalScroll(rememberScrollState())) { Text(text) } })
    }
}

/** Runs a cloud call, surfacing errors in [status]. */
private fun CoroutineScope.cloud(busy: MutableState<Boolean>, status: MutableState<String>, block: suspend () -> Unit) = launch {
    busy.value = true
    try { block() } catch (e: CancellationException) { throw e } catch (e: Exception) { status.value = e.message.orEmpty() } finally { busy.value = false }
}

@Composable
private fun SignIn() {
    val scope = rememberCoroutineScope()
    var email by rememberSaveable { mutableStateOf("") }
    var password by remember { mutableStateOf("") }
    val busy = remember { mutableStateOf(false) }
    val status = remember { mutableStateOf("") }
    val user = Supabase.email()
    SectionCard {
        if (user != null) {
            Text(t("Signed in: ", "সাইন ইন: ", "साइन इन: ") + user)
            TextButton({ Supabase.signOut() }) { Text(t("Sign out", "সাইন আউট", "साइन आउट")) }
        } else {
            Field(email, { email = it }, t("Email", "ইমেল", "ईमेल"))
            Field(password, { password = it }, t("Password", "পাসওয়ার্ড", "पासवर्ड"), secret = true)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Button({ scope.cloud(busy, status) { Supabase.auth(email.trim(), password, false); password = "" } }, enabled = !busy.value) { Text(t("Sign in", "সাইন ইন", "साइन इन")) }
                OutlinedButton({
                    scope.cloud(busy, status) {
                        if (!Supabase.auth(email.trim(), password, true)) status.value = t("Check your email to confirm, then sign in.", "ইমেল নিশ্চিত করে সাইন ইন করুন।", "ईमेल पुष्टि करके साइन इन करें।")
                    }
                }, enabled = !busy.value) { Text(t("Create account", "অ্যাকাউন্ট খুলুন", "खाता बनाएँ")) }
            }
            if (status.value.isNotEmpty()) Text(status.value, color = MaterialTheme.colorScheme.error)
        }
    }
}

private fun notConfigured() = t("Set the Supabase URL and publishable key in Settings › Connectors & AI.",
    "সেটিংস › কানেক্টর ও এআই-তে Supabase URL ও publishable key দিন।", "सेटिंग्स › कनेक्टर और AI में Supabase URL और publishable key जोड़ें।")

@Composable
private fun Cloud(version: Int) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var bucket by rememberSaveable { mutableStateOf(Supabase.BUCKETS.first()) }
    var files by remember { mutableStateOf<List<CloudFile>>(emptyList()) }
    val busy = remember { mutableStateOf(false) }
    val status = remember { mutableStateOf("") }
    if (!Supabase.configured()) { Text(notConfigured()); return }

    fun refresh() = scope.cloud(busy, status) { files = Supabase.files(); status.value = "" }
    LaunchedEffect(Supabase.email()) { refresh() }

    val upload = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri: Uri? ->
        if (uri != null) scope.cloud(busy, status) {
            val name = Library.displayName(context, uri)
            val mime = context.contentResolver.getType(uri)
                ?: MimeTypeMap.getSingleton().getMimeTypeFromExtension(name.substringAfterLast('.', "")) ?: "application/octet-stream"
            val temp = File(context.cacheDir, "upload.tmp")
            withContext(Dispatchers.IO) { context.contentResolver.openInputStream(uri)!!.use { input -> temp.outputStream().use { input.copyTo(it) } } }
            try { Supabase.upload(bucket, temp, name, mime) } finally { temp.delete() }
            files = Supabase.files()
            status.value = t("Uploaded (readable by everyone).", "আপলোড হয়েছে (সবাই পড়তে পারবে)।", "अपलोड हुआ (सभी पढ़ सकते हैं)।")
        }
    }

    SignIn()
    Text(t("Shared files are public to read. Only you can change or delete yours.", "শেয়ার করা ফাইল সবাই পড়তে পারে। আপনারটি শুধু আপনি বদলাতে বা মুছতে পারেন।",
        "साझा फ़ाइलें सब पढ़ सकते हैं। अपनी फ़ाइल सिर्फ़ आप बदल या हटा सकते हैं।"), style = MaterialTheme.typography.bodySmall)
    ChipRow(Supabase.BUCKETS, bucket, { it }) { bucket = it }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button({ upload.launch(arrayOf("*/*")) }, enabled = Supabase.email() != null && !busy.value) { Text(t("Upload", "আপলোড", "अपलोड")) }
        OutlinedButton({ refresh() }, enabled = !busy.value) { Text(t("Refresh", "রিফ্রেশ", "रीफ़्रेश")) }
    }
    if (busy.value) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (status.value.isNotEmpty()) Text(status.value)
    files.filter { it.bucket == bucket }.forEach { f ->
        SectionCard {
            Text(f.name)
            Row {
                TextButton({
                    scope.cloud(busy, status) {
                        val file = Supabase.download(context, f)
                        val mime = MimeTypeMap.getSingleton().getMimeTypeFromExtension(f.name.substringAfterLast('.', "").lowercase()) ?: "application/octet-stream"
                        Library.index(context.applicationContext, file, f.name, mime)
                        status.value = t("Downloaded to My Files.", "আমার ফাইলে ডাউনলোড হয়েছে।", "मेरी फ़ाइलों में डाउनलोड हुआ।")
                    }
                }) { Text(t("Download", "ডাউনলোড", "डाउनलोड")) }
                if (f.mine) TextButton({ scope.cloud(busy, status) { Supabase.delete(f); files = files - f } }) { Text(t("Delete", "মুছুন", "हटाएँ")) }
            }
        }
    }
}

@Composable
private fun PrivateNotes(version: Int) {
    val scope = rememberCoroutineScope()
    var notes by remember { mutableStateOf<List<Pair<String, String>>>(emptyList()) }
    var text by rememberSaveable { mutableStateOf("") }
    val busy = remember { mutableStateOf(false) }
    val status = remember { mutableStateOf("") }
    if (!Supabase.configured()) { Text(notConfigured()); return }
    SignIn()
    if (Supabase.email() == null) return
    LaunchedEffect(Supabase.email()) { scope.cloud(busy, status) { notes = Supabase.privateNotes() } }
    Text(t("Only you can read or write these (row level security).", "এগুলো শুধু আপনি পড়তে ও লিখতে পারেন।", "इन्हें सिर्फ़ आप पढ़ और लिख सकते हैं।"), style = MaterialTheme.typography.bodySmall)
    Field(text, { text = it }, t("Private note", "ব্যক্তিগত নোট", "निजी नोट"), lines = 3)
    Button({ scope.cloud(busy, status) { Supabase.addPrivateNote(text); text = ""; notes = Supabase.privateNotes() } }, enabled = text.isNotBlank() && !busy.value) { Text(t("Save", "সেভ", "सेव")) }
    if (busy.value) LinearProgressIndicator(Modifier.fillMaxWidth())
    if (status.value.isNotEmpty()) Text(status.value, color = MaterialTheme.colorScheme.error)
    notes.forEach { (id, body) ->
        SectionCard {
            SelectionContainer { Text(body) }
            TextButton({ scope.cloud(busy, status) { Supabase.deletePrivateNote(id); notes = Supabase.privateNotes() } }) { Text(t("Delete", "মুছুন", "हटाएँ")) }
        }
    }
}
