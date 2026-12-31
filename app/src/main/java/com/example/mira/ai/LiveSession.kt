package com.example.mira.ai

import android.annotation.SuppressLint
import android.content.Context
import android.media.*
import android.media.audiofx.AcousticEchoCanceler
import android.os.Build
import android.util.Base64
import okhttp3.*
import okio.ByteString
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.LinkedBlockingQueue
import java.util.concurrent.TimeUnit
import kotlin.math.sqrt

/** One Gemini Live voice conversation over a raw WebSocket. */
class LiveSession(
    private val context: Context,
    private val voiceName: String,
    private val system: String,
    private val history: String,
    private val playAudio: Boolean,
    private val listener: Listener
) {
    interface Listener {
        fun onConnected()
        fun onCaption(user: String, mira: String)
        fun onTurn(user: String, mira: String)
        fun onLevel(level: Float, speaking: Boolean)
        fun onToolCall(command: String): String = "ok"
        /** Called exactly once. [error] is null after a normal stop. */
        fun onClosed(error: String?)
    }

    private var socket: WebSocket? = null
    @Volatile private var closed = false
    @Volatile private var ready = false
    private var recorder: AudioRecord? = null
    private var echo: AcousticEchoCanceler? = null
    private var track: AudioTrack? = null
    private val playQueue = LinkedBlockingQueue<ByteArray>()
    private val userText = StringBuilder()
    private val miraText = StringBuilder()
    private val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as AudioManager
    private var previousMode = AudioManager.MODE_NORMAL

    fun start(apiKey: String) {
        val url = "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent?key=$apiKey"
        val client = Http.client.newBuilder().readTimeout(0, TimeUnit.MILLISECONDS).pingInterval(20, TimeUnit.SECONDS).build()
        socket = client.newWebSocket(Request.Builder().url(url).build(), object : WebSocketListener() {
            override fun onOpen(webSocket: WebSocket, response: Response) { webSocket.send(setup().toString()) }
            override fun onMessage(webSocket: WebSocket, text: String) = handle(text)
            override fun onMessage(webSocket: WebSocket, bytes: ByteString) = handle(bytes.utf8())
            override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                webSocket.close(1000, null)
                finish(if (code == 1000) null else "Server closed the session ($code): ${reason.take(160)}")
            }
            override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                finish(response?.let { "Server error HTTP ${it.code}" } ?: (t.message ?: "Connection lost"))
            }
        })
    }

    private fun setup(): JSONObject {
        val instruction = if (history.isBlank()) system else "$system\n\nEarlier in this conversation:\n$history"
        return JSONObject().put("setup", JSONObject()
            .put("model", "models/${Gemini.LIVE_MODEL}")
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig",
                    JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voiceName)))))
            .put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", instruction))))
            .put("inputAudioTranscription", JSONObject())
            .put("outputAudioTranscription", JSONObject())
            .put("tools", JSONArray().put(JSONObject().put("functionDeclarations", JSONArray().put(
                JSONObject()
                    .put("name", "run_phone_command")
                    .put("description", "Execute an Android phone control or offline utility command. Pass a short canonical English command like: flashlight on, flashlight off, open YouTube, volume up, volume down, mute, go home, go back, scroll down, scroll up, lock screen, read screen, tap Search, type hello, do not disturb on, set alarm for 7 am, timer 5 minutes, good morning, my tasks, today expenses.")
                    .put("parameters", JSONObject()
                        .put("type", "OBJECT")
                        .put("properties", JSONObject().put("command", JSONObject().put("type", "STRING").put("description", "Canonical English command for Mira.")))
                        .put("required", JSONArray().put("command"))))))))
    }

    private fun handle(raw: String) {
        if (closed) return
        val msg = runCatching { JSONObject(raw) }.getOrNull() ?: return
        msg.optJSONObject("error")?.let { finish(it.optString("message", "Server error")); return }
        if (msg.has("setupComplete")) {
            ready = true
            try { startAudio(); listener.onConnected() } catch (e: Exception) { finish("Microphone unavailable: ${e.message}") }
            return
        }
        if (msg.has("goAway")) { finish("The server ended the session (time limit). Start Live again to continue."); return }
        msg.optJSONObject("toolCall")?.optJSONArray("functionCalls")?.let { calls ->
            val responses = JSONArray()
            for (i in 0 until calls.length()) {
                val fc = calls.getJSONObject(i)
                val id = fc.optString("id")
                val name = fc.optString("name")
                val cmd = fc.optJSONObject("args")?.optString("command").orEmpty()
                val res = if (name == "run_phone_command" && cmd.isNotBlank()) runCatching { listener.onToolCall(cmd) }.getOrElse { "failed: ${it.message}" } else "ignored"
                responses.put(JSONObject().put("id", id).put("name", name).put("response", JSONObject().put("result", res)))
            }
            socket?.send(JSONObject().put("toolResponse", JSONObject().put("functionResponses", responses)).toString())
            return
        }
        val content = msg.optJSONObject("serverContent") ?: return
        if (content.optBoolean("interrupted")) { playQueue.clear(); track?.run { pause(); flush(); play() } }
        content.optJSONObject("inputTranscription")?.optString("text")?.let { userText.append(it) }
        content.optJSONObject("outputTranscription")?.optString("text")?.let { miraText.append(it) }
        content.optJSONObject("modelTurn")?.optJSONArray("parts")?.let { parts ->
            for (i in 0 until parts.length()) {
                val data = parts.getJSONObject(i).optJSONObject("inlineData")?.optString("data") ?: continue
                if (playAudio) playQueue.add(Base64.decode(data, Base64.DEFAULT))
            }
        }
        listener.onCaption(userText.toString(), miraText.toString())
        if (content.optBoolean("turnComplete")) flushTurn()
    }

    @Synchronized private fun flushTurn() {
        if (userText.isBlank() && miraText.isBlank()) return
        listener.onTurn(userText.toString().trim(), miraText.toString().trim())
        userText.clear(); miraText.clear()
    }

    private fun level(pcm: ByteArray, n: Int): Float {
        var sum = 0.0
        var i = 0
        while (i + 1 < n) {
            val s = ((pcm[i + 1].toInt() shl 8) or (pcm[i].toInt() and 0xff)).toDouble()
            sum += s * s; i += 2
        }
        return (sqrt(sum / (n / 2).coerceAtLeast(1)) / 6000.0).toFloat().coerceIn(0f, 1f)
    }

    @SuppressLint("MissingPermission")
    @Suppress("DEPRECATION")
    private fun startAudio() {
        previousMode = audioManager.mode
        audioManager.mode = AudioManager.MODE_IN_COMMUNICATION
        if (Build.VERSION.SDK_INT >= 31) {
            audioManager.availableCommunicationDevices.let { devices ->
                val preferred = devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO || it.type == AudioDeviceInfo.TYPE_WIRED_HEADSET }
                    ?: devices.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_SPEAKER }
                preferred?.let { audioManager.setCommunicationDevice(it) }
            }
        } else audioManager.isSpeakerphoneOn = !audioManager.isWiredHeadsetOn

        val min = AudioRecord.getMinBufferSize(16_000, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_COMMUNICATION, 16_000, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 6400))
        check(rec.state == AudioRecord.STATE_INITIALIZED) { "another app is using it" }
        recorder = rec
        if (AcousticEchoCanceler.isAvailable()) echo = AcousticEchoCanceler.create(rec.audioSessionId)?.apply { enabled = true }

        if (playAudio) {
            val out = AudioTrack.Builder()
                .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_VOICE_COMMUNICATION)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
                .setAudioFormat(AudioFormat.Builder().setSampleRate(24_000).setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
                .setBufferSizeInBytes(24_000)
                .build()
            track = out
            out.play()
            Thread {
                while (!closed) {
                    val chunk = playQueue.poll(150, TimeUnit.MILLISECONDS)
                    if (chunk == null) { listener.onLevel(0f, false); continue }
                    var pos = 0
                    while (pos < chunk.size && !closed) {
                        val n = minOf(2400, chunk.size - pos)
                        listener.onLevel(level(chunk.copyOfRange(pos, pos + n), n), true)
                        if (runCatching { out.write(chunk, pos, n) }.getOrDefault(-1) <= 0) break
                        pos += n
                    }
                }
            }.start()
        }

        rec.startRecording()
        Thread {
            val buf = ByteArray(3200) // 100 ms
            while (!closed) {
                val n = runCatching { rec.read(buf, 0, buf.size) }.getOrDefault(-1)
                if (n <= 0) { if (!closed) finish("Microphone stopped"); break }
                if (playQueue.isEmpty()) listener.onLevel(level(buf, n), false)
                val audio = JSONObject().put("data", Base64.encodeToString(buf, 0, n, Base64.NO_WRAP)).put("mimeType", "audio/pcm;rate=16000")
                if (ready) socket?.send(JSONObject().put("realtimeInput", JSONObject().put("audio", audio)).toString())
            }
        }.start()
    }

    fun stop() {
        socket?.close(1000, "user stop")
        finish(null)
    }

    @Suppress("DEPRECATION")
    @Synchronized private fun finish(error: String?) {
        if (closed) return
        closed = true
        flushTurn()
        runCatching { recorder?.stop() }
        runCatching { recorder?.release() }
        runCatching { echo?.release() }
        runCatching { track?.pause(); track?.flush(); track?.release() }
        playQueue.clear()
        runCatching {
            if (ready) {
                if (Build.VERSION.SDK_INT >= 31) audioManager.clearCommunicationDevice() else audioManager.isSpeakerphoneOn = false
                audioManager.mode = previousMode
            }
        }
        if (error != null) socket?.cancel()
        listener.onClosed(error)
    }
}
