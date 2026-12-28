package com.example.mira.services

import android.content.Intent
import android.net.Uri
import android.os.Bundle
import android.os.Build
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import com.example.mira.core.Assistant
import com.example.mira.core.t
import com.example.mira.data.Doc
import com.example.mira.data.LocalStore
import com.example.mira.files.Library
import com.example.mira.files.Ocr
import com.example.mira.security.VoiceLock
import com.example.mira.ui.MiraTheme
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

/** Camera capture followed by offline Tesseract OCR; the text is saved as a note. */
class ScanActivity : ComponentActivity() {
    private val result = mutableStateOf("")
    private val state = mutableStateOf("")
    private val working = mutableStateOf(false)
    private val photo by lazy { File(cacheDir, "scan").apply { mkdirs() }.resolve("capture.jpg") }

    private val camera = registerForActivityResult(ActivityResultContracts.TakePicture()) { ok ->
        if (ok) recognise { Ocr.load(photo) } else if (result.value.isEmpty()) state.value = t("No photo taken.", "ছবি তোলা হয়নি।", "फ़ोटो नहीं ली गई।")
    }
    private val gallery = registerForActivityResult(ActivityResultContracts.GetContent()) { uri: Uri? ->
        if (uri != null) recognise {
            val copy = File(cacheDir, "scan").apply { mkdirs() }.resolve("picked.img")
            contentResolver.openInputStream(uri)!!.use { input -> copy.outputStream().use { input.copyTo(it) } }
            Ocr.load(copy)
        }
    }

    private fun recognise(load: () -> android.graphics.Bitmap?) {
        working.value = true
        state.value = t("Reading text…", "লেখা পড়া হচ্ছে…", "टेक्स्ट पढ़ा जा रहा है…")
        lifecycleScope.launch {
            try {
                val bitmap = withContext(Dispatchers.IO) { load() } ?: error("Cannot read the image")
                val text = Ocr.recognize(applicationContext, bitmap)
                result.value = text
                if (text.isNotBlank()) {
                    LocalStore.addNote(text)
                    state.value = t("Saved as a note.", "নোট হিসেবে সেভ হয়েছে।", "नोट के रूप में सेव हुआ।")
                } else state.value = t("No text found.", "কোনো লেখা পাওয়া যায়নি।", "कोई टेक्स्ट नहीं मिला।")
            } catch (e: kotlinx.coroutines.CancellationException) {
                throw e
            } catch (e: Exception) {
                state.value = t("Scan failed: ", "স্ক্যান ব্যর্থ: ", "स्कैन विफल: ") + e.message
            } finally {
                working.value = false
                photo.delete()
            }
        }
    }

    private fun capture() {
        runCatching { camera.launch(FileProvider.getUriForFile(this, "$packageName.files", photo)) }
            .onFailure { state.value = t("No camera app found.", "ক্যামেরা অ্যাপ নেই।", "कोई कैमरा ऐप नहीं मिला।") }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContent {
            MiraTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.fillMaxSize().systemBarsPadding().padding(20.dp), Arrangement.spacedBy(12.dp)) {
                        Text(t("Scan text (বাংলা · हिन्दी · English)", "লেখা স্ক্যান (বাংলা · हिन्दी · English)", "टेक्स्ट स्कैन (বাংলা · हिन्दी · English)"), style = MaterialTheme.typography.titleLarge)
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(::capture, enabled = !working.value) { Text(t("Camera", "ক্যামেরা", "कैमरा")) }
                            OutlinedButton({ gallery.launch("image/*") }, enabled = !working.value) { Text(t("Gallery", "গ্যালারি", "गैलरी")) }
                            TextButton({ finish() }) { Text(t("Close", "বন্ধ", "बंद")) }
                        }
                        if (working.value) LinearProgressIndicator(Modifier.fillMaxWidth())
                        Text(state.value, color = MaterialTheme.colorScheme.primary)
                        SelectionContainer(Modifier.weight(1f).verticalScroll(rememberScrollState())) { Text(result.value) }
                        if (result.value.isNotBlank()) OutlinedButton({ Assistant.speakText(result.value) }) { Text(t("Read aloud", "পড়ে শোনাও", "पढ़कर सुनाओ")) }
                    }
                }
            }
        }
        if (savedInstanceState == null) capture()
    }
}

