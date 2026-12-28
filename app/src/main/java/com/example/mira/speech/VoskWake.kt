package com.example.mira.speech

import android.content.Context
import android.os.Handler
import android.os.Looper
import org.json.JSONObject
import org.vosk.Model
import org.vosk.Recognizer
import org.vosk.android.RecognitionListener
import org.vosk.android.SpeechService
import org.vosk.android.StorageService

/** Always-on offline wake-word detector using Vosk (no SpeechRecognizer blink loop). */
object VoskWake {
    private var model: Model? = null
    private var service: SpeechService? = null
    private var loading = false
    private val main = Handler(Looper.getMainLooper())
    @Volatile var running = false
        private set

    fun start(context: Context, wakeName: String, onWake: () -> Unit) {
        if (running || loading) return
        val app = context.applicationContext
        val ready = model
        if (ready == null) {
            loading = true
            StorageService.unpack(
                app,
                "model-en-us",
                "vosk-model-en-us",
                { m ->
                    loading = false
                    model = m
                    main.post { startWithModel(m, wakeName, onWake) }
                },
                { loading = false }
            )
        } else {
            startWithModel(ready, wakeName, onWake)
        }
    }

    private fun startWithModel(m: Model, wakeName: String, onWake: () -> Unit) {
        if (running) return
        runCatching {
            val words = linkedSetOf("mira", "meera", "hey mira", "ok mira", "[unk]")
            val custom = wakeName.trim().lowercase()
            if (custom.isNotEmpty() && custom.all { it in 'a'..'z' || it == ' ' }) {
                words.add(custom)
                words.add("hey $custom")
            }
            val grammar = words.joinToString(",", "[", "]") { "\"$it\"" }
            val rec = Recognizer(m, 16000.0f, grammar)
            val svc = SpeechService(rec, 16000.0f)
            service = svc
            running = true
            svc.startListening(object : RecognitionListener {
                override fun onPartialResult(hypothesis: String?) = check(hypothesis, onWake)
                override fun onResult(hypothesis: String?) = check(hypothesis, onWake)
                override fun onFinalResult(hypothesis: String?) = check(hypothesis, onWake)
                override fun onError(e: Exception?) { stop() }
                override fun onTimeout() {}
            })
        }.onFailure { stop() }
    }

    private fun check(json: String?, onWake: () -> Unit) {
        if (json.isNullOrBlank() || !running) return
        val text = runCatching {
            val o = JSONObject(json)
            (o.optString("text").ifEmpty { o.optString("partial") }).lowercase()
        }.getOrDefault("")
        if (text.contains("mira") || text.contains("meera")) {
            stop()
            main.post { onWake() }
        }
    }

    fun stop() {
        running = false
        val svc = service
        service = null
        runCatching { svc?.stop() }
        runCatching { svc?.shutdown() }
    }
}
