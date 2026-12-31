package com.example.mira.ui

import android.Manifest
import android.app.StatusBarManager
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.graphics.drawable.Icon as SystemIcon
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.unit.dp
import com.example.mira.BuildConfig
import com.example.mira.R
import com.example.mira.ai.*
import kotlinx.coroutines.launch
import com.example.mira.core.*
import com.example.mira.phone.PhoneControl
import com.example.mira.security.SecureStore
import com.example.mira.security.VoiceLock
import com.example.mira.services.*
import java.io.File

/** A label in all three languages; search matches any of them. */
private data class L(val en: String, val bn: String, val hi: String) {
    val text get() = t(en, bn, hi)
    fun matches(q: String) = listOf(en, bn, hi).any { nfc(it).contains(nfc(q), true) }
}

private class Row_(
    val group: L, val title: L, val keywords: String = "", val badge: String = "", val good: Boolean? = null,
    val checked: Boolean? = null, val onClick: () -> Unit
)

private val gVoice = L("Voice & Language", "ভয়েস ও ভাষা", "आवाज़ और भाषा")
private val gTalk = L("Conversation", "কথোপকথন", "बातचीत")
private val gHome = L("Home Screen", "হোম স্ক্রিন", "होम स्क्रीन")
private val gSecurity = L("Security & Permissions", "নিরাপত্তা ও অনুমতি", "सुरक्षा और अनुमति")
private val gAi = L("Connectors & AI", "কানেক্টর ও এআই", "कनेक्टर और AI")
private val gFiles = L("My Files", "আমার ফাইল", "मेरी फ़ाइलें")
private val gHelp = L("Help", "সাহায্য", "मदद")

private fun onOff(b: Boolean) = if (b) t("On", "চালু", "चालू") else t("Off", "বন্ধ", "बंद")
private fun setBadge(b: Boolean) = if (b) t("Set", "দেওয়া আছে", "सेट") else t("Not set", "দেওয়া নেই", "सेट नहीं")

internal sealed interface Sheet {
    data class Text(val title: String, val body: String) : Sheet
    data class Choice(val title: String, val options: List<Pair<String, () -> Unit>>) : Sheet
    data class Inputs(val title: String, val fields: List<Triple<String, String, Boolean>>, val note: String = "", val save: (List<String>) -> String?) : Sheet
    data class Pin(val title: String, val then: () -> Unit) : Sheet
    data class Apps(val title: String, val selected: Set<String>, val save: (Set<String>) -> Unit) : Sheet
    data class Edit(val connector: Connector) : Sheet
    object Enroll : Sheet
    object Check : Sheet
    object Update : Sheet
}

