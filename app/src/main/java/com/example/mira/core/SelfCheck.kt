package com.example.mira.core

import android.Manifest
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import android.speech.tts.TextToSpeech
import com.example.mira.ai.Connectors
import com.example.mira.ai.Gemini
import com.example.mira.ai.Http
import com.example.mira.ai.Router
import com.example.mira.phone.MiraAccessibilityService
import com.example.mira.phone.MiraNotificationService
import com.example.mira.phone.PhoneControl
import okhttp3.Request

data class Check(val title: String, val ok: Boolean, val detail: String, val fixLabel: String = "", val fix: (() -> Unit)? = null)

object SelfCheck {
    fun accessibilityEnabled(context: Context): Boolean {
        if (MiraAccessibilityService.instance != null) return true
        val enabled = Settings.Secure.getString(context.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES).orEmpty()
        val me = ComponentName(context, MiraAccessibilityService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun notificationsEnabled(context: Context): Boolean {
        val enabled = Settings.Secure.getString(context.contentResolver, "enabled_notification_listeners").orEmpty()
        val me = ComponentName(context, MiraNotificationService::class.java)
        return enabled.split(':').any { ComponentName.unflattenFromString(it) == me }
    }

    fun open(context: Context, action: String, withPackage: Boolean = false) {
        val intent = Intent(action)
        if (withPackage) intent.data = Uri.parse("package:${context.packageName}")
        if (!PhoneControl.start(context, intent)) Assistant.notice.value = t("Open this from system settings.", "সিস্টেম সেটিংস থেকে খুলুন।", "सिस्टम सेटिंग्स से खोलें।")
    }

    private suspend fun geminiKeyValid(): String? = Gemini.verifyKey()

    suspend fun run(context: Context, openKeys: () -> Unit): List<Check> {
        val lang = Prefs.language
        val out = ArrayList<Check>()
        val mic = PhoneControl.granted(context, Manifest.permission.RECORD_AUDIO)
        out.add(Check(t("Microphone", "মাইক্রোফোন", "माइक्रोफ़ोन"), mic, if (mic) "OK" else t("Permission not granted", "অনুমতি নেই", "अनुमति नहीं"),
            t("Allow", "অনুমতি দিন", "अनुमति दें")) { Assistant.askPermission(Manifest.permission.RECORD_AUDIO) })

        val access = accessibilityEnabled(context)
        out.add(Check("Accessibility", access, if (access) "OK" else t("Needed for screen control, lock and app lock. Enable 'Mira Agent'.", "স্ক্রিন নিয়ন্ত্রণ ও অ্যাপ লকের জন্য দরকার। 'Mira Agent' চালু করুন।", "स्क्रीन कंट्रोल और ऐप लॉक के लिए ज़रूरी। 'Mira Agent' चालू करें।"),
            t("Open settings", "সেটিংস খুলুন", "सेटिंग्स खोलें")) { open(context, Settings.ACTION_ACCESSIBILITY_SETTINGS) })

        val notif = notificationsEnabled(context)
        out.add(Check(t("Notification listener", "নোটিফিকেশন লিসেনার", "नोटिफ़िकेशन लिसनर"), notif, if (notif) "OK" else t("Needed to read and reply to messages", "মেসেজ পড়া ও উত্তরের জন্য দরকার", "मैसेज पढ़ने और जवाब के लिए ज़रूरी"),
            t("Open settings", "সেটিংস খুলুন", "सेटिंग्स खोलें")) { open(context, Settings.ACTION_NOTIFICATION_LISTENER_SETTINGS) })

        val online = Assistant.isOnline()
        out.add(Check(t("Internet", "ইন্টারনেট", "इंटरनेट"), online, if (online) "OK" else t("Offline: AI, Live and cloud won't work", "অফলাইন: এআই, লাইভ, ক্লাউড চলবে না", "ऑफ़लाइन: AI, लाइव, क्लाउड नहीं चलेंगे"),
            t("Network settings", "নেটওয়ার্ক সেটিংস", "नेटवर्क सेटिंग्स")) { open(context, Settings.ACTION_WIRELESS_SETTINGS) })

        val connectors = Connectors.all().count { it.enabled && it.key.isNotEmpty() }
        var keyOk = false
        var keyDetail: String
        if (Gemini.key().isEmpty()) keyDetail = t("No Gemini key. Connectors with keys: $connectors", "Gemini কী নেই। কী সহ কানেক্টর: $connectors", "Gemini की नहीं। की वाले कनेक्टर: $connectors")
        else if (!online) keyDetail = t("Cannot validate while offline", "অফলাইনে যাচাই করা যায় না", "ऑफ़लाइन में जाँच नहीं हो सकती")
        else {
            val error = geminiKeyValid()
            keyOk = error == null
            keyDetail = error ?: t("Gemini key valid. Connectors with keys: $connectors", "Gemini কী ঠিক আছে। কী সহ কানেক্টর: $connectors", "Gemini की सही है। की वाले कनेक्टर: $connectors")
            if (Router.coolingDown("Gemini")) keyDetail += " · cooldown"
        }
        out.add(Check(t("API keys", "API কী", "API की"), keyOk, keyDetail, t("Add keys", "কী দিন", "की जोड़ें"), openKeys))

        val speech = Assistant.listener.available()
        out.add(Check(t("Speech recognition service", "স্পিচ রিকগনিশন সার্ভিস", "स्पीच रिकग्निशन सेवा"), speech, if (speech) "OK" else t("Install or enable 'Speech Services by Google'", "'Speech Services by Google' ইনস্টল বা চালু করুন", "'Speech Services by Google' इंस्टॉल या चालू करें"),
            t("Voice input settings", "ভয়েস ইনপুট সেটিংস", "वॉइस इनपुट सेटिंग्स")) { open(context, Settings.ACTION_VOICE_INPUT_SETTINGS) })

        val tts = Assistant.speaker.ready
        out.add(Check(t("Text to speech engine", "টেক্সট-টু-স্পিচ ইঞ্জিন", "टेक्स्ट-टू-स्पीच इंजन"), tts, if (tts) "OK" else t("No working TTS engine", "কোনো TTS ইঞ্জিন চলছে না", "कोई TTS इंजन नहीं चल रहा"),
            t("TTS settings", "TTS সেটিংস", "TTS सेटिंग्स")) { open(context, "com.android.settings.TTS_SETTINGS") })

        val voice = Assistant.speaker.supports(lang)
        out.add(Check(t("${lang.native} voice", "${lang.native} ভয়েস", "${lang.native} आवाज़"), voice, if (voice) "OK" else t("Voice data for this language is missing", "এই ভাষার ভয়েস ডেটা নেই", "इस भाषा का वॉइस डेटा नहीं है"),
            t("Install voice", "ভয়েস ইনস্টল", "आवाज़ इंस्टॉल करें")) { open(context, TextToSpeech.Engine.ACTION_INSTALL_TTS_DATA) })
        return out
    }
}
