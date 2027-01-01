package com.example.mira.core

import android.Manifest
import android.app.KeyguardManager
import android.content.Context
import android.content.Intent
import android.media.AudioManager
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.os.Handler
import android.os.Looper
import com.example.mira.ai.*
import com.example.mira.data.Briefing
import com.example.mira.data.LocalStore
import com.example.mira.files.Library
import com.example.mira.phone.*
import com.example.mira.security.LockScreenActivity
import com.example.mira.security.VerifyActivity
import com.example.mira.security.VoiceLock
import com.example.mira.services.BubbleService
import com.example.mira.services.ScanActivity
import com.example.mira.speech.Listener
import com.example.mira.speech.Pulse
import com.example.mira.speech.VoskWake
import com.example.mira.speech.Speaker
import com.example.mira.ui.MainActivity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.MutableStateFlow
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId

data class Msg(val id: Long, val fromUser: Boolean, val text: String, val provider: String = "")
data class Pending(val id: Long, val prompt: String, val lang: Lang, val run: () -> Unit)
data class LiveState(val active: Boolean = false, val connected: Boolean = false, val user: String = "", val mira: String = "")
data class Nav(val tab: String, val query: String = "")
enum class Status { IDLE, LISTENING, THINKING, SPEAKING }

/**
 * Central coordinator. It is the only component that touches the microphone recognizer, so push-to-talk,
 * wake word, confirmations, voice verification and Gemini Live never compete for it.
 */
object Assistant {
    private lateinit var app: Context
    lateinit var listener: Listener
        private set
    lateinit var speaker: Speaker
        private set
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private val main = Handler(Looper.getMainLooper())

    val feed = MutableStateFlow<List<Msg>>(emptyList())
    val status = MutableStateFlow(Status.IDLE)
    val partial = MutableStateFlow("")
    val pending = MutableStateFlow<Pending?>(null)
    val nav = MutableStateFlow<Nav?>(null)
    val live = MutableStateFlow(LiveState())
    val notice = MutableStateFlow<String?>(null)
    /** Runtime permissions that the visible activity should request. */
    val permissions = MutableStateFlow<List<String>>(emptyList())

    private var lastReply: Pair<String, Lang>? = null
    private var draft = ""
    private var work: Job? = null
    private var liveSession: LiveSession? = null
    private var lastExecCmd = ""
    private var lastExecAt = 0L
    private var queued: (() -> Unit)? = null
    private var micHolds = 0
    private var ids = 0L
    var wakeActive = false
    var ringing = false

    fun init(context: Context) {
        app = context.applicationContext
        listener = Listener(app)
        speaker = Speaker(app)
    }

    // ---------- conversation feed and speech ----------

    private fun add(fromUser: Boolean, text: String, provider: String = "") {
        feed.value = (feed.value + Msg(++ids, fromUser, text, provider)).takeLast(100)
    }

    fun clearFeed() { feed.value = emptyList(); aiTurns.clear() }

    fun reply(text: String, lang: Lang, fromVoice: Boolean, provider: String = "", remember: Boolean = true) {
        add(false, text, provider)
        if (remember) lastReply = text to lang
        say(text, lang) { afterReply(fromVoice) }
    }

    private fun say(text: String, lang: Lang, done: () -> Unit) {
        if (!Prefs.speechOutput || live.value.active) { status.value = Status.IDLE; done(); return }
        pauseWake()
        status.value = Status.SPEAKING
        speaker.speak(text, lang) { status.value = Status.IDLE; done() }
    }

    private fun afterReply(fromVoice: Boolean) {
        val p = pending.value
        if (fromVoice && p != null) startListening(p.lang) else resumeWake()
    }

    fun speakText(text: String) = say(text, Lang.detect(text, Prefs.language)) { resumeWake() }

    // ---------- microphone ----------

    fun startListening(lang: Lang = Prefs.language) {
        if (live.value.active || micHolds > 0) return
        if (!PhoneControl.granted(app, Manifest.permission.RECORD_AUDIO)) { askPermission(Manifest.permission.RECORD_AUDIO); return }
        if (!listener.available()) {
            reply(lang.pick("No speech recognition service is installed. You can still type.",
                "ফোনে স্পিচ রিকগনিশন সার্ভিস নেই। আপনি টাইপ করতে পারেন।", "फ़ोन में स्पीच रिकग्निशन सेवा नहीं है। आप टाइप कर सकते हैं।"), lang, false)
            return
        }
        speaker.stop()
        pauseWake()
        status.value = Status.LISTENING
        partial.value = ""
        listener.listen(lang, { partial.value = it }, {
            status.value = Status.IDLE
            partial.value = ""
            handle(it, true)
        }, { code ->
            status.value = Status.IDLE
            partial.value = ""
            notice.value = recognizerError(code)
            resumeWake()
        })
    }

    private fun recognizerError(code: Int) = when (code) {
        1, 2 -> t("Speech network error. Install the offline speech pack or check internet.", "স্পিচ নেটওয়ার্ক সমস্যা। অফলাইন প্যাক ইনস্টল করুন বা ইন্টারনেট দেখুন।", "स्पीच नेटवर्क त्रुटि। ऑफ़लाइन पैक इंस्टॉल करें या इंटरनेट जाँचें।")
        6, 7 -> t("I didn't catch that.", "শুনতে পাইনি।", "सुनाई नहीं दिया।")
        9 -> t("Microphone permission is missing.", "মাইক্রোফোন অনুমতি নেই।", "माइक्रोफ़ोन अनुमति नहीं है।")
        12, 13 -> t("That speech language is not installed. Try again.", "এই ভাষার স্পিচ প্যাক নেই। আবার চেষ্টা করুন।", "इस भाषा का स्पीच पैक नहीं है। फिर कोशिश करें।")
        else -> t("Speech recognition failed ($code).", "স্পিচ রিকগনিশন ব্যর্থ ($code)।", "स्पीच रिकग्निशन विफल ($code)।")
    }

    /** Voice enrollment and verification record raw audio, so the recognizer must let go of the mic. */
    fun holdMic() { micHolds++; pauseWake(); listener.cancel(); speaker.stop(); status.value = Status.IDLE }
    fun releaseMic() { micHolds = (micHolds - 1).coerceAtLeast(0); resumeWake(800) }

    // ---------- wake word ----------

    private var wakeListening = false
    private val wakeRunnable = Runnable { wakeTick() }

