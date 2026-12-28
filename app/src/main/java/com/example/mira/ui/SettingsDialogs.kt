package com.example.mira.ui

import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.mira.BuildConfig
import com.example.mira.ai.*
import com.example.mira.core.*
import com.example.mira.phone.PhoneControl
import com.example.mira.security.SecureStore
import com.example.mira.security.VoiceLock
import com.example.mira.security.VoiceMatch
import com.example.mira.speech.Pulse
import com.example.mira.speech.Recorder
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

internal fun helpText() = t(
    """• "Open YouTube", "flashlight on", "volume up"
• "Set alarm for 7:30 am", "timer 5 minutes"
• "Go back", "home", "scroll down", "lock screen"
• "Tap Search", "type hello", "read screen"
• "Call Rahim", "answer call", "reject call"
• "Read messages", "reply to Sam saying on my way"
• "Do not disturb on", "add event meeting at 5 pm"
• "Play video trip", "share video trip", "scan"
• "Add card capital of India = Delhi", "next card", "show answer"
• "Add task buy milk", "my tasks", "complete task 1"
• "Add note …", "read notes"
• "Spent 50 on tea", "today's expenses", "good morning"
• "Search my files for invoice"
• "Write description for my cooking video", "paste"
• "Ask all …", "Groq do write a poem"
• "Speech off", "hide logo", "search settings voice"
• "Repeat", "what can you say", "cancel" """,
    """• "ইউটিউব খোলো", "টর্চ জ্বালাও", "ভলিউম বাড়াও"
• "সকাল ৭টায় অ্যালার্ম দাও", "৫ মিনিটের টাইমার দাও"
• "পিছনে যাও", "হোম", "স্ক্রল করো", "স্ক্রিন লক করো"
• "Search ট্যাপ করো", "টাইপ করো হ্যালো", "স্ক্রিন পড়ো"
• "রহিমকে কল করো", "কল ধরো", "কল কাটো"
• "মেসেজ পড়ো", "রহিমকে উত্তর দাও আসছি"
• "ডু নট ডিস্টার্ব চালু করো", "ইভেন্ট যোগ করো মিটিং বিকেল ৫টা"
• "ট্রিপ ভিডিও চালাও", "ভিডিও ট্রিপ শেয়ার করো", "স্ক্যান করো"
• "কার্ড যোগ করো ভারতের রাজধানী = দিল্লি", "পরের কার্ড", "উত্তর দেখাও"
• "কাজ যোগ করো দুধ আনা", "আমার কাজ", "কাজ ১ শেষ"
• "নোট করো …", "নোট পড়ো"
• "৫০ টাকা খরচ চা", "আজকের খরচ", "সুপ্রভাত"
• "ফাইলে খোঁজো বিল"
• "রান্না নিয়ে ক্যাপশন লেখো", "পেস্ট করো"
• "সবাইকে জিজ্ঞেস করো …", "Groq দিয়ে কবিতা লেখো"
• "চুপ করো", "লোগো লুকাও", "সেটিংসে খোঁজো ভয়েস"
• "আবার বলো", "তুমি কী করতে পারো", "বাতিল" """,
    """• "यूट्यूब खोलो", "टॉर्च जलाओ", "वॉल्यूम बढ़ाओ"
• "सुबह 7 बजे का अलार्म लगाओ", "5 मिनट का टाइमर लगाओ"
• "पीछे जाओ", "होम", "स्क्रॉल करो", "स्क्रीन लॉक करो"
• "Search पर टैप करो", "टाइप करो नमस्ते", "स्क्रीन पढ़ो"
• "राहुल को कॉल करो", "कॉल उठाओ", "कॉल काटो"
• "मैसेज पढ़ो", "राहुल को जवाब दो आ रहा हूँ"
• "डू नॉट डिस्टर्ब चालू करो", "मीटिंग जोड़ो शाम 5 बजे"
• "ट्रिप वीडियो चलाओ", "वीडियो ट्रिप शेयर करो", "स्कैन करो"
• "कार्ड भारत की राजधानी = दिल्ली", "अगला कार्ड", "जवाब दिखाओ"
• "काम जोड़ो दूध लाना", "मेरे काम", "काम 1 पूरा करो"
• "नोट करो …", "नोट पढ़ो"
• "खर्च 50 चाय", "आज का खर्च", "सुप्रभात"
• "फ़ाइल में खोजो बिल"
• "खाना के लिए कैप्शन लिखो", "पेस्ट करो"
• "सबसे पूछो …", "Groq से कविता लिखो"
• "बोलना बंद करो", "लोगो छुपाओ", "सेटिंग्स में खोजो आवाज़"
• "फिर से बोलो", "तुम क्या कर सकती हो", "रद्द करो" """
)

