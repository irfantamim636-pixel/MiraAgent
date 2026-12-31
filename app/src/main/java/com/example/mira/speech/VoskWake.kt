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

/** Always-on offline wake-word detector using Vosk with phonetic matching and status callbacks. */
object VoskWake {
    private var model: Model? = null
    private var service: SpeechService? = null
    @Volatile private var loading = false
    @Volatile private var wakeNameCache = ""
    private val main = Handler(Looper.getMainLooper())
    @Volatile var running = false
        private set

    private val triggers = listOf("mira", "meera", "mera", "mirror", "miraa", "my ra")

    fun start(context: Context, wakeName: String, onStatus: (String) -> Unit = {}, onWake: () -> Unit) {
        if (running || loading) return
        val app = context.applicationContext
        val ready = model
        if (ready == null) {
            loading = true
            onStatus("Loading offline wake model…")
            StorageService.unpack(
                app,
                "model-en-us",
                "vosk-model-en-us",
                { m ->
                    loading = false
                    model = m
                    main.post { startWithModel(m, wakeName, onStatus, onWake) }
                },
                { e ->
                    loading = false
                    main.post { onStatus("Vosk model error: ${e?.message ?: "unpack failed"}") }
                }
            )
        } else {
            startWithModel(ready, wakeName, onStatus, onWake)
        }
    }

    private fun startWithModel(m: Model, wakeName: String, onStatus: (String) -> Unit, onWake: () -> Unit) {
        if (running) return
        runCatching {
            val words = linkedSetOf(
                "mira", "meera", "mera", "mirror", "my ra",
                "hey mira", "ok mira", "hi mira", "hello mira",
                "hey mirror", "ok mirror", "[unk]"
            )
            val custom = wakeName.trim().lowercase()
            wakeNameCache = custom.takeIf { it.isNotEmpty() && it.all { ch -> ch in 'a'..'z' || ch == ' ' } } ?: ""
            if (wakeNameCache.isNotEmpty()) {
                words.add(wakeNameCache)
                words.add("hey $wakeNameCache")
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
                override fun onError(e: Exception?) {
                    val msg = e?.message ?: "mic error"
                    stop()
                    main.post { onStatus("Vosk error: $msg") }
                }
                override fun onTimeout() {}
            })
            onStatus("Wake ready: \"$wakeName\"")
        }.onFailure {
            stop()
            onStatus("Vosk start error: ${it.message}")
        }
    }

    private var lastWakeAt = 0L

    private fun check(json: String?, onWake: () -> Unit) {
        if (json.isNullOrBlank() || !running) return
        val now = System.currentTimeMillis()
        if (now - lastWakeAt < 4000L) return
        val text = runCatching {
            val o = JSONObject(json)
            (o.optString("text").ifEmpty { o.optString("partial") }).lowercase().trim()
        }.getOrDefault("")
        if (text.isEmpty() || text == "[unk]") return
        val words = text.split(Regex("\\s+")).filter { it.isNotEmpty() && it != "[unk]" }
        val strictTriggers = setOf("mira", "meera", "myra", "heymira", "himira", "okmira")
        val c = wakeNameCache.lowercase().trim()
        val hit = words.any { it in strictTriggers || (c.length >= 3 && it == c) } ||
            text.contains("hey mira") || text.contains("hi mira") || text.contains("ok mira")
        if (hit) {
            lastWakeAt = now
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
