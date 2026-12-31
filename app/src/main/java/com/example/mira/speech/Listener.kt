package com.example.mira.speech

import android.content.Context
import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.speech.RecognitionListener
import android.speech.RecognizerIntent
import android.speech.SpeechRecognizer
import com.example.mira.core.Lang
import com.example.mira.core.Prefs

/** Single owner of the platform SpeechRecognizer. Call only from the main thread. */
class Listener(private val context: Context) {
    private var recognizer: SpeechRecognizer? = null
    private var session = 0
    var active = false
        private set
    private var offlineFailedLang: Lang? = null

    fun available() = SpeechRecognizer.isRecognitionAvailable(context)

    private fun create(): SpeechRecognizer =
        if (Build.VERSION.SDK_INT >= 31 && Prefs.preferOffline && offlineFailedLang != Prefs.language && SpeechRecognizer.isOnDeviceRecognitionAvailable(context))
            SpeechRecognizer.createOnDeviceSpeechRecognizer(context)
        else SpeechRecognizer.createSpeechRecognizer(context)

    fun listen(lang: Lang, onPartial: (String) -> Unit, onResult: (String) -> Unit, onError: (Int) -> Unit) {
        cancel()
        val mine = ++session
        val r = create()
        recognizer = r
        active = true
        fun end() { active = false; Pulse.level.value = 0f }
        r.setRecognitionListener(object : RecognitionListener {
            override fun onReadyForSpeech(params: Bundle?) {}
            override fun onBeginningOfSpeech() {}
            override fun onBufferReceived(buffer: ByteArray?) {}
            override fun onEndOfSpeech() { if (mine == session) Pulse.level.value = 0f }
            override fun onEvent(eventType: Int, params: Bundle?) {}
            override fun onRmsChanged(rmsdB: Float) {
                if (mine == session) Pulse.level.value = ((rmsdB + 2f) / 12f).coerceIn(0f, 1f)
            }
            override fun onPartialResults(partialResults: Bundle?) {
                if (mine != session) return
                partialResults?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull()?.let(onPartial)
            }
            override fun onResults(results: Bundle?) {
                if (mine != session) return
                end()
                val text = results?.getStringArrayList(SpeechRecognizer.RESULTS_RECOGNITION)?.firstOrNull().orEmpty()
                if (text.isBlank()) onError(SpeechRecognizer.ERROR_NO_MATCH) else onResult(text)
            }
            override fun onError(error: Int) {
                if (mine != session) return
                end()
                // 12/13: the offline pack for this language is unsupported or missing; use the online service next time.
                if (error == 12 || error == 13) offlineFailedLang = lang
                onError(error)
            }
        })
        val intent = Intent(RecognizerIntent.ACTION_RECOGNIZE_SPEECH)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_MODEL, RecognizerIntent.LANGUAGE_MODEL_FREE_FORM)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE, lang.tag)
            .putExtra(RecognizerIntent.EXTRA_LANGUAGE_PREFERENCE, lang.tag)
            .putExtra(RecognizerIntent.EXTRA_PARTIAL_RESULTS, true)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_COMPLETE_SILENCE_LENGTH_MILLIS, 700L)
            .putExtra(RecognizerIntent.EXTRA_SPEECH_INPUT_POSSIBLY_COMPLETE_SILENCE_LENGTH_MILLIS, 500L)
            .putExtra(RecognizerIntent.EXTRA_CALLING_PACKAGE, context.packageName)
        if (Prefs.preferOffline && offlineFailedLang != lang) intent.putExtra(RecognizerIntent.EXTRA_PREFER_OFFLINE, true)
        if (Build.VERSION.SDK_INT >= 34) {
            intent.putExtra(RecognizerIntent.EXTRA_ENABLE_LANGUAGE_DETECTION, true)
            intent.putStringArrayListExtra(RecognizerIntent.EXTRA_LANGUAGE_DETECTION_ALLOWED_LANGUAGES, ArrayList(Lang.entries.map { it.tag }))
        }
        r.startListening(intent)
    }

    fun cancel() {
        session++
        active = false
        recognizer?.runCatching { cancel(); destroy() }
        recognizer = null
        Pulse.level.value = 0f
    }
}
