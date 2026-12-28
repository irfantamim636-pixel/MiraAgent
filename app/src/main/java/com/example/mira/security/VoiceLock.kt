package com.example.mira.security

import android.util.Base64
import com.example.mira.core.Prefs
import org.json.JSONArray
import org.json.JSONObject
import java.nio.ByteBuffer

/** Persists the enrolled voice template (encrypted) and verifies recordings against it. */
object VoiceLock {
    const val SAMPLES = 3
    private var trustedUntil = 0L

    fun enrolled() = SecureStore.has(SecureStore.VOICEPRINT)
    fun trusted() = System.currentTimeMillis() < trustedUntil
    fun revoke() { trustedUntil = 0 }

    private fun encode(f: VoiceMatch.Features): JSONObject {
        val buf = ByteBuffer.allocate(f.frames.size * f.timbre.size * 4)
        f.frames.forEach { frame -> frame.forEach { buf.putFloat(it) } }
        return JSONObject().put("frames", Base64.encodeToString(buf.array(), Base64.NO_WRAP))
            .put("timbre", JSONArray().also { a -> f.timbre.forEach { a.put(it.toDouble()) } })
            .put("pitch", f.pitch.toDouble())
    }

    private fun decode(o: JSONObject): VoiceMatch.Features {
        val timbreJson = o.getJSONArray("timbre")
        val timbre = FloatArray(timbreJson.length()) { timbreJson.getDouble(it).toFloat() }
        val buf = ByteBuffer.wrap(Base64.decode(o.getString("frames"), Base64.NO_WRAP))
        val frames = List(buf.capacity() / 4 / timbre.size) { FloatArray(timbre.size) { buf.float } }
        return VoiceMatch.Features(frames, timbre, o.getDouble("pitch").toFloat())
    }

    fun enroll(samples: List<VoiceMatch.Features>) {
        val root = JSONObject().put("threshold", VoiceMatch.threshold(samples))
            .put("samples", JSONArray().also { a -> samples.forEach { a.put(encode(it)) } })
        SecureStore.put(SecureStore.VOICEPRINT, root.toString())
        Prefs.changes.value++
    }

    fun verify(pcm: ShortArray): Boolean {
        val probe = VoiceMatch.extract(pcm) ?: return false
        val root = runCatching { JSONObject(SecureStore.get(SecureStore.VOICEPRINT)) }.getOrNull() ?: return false
        val arr = root.getJSONArray("samples")
        val samples = (0 until arr.length()).map { decode(arr.getJSONObject(it)) }
        val ok = VoiceMatch.matches(samples, probe, root.getDouble("threshold"))
        if (ok) trustedUntil = System.currentTimeMillis() + 60_000
        return ok
    }
}