@Composable
fun SettingsScreen(version: Int, query: String, onQuery: (String) -> Unit, openFiles: () -> Unit) {
    val scope = rememberCoroutineScope()
    check(version >= 0) // reading it makes this screen redraw whenever a setting changes
    val context = LocalContext.current
    var sheet by remember { mutableStateOf<Sheet?>(null) }

    val photo = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri: Uri? ->
        if (uri != null) runCatching {
            context.filesDir.listFiles()?.filter { it.name.startsWith("background_") }?.forEach { it.delete() }
            val target = File(context.filesDir, "background_${System.currentTimeMillis()}")
            context.contentResolver.openInputStream(uri)!!.use { input -> target.outputStream().use { input.copyTo(it) } }
            Prefs.customBackground = target.path
        }.onFailure { Assistant.notice.value = it.message }
    }

    fun keyRow(label: String, slot: String) = Row_(gAi, L("$label API key", "$label API কী", "$label API की"), "token secret $label", setBadge(SecureStore.has(slot)), SecureStore.has(slot)) {
        sheet = Sheet.Inputs("$label API key", listOf(Triple("API key", "", true)),
            t("Encrypted with Android Keystore. Save empty to remove.", "Android Keystore দিয়ে এনক্রিপ্টেড। মুছতে খালি সেভ করুন।", "Android Keystore से एन्क्रिप्ट। हटाने के लिए खाली सेव करें।")) {
            val cleaned = it[0].trim().replace("\n", "").replace("\r", "")
            val err = runCatching {
                SecureStore.put(slot, cleaned)
                Prefs.clearCooldowns()
            }.exceptionOrNull()?.message
            if (err != null) t("Could not save key: $err", "কী সেভ করা যায়নি: $err", "की सेव नहीं हुई: $err") else null
        }
    }

    /** Runs [then] after PIN entry, creating a PIN first when none exists. */
    fun withPin(title: String, then: () -> Unit) { sheet = Sheet.Pin(title, then) }

    val rows = buildList {
        // Voice & Language
        add(Row_(gVoice, L("App & listening language", "অ্যাপ ও শোনার ভাষা", "ऐप और सुनने की भाषा"), "bengali hindi english bangla", Prefs.language.native) {
            sheet = Sheet.Choice(t("Language", "ভাষা", "भाषा"), Lang.entries.map { l -> l.native to { Prefs.language = l } })
        })
        add(Row_(gVoice, L("Voice gender", "ভয়েসের ধরন (পুরুষ/নারী)", "आवाज़ (पुरुष/महिला)"), "male female", if (Prefs.maleVoice) t("Male", "পুরুষ", "पुरुष") else t("Female", "নারী", "महिला")) {
            sheet = Sheet.Choice(t("Voice", "ভয়েস", "आवाज़"), listOf(
                t("Male", "পুরুষ", "पुरुष") to { Prefs.maleVoice = true; Lang.entries.forEach { Prefs.setSystemVoice(it, "") } },
                t("Female", "নারী", "महिला") to { Prefs.maleVoice = false; Lang.entries.forEach { Prefs.setSystemVoice(it, "") } }))
        })
        add(Row_(gVoice, L("Exact system voice", "নির্দিষ্ট সিস্টেম ভয়েস", "सटीक सिस्टम आवाज़"), "tts engine", Prefs.systemVoice(Prefs.language).ifEmpty { t("Automatic", "স্বয়ংক্রিয়", "स्वचालित") }) {
            val lang = Prefs.language
            sheet = Sheet.Choice(lang.native, listOf(t("Automatic", "স্বয়ংক্রিয়", "स्वचालित") to { Prefs.setSystemVoice(lang, "") }) +
                Assistant.speaker.voices(lang).map { v -> v.name to { Prefs.setSystemVoice(lang, v.name); Assistant.speakText(lang.pick("Hello, I am Mira.", "নমস্কার, আমি মিরা।", "नमस्ते, मैं मीरा हूँ।")) } })
        })
        add(Row_(gVoice, L("Speech output", "কথা বলে উত্তর", "बोलकर जवाब"), "mute speak", onOff(Prefs.speechOutput), checked = Prefs.speechOutput) {
            Prefs.speechOutput = !Prefs.speechOutput; if (!Prefs.speechOutput) Assistant.speaker.stop()
        })
        val speeds = listOf(t("Slow", "ধীর", "धीमा"), t("Normal", "স্বাভাবিক", "सामान्य"), t("Fast", "দ্রুত", "तेज़"))
        add(Row_(gVoice, L("Speech speed", "কথার গতি", "बोलने की गति"), "slow fast rate", speeds[Prefs.speechSpeed]) {
            sheet = Sheet.Choice(t("Speed", "গতি", "गति"), speeds.mapIndexed { i, s -> s to { Prefs.speechSpeed = i } })
        })
        add(Row_(gVoice, L("Wake word listening", "ওয়েক ওয়ার্ড শোনা", "वेक वर्ड सुनना"), "mira hotword", onOff(Prefs.wakeEnabled), checked = Prefs.wakeEnabled) {
            if (!Prefs.wakeEnabled && !PhoneControl.granted(context, Manifest.permission.RECORD_AUDIO)) Assistant.askPermission(Manifest.permission.RECORD_AUDIO)
            Prefs.wakeEnabled = !Prefs.wakeEnabled
            WakeService.sync(context)
        })
        add(Row_(gVoice, L("Wake name", "ডাকনাম", "बुलाने का नाम"), "custom mira", Prefs.wakeName) {
            sheet = Sheet.Inputs(t("Wake name", "ডাকনাম", "बुलाने का नाम"), listOf(Triple(t("Name", "নাম", "नाम"), Prefs.wakeName, false)),
                t("\"Mira\" always works too.", "\"Mira\" সবসময় কাজ করে।", "\"Mira\" हमेशा काम करता है।")) {
                Prefs.wakeName = it[0].trim().ifEmpty { "Mira" }; WakeService.sync(context); null
            }
        })
        add(Row_(gVoice, L("Prefer offline recognition", "অফলাইন রিকগনিশন অগ্রাধিকার", "ऑफ़लाइन पहचान को प्राथमिकता"), "pack", onOff(Prefs.preferOffline), checked = Prefs.preferOffline) { Prefs.preferOffline = !Prefs.preferOffline })
        add(Row_(gVoice, L("Offline speech packs", "অফলাইন স্পিচ প্যাক", "ऑफ़लाइन स्पीच पैक"), "download language") { SelfCheck.open(context, Settings.ACTION_VOICE_INPUT_SETTINGS) })

        // Conversation
        add(Row_(gTalk, L("Conversation mood", "কথোপকথনের মুড", "बातचीत का मूड"), "agent chat girlfriend companion", moodName(Prefs.mood)) {
            sheet = Sheet.Choice(t("Mood", "মুড", "मूड"), Mood.entries.map { m -> moodName(m) to { Prefs.mood = m } })
        })
        add(Row_(gTalk, L("Start a new conversation session", "নতুন কথোপকথন শুরু", "नई बातचीत शुरू करें"), "history reset") {
            com.example.mira.data.LocalStore.startFreshSession(); Assistant.clearFeed()
            Assistant.notice.value = t("New session ready.", "নতুন সেশন প্রস্তুত।", "नया सत्र तैयार।")
        })
        add(Row_(gTalk, L("Delete all chat history", "সব চ্যাট ইতিহাস মুছুন", "सारा चैट इतिहास हटाएँ"), "clear") {
            sheet = Sheet.Choice(t("Delete all history?", "সব ইতিহাস মুছবেন?", "सारा इतिहास हटाएँ?"), listOf(t("Delete", "মুছুন", "हटाएँ") to {
                com.example.mira.data.LocalStore.sessions().forEach { com.example.mira.data.LocalStore.delete("sessions", it.id) }
            }))
        })

        // Home screen
        add(Row_(gHome, L("Mira master switch", "মিরা মাস্টার সুইচ", "मीरा मास्टर स्विच"), "phone control", onOff(Prefs.masterOn), checked = Prefs.masterOn) { Prefs.masterOn = !Prefs.masterOn })
        add(Row_(gHome, L("Floating logo", "ভাসমান লোগো", "फ़्लोटिंग लोगो"), "bubble overlay", onOff(Prefs.floatingLogo), checked = Prefs.floatingLogo) {
            if (!BubbleService.show(context, !Prefs.floatingLogo)) SelfCheck.open(context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true)
        })
        add(Row_(gHome, L("Custom background photo", "কাস্টম ব্যাকগ্রাউন্ড ছবি", "कस्टम बैकग्राउंड फ़ोटो"), "wallpaper theme", if (Prefs.customBackground.isEmpty()) t("Default", "ডিফল্ট", "डिफ़ॉल्ट") else t("Custom", "কাস্টম", "कस्टम")) {
            photo.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
        })
        add(Row_(gHome, L("Reset background to default", "ব্যাকগ্রাউন্ড ডিফল্টে ফেরান", "बैकग्राउंड डिफ़ॉल्ट करें"), "wallpaper") {
            if (Prefs.customBackground.isNotEmpty()) File(Prefs.customBackground).delete()
            Prefs.customBackground = ""
        })
        add(Row_(gHome, L("Add briefing widget", "ব্রিফিং উইজেট যোগ", "ब्रीफिंग विजेट जोड़ें"), "home widget") {
            val manager = AppWidgetManager.getInstance(context)
            if (manager.isRequestPinAppWidgetSupported) manager.requestPinAppWidget(ComponentName(context, BriefingWidget::class.java), null, null)
            else Assistant.notice.value = t("Long-press the home screen and add the Mira widget.", "হোম স্ক্রিন চেপে ধরে মিরা উইজেট যোগ করুন।", "होम स्क्रीन दबाकर रखें और मीरा विजेट जोड़ें।")
        })
        add(Row_(gHome, L("Quick Settings tiles", "কুইক সেটিংস টাইল", "क्विक सेटिंग्स टाइल"), "mira voice mira scan") {
            if (Build.VERSION.SDK_INT >= 33) {
                fun request(cls: Class<*>, label: String) {
                    context.getSystemService(StatusBarManager::class.java).requestAddTileService(ComponentName(context, cls), label,
                        SystemIcon.createWithResource(context, R.drawable.ic_mira), context.mainExecutor) {}
                }
                sheet = Sheet.Choice(t("Add a tile", "টাইল যোগ করুন", "टाइल जोड़ें"), listOf(
                    "Mira voice" to { request(VoiceTile::class.java, "Mira voice") }, "Mira scan" to { request(ScanTile::class.java, "Mira scan") }))
            } else sheet = Sheet.Text(t("Quick Settings tiles", "কুইক সেটিংস টাইল", "क्विक सेटिंग्स टाइल"),
                t("Edit your Quick Settings panel and drag in 'Mira voice' and 'Mira scan'.", "কুইক সেটিংস এডিট করে 'Mira voice' ও 'Mira scan' টেনে আনুন।", "क्विक सेटिंग्स एडिट करके 'Mira voice' और 'Mira scan' जोड़ें।"))
        })

        // Security
        add(Row_(gSecurity, L("Self check", "সেলফ চেক", "सेल्फ़ चेक"), "diagnostic problem mic internet tts") { sheet = Sheet.Check })
        val access = SelfCheck.accessibilityEnabled(context)
        add(Row_(gSecurity, L("Accessibility service", "অ্যাক্সেসিবিলিটি সার্ভিস", "एक्सेसिबिलिटी सेवा"), "screen control", onOff(access), access) { SelfCheck.open(context, Settings.ACTION_ACCESSIBILITY_SETTINGS) })
        val notif = SelfCheck.notificationsEnabled(context)
        add(Row_(gSecurity, L("Notification access (messages)", "নোটিফিকেশন অ্যাক্সেস (মেসেজ)", "नोटिफ़िकेशन एक्सेस (मैसेज)"), "whatsapp messenger imo", onOff(notif), notif) { SelfCheck.open(context, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) })
        val wanted = buildList {
            add(Manifest.permission.RECORD_AUDIO); add(Manifest.permission.READ_CONTACTS); add(Manifest.permission.CALL_PHONE)
            add(Manifest.permission.ANSWER_PHONE_CALLS); add(Manifest.permission.READ_PHONE_STATE); add(PhoneControl.videoPermission)
            if (Build.VERSION.SDK_INT >= 33) add(Manifest.permission.POST_NOTIFICATIONS)
        }
        val granted = wanted.count { PhoneControl.granted(context, it) }
        add(Row_(gSecurity, L("App permissions (mic, contacts, calls, videos)", "অ্যাপ অনুমতি (মাইক, কন্টাক্ট, কল, ভিডিও)", "ऐप अनुमतियाँ (माइक, संपर्क, कॉल, वीडियो)"), "grant", "$granted/${wanted.size}", granted == wanted.size) {
            if (granted == wanted.size) SelfCheck.open(context, Settings.ACTION_APPLICATION_DETAILS_SETTINGS, true) else Assistant.askPermission(*wanted.toTypedArray())
        })
        val overlay = Settings.canDrawOverlays(context)
        add(Row_(gSecurity, L("Display over other apps", "অন্য অ্যাপের উপরে দেখানো", "दूसरे ऐप के ऊपर दिखाना"), "overlay logo", onOff(overlay), overlay) { SelfCheck.open(context, Settings.ACTION_MANAGE_OVERLAY_PERMISSION, true) })
        val dnd = PhoneControl.hasDndAccess(context)
        add(Row_(gSecurity, L("Do Not Disturb access", "ডু নট ডিস্টার্ব অ্যাক্সেস", "डू नॉट डिस्टर्ब एक्सेस"), "dnd", onOff(dnd), dnd) { SelfCheck.open(context, Settings.ACTION_NOTIFICATION_POLICY_ACCESS_SETTINGS) })
        add(Row_(gSecurity, L("Security PIN", "সিকিউরিটি পিন", "सुरक्षा पिन"), "password", setBadge(SecureStore.hasPin())) {
            val setNew = {
                sheet = Sheet.Inputs(t("New PIN (4–12 digits)", "নতুন পিন (৪–১২ সংখ্যা)", "नया पिन (4–12 अंक)"), listOf(Triple("PIN", "", true), Triple(t("Repeat PIN", "আবার পিন", "पिन दोहराएँ"), "", true))) {
                    if (!it[0].matches(Regex("\\d{4,12}"))) t("Use 4 to 12 digits", "৪ থেকে ১২ সংখ্যা দিন", "4 से 12 अंक दें")
                    else if (it[0] != it[1]) t("PINs don't match", "পিন মেলেনি", "पिन मेल नहीं खाते")
                    else { SecureStore.setPin(it[0]); Prefs.changes.value++; null }
                }
            }
            if (SecureStore.hasPin()) withPin(t("Enter current PIN", "বর্তমান পিন দিন", "मौजूदा पिन दें"), setNew) else setNew()
        })
        add(Row_(gSecurity, L("Enroll my voice", "আমার ভয়েস নথিভুক্ত করুন", "मेरी आवाज़ दर्ज करें"), "voiceprint record", setBadge(VoiceLock.enrolled())) {
            if (!PhoneControl.granted(context, Manifest.permission.RECORD_AUDIO)) Assistant.askPermission(Manifest.permission.RECORD_AUDIO)
            else withPin(t("PIN to enroll voice", "ভয়েস নথিভুক্ত করতে পিন", "आवाज़ दर्ज करने के लिए पिन")) { sheet = Sheet.Enroll }
        })
        add(Row_(gSecurity, L("Voice lock", "ভয়েস লক", "वॉइस लॉक"), "verify", onOff(Prefs.voiceLock), checked = Prefs.voiceLock) {
            if (!VoiceLock.enrolled()) Assistant.notice.value = t("Enroll your voice first.", "আগে ভয়েস নথিভুক্ত করুন।", "पहले आवाज़ दर्ज करें।")
            else withPin(t("PIN to change voice lock", "ভয়েস লক বদলাতে পিন", "वॉइस लॉक बदलने के लिए पिन")) { Prefs.voiceLock = !Prefs.voiceLock; VoiceLock.revoke() }
        })
        add(Row_(gSecurity, L("App lock", "অ্যাপ লক", "ऐप लॉक"), "fingerprint biometric", onOff(Prefs.appLock), checked = Prefs.appLock) {
            withPin(t("PIN to change app lock", "অ্যাপ লক বদলাতে পিন", "ऐप लॉक बदलने के लिए पिन")) {
                Prefs.appLock = !Prefs.appLock
                if (Prefs.appLock && !SelfCheck.accessibilityEnabled(context)) Assistant.notice.value = t("App lock also needs the Accessibility service.", "অ্যাপ লকের জন্য অ্যাক্সেসিবিলিটি সার্ভিসও লাগবে।", "ऐप लॉक के लिए एक्सेसिबिलिटी सेवा भी चाहिए।")
            }
        })
        add(Row_(gSecurity, L("Locked apps", "লক করা অ্যাপ", "लॉक किए ऐप"), "protect", "${Prefs.lockedApps.size}") {
            withPin(t("PIN to choose locked apps", "অ্যাপ বাছতে পিন", "ऐप चुनने के लिए पिन")) {
                sheet = Sheet.Apps(t("Locked apps", "লক করা অ্যাপ", "लॉक किए ऐप"), Prefs.lockedApps) { Prefs.lockedApps = it }
            }
        })
        add(Row_(gSecurity, L("Payment shield (extra apps)", "পেমেন্ট শিল্ড (অতিরিক্ত অ্যাপ)", "पेमेंट शील्ड (अतिरिक्त ऐप)"), "bank wallet crypto block", t("Always on", "সবসময় চালু", "हमेशा चालू"), true) {
            withPin(t("PIN to edit the shield", "শিল্ড বদলাতে পিন", "शील्ड बदलने के लिए पिन")) {
                sheet = Sheet.Apps(t("Also never read or tap these", "এগুলোও কখনো পড়বে/ছোঁবে না", "इन्हें भी कभी न पढ़ें/छुएँ"), Prefs.extraShieldApps) { Prefs.extraShieldApps = it }
            }
        })

        // Connectors & AI: the display-only future list comes before the working connectors.
        add(Row_(gAi, L("Future Connectors", "ভবিষ্যৎ কানেক্টর", "भविष्य के कनेक्टर"), "youtube facebook instagram tiktok gmail calendar github pixalera", t("Not available", "উপলব্ধ নয়", "उपलब्ध नहीं")) {
            sheet = Sheet.Text(t("Future Connectors (display only)", "ভবিষ্যৎ কানেক্টর (শুধু তালিকা)", "भविष्य के कनेक्टर (सिर्फ़ सूची)"),
                listOf("YouTube", "Facebook", "Instagram", "TikTok", "Gmail", "Google Calendar", "GitHub", "Pixalera").joinToString("\n") { "○ $it — " + t("Off", "বন্ধ", "बंद") } +
                    "\n\n" + t("These are placeholders and do not connect to anything. Direct uploading is not supported.", "এগুলো কিছুর সাথে সংযুক্ত হয় না। সরাসরি আপলোড নেই।", "ये किसी से नहीं जुड़ते। सीधा अपलोड उपलब्ध नहीं है।"))
        })
        add(keyRow("Gemini", SecureStore.GEMINI))
        add(Row_(gAi, L("Test Gemini key", "Gemini কী পরীক্ষা করুন", "Gemini की जाँचें"), "verify check ai studio key",
            if (SecureStore.has(SecureStore.GEMINI)) t("Tap to test", "টেস্ট করুন", "जाँचें") else t("Not set", "সেট নেই", "नहीं है"),
            SecureStore.has(SecureStore.GEMINI)) {
            if (!SecureStore.has(SecureStore.GEMINI)) {
                Assistant.notice.value = t("Save your Gemini API key first.", "আগে Gemini API কী সেভ করুন।", "पहले Gemini API की सेव करें।")
            } else {
                scope.launch {
                    Assistant.notice.value = t("Testing Gemini API key…", "Gemini API কী পরীক্ষা করা হচ্ছে…", "Gemini API की जाँच हो रही है…")
                    val err = Gemini.verifyKey()
                    Assistant.notice.value = if (err == null)
                        t("Gemini API key is saved and working!", "Gemini API কী সেভ আছে এবং কাজ করছে!", "Gemini API की सेव है और काम कर रही है!")
                    else
                        t("Gemini key error: $err", "Gemini কী সমস্যা: $err", "Gemini की समस्या: $err")
                }
            }
        })
        add(keyRow("Groq", SecureStore.GROQ))
        add(keyRow("OpenRouter", SecureStore.OPENROUTER))
        add(keyRow("NVIDIA", SecureStore.NVIDIA))
        add(Row_(gAi, L("Gemini text model", "Gemini টেক্সট মডেল", "Gemini टेक्स्ट मॉडल"), "model", Prefs.textModel) {
            sheet = Sheet.Inputs("Gemini model", listOf(Triple("Model ID", Prefs.textModel, false))) { Prefs.textModel = it[0].trim().ifEmpty { "gemini-3.5-flash-lite" }; null }
        })
        Connectors.all().forEach { c ->
            val cooling = Router.coolingDown(c.name)
            val badge = when { cooling -> t("Cooldown", "বিরতি", "विराम"); !c.enabled -> onOff(false); c.builtInSlot != null && c.key.isEmpty() -> t("No key", "কী নেই", "की नहीं"); else -> onOff(true) }
            add(Row_(gAi, L("Connector: ${c.name}", "কানেক্টর: ${c.name}", "कनेक्टर: ${c.name}"), "openai ${c.model}", badge, c.enabled && !cooling) { sheet = Sheet.Edit(c) })
        }
        add(Row_(gAi, L("Add custom connector", "কাস্টম কানেক্টর যোগ", "कस्टम कनेक्टर जोड़ें"), "openai compatible url") { sheet = Sheet.Edit(Connector("", "", "https://", "", "", true)) })
        add(Row_(gAi, L("Reset provider cooldowns", "প্রোভাইডার বিরতি রিসেট", "प्रोवाइडर विराम रीसेट"), "failover quota") { Prefs.clearCooldowns() })
        val metricool = SecureStore.has(SecureStore.METRICOOL_TOKEN)
        add(Row_(gAi, L("Metricool account", "Metricool অ্যাকাউন্ট", "Metricool खाता"), "scheduler token userId blogId", setBadge(metricool), metricool) {
            sheet = Sheet.Inputs("Metricool", listOf(Triple("API token", "", true),
                Triple("userId", SecureStore.get(SecureStore.METRICOOL_USER), false), Triple("blogId", SecureStore.get(SecureStore.METRICOOL_BLOG), false)),
                t("Leave the token empty to keep the saved one.", "আগের token রাখতে খালি রাখুন।", "पुराना token रखने के लिए खाली छोड़ें।")) {
                if (it[0].isNotBlank()) SecureStore.put(SecureStore.METRICOOL_TOKEN, it[0].trim())
                SecureStore.put(SecureStore.METRICOOL_USER, it[1].trim()); SecureStore.put(SecureStore.METRICOOL_BLOG, it[2].trim()); Prefs.changes.value++; null
            }
        })
        add(Row_(gAi, L("Supabase cloud", "Supabase ক্লাউড", "Supabase क्लाउड"), "project url publishable anon", setBadge(Supabase.configured()), Supabase.configured()) {
            sheet = Sheet.Inputs("Supabase", listOf(Triple("Project URL", Supabase.url(), false), Triple("Publishable (anon) key", "", true)),
                t("Never paste a service_role or secret key; it is rejected.", "service_role বা secret কী দেবেন না; বাতিল হবে।", "service_role या secret की न डालें; अस्वीकार होगी।")) {
                val key = it[1].trim().ifEmpty { SecureStore.get(SecureStore.SUPABASE_ANON) }
                if (key.isEmpty()) t("Enter the publishable key", "publishable key দিন", "publishable key दें")
                else runCatching { Supabase.configure(it[0].trim(), key) }.exceptionOrNull()?.message
            }
        })

        // Files
        add(Row_(gFiles, L("Open My Files", "আমার ফাইল খুলুন", "मेरी फ़ाइलें खोलें"), "pdf word excel documents", "${com.example.mira.data.LocalStore.docs().size}") { openFiles() })

        // Help
        add(Row_(gHelp, L("Commands Mira understands", "মিরা যেসব কমান্ড বোঝে", "मीरा के कमांड"), "what can you say") {
            sheet = Sheet.Text(t("Commands", "কমান্ড", "कमांड"), helpText())
        })
        add(Row_(gHelp, L("Not available in Mira", "মিরাতে যা নেই", "मीरा में क्या नहीं है"), "youtube upload translate favorites sherpa offline") {
            sheet = Sheet.Text(t("Unavailable features", "অনুপলব্ধ ফিচার", "अनुपलब्ध सुविधाएँ"), listOf(
                t("Direct upload to YouTube, Facebook, Instagram or TikTok", "YouTube, Facebook, Instagram, TikTok-এ সরাসরি আপলোড", "YouTube, Facebook, Instagram, TikTok पर सीधा अपलोड"),
                t("GitHub and Pixalera connectors", "GitHub ও Pixalera কানেক্টর", "GitHub और Pixalera कनेक्टर"),
                t("Phone control inside Gemini Live", "Gemini Live-এর ভেতরে ফোন নিয়ন্ত্রণ", "Gemini Live के अंदर फ़ोन कंट्रोल"),
                t("Translate and Favorites tabs", "ট্রান্সলেট ও ফেভারিট ট্যাব", "ट्रांसलेट और फ़ेवरेट टैब"),
                t("Offline sherpa-onnx speech recognition or voices", "অফলাইন sherpa-onnx STT/TTS", "ऑफ़लाइन sherpa-onnx STT/TTS")
            ).joinToString("\n") { "• $it" })
        })
        add(Row_(gHelp, L("Privacy & security", "গোপনীয়তা ও নিরাপত্তা", "निजता और सुरक्षा"), "keystore data") {
            sheet = Sheet.Text(t("Privacy", "গোপনীয়তা", "निजता"), t(
                "Keys are encrypted with Android Keystore. Notes, tasks, files and chat history stay on this phone. Questions and Live audio go to Gemini or your connectors. Voice lock is a convenience check, not bank-grade security.",
                "কী Android Keystore দিয়ে এনক্রিপ্টেড। নোট, কাজ, ফাইল ও ইতিহাস ফোনেই থাকে। প্রশ্ন ও লাইভ অডিও Gemini বা আপনার কানেক্টরে যায়। ভয়েস লক সুবিধার জন্য, ব্যাংক-মানের নিরাপত্তা নয়।",
                "की Android Keystore से एन्क्रिप्ट हैं। नोट, काम, फ़ाइलें और इतिहास फ़ोन पर रहते हैं। सवाल और लाइव ऑडियो Gemini या आपके कनेक्टर को जाते हैं। वॉइस लॉक सुविधा के लिए है, बैंक-स्तर की सुरक्षा नहीं।"))
        })
        add(Row_(gHelp, L("Check for updates", "আপডেট খুঁজুন", "अपडेट जाँचें"), "version apk github install", BuildConfig.VERSION_NAME) { sheet = Sheet.Update })
    }

    Column(Modifier.fillMaxSize().padding(horizontal = 14.dp)) {
        OutlinedTextField(query, onQuery, Modifier.fillMaxWidth().padding(vertical = 8.dp), singleLine = true,
            label = { Text(t("Search settings", "সেটিংস খুঁজুন", "सेटिंग्स खोजें")) },
            trailingIcon = { if (query.isNotEmpty()) TextButton({ onQuery("") }) { Text("✕") } })
        val visible = rows.filter { r -> query.isBlank() || r.title.matches(query.trim()) || r.group.matches(query.trim()) || r.keywords.contains(query.trim(), true) }
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), Arrangement.spacedBy(6.dp)) {
            if (visible.isEmpty()) Text(t("No setting matches.", "কোনো সেটিং মেলেনি।", "कोई सेटिंग नहीं मिली।"), Modifier.padding(16.dp))
            visible.groupBy { it.group }.forEach { (group, items) ->
                Text(group.text, Modifier.padding(top = 10.dp), style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary)
                items.forEach { row ->
                    Card(Modifier.fillMaxWidth().clickable(onClick = row.onClick)) {
                        Row(Modifier.padding(horizontal = 14.dp, vertical = 10.dp).heightIn(min = 34.dp), verticalAlignment = Alignment.CenterVertically) {
                            Text(row.title.text, Modifier.weight(1f))
                            if (row.badge.isNotEmpty()) Surface(shape = MaterialTheme.shapes.small,
                                color = when (row.good ?: row.checked) { true -> MaterialTheme.colorScheme.primaryContainer; false -> MaterialTheme.colorScheme.secondaryContainer; null -> MaterialTheme.colorScheme.surfaceVariant }) {
                                Text(row.badge, Modifier.widthIn(max = 130.dp).padding(horizontal = 8.dp, vertical = 3.dp), style = MaterialTheme.typography.labelMedium, maxLines = 1)
                            }
                            row.checked?.let { Switch(it, { row.onClick() }, Modifier.padding(start = 8.dp)) }
                        }
                    }
                }
            }
            Spacer(Modifier.height(16.dp))
        }
    }

    sheet?.let { current -> SettingsSheet(current, { sheet = it }) }
}