@Composable
private fun Dialog(title: String, close: () -> Unit, confirm: @Composable () -> Unit = {}, content: @Composable () -> Unit) {
    AlertDialog(onDismissRequest = close, title = { Text(title) }, text = content, confirmButton = confirm,
        dismissButton = { TextButton(close) { Text(t("Close", "বন্ধ", "बंद")) } })
}

@Composable
private fun Scroll(content: @Composable ColumnScope.() -> Unit) =
    Column(Modifier.verticalScroll(rememberScrollState()), Arrangement.spacedBy(8.dp), content = content)

@Composable
internal fun SettingsSheet(sheet: Sheet, show: (Sheet?) -> Unit) {
    val close = { show(null) }
    when (sheet) {
        is Sheet.Text -> Dialog(sheet.title, close) { Scroll { Text(sheet.body) } }
        is Sheet.Choice -> Dialog(sheet.title, close) {
            Scroll { sheet.options.forEach { (label, action) -> TextButton({ close(); action() }, Modifier.fillMaxWidth()) { Text(label) } } }
        }
        is Sheet.Inputs -> key(sheet) {
            val values = remember { mutableStateListOf(*sheet.fields.map { it.second }.toTypedArray()) }
            var error by remember { mutableStateOf("") }
            Dialog(sheet.title, close, { Button({ val e = sheet.save(values.toList()); if (e == null) close() else error = e }) { Text(t("Save", "সেভ", "सेव")) } }) {
                Scroll {
                    sheet.fields.forEachIndexed { i, (label, _, secret) -> Field(values[i], { values[i] = it }, label, secret = secret) }
                    if (sheet.note.isNotEmpty()) Text(sheet.note, style = MaterialTheme.typography.bodySmall)
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        is Sheet.Pin -> key(sheet) {
            val exists = remember { SecureStore.hasPin() }
            var pin by remember { mutableStateOf("") }
            var again by remember { mutableStateOf("") }
            var error by remember { mutableStateOf("") }
            Dialog(if (exists) sheet.title else t("Create a security PIN first", "আগে একটি পিন তৈরি করুন", "पहले सुरक्षा पिन बनाएँ"), close, {
                Button({
                    val ok = if (exists) SecureStore.checkPin(pin) else (pin.matches(Regex("\\d{4,12}")) && pin == again).also { if (it) SecureStore.setPin(pin) }
                    if (ok) { show(null); sheet.then(); Prefs.changes.value++ }
                    else error = if (exists) t("Wrong PIN (5 tries, then wait a minute)", "ভুল পিন (৫ বারের পর ১ মিনিট অপেক্ষা)", "गलत पिन (5 बार के बाद 1 मिनट रुकें)")
                    else t("Enter the same 4–12 digits twice", "একই ৪–১২ সংখ্যা দুবার দিন", "वही 4–12 अंक दो बार दें")
                }) { Text("OK") }
            }) {
                Scroll {
                    Field(pin, { pin = it }, "PIN", secret = true, number = true)
                    if (!exists) Field(again, { again = it }, t("Repeat PIN", "আবার পিন", "पिन दोहराएँ"), secret = true, number = true)
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        is Sheet.Apps -> key(sheet) {
            val context = LocalContext.current
            val apps = remember { PhoneControl.launchableApps(context).filter { it.pkg != context.packageName } }
            var chosen by remember { mutableStateOf(sheet.selected) }
            Dialog(sheet.title, close, { Button({ sheet.save(chosen); close() }) { Text(t("Save", "সেভ", "सेव")) } }) {
                LazyColumn(Modifier.heightIn(max = 420.dp)) {
                    items(apps, key = { it.pkg }) { a ->
                        val on = a.pkg in chosen
                        Row(Modifier.fillMaxWidth().clickable { chosen = if (on) chosen - a.pkg else chosen + a.pkg }, verticalAlignment = Alignment.CenterVertically) {
                            Checkbox(on, { chosen = if (it) chosen + a.pkg else chosen - a.pkg })
                            Text(a.label)
                        }
                    }
                }
            }
        }
        is Sheet.Edit -> key(sheet) {
            val c = sheet.connector
            var name by remember { mutableStateOf(c.name) }
            var url by remember { mutableStateOf(c.url) }
            var model by remember { mutableStateOf(c.model) }
            var apiKey by remember { mutableStateOf("") }
            var enabled by remember { mutableStateOf(c.enabled) }
            var error by remember { mutableStateOf("") }
            val builtIn = c.builtInSlot != null
            Dialog(if (c.id.isEmpty()) t("New connector", "নতুন কানেক্টর", "नया कनेक्टर") else c.name, close, {
                Button({
                    val clash = (Connectors.all().filter { it.id != c.id }.map { it.name.lowercase() } + "gemini" + "all").contains(name.trim().lowercase())
                    error = when {
                        name.isBlank() || model.isBlank() -> t("Name and model are required", "নাম ও মডেল লাগবে", "नाम और मॉडल ज़रूरी हैं")
                        clash && !builtIn -> t("That name is already used", "নামটি ব্যবহৃত", "यह नाम पहले से है")
                        !url.trim().startsWith("https://") -> t("URL must start with https://", "URL https:// দিয়ে শুরু হবে", "URL https:// से शुरू हो")
                        else -> {
                            // A saved key is never sent to a different host unless re-entered.
                            val kept = if (url.trim() == c.url) c.key else ""
                            Connectors.save(c.copy(name = name.trim(), url = url.trim(), model = model.trim(), key = apiKey.trim().ifEmpty { kept }, enabled = enabled))
                            Prefs.setCooldown(name.trim(), 0)
                            close(); ""
                        }
                    }
                }) { Text(t("Save", "সেভ", "सेव")) }
            }) {
                Scroll {
                    if (!builtIn) {
                        Field(name, { name = it }, t("Name", "নাম", "नाम"))
                        Field(url, { url = it }, t("Base URL (…/v1)", "বেস URL (…/v1)", "बेस URL (…/v1)"))
                    }
                    Field(model, { model = it }, t("Model", "মডেল", "मॉडल"))
                    Field(apiKey, { apiKey = it }, if (c.key.isEmpty()) "API key" else t("API key (saved; leave empty to keep)", "API কী (সেভ আছে)", "API की (सेव है)"), secret = true)
                    Row(verticalAlignment = Alignment.CenterVertically) { Switch(enabled, { enabled = it }); Text("  " + t("Enabled", "চালু", "चालू")) }
                    if (!builtIn && c.id.isNotEmpty()) TextButton({ Connectors.delete(c.id); close() }) { Text(t("Delete connector", "কানেক্টর মুছুন", "कनेक्टर हटाएँ"), color = MaterialTheme.colorScheme.error) }
                    if (error.isNotEmpty()) Text(error, color = MaterialTheme.colorScheme.error)
                }
            }
        }
        Sheet.Enroll -> EnrollDialog(close)
        Sheet.Check -> CheckDialog(close) { show(Sheet.Inputs("Gemini API key", listOf(Triple("API key", "", true))) { SecureStore.put(SecureStore.GEMINI, it[0].trim()); Prefs.clearCooldowns(); null }) }
        Sheet.Update -> UpdateDialog(close)
    }
}

@Composable
private fun EnrollDialog(close: () -> Unit) {
    val scope = rememberCoroutineScope()
    val samples = remember { mutableStateListOf<VoiceMatch.Features>() }
    var recording by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf("") }
    val level by Pulse.level.collectAsStateWithLifecycle()
    DisposableEffect(Unit) { Assistant.holdMic(); onDispose { Assistant.releaseMic() } }
    Dialog(t("Enroll your voice", "ভয়েস নথিভুক্ত করুন", "आवाज़ दर्ज करें"), close, {
        Button({
            recording = true; message = ""
            scope.launch {
                try {
                    val pcm = Recorder.record()
                    val features = withContext(Dispatchers.Default) { VoiceMatch.extract(pcm) }
                    if (features == null) message = t("Too quiet or short. Try again.", "খুব আস্তে বা ছোট। আবার বলুন।", "बहुत धीमा या छोटा। फिर बोलें।")
                    else {
                        samples.add(features)
                        if (samples.size >= VoiceLock.SAMPLES) {
                            withContext(Dispatchers.Default) { VoiceLock.enroll(samples.toList()) }
                            Assistant.notice.value = t("Voice enrolled. You can now turn on voice lock.", "ভয়েস নথিভুক্ত। এখন ভয়েস লক চালু করতে পারেন।", "आवाज़ दर्ज। अब वॉइस लॉक चालू कर सकते हैं।")
                            close()
                        }
                    }
                } catch (e: CancellationException) { throw e } catch (e: Exception) { message = e.message.orEmpty() } finally { recording = false }
            }
        }, enabled = !recording) { Text(t("Record ${samples.size + 1}/${VoiceLock.SAMPLES}", "রেকর্ড ${samples.size + 1}/${VoiceLock.SAMPLES}", "रिकॉर्ड ${samples.size + 1}/${VoiceLock.SAMPLES}")) }
    }) {
        Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
            MiraLogo(level, Modifier.size(100.dp))
            Text(t("Say the same phrase each time, for example: \"Mira, this is my voice, open up.\"", "প্রতিবার একই বাক্য বলুন, যেমন: \"মিরা, এটা আমার কণ্ঠ, খুলে দাও।\"", "हर बार वही वाक्य बोलें, जैसे: \"मीरा, यह मेरी आवाज़ है, खोलो।\""))
            if (recording) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (message.isNotEmpty()) Text(message, color = MaterialTheme.colorScheme.error)
        }
    }
}

@Composable
private fun CheckDialog(close: () -> Unit, openKeys: () -> Unit) {
    val context = LocalContext.current
    var run by remember { mutableIntStateOf(0) }
    var checks by remember { mutableStateOf<List<Check>?>(null) }
    val version by Prefs.changes.collectAsStateWithLifecycle()
    LaunchedEffect(run, version) { checks = SelfCheck.run(context, openKeys) }
    Dialog(t("Self check", "সেলফ চেক", "सेल्फ़ चेक"), close, { TextButton({ checks = null; run++ }) { Text(t("Run again", "আবার চালান", "फिर चलाएँ")) } }) {
        Scroll {
            val list = checks
            if (list == null) LinearProgressIndicator(Modifier.fillMaxWidth()) else list.forEach { c ->
                SectionCard {
                    Text((if (c.ok) "✅ " else "⚠️ ") + c.title, style = MaterialTheme.typography.titleSmall)
                    if (!c.ok) {
                        Text(c.detail, style = MaterialTheme.typography.bodySmall)
                        c.fix?.let { fix -> OutlinedButton(fix) { Text(c.fixLabel) } }
                    } else if (c.detail != "OK") Text(c.detail, style = MaterialTheme.typography.bodySmall)
                }
            }
        }
    }
}

@Composable
private fun UpdateDialog(close: () -> Unit) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    var repo by remember { mutableStateOf(Prefs.updateRepo.ifBlank { BuildConfig.UPDATE_REPO }) }
    var branch by remember { mutableStateOf(Prefs.updateBranch) }
    var info by remember { mutableStateOf<UpdateInfo?>(null) }
    var status by remember { mutableStateOf("") }
    var busy by remember { mutableStateOf(false) }
    var apk by remember { mutableStateOf<File?>(null) }

    fun install(file: File) {
        if (!context.packageManager.canRequestPackageInstalls()) {
            SelfCheck.open(context, Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES, true)
            status = t("Allow installs from Mira, then tap Install.", "মিরা থেকে ইনস্টল অনুমতি দিয়ে Install চাপুন।", "मीरा से इंस्टॉल की अनुमति देकर Install दबाएँ।")
            return
        }
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", file)
        PhoneControl.start(context, Intent(Intent.ACTION_VIEW).setDataAndType(uri, "application/vnd.android.package-archive").addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION))
    }

    Dialog(t("Updates", "আপডেট", "अपडेट"), close, {
        Button({
            busy = true; info = null; apk = null; status = ""
            Prefs.updateRepo = repo.trim(); Prefs.updateBranch = branch.trim().ifEmpty { "main" }
            scope.launch {
                try {
                    val found = Updater.check()
                    if (found.versionCode > BuildConfig.VERSION_CODE) info = found
                    else status = t("You have the latest version.", "আপনার কাছে সর্বশেষ ভার্সন আছে।", "आपके पास नवीनतम संस्करण है।")
                } catch (e: CancellationException) { throw e } catch (e: Exception) { status = e.message.orEmpty() } finally { busy = false }
            }
        }, enabled = !busy) { Text(t("Check", "খুঁজুন", "जाँचें")) }
    }) {
        Scroll {
            Text(t("Installed: ", "ইনস্টল করা: ", "इंस्टॉल: ") + BuildConfig.VERSION_NAME)
            Field(repo, { repo = it }, "GitHub owner/repository")
            Field(branch, { branch = it }, "Branch")
            info?.let { i ->
                Text("${i.versionName}\n${i.notes}")
                val file = apk
                if (file != null) Button({ install(file) }) { Text("Install") }
                else Button({
                    busy = true
                    scope.launch {
                        try {
                            val downloaded = Updater.download(context.applicationContext, i) { pct -> status = "$pct%" }
                            apk = downloaded; install(downloaded)
                        } catch (e: CancellationException) { throw e } catch (e: Exception) { status = e.message.orEmpty() } finally { busy = false }
                    }
                }, enabled = !busy) { Text(t("Download & install", "ডাউনলোড ও ইনস্টল", "डाउनलोड और इंस्टॉल")) }
            }
            if (busy) LinearProgressIndicator(Modifier.fillMaxWidth())
            if (status.isNotEmpty()) Text(status)
        }
    }
}
