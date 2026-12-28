package com.example.mira.speech

import android.annotation.SuppressLint
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.MediaRecorder
import com.example.mira.security.VoiceMatch
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.withContext

object Recorder {
    /** Records a short mono clip for voice enrollment and verification. */
    @SuppressLint("MissingPermission")
    suspend fun record(millis: Int = 3500): ShortArray = withContext(Dispatchers.IO) {
        val min = AudioRecord.getMinBufferSize(VoiceMatch.RATE, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, VoiceMatch.RATE, AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT, maxOf(min, 8192))
        try {
            check(rec.state == AudioRecord.STATE_INITIALIZED) { "Microphone unavailable" }
            val out = ShortArray(VoiceMatch.RATE * millis / 1000)
            var pos = 0
            rec.startRecording()
            while (pos < out.size) {
                ensureActive()
                val n = rec.read(out, pos, minOf(1600, out.size - pos))
                if (n <= 0) break
                var peak = 0
                for (i in pos until pos + n) peak = maxOf(peak, kotlin.math.abs(out[i].toInt()))
                Pulse.level.value = (peak / 12000f).coerceIn(0f, 1f)
                pos += n
            }
            out.copyOf(pos)
        } finally {
            Pulse.level.value = 0f
            runCatching { rec.stop() }
            rec.release()
        }
    }
}