    fun resumeWake(delay: Long = 400) {
        main.removeCallbacks(wakeRunnable)
        if (wakeActive) main.postDelayed(wakeRunnable, delay)
    }

    fun pauseWake() {
        main.removeCallbacks(wakeRunnable)
        VoskWake.stop()
        if (wakeListening) { wakeListening = false; listener.cancel() }
    }

    private fun wakeTick() {
        if (!wakeActive || !Prefs.wakeEnabled || live.value.active || micHolds > 0 || listener.active ||
            speaker.speaking) return
        // The wake loop stays active while thinking so that "cancel" can be heard.
        if (status.value == Status.LISTENING) return
        if (!PhoneControl.granted(app, Manifest.permission.RECORD_AUDIO)) return
        VoskWake.start(app, Prefs.wakeName, { msg ->
            notice.value = msg
            if (msg.contains("error", ignoreCase = true)) add(false, msg)
        }) {
            if (!live.value.active && micHolds == 0 && !speaker.speaking) {
                val lang = Prefs.language
                val greeting = lang.pick(
                    "Yes, I'm listening. What can I do for you?",
                    "জি, আমি শুনতে পাচ্ছি, বলুন কী করতে পারি?",
                    "जी, मैं सुन रही हूँ, बताइए क्या कर सकती हूँ?"
                )
                say(greeting, lang) { startListening(lang) }
            }
        }
    }

    private fun onWakeHeard(heard: String) {
        val rest = CommandParser.stripWake(heard, Prefs.wakeName)
        if (rest == null) {
            val action = CommandParser.parse(heard).action
            val answering = (pending.value != null && (action == Action.CONFIRM || action == Action.DENY)) ||
                (status.value == Status.THINKING && action == Action.CANCEL)
            if (answering || (ringing && (action == Action.ANSWER || action == Action.REJECT))) handle(heard, true) else resumeWake(200)
            return
        }
        if (isDeviceLocked()) {
            PhoneControl.start(app, Intent(app, LockScreenActivity::class.java).putExtra(LockScreenActivity.EXTRA_TEXT, rest))
            resumeWake(6000)
            return
        }
        if (rest.isEmpty()) {
            val lang = Prefs.language
            say(lang.pick("Yes?", "বলুন?", "जी?"), lang) { startListening(lang) }
        } else handle(rest, true)
    }

    fun isDeviceLocked() = app.getSystemService(KeyguardManager::class.java).isKeyguardLocked

    // ---------- command handling ----------

