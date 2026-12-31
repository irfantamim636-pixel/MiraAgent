package com.example.mira.ai

import android.util.Base64
import com.example.mira.core.Prefs
import com.example.mira.security.SecureStore
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder

object Gemini {
    const val LIVE_MODEL = "gemini-3.8-live"
    const val TTS_MODEL = "gemini-3.8-flash-lite-tts"
    private const val BASE = "https://generativelanguage.googleapis.com/v1beta"
    private const val FALLBACK_MODEL = "gemini-3.5-flash-lite"
    private val VOICES = listOf("Kore", "Puck", "Aoede", "Charon", "Leda")

    fun key() = SecureStore.get(SecureStore.GEMINI).trim()

    /** Checks a Google AI Studio API key live against the models endpoint. Returns null if valid. */
    suspend fun verifyKey(candidate: String = key()): String? {
        val k = candidate.trim()
        if (k.isEmpty()) return "Gemini API key is not set"
        return try {
            Http.text(Request.Builder().url("$BASE/models?pageSize=1").header("x-goog-api-key", k).build())
            null
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            e.message ?: "Key verification failed"
        }
    }

    private suspend fun call(model: String, body: JSONObject): JSONObject {
        val key = key()
        if (key.isEmpty()) throw ApiException(401, "Gemini API key is not set")
        val req = Request.Builder().url("$BASE/models/$model:generateContent")
            .header("x-goog-api-key", key).post(Http.json(body.toString())).build()
        return JSONObject(Http.text(req))
    }

    private fun parts(response: JSONObject): List<JSONObject> {
        val arr = response.optJSONArray("candidates")?.optJSONObject(0)?.optJSONObject("content")?.optJSONArray("parts")
            ?: return emptyList()
        return (0 until arr.length()).map { arr.getJSONObject(it) }
    }

    private suspend fun generateParts(system: String, userParts: JSONArray): String {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", userParts)))
        if (system.isNotEmpty()) body.put("systemInstruction", JSONObject().put("parts", JSONArray().put(JSONObject().put("text", system))))
        body.put("generationConfig", JSONObject().put("maxOutputTokens", 512).put("temperature", 0.4))
        val response = try {
            call(Prefs.textModel, body)
        } catch (e: ApiException) {
            if ((e.code == 404 || e.code == 503) && Prefs.textModel != FALLBACK_MODEL) call(FALLBACK_MODEL, body) else throw e
        }
        val text = parts(response).filter { !it.optBoolean("thought") }.joinToString("") { it.optString("text") }.trim()
        if (text.isEmpty()) throw ApiException(502, "Gemini returned an empty reply")
        return text
    }

    suspend fun generate(system: String, prompt: String): String =
        generateParts(system, JSONArray().put(JSONObject().put("text", prompt)))

    /** Extracts speech/visible text from an audio or video file (needs internet). */
    suspend fun transcribe(file: File, mime: String): String {
        if (file.length() > 15L * 1024 * 1024) throw ApiException(413, "File is larger than 15 MB")
        val data = withContext(Dispatchers.IO) { Base64.encodeToString(file.readBytes(), Base64.NO_WRAP) }
        val parts = JSONArray()
            .put(JSONObject().put("inlineData", JSONObject().put("mimeType", mime).put("data", data)))
            .put(JSONObject().put("text", "Transcribe all speech and any visible text verbatim in its original language. Output only the transcript."))
        return generateParts("", parts)
    }

    /** Parses "Name: line" dialogue. Returns null if the text is not a 2 to 5 speaker dialogue. */
    fun dialogue(script: String): List<Pair<String, String>>? {
        val turns = ArrayList<Pair<String, String>>()
        val rx = Regex("^\\s*([^:：]{1,30})[:：]\\s*(.+)$")
        for (line in script.lines().filter { it.isNotBlank() }) {
            val m = rx.find(line)
            if (m != null) turns.add(m.groupValues[1].trim() to m.groupValues[2].trim())
            else if (turns.isNotEmpty()) turns[turns.lastIndex] = turns.last().first to (turns.last().second + " " + line.trim())
            else return null
        }
        return turns.takeIf { t -> t.map { it.first.lowercase() }.distinct().size in 2..5 }
    }

    private suspend fun synthesize(text: String, voice: String): ByteArray {
        val body = JSONObject()
            .put("contents", JSONArray().put(JSONObject().put("role", "user").put("parts", JSONArray().put(JSONObject().put("text", text)))))
            .put("generationConfig", JSONObject()
                .put("responseModalities", JSONArray().put("AUDIO"))
                .put("speechConfig", JSONObject().put("voiceConfig",
                    JSONObject().put("prebuiltVoiceConfig", JSONObject().put("voiceName", voice)))))
        val data = parts(call(TTS_MODEL, body)).firstNotNullOfOrNull { it.optJSONObject("inlineData") }
            ?: throw ApiException(502, "No audio returned")
        return pcmOf(Base64.decode(data.getString("data"), Base64.DEFAULT))
    }

    /** Accepts either a RIFF/WAV container or headerless PCM and returns the PCM samples. */
    private fun pcmOf(bytes: ByteArray): ByteArray {
        if (bytes.size < 44 || String(bytes, 0, 4) != "RIFF") return bytes
        val buf = ByteBuffer.wrap(bytes).order(ByteOrder.LITTLE_ENDIAN)
        var pos = 12
        while (pos + 8 <= bytes.size) {
            val id = String(bytes, pos, 4)
            val size = buf.getInt(pos + 4)
            if (id == "data") {
                val end = if (size < 0 || pos + 8 + size > bytes.size) bytes.size else pos + 8 + size
                return bytes.copyOfRange(pos + 8, end)
            }
            if (size < 0) break
            pos += 8 + size + (size and 1)
        }
        return bytes.copyOfRange(44, bytes.size)
    }

    fun wav(pcm: ByteArray, rate: Int = 24_000): ByteArray {
        val h = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN)
        h.put("RIFF".toByteArray()).putInt(36 + pcm.size).put("WAVEfmt ".toByteArray()).putInt(16)
        h.putShort(1).putShort(1).putInt(rate).putInt(rate * 2).putShort(2).putShort(16)
        h.put("data".toByteArray()).putInt(pcm.size)
        return h.array() + pcm
    }

    /**
     * Single voice, or 2-5 speaker dialogue. The API handles at most two speakers per request, so each turn
     * is synthesised with its speaker's own voice and the PCM is joined with a short pause.
     */
    suspend fun speech(script: String, singleVoice: String, multi: Boolean, progress: (Int, Int) -> Unit = { _, _ -> }): ByteArray {
        if (!multi) return wav(synthesize(script, singleVoice))
        val turns = dialogue(script) ?: throw ApiException(400, "Dialogue needs 2 to 5 speakers, one \"Name: line\" per row")
        val names = turns.map { it.first.lowercase() }.distinct()
        val out = ByteArrayOutputStream()
        val pause = ByteArray(24_000 * 2 / 4)
        turns.forEachIndexed { i, (name, line) ->
            progress(i + 1, turns.size)
            out.write(synthesize(line, VOICES[names.indexOf(name.lowercase())]))
            out.write(pause)
        }
        return wav(out.toByteArray())
    }
}