/** Receives photos, videos, audio and PDFs shared from other apps. */
class ShareActivity : ComponentActivity() {
    private val docs = mutableStateListOf<Doc>()
    private val errors = mutableStateListOf<String>()
    private val working = mutableStateOf(true)

    @Suppress("DEPRECATION")
    private fun uris(intent: Intent): List<Uri> = when (intent.action) {
        Intent.ACTION_SEND -> listOfNotNull(
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableExtra(Intent.EXTRA_STREAM))
        Intent.ACTION_SEND_MULTIPLE -> (
            if (Build.VERSION.SDK_INT >= 33) intent.getParcelableArrayListExtra(Intent.EXTRA_STREAM, Uri::class.java)
            else intent.getParcelableArrayListExtra<Uri>(Intent.EXTRA_STREAM)).orEmpty()
        else -> emptyList()
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Only content URIs from other apps are accepted; this blocks attempts to copy Mira's private files.
        val incoming = uris(intent).filter { it.scheme == "content" && it.authority != "$packageName.files" }.take(10)
        val type = intent.type
        lifecycleScope.launch {
            for (uri in incoming) {
                try {
                    docs.add(Library.import(applicationContext, uri, type?.takeIf { !it.contains('*') }))
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    errors.add(e.message ?: "Could not import")
                }
            }
            working.value = false
        }
        setContent {
            MiraTheme {
                Surface(Modifier.fillMaxSize()) {
                    Column(Modifier.systemBarsPadding().padding(20.dp).verticalScroll(rememberScrollState()), Arrangement.spacedBy(12.dp)) {
                        Text(t("Save to Mira", "মিরাতে সেভ", "मीरा में सेव"), style = MaterialTheme.typography.titleLarge)
                        if (working.value) { LinearProgressIndicator(Modifier.fillMaxWidth()); Text(t("Saving and extracting text…", "সেভ ও লেখা বের করা হচ্ছে…", "सेव और टेक्स्ट निकाला जा रहा है…")) }
                        if (!working.value && incoming.isEmpty()) Text(t("Nothing to import.", "আমদানি করার কিছু নেই।", "आयात करने के लिए कुछ नहीं।"))
                        docs.forEach { d ->
                            Text("✓ ${d.name}", style = MaterialTheme.typography.titleMedium)
                            if (d.chars == 0) Text(t("Saved. No text could be extracted (audio/video need internet and a Gemini key).",
                                "সেভ হয়েছে। লেখা বের করা যায়নি (অডিও/ভিডিওর জন্য ইন্টারনেট ও Gemini কী লাগে)।",
                                "सेव हुआ। टेक्स्ट नहीं निकला (ऑडियो/वीडियो के लिए इंटरनेट और Gemini की चाहिए)।"))
                            else {
                                // Extracted text is private data, so it is hidden while voice lock is active and unverified.
                                if (!com.example.mira.core.Prefs.voiceLock || VoiceLock.trusted())
                                    Text(runCatching { File(d.textPath).readText().take(600) }.getOrDefault(""), style = MaterialTheme.typography.bodySmall)
                                Text(t("${d.chars} characters indexed", "${d.chars} অক্ষর ইনডেক্স হয়েছে", "${d.chars} अक्षर इंडेक्स हुए"))
                            }
                        }
                        errors.forEach { Text(it, color = MaterialTheme.colorScheme.error) }
                        Button({ finish() }, enabled = !working.value) { Text(t("Done", "হয়ে গেছে", "हो गया")) }
                    }
                }
            }
        }
    }
}
