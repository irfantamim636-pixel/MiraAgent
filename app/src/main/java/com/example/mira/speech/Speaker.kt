package com.example.mira.speech

import android.content.Context
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import android.speech.tts.Voice
import com.example.mira.core.Lang
import com.example.mira.core.Prefs
import kotlinx.coroutines.flow.MutableStateFlow
import java.util.Locale

/** 0..1 audio energy that drives the animated mouth and glow. */
object Pulse {
    val level = MutableStateFlow(0f)
}

class Speaker(context: Context, private val onReady: () -> Unit = {}) {
    private val main = Handler(Looper.getMainLooper())
    private var done: (() -> Unit)? = null
    private var lastId = ""
    private var tick = 0
    var ready = false
        private set
    var speaking = false
        private set

    private val animate = object : Runnable {
        override fun run() {
            if (!speaking) return
            tick++
            // Android TTS exposes no output amplitude, so model a syllable envelope between word boundaries.
            val wave = kotlin.math.abs(kotlin.math.sin(tick * 0.9)).toFloat()
            Pulse.level.value = (Pulse.level.value * 0.4f + (0.2f + 0.55f * wave) * 0.6f)
            main.postDelayed(this, 70)
        }
    }

    private val tts: TextToSpeech = TextToSpeech(context.applicationContext) { status ->
        ready = status == TextToSpeech.SUCCESS
        if (ready) main.post(onReady)
    }

    init {
        tts.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(utteranceId: String?) {}
            override fun onDone(utteranceId: String?) { main.post { finish(utteranceId) } }
            @Deprecated("Deprecated in Java")
            override fun onError(utteranceId: String?) { main.post { finish(utteranceId) } }
            override fun onRangeStart(utteranceId: String?, start: Int, end: Int, frame: Int) { Pulse.level.value = 1f }
        })
    }

    private fun finish(id: String?) {
        if (id != lastId) return
        speaking = false
        Pulse.level.value = 0f
        val callback = done; done = null
        callback?.invoke()
    }

    fun voices(lang: Lang): List<Voice> = runCatching {
        val code = Locale.forLanguageTag(lang.tag).language
        tts.voices.orEmpty().filter { it.locale.language == code && !it.features.orEmpty().contains(TextToSpeech.Engine.KEY_FEATURE_NOT_INSTALLED) }
            .sortedWith(compareBy<Voice> { it.locale.country != "IN" }.thenBy { it.isNetworkConnectionRequired }.thenBy { it.name })
    }.getOrDefault(emptyList())

    /** Google TTS does not report gender; these are its commonly male/female voice codes. */
    private val male = listOf("-x-bnd-", "-x-bnf-", "-x-hid-", "-x-hie-", "-x-ene-", "-x-end-", "-x-iom-", "-x-iol-", "-x-tpd-", "-x-rjs-", "-x-gbb-", "-x-gbd-", "#male")
    private val female = listOf("-x-bnx-", "-x-bin-", "-x-hia-", "-x-hic-", "-x-ena-", "-x-enc-", "-x-sfg-", "-x-tpf-", "-x-tpc-", "-x-gba-", "-x-gbc-", "#female")

    private fun configure(lang: Lang): Boolean {
        val result = tts.setLanguage(Locale.forLanguageTag(lang.tag))
        if (result == TextToSpeech.LANG_MISSING_DATA || result == TextToSpeech.LANG_NOT_SUPPORTED) return false
        val wantMale = Prefs.maleVoice
        val list = voices(lang)
        val chosen = list.firstOrNull { it.name == Prefs.systemVoice(lang) }
        val auto = chosen ?: list.firstOrNull { v -> (if (wantMale) male else female).any { v.name.lowercase().contains(it) } }
        auto?.let { tts.voice = it }
        // When no voice of the wanted gender can be identified, pitch makes the choice audible.
        tts.setPitch(if (chosen != null || auto != null) 1f else if (wantMale) 0.75f else 1.12f)
        tts.setSpeechRate(listOf(0.75f, 1.0f, 1.35f)[Prefs.speechSpeed.coerceIn(0, 2)])
        return true
    }

    fun supports(lang: Lang) = ready && tts.isLanguageAvailable(Locale.forLanguageTag(lang.tag)) >= TextToSpeech.LANG_AVAILABLE

    /** Settings are re-read on every call, so changes apply to the very next reply. */
    fun speak(text: String, lang: Lang, onDone: () -> Unit) {
        if (!ready || !configure(lang)) { onDone(); return }
        done = onDone
        lastId = "u${System.nanoTime()}"
        speaking = true
        val chunks = text.chunked(TextToSpeech.getMaxSpeechInputLength() - 1)
        chunks.forEachIndexed { i, chunk ->
            val id = if (i == chunks.lastIndex) lastId else "part$i"
            tts.speak(chunk, if (i == 0) TextToSpeech.QUEUE_FLUSH else TextToSpeech.QUEUE_ADD, Bundle(), id)
        }
        main.removeCallbacks(animate)
        main.post(animate)
    }

    fun stop() {
        done = null
        speaking = false
        tts.stop()
        Pulse.level.value = 0f
    }
}