    fun isOnline(): Boolean {
        val cm = app.getSystemService(ConnectivityManager::class.java)
        val caps = cm.getNetworkCapabilities(cm.activeNetwork) ?: return false
        return caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)
    }

    private val unguarded = setOf(Action.REPEAT, Action.HELP, Action.CANCEL, Action.CONFIRM, Action.DENY, Action.REFUSED_TOGGLE, Action.QUESTION, Action.ASK_ALL, Action.ASK_CONNECTOR)
    private val phoneControl = setOf(Action.OPEN_APP, Action.FLASH_ON, Action.FLASH_OFF, Action.VOLUME_UP, Action.VOLUME_DOWN, Action.VOLUME_MUTE,
        Action.ALARM, Action.TIMER, Action.BACK, Action.HOME, Action.SCROLL_DOWN, Action.SCROLL_UP, Action.LOCK, Action.TAP, Action.TYPE,
        Action.READ_SCREEN, Action.CALL, Action.ANSWER, Action.REJECT, Action.READ_MESSAGES, Action.REPLY_MESSAGE, Action.DND_ON, Action.DND_OFF,
        Action.CALENDAR, Action.PLAY_VIDEO, Action.SHARE_VIDEO, Action.PASTE)
    private val lockedSafe = setOf(Action.FLASH_ON, Action.FLASH_OFF, Action.VOLUME_UP, Action.VOLUME_DOWN, Action.VOLUME_MUTE,
        Action.TIMER, Action.ALARM, Action.ANSWER, Action.REJECT)

    fun handle(input: String, fromVoice: Boolean) {
        val text = input.trim()
        if (text.isEmpty()) return
        val lang = Prefs.language
        val cleaned = CommandParser.stripWake(text, Prefs.wakeName)?.ifEmpty { null } ?: text
        val cmd = CommandParser.parse(cleaned, Connectors.all().filter { it.enabled }.map { it.name })
        add(true, text)

        pending.value?.let { p ->
            when (cmd.action) {
                Action.CONFIRM -> { resolve(true); return }
                Action.DENY, Action.CANCEL -> { resolve(false); return }
                else -> pending.value = null // Any other request abandons the unconfirmed action.
            }
        }

        if (cmd.action == Action.REPEAT && isDeviceLocked() && !VoiceLock.trusted()) {
            reply(lang.pick("Unlock your phone to hear that again.", "আবার শুনতে ফোন আনলক করুন।", "दोबारा सुनने के लिए फ़ोन अनलॉक करें।"), lang, false, remember = false)
            return
        }
        if (cmd.action in unguarded) { perform(cmd, lang, fromVoice); return }
        if (Prefs.voiceLock && VoiceLock.enrolled() && !VoiceLock.trusted()) {
            queued = { perform(cmd, lang, fromVoice) }
            add(false, lang.pick("Verify your voice to continue.", "চালিয়ে যেতে আপনার ভয়েস যাচাই করুন।", "जारी रखने के लिए अपनी आवाज़ सत्यापित करें।"))
            if (!PhoneControl.start(app, Intent(app, VerifyActivity::class.java))) queued = null
            return
        }
        if (isDeviceLocked() && !(Prefs.voiceLock && VoiceLock.trusted()) && cmd.action !in lockedSafe) {
            reply(lang.pick("Unlock your phone, or turn on voice lock to do that from the lock screen.",
                "ফোন আনলক করুন, অথবা লক স্ক্রিন থেকে করতে ভয়েস লক চালু করুন।", "फ़ोन अनलॉक करें, या लॉक स्क्रीन से करने के लिए वॉइस लॉक चालू करें।"), lang, false)
            return
        }
        perform(cmd, lang, fromVoice)
    }

    /** Phone APIs can throw on unusual devices; report that instead of crashing. */
    private fun perform(cmd: Command, lang: Lang, fromVoice: Boolean) {
        try {
            execute(cmd, lang, fromVoice)
        } catch (e: Exception) {
            status.value = Status.IDLE
            reply(lang.pick("That didn't work: ", "কাজটি হলো না: ", "यह काम नहीं हुआ: ") + e.message, lang, fromVoice)
        }
    }

    fun onVerified(ok: Boolean) {
        val action = queued
        queued = null
        if (ok) action?.invoke()
        else reply(t("Voice not verified. Nothing was done.", "ভয়েস মেলেনি। কিছু করা হয়নি।", "आवाज़ मेल नहीं खाई। कुछ नहीं किया गया।"), Prefs.language, false)
    }

    private fun confirm(prompt: String, lang: Lang, fromVoice: Boolean, run: () -> Unit) {
        val p = Pending(++ids, prompt, lang, run)
        pending.value = p
        main.postDelayed({ if (pending.value?.id == p.id) { pending.value = null; resumeWake() } }, 45_000)
        reply(prompt, lang, fromVoice, remember = false)
    }

    fun resolve(yes: Boolean) {
        val p = pending.value ?: return
        pending.value = null
        listener.cancel()
        speaker.stop()
        status.value = Status.IDLE
        if (yes) p.run() else reply(p.lang.pick("Cancelled.", "বাতিল করা হলো।", "रद्द कर दिया।"), p.lang, false, remember = false)
    }

    fun cancelAll() {
        work?.cancel(); work = null
        pending.value = null
        queued = null
        listener.cancel()
        wakeListening = false
        speaker.stop()
        stopLive()
        status.value = Status.IDLE
        partial.value = ""
        resumeWake(1000)
    }

    fun askPermission(vararg names: String) {
        permissions.value = names.toList()
        PhoneControl.start(app, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    private fun show(tab: String, query: String = "") {
        nav.value = Nav(tab, query)
        PhoneControl.start(app, Intent(app, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP))
    }

    private fun thinking(lang: Lang, fromVoice: Boolean, block: suspend () -> Unit) {
        work?.cancel()
        status.value = Status.THINKING
        resumeWake(800)
        work = scope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                val offline = if (!isOnline()) lang.pick("You are offline. ", "আপনি অফলাইনে আছেন। ", "आप ऑफ़लाइन हैं। ") else ""
                reply(offline + lang.pick("Sorry, that failed: ", "দুঃখিত, ব্যর্থ হয়েছে: ", "माफ़ कीजिए, विफल रहा: ") + e.message, lang, fromVoice)
            }
        }
    }

    /**
     * Only earlier AI exchanges are kept as context. Messages, screen text, notes and file answers shown in the
     * feed must never be sent to an AI provider.
     */
    private val aiTurns = ArrayDeque<String>()

    fun contextPrompt(question: String): String =
        if (Prefs.mood == Mood.AGENT || aiTurns.isEmpty()) question
        else "Recent conversation:\n${aiTurns.joinToString("\n")}\n\nUser: $question"

    fun remember(question: String, answer: String) {
        aiTurns.addLast("User: ${question.take(300)}\nMira: ${answer.take(300)}")
        while (aiTurns.size > 3) aiTurns.removeFirst()
    }

    private fun help(lang: Lang) = lang.pick(
        "You can say: open an app; flashlight on or off; volume up or down; set an alarm or timer; go back, home, scroll, lock screen; tap a name; type text; read screen; call a contact; answer or reject; read messages; reply to someone saying something; do not disturb on or off; add an event; play or share a video; scan; search my files; add card question = answer, next card, show answer; add a task, my tasks, complete task; add a note, read notes; spent 50 on tea, today's expenses; good morning; write description for a topic; ask all; a connector name followed by do and a task; speech on or off; show or hide logo; search settings; repeat; cancel.",
        "আপনি বলতে পারেন: অ্যাপ খোলো; টর্চ জ্বালাও বা বন্ধ করো; ভলিউম বাড়াও বা কমাও; অ্যালার্ম বা টাইমার দাও; ব্যাক, হোম, স্ক্রল করো, স্ক্রিন লক করো; কিছু ট্যাপ করো; টাইপ করো; স্ক্রিন পড়ো; কাউকে কল করো; কল ধরো বা কাটো; মেসেজ পড়ো; কাউকে উত্তর দাও; ডু নট ডিস্টার্ব চালু করো; ইভেন্ট যোগ করো; ভিডিও চালাও বা শেয়ার করো; স্ক্যান করো; ফাইলে খোঁজো; কার্ড যোগ করো প্রশ্ন = উত্তর, পরের কার্ড, উত্তর দেখাও; কাজ যোগ করো, আমার কাজ; নোট করো, নোট পড়ো; ৫০ টাকা খরচ চা, আজকের খরচ; সুপ্রভাত; সবাইকে জিজ্ঞেস করো; সেটিংসে খোঁজো; আবার বলো; বাতিল।",
        "आप कह सकते हैं: ऐप खोलो; टॉर्च जलाओ या बंद करो; वॉल्यूम बढ़ाओ या घटाओ; अलार्म या टाइमर लगाओ; पीछे, होम, स्क्रॉल करो, स्क्रीन लॉक करो; किसी पर टैप करो; टाइप करो; स्क्रीन पढ़ो; किसी को कॉल करो; कॉल उठाओ या काटो; मैसेज पढ़ो; किसी को जवाब दो; डू नॉट डिस्टर्ब चालू करो; इवेंट जोड़ो; वीडियो चलाओ या शेयर करो; स्कैन करो; फ़ाइल में खोजो; कार्ड सवाल = जवाब, अगला कार्ड, जवाब दिखाओ; काम जोड़ो, मेरे काम; नोट करो, नोट पढ़ो; खर्च 50 चाय, आज का खर्च; सुप्रभात; सबसे पूछो; सेटिंग्स में खोजो; फिर से बोलो; रद्द करो।"
    )

    private fun execute(cmd: Command, lang: Lang, fromVoice: Boolean) {
        fun say(en: String, bn: String, hi: String) = reply(lang.pick(en, bn, hi), lang, fromVoice)
        fun done() = say("Done.", "হয়ে গেছে।", "हो गया।")
        fun failed() = say("I couldn't do that on this phone.", "এই ফোনে কাজটি করা গেল না।", "इस फ़ोन पर यह काम नहीं हो सका।")
        fun report(ok: Boolean) = if (ok) done() else failed()

        if (cmd.action in phoneControl && !Prefs.masterOn) {
            say("Mira is turned off, so phone control is disabled. Turn it on in Settings.",
                "মিরা বন্ধ আছে, তাই ফোন নিয়ন্ত্রণ বন্ধ। সেটিংস থেকে চালু করুন।", "मीरा बंद है, इसलिए फ़ोन कंट्रोल बंद है। सेटिंग्स से चालू करें।")
            return
        }

        val accessibility = MiraAccessibilityService.instance
        fun withAccessibility(block: (MiraAccessibilityService) -> Unit) {
            if (accessibility != null) block(accessibility)
            else say("Turn on the Mira Accessibility service first (Settings › Security & Permissions).",
                "আগে মিরা অ্যাক্সেসিবিলিটি সার্ভিস চালু করুন (সেটিংস › নিরাপত্তা ও অনুমতি)।", "पहले मीरा एक्सेसिबिलिटी सेवा चालू करें (सेटिंग्स › सुरक्षा और अनुमति)।")
        }
        fun ui(result: UiResult) = when (result) {
            UiResult.OK -> done()
            UiResult.BLOCKED -> say("Payment shield: I never read or touch banking, wallet, payment or crypto apps, or password fields.",
                "পেমেন্ট শিল্ড: আমি ব্যাংক, ওয়ালেট, পেমেন্ট, ক্রিপ্টো অ্যাপ বা পাসওয়ার্ড ঘর পড়ি বা ছুঁই না।",
                "पेमेंट शील्ड: मैं बैंक, वॉलेट, पेमेंट, क्रिप्टो ऐप या पासवर्ड फ़ील्ड को न पढ़ती हूँ न छूती हूँ।")
            UiResult.PUBLISH -> say("Publishing is always yours. Please tap that button yourself.",
                "পাবলিশ সবসময় আপনি করবেন। বোতামটি নিজে চাপুন।", "पब्लिश हमेशा आप करेंगे। वह बटन खुद दबाएँ।")
            UiResult.PROTECTED -> say("For your safety I don't operate accessibility or Mira system settings. Please do it by hand.",
                "নিরাপত্তার জন্য আমি অ্যাক্সেসিবিলিটি বা মিরার সিস্টেম সেটিংস চালাই না। হাতে করুন।",
                "सुरक्षा के लिए मैं एक्सेसिबिलिटी या मीरा की सिस्टम सेटिंग नहीं चलाती। हाथ से करें।")
            UiResult.NOT_FOUND -> say("I couldn't find that on the screen.", "স্ক্রিনে খুঁজে পাইনি।", "स्क्रीन पर नहीं मिला।")
        }
        fun global(action: Int) = withAccessibility { report(it.performGlobalAction(action)) }
        fun needs(vararg names: String): Boolean {
            val missing = names.filter { !PhoneControl.granted(app, it) }
            if (missing.isEmpty()) return false
            say("Please allow the permission, then say it again.", "অনুমতি দিন, তারপর আবার বলুন।", "अनुमति दें, फिर दोबारा कहें।")
            askPermission(*missing.toTypedArray())
            return true
        }

        when (cmd.action) {
            Action.REPEAT -> lastReply?.let { (text, l) -> reply(text, l, fromVoice) }
                ?: say("There is nothing to repeat yet.", "এখনও বলার মতো কিছু নেই।", "अभी दोहराने को कुछ नहीं है।")
            Action.HELP -> reply(help(lang), lang, fromVoice)
            Action.CANCEL -> { cancelAll(); add(false, lang.pick("Cancelled.", "বাতিল করা হলো।", "रद्द कर दिया।")); status.value = Status.IDLE }
            Action.CONFIRM, Action.DENY -> say("There is nothing waiting for confirmation.", "নিশ্চিত করার মতো কিছু নেই।", "पुष्टि के लिए कुछ नहीं है।")
            Action.REFUSED_TOGGLE -> say("Accessibility and voice lock can't be changed by voice, for your safety. Use Settings.",
                "নিরাপত্তার জন্য অ্যাক্সেসিবিলিটি ও ভয়েস লক কণ্ঠে বদলানো যায় না। সেটিংস ব্যবহার করুন।",
                "सुरक्षा के लिए एक्सेसिबिलिटी और वॉइस लॉक आवाज़ से नहीं बदले जा सकते। सेटिंग्स का उपयोग करें।")
            Action.SPEECH_OFF -> { Prefs.speechOutput = false; say("Speech output is off.", "ভয়েস আউটপুট বন্ধ।", "आवाज़ आउटपुट बंद है।") }
            Action.SPEECH_ON -> { Prefs.speechOutput = true; say("Speech output is on.", "ভয়েস আউটপুট চালু।", "आवाज़ आउटपुट चालू है।") }
            Action.BUBBLE_SHOW -> if (BubbleService.show(app, true)) done() else {
                say("Allow 'display over other apps' first.", "আগে 'অন্য অ্যাপের উপরে দেখানো' অনুমতি দিন।", "पहले 'दूसरे ऐप के ऊपर दिखाने' की अनुमति दें।")
                show("settings", "logo")
            }
            Action.BUBBLE_HIDE -> { BubbleService.show(app, false); done() }
            Action.SEARCH_SETTINGS -> { show("settings", cmd.arg); say("Showing settings for ${cmd.arg}.", "${cmd.arg} এর সেটিংস দেখাচ্ছি।", "${cmd.arg} की सेटिंग दिखा रही हूँ।") }
            Action.OPEN_APP -> {
                val opened = PhoneControl.openApp(app, cmd.arg)
                if (opened != null) say("Opening $opened.", "$opened খুলছি।", "$opened खोल रही हूँ।")
                else say("I couldn't find an app called ${cmd.arg}.", "${cmd.arg} নামে কোনো অ্যাপ পাইনি।", "${cmd.arg} नाम का ऐप नहीं मिला।")
            }
            Action.FLASH_ON -> report(PhoneControl.torch(app, true))
            Action.FLASH_OFF -> report(PhoneControl.torch(app, false))
            Action.VOLUME_UP -> report(PhoneControl.volume(app, AudioManager.ADJUST_RAISE))
            Action.VOLUME_DOWN -> report(PhoneControl.volume(app, AudioManager.ADJUST_LOWER))
            Action.VOLUME_MUTE -> report(PhoneControl.volume(app, AudioManager.ADJUST_MUTE))
            Action.ALARM -> {
                val time = CommandParser.parseClock(cmd.arg)
                if (time == null) say("Tell me a time, like 7:30 am.", "সময় বলুন, যেমন সকাল ৭:৩০।", "समय बताइए, जैसे सुबह 7:30।")
                else report(PhoneControl.alarm(app, time.first, time.second))
            }
            Action.TIMER -> {
                val seconds = CommandParser.parseDuration(cmd.arg)
                if (seconds == null) say("Tell me how long, like 5 minutes.", "কতক্ষণ বলুন, যেমন ৫ মিনিট।", "कितनी देर, जैसे 5 मिनट।")
                else report(PhoneControl.timer(app, seconds))
            }
            Action.BACK -> global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_BACK)
            Action.HOME -> global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_HOME)
            Action.LOCK -> global(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_LOCK_SCREEN)
            Action.SCROLL_DOWN -> { val now = System.currentTimeMillis(); if (lastExecCmd == "SCROLL_DOWN" && now - lastExecAt < 1200L) return; lastExecCmd = "SCROLL_DOWN"; lastExecAt = now; withAccessibility { ui(it.scroll(true)) } }
            Action.SCROLL_UP -> { val now = System.currentTimeMillis(); if (lastExecCmd == "SCROLL_UP" && now - lastExecAt < 1200L) return; lastExecCmd = "SCROLL_UP"; lastExecAt = now; withAccessibility { ui(it.scroll(false)) } }
            Action.TAP -> withAccessibility { service ->
                if (cmd.arg == "__WHO_CALLING__") {
                    val now = System.currentTimeMillis()
                    val callKeys = listOf("call", "ringing", "incoming", "কল", "कॉल")
                    val hit = Messages.recent().asReversed().firstOrNull { m ->
                        now - m.time < 120_000L && callKeys.any { m.text.lowercase().contains(it) || m.sender.lowercase().contains(it) }
                    }
                    if (hit != null) {
                        say("${hit.sender} is calling on ${hit.app}.",
                            "${hit.app}-এ ${hit.sender} কল করছে।",
                            "${hit.app} पर ${hit.sender} कॉल कर रहा है।")
                    } else {
                        val (res, txt) = service.readScreen()
                        if (res == UiResult.OK && txt.isNotBlank()) reply(txt.take(220), lang, fromVoice)
                        else say("I couldn't see an incoming caller right now.",
                            "এই মুহূর্তে কারো ইনকামিং কল দেখতে পাচ্ছি না।",
                            "इस समय कोई इनकमिंग कॉल नहीं दिख रही है।")
                    }
                    return@withAccessibility
                }
                
                if (cmd.arg == "__NOTIF__") { report(service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_NOTIFICATIONS)); return@withAccessibility }
                if (cmd.arg == "__QS__") { report(service.performGlobalAction(android.accessibilityservice.AccessibilityService.GLOBAL_ACTION_QUICK_SETTINGS)); return@withAccessibility }
                if (cmd.arg.startsWith("__PANEL__:")) { report(PhoneControl.openSystemPanel(app, cmd.arg.removePrefix("__PANEL__:"))); return@withAccessibility }
                if (cmd.arg.startsWith("__XY__:")) {
                    val parts = cmd.arg.removePrefix("__XY__:").split(",")
                    val px = parts.getOrNull(0)?.toFloatOrNull()
                    val py = parts.getOrNull(1)?.toFloatOrNull()
                    if (px != null && py != null) { ui(service.tapPercent(px, py)); return@withAccessibility }
                }
                if (cmd.arg.startsWith("__SWIPE__:")) {
                    val parts = cmd.arg.removePrefix("__SWIPE__:").split(",")
                    val nums = parts.mapNotNull { it.toFloatOrNull() }
                    if (nums.size == 4) { ui(service.swipePercent(nums[0], nums[1], nums[2], nums[3])); return@withAccessibility }
                }
                val label = service.labelOfMatch(cmd.arg) ?: cmd.arg
                if (PaymentShield.isRisky(label) || PaymentShield.isRisky(cmd.arg))
                    confirm(lang.pick("Tap \"$label\"? Say yes or no.", "\"$label\" ট্যাপ করব? হ্যাঁ বা না বলুন।", "\"$label\" पर टैप करूँ? हाँ या नहीं कहें।"), lang, fromVoice) {
                        ui(service.tap(cmd.arg))
                    }
                else ui(service.tap(cmd.arg))
            }
            Action.TYPE -> withAccessibility {
                when {
                    cmd.arg == "__ENTER__" -> ui(it.submitSearch())
                    cmd.arg.startsWith("__SUBMIT__:") -> {
                        val q = cmd.arg.removePrefix("__SUBMIT__:")
                        if (it.foregroundPackage().contains("youtube", true)) report(PhoneControl.youtubeSearch(app, q))
                        else ui(it.type(q, submit = true))
                    }
                    else -> ui(it.type(cmd.arg))
                }
            }
            Action.READ_SCREEN -> withAccessibility {
                val (result, text) = it.readScreen()
                if (result == UiResult.OK) reply(text, Lang.detect(text, lang), fromVoice) else ui(result)
            }
            Action.CALL -> {
                if (cmd.arg.startsWith("__WA__:") || cmd.arg.startsWith("__WAVID__:")) {
                    if (needs(Manifest.permission.READ_CONTACTS)) return
                    val isVideo = cmd.arg.startsWith("__WAVID__:")
                    val who = cmd.arg.removePrefix("__WAVID__:").removePrefix("__WA__:")
                    val label = if (isVideo) "WhatsApp video call" else "WhatsApp call"
                    if (live.value.active) {
                        val (ok, name) = PhoneControl.whatsappCall(app, who, isVideo)
                        if (Prefs.masterOn && ok) say("Calling ${name ?: who} on WhatsApp.", "WhatsApp-এ ${name ?: who}-কে কল করছি।", "WhatsApp पर ${name ?: who} को कॉल कर रही हूँ।")
                        else say("Could not start WhatsApp call for ${name ?: who}.", "${name ?: who}-কে WhatsApp কল করা যায়নি।", "${name ?: who} को WhatsApp कॉल नहीं हो पाई।")
                    } else confirm(lang.pick("$label $who? Say yes or no.",
                        "WhatsApp-এ $who কে ${if (isVideo) "ভিডিও " else ""}কল করব? হ্যাঁ বা না বলুন।",
                        "WhatsApp पर $who को ${if (isVideo) "वीडियो " else ""}कॉल करूँ? हाँ या नहीं कहें।"), lang, fromVoice) {
                        val (ok, name) = PhoneControl.whatsappCall(app, who, isVideo)
                        if (!Prefs.masterOn || !ok) say("Could not start WhatsApp call for ${name ?: who}.", "${name ?: who}-কে WhatsApp কল করা যায়নি।", "${name ?: who} को WhatsApp कॉल नहीं हो पाई।")
                    }
                    return
                }
                if (needs(Manifest.permission.CALL_PHONE, Manifest.permission.READ_CONTACTS)) return
                val contact = PhoneControl.findContact(app, cmd.arg)
                if (contact == null) say("No contact called ${cmd.arg}.", "${cmd.arg} নামে কোনো কন্টাক্ট নেই।", "${cmd.arg} नाम का संपर्क नहीं है।")
                else if (live.value.active) {
                    if (Prefs.masterOn && PhoneControl.call(app, contact.number))
                        say("Calling ${contact.name}.", "${contact.name}-কে কল করছি।", "${contact.name} को कॉल कर रही हूँ।")
                    else failed()
                } else confirm(lang.pick("Call ${contact.name} at ${contact.number}? Say yes or no.", "${contact.name} (${contact.number}) কে কল করব? হ্যাঁ বা না বলুন।",
                    "${contact.name} (${contact.number}) को कॉल करूँ? हाँ या नहीं कहें।"), lang, fromVoice) { if (Prefs.masterOn && !PhoneControl.call(app, contact.number)) failed() }
            }
            Action.ANSWER -> {
                val svc = MiraAccessibilityService.instance
                val fg = svc?.foregroundPackage().orEmpty().lowercase()
                val isVoip = listOf("whatsapp", "orca", "messenger", "imo", "telegram", "instagram").any { fg.contains(it) }
                if (isVoip && svc != null && svc.answerVoipCall() == UiResult.OK) { done(); return }
                if (!needs(Manifest.permission.ANSWER_PHONE_CALLS)) {
                    if (PhoneControl.answerCall(app)) done()
                    else if (svc != null && svc.answerVoipCall() == UiResult.OK) done()
                    else failed()
                }
            }
            Action.REJECT -> {
                val svc = MiraAccessibilityService.instance
                val fg = svc?.foregroundPackage().orEmpty().lowercase()
                val isVoip = listOf("whatsapp", "orca", "messenger", "imo", "telegram", "instagram").any { fg.contains(it) }
                if (isVoip && svc != null && svc.endVoipCall() == UiResult.OK) { done(); return }
                if (!needs(Manifest.permission.ANSWER_PHONE_CALLS)) {
                    if (PhoneControl.rejectCall(app)) done()
                    else if (svc != null && svc.endVoipCall() == UiResult.OK) done()
                    else failed()
                }
            }
            Action.READ_MESSAGES -> {
                val list = Messages.recent().takeLast(5)
                if (list.isEmpty()) say("No new messages. Notification access must be on to see them.", "নতুন মেসেজ নেই। দেখতে নোটিফিকেশন অ্যাক্সেস চালু থাকতে হবে।", "कोई नया मैसेज नहीं। देखने के लिए नोटिफ़िकेशन एक्सेस चालू होना चाहिए।")
                else {
                    val text = list.joinToString("\n") { "${it.app}, ${it.sender}: ${it.text}" }
                    reply(text, Lang.detect(list.last().text, lang), fromVoice)
                }
            }
            Action.REPLY_MESSAGE -> {
                val target = Messages.target(cmd.arg)
                if (target == null) say("I found no message I can reply to.", "উত্তর দেওয়ার মতো কোনো মেসেজ পাইনি।", "जवाब देने लायक कोई मैसेज नहीं मिला।")
                else confirm(lang.pick("Send \"${cmd.arg2}\" to ${target.sender} on ${target.app}? Say yes or no.",
                    "${target.app}-এ ${target.sender} কে \"${cmd.arg2}\" পাঠাব? হ্যাঁ বা না বলুন।",
                    "${target.app} पर ${target.sender} को \"${cmd.arg2}\" भेजूँ? हाँ या नहीं कहें।"), lang, fromVoice) {
                    report(Prefs.masterOn && Messages.send(app, target, cmd.arg2))
                }
            }
            Action.DND_ON, Action.DND_OFF -> if (PhoneControl.dnd(app, cmd.action == Action.DND_ON)) done()
                else say("Allow Do Not Disturb access for Mira, then say it again.", "মিরাকে ডু নট ডিস্টার্ব অনুমতি দিন, তারপর আবার বলুন।", "मीरा को डू नॉट डिस्टर्ब अनुमति दें, फिर दोबारा कहें।")
            Action.CALENDAR -> {
                val time = CommandParser.parseClock(cmd.arg)
                val tomorrow = listOf("tomorrow", "আগামীকাল", "কাল", "कल").any { cmd.arg.contains(nfc(it), true) }
                val begin = time?.let {
                    LocalDate.now().plusDays(if (tomorrow) 1 else 0).atTime(LocalTime.of(it.first, it.second))
                        .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                }
                if (PhoneControl.calendarDraft(app, cmd.arg, begin))
                    say("Draft ready. Review it and tap save yourself.", "খসড়া তৈরি। দেখে নিজে সেভ করুন।", "ड्राफ़्ट तैयार है। देखकर खुद सेव करें।") else failed()
            }
            Action.PLAY_VIDEO, Action.SHARE_VIDEO -> {
                val svc = MiraAccessibilityService.instance
                if (cmd.action == Action.PLAY_VIDEO && svc != null && !cmd.arg.contains("mx", true)) {
                    val res = if (cmd.arg == "__FIRST__") svc.playFirstOnScreen() else svc.tap(cmd.arg)
                    if (res == UiResult.OK) { done(); return }
                    if (cmd.arg == "__FIRST__") { ui(res); return }
                }
                if (needs(PhoneControl.videoPermission)) return
                val video = PhoneControl.findVideo(app, cmd.arg)
                when {
                    video == null -> {
                        val audio = if (PhoneControl.granted(app, PhoneControl.audioPermission)) PhoneControl.findAudio(app, cmd.arg) else null
                        if (audio != null && PhoneControl.playAudioInMx(app, audio.second, audio.first))
                            say("Playing ${audio.first}.", "${audio.first} চালাচ্ছি।", "${audio.first} चला रही हूँ।")
                        else if (!PhoneControl.granted(app, PhoneControl.audioPermission)) { askPermission(PhoneControl.audioPermission); say("Allow audio access, then try again.", "অডিও ফাইল অনুমতি দিন, তারপর আবার বলুন।", "ऑडियो अनुमति दें, फिर दोबारा कहें।") }
                        else say("No video or music named ${cmd.arg}.", "${cmd.arg} নামে কোনো ভিডিও বা মিউজিক নেই।", "${cmd.arg} नाम का कोई वीडियो या गाना नहीं है।")
                    }
                    cmd.action == Action.SHARE_VIDEO -> report(PhoneControl.share(app, video.second, "video/*"))
                    PhoneControl.playInMx(app, video.second, video.first) -> say("Playing ${video.first}.", "${video.first} চালাচ্ছি।", "${video.first} चला रही हूँ।")
                    else -> say("MX Player is not installed.", "MX Player ইনস্টল করা নেই।", "MX Player इंस्टॉल नहीं है।")
                }
            }
            Action.SCAN -> report(PhoneControl.start(app, Intent(app, ScanActivity::class.java)))
            Action.PASTE -> withAccessibility {
                if (draft.isEmpty()) say("There is no approved text to paste.", "পেস্ট করার মতো অনুমোদিত লেখা নেই।", "पेस्ट करने के लिए कोई स्वीकृत टेक्स्ट नहीं है।") else ui(it.type(draft))
            }
            Action.ASK_FILES -> thinking(lang, fromVoice) {
                val hits = withContext(Dispatchers.IO) { Library.answer(cmd.arg) }
                if (hits.isEmpty()) say("I found nothing about that in your files.", "আপনার ফাইলে এ বিষয়ে কিছু পাইনি।", "आपकी फ़ाइलों में इसके बारे में कुछ नहीं मिला।")
                else reply(hits.joinToString("\n\n") { "${it.first}: ${it.second}" }, lang, fromVoice, "My Files (offline)")
            }
            Action.CARD_ADD -> { LocalStore.addCard(cmd.arg, cmd.arg2); say("Flashcard added.", "ফ্ল্যাশকার্ড যোগ হয়েছে।", "फ़्लैशकार्ड जुड़ गया।") }
            Action.CARD_NEXT -> LocalStore.nextCard()?.let { reply(it.question, Lang.detect(it.question, lang), fromVoice) }
                ?: say("No flashcards yet.", "এখনও কোনো ফ্ল্যাশকার্ড নেই।", "अभी कोई फ़्लैशकार्ड नहीं है।")
            Action.CARD_REVEAL -> LocalStore.currentCard()?.let { reply(it.answer, Lang.detect(it.answer, lang), fromVoice) }
                ?: say("Ask for the next card first.", "আগে পরের কার্ড বলুন।", "पहले अगला कार्ड कहें।")
            Action.TODO_ADD -> { LocalStore.addTodo(cmd.arg); say("Added: ${cmd.arg}", "যোগ হয়েছে: ${cmd.arg}", "जोड़ दिया: ${cmd.arg}") }
            Action.TODO_READ -> {
                val open = LocalStore.todos().filter { !it.done }
                if (open.isEmpty()) say("No open tasks.", "কোনো বাকি কাজ নেই।", "कोई बाकी काम नहीं।")
                else reply(open.mapIndexed { i, todo -> "${i + 1}. ${todo.text}" }.joinToString("\n"), lang, fromVoice)
            }
            Action.TODO_DONE -> LocalStore.completeTodo(cmd.arg)?.let { say("Completed: ${it.text}", "সম্পন্ন: ${it.text}", "पूरा हुआ: ${it.text}") }
                ?: say("I couldn't find that task.", "কাজটি পাইনি।", "वह काम नहीं मिला।")
            Action.NOTE_ADD -> { LocalStore.addNote(cmd.arg); say("Note saved.", "নোট সেভ হয়েছে।", "नोट सेव हो गया।") }
            Action.NOTE_READ -> {
                val notes = LocalStore.notes().takeLast(5).reversed()
                if (notes.isEmpty()) say("No notes yet.", "কোনো নোট নেই।", "कोई नोट नहीं है।") else reply(notes.joinToString("\n") { it.text }, lang, fromVoice)
            }
            Action.EXPENSE_ADD -> {
                val amount = cmd.arg.toDoubleOrNull() ?: return failed()
                LocalStore.addExpense(amount, cmd.arg2.ifBlank { "-" })
                val total = Briefing.money(LocalStore.todayTotal())
                say("Logged ${Briefing.money(amount)}. Today's total is $total.", "${Briefing.money(amount)} লেখা হলো। আজ মোট $total।", "${Briefing.money(amount)} दर्ज हुआ। आज का कुल $total।")
            }
            Action.EXPENSE_TODAY -> {
                val total = Briefing.money(LocalStore.todayTotal())
                say("You spent $total today.", "আজ আপনার খরচ $total।", "आज आपने $total खर्च किए।")
            }
            Action.BRIEFING -> reply(Briefing.build(lang), lang, fromVoice)
            Action.DESCRIBE -> thinking(lang, fromVoice) {
                val answer = Router.ask("You write social video descriptions. Output a catchy description followed by 8 to 12 relevant hashtags, in ${lang.english}. No preamble.",
                    "Video topic: ${cmd.arg}")
                add(false, answer.text, answer.provider)
                confirm(lang.pick("Approve this text for pasting? Say yes or no.", "লেখাটি পেস্টের জন্য অনুমোদন করবেন? হ্যাঁ বা না।", "यह टेक्स्ट पेस्ट के लिए मंज़ूर करें? हाँ या नहीं।"), lang, fromVoice) { approvePaste(answer.text) }
            }
            Action.ASK_ALL -> thinking(lang, fromVoice) {
                val answer = Router.askAll(Prompts.system(Prefs.mood, lang), cmd.arg)
                reply(answer.text, lang, fromVoice, answer.provider)
            }
            Action.ASK_CONNECTOR -> thinking(lang, fromVoice) {
                val c = Connectors.all().first { it.name == cmd.arg }
                if (c.builtInSlot != null && c.key.isEmpty()) say("Add the ${c.name} key in Settings first.", "আগে সেটিংসে ${c.name} কী দিন।", "पहले सेटिंग्स में ${c.name} की जोड़ें।")
                else reply(Router.chat(c, Prompts.system(Prefs.mood, lang), cmd.arg2), lang, fromVoice, c.name)
            }
            Action.QUESTION -> thinking(lang, fromVoice) {
                // Standalone questions are shown on screen only and never written to chat history.
                val answer = Router.ask(Prompts.system(Prefs.mood, lang), contextPrompt(cmd.arg))
                val trimmed = answer.text.trim()
                if (trimmed.startsWith("CMD:", ignoreCase = true)) {
                    val rawCmd = trimmed.removePrefix("CMD:").removePrefix("cmd:").trim().lines().first().trim()
                    val parsed = CommandParser.parse(rawCmd)
                    if (parsed.action != Action.QUESTION && parsed.action != Action.REFUSED_TOGGLE) {
                        main.post { execute(parsed, lang, fromVoice) }
                        return@thinking
                    }
                }
                remember(cmd.arg, answer.text)
                reply(answer.text, lang, fromVoice, answer.provider)
            }
        }
    }

    /** The user approved generated text: copy it and offer a paste button over other apps. */
    fun approvePaste(text: String) {
        draft = text
        app.getSystemService(android.content.ClipboardManager::class.java)
            .setPrimaryClip(android.content.ClipData.newPlainText("Mira", text))
        val service = MiraAccessibilityService.instance
        service?.offerPaste(text)
        notice.value = if (service != null) t("Open your app, tap the caption box, then 'Paste here'.", "অ্যাপ খুলে ক্যাপশন ঘরে ট্যাপ করে 'এখানে পেস্ট করুন' চাপুন।", "अपना ऐप खोलें, कैप्शन बॉक्स पर टैप करें, फिर 'यहाँ पेस्ट करें'।")
        else t("Copied. Paste it into your app.", "কপি হয়েছে। অ্যাপে পেস্ট করুন।", "कॉपी हो गया। ऐप में पेस्ट करें।")
    }

    // ---------- Gemini Live ----------

    fun startLive(mood: Mood) {
        if (live.value.active) return
        val lang = Prefs.language
        val problem = when {
            !PhoneControl.granted(app, Manifest.permission.RECORD_AUDIO) -> { askPermission(Manifest.permission.RECORD_AUDIO); t("Allow the microphone, then start Live again.", "মাইক্রোফোন অনুমতি দিয়ে আবার শুরু করুন।", "माइक्रोफ़ोन अनुमति देकर फिर शुरू करें।") }
            !isOnline() -> t("Live needs an internet connection.", "লাইভের জন্য ইন্টারনেট দরকার।", "लाइव के लिए इंटरनेट चाहिए।")
            Gemini.key().isEmpty() -> t("Add your Gemini API key in Settings to use Live.", "লাইভ ব্যবহার করতে সেটিংসে Gemini API কী দিন।", "लाइव के लिए सेटिंग्स में Gemini API की जोड़ें।")
            else -> null
        }
        if (problem != null) { notice.value = problem; return }
        Prefs.mood = mood
        work?.cancel(); pending.value = null
        holdMic()
        // Continue the current history session when it has the same mood, otherwise start a new one.
        val current = LocalStore.sessions().firstOrNull { it.id == LocalStore.currentSessionId() }
        if (current != null && current.mood != mood.name) LocalStore.startFreshSession()
        val history = current?.takeIf { it.mood == mood.name }?.lines?.takeLast(12)?.joinToString("\n") { "${it.role}: ${it.text.take(300)}" }.orEmpty()
        val voice = if (Prefs.maleVoice) "Puck" else "Kore"
        live.value = LiveState(active = true)
        runCatching { app.startForegroundService(Intent().setClassName(app, "com.example.mira.services.LiveService")) }
        var session: LiveSession? = null
        session = LiveSession(app, voice, Prompts.live(mood, lang, Prefs.speechSpeed), history, Prefs.speechOutput, object : LiveSession.Listener {
            fun ui(block: () -> Unit) { main.post { if (liveSession === session) block() } }
            override fun onConnected() = ui { live.value = live.value.copy(connected = true) }
            override fun onCaption(user: String, mira: String) = ui { live.value = live.value.copy(user = user, mira = mira) }
            override fun onTurn(user: String, mira: String) {
                main.post {
                    if (user.isNotEmpty()) LocalStore.addLine(mood.name, "User", user)
                    // Saying "cancel" (in any of the three languages) ends the live session.
                    val liveCmd = CommandParser.parse(user)
                    if (liveCmd.action == Action.CANCEL) { stopLive(); return@post }
                    if (liveCmd.action in phoneControl) {
                        execute(liveCmd, lang, fromVoice = false)
                    }
                    if (mira.isNotEmpty()) { LocalStore.addLine(mood.name, "Mira", mira); lastReply = mira to Lang.detect(mira, lang) }
                }
            }
            override fun onLevel(level: Float, speaking: Boolean) { Pulse.level.value = level }
            override fun onToolCall(command: String): String {
                    val _low = command.lowercase()
                    if (_low.contains("read screen") || _low.contains("what is on") || _low.contains("see screen") || _low.contains("screen text") || _low.contains("স্ক্রিন")) {
                        val svc = MiraAccessibilityService.instance
                        if (svc == null) return@onToolCall "Accessibility service is OFF"
                        val (r, txt) = svc.readScreenFull()
                        return@onToolCall if (r == UiResult.OK) "SCREEN TEXT: $txt" else if (r == UiResult.BLOCKED) "Blocked by Payment Shield" else "No readable text found"
                    }
                val cmd = CommandParser.parse(command)
                if (cmd.action == Action.REFUSED_TOGGLE) return "refused: security setting cannot be changed by voice"
                if (cmd.action in phoneControl && !Prefs.masterOn) return "Mira master switch is off"
                main.post { execute(cmd, lang, fromVoice = false) }
                return "executed: ${cmd.action.name}"
            }
            override fun onClosed(error: String?) {
                main.post {
                    if (liveSession !== session && liveSession != null) return@post
                    liveSession = null
                    live.value = LiveState()
                    runCatching { app.stopService(Intent().setClassName(app, "com.example.mira.services.LiveService")) }
                    Pulse.level.value = 0f
                    if (error != null) notice.value = t("Live ended: ", "লাইভ শেষ: ", "लाइव समाप्त: ") + error
                    releaseMic()
                }
            }
        })
        liveSession = session
        session.start(Gemini.key())
    }

    fun stopLive() { liveSession?.stop(); runCatching { app.stopService(Intent().setClassName(app, "com.example.mira.services.LiveService")) } }
}
