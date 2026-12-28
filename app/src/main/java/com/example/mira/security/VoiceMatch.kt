package com.example.mira.security

import kotlin.math.*

/**
 * Lightweight, offline, text-dependent speaker check: MFCC features compared with dynamic time warping,
 * plus average timbre and pitch. A convenience lock, not a bank-grade biometric.
 */
object VoiceMatch {
    const val RATE = 16_000
    private const val FRAME = 400
    private const val HOP = 160
    private const val NFFT = 512
    private const val BANDS = 26
    private const val COEFFS = 12

    class Features(val frames: List<FloatArray>, val timbre: FloatArray, val pitch: Float)

    private val window = FloatArray(FRAME) { (0.54 - 0.46 * cos(2 * PI * it / (FRAME - 1))).toFloat() }
    private val filters: Array<FloatArray> by lazy {
        fun mel(f: Double) = 2595 * log10(1 + f / 700)
        fun hz(m: Double) = 700 * (10.0.pow(m / 2595) - 1)
        val lo = mel(100.0); val hi = mel(7600.0)
        val bins = IntArray(BANDS + 2) { floor((NFFT + 1) * hz(lo + (hi - lo) * it / (BANDS + 1)) / RATE).toInt() }
        Array(BANDS) { b ->
            FloatArray(NFFT / 2 + 1) { k ->
                when {
                    k < bins[b] || k > bins[b + 2] -> 0f
                    k <= bins[b + 1] -> (k - bins[b]).toFloat() / max(1, bins[b + 1] - bins[b])
                    else -> (bins[b + 2] - k).toFloat() / max(1, bins[b + 2] - bins[b + 1])
                }
            }
        }
    }

    private fun fft(re: DoubleArray, im: DoubleArray) {
        val n = re.size
        var j = 0
        for (i in 1 until n) {
            var bit = n shr 1
            while (j and bit != 0) { j = j xor bit; bit = bit shr 1 }
            j = j or bit
            if (i < j) { re[i] = re[j].also { re[j] = re[i] }; im[i] = im[j].also { im[j] = im[i] } }
        }
        var len = 2
        while (len <= n) {
            val ang = -2 * PI / len
            for (i in 0 until n step len) for (k in 0 until len / 2) {
                val wr = cos(ang * k); val wi = sin(ang * k)
                val a = i + k; val b = a + len / 2
                val tr = re[b] * wr - im[b] * wi; val ti = re[b] * wi + im[b] * wr
                re[b] = re[a] - tr; im[b] = im[a] - ti
                re[a] += tr; im[a] += ti
            }
            len = len shl 1
        }
    }

    private fun pitchOf(frame: FloatArray): Float {
        val energy = frame.sumOf { (it * it).toDouble() }
        var best = 0.0; var lag = 0
        for (l in RATE / 400..RATE / 70) {
            var s = 0.0
            for (i in 0 until frame.size - l) s += frame[i] * frame[i + l]
            if (s > best) { best = s; lag = l }
        }
        return if (lag > 0 && best > 0.3 * energy) RATE.toFloat() / lag else 0f
    }

    /** Returns null when the recording does not contain enough speech. */
    fun extract(pcm: ShortArray): Features? {
        if (pcm.size < RATE / 2) return null
        val x = FloatArray(pcm.size) { pcm[it] / 32768f }
        val starts = (0..x.size - FRAME step HOP).toList()
        val energy = starts.map { s -> var e = 0f; for (i in s until s + FRAME) e += x[i] * x[i]; e / FRAME }
        val peak = energy.maxOrNull() ?: return null
        if (peak < 1e-5f) return null
        val threshold = max(peak * 0.03f, 1e-6f)
        val first = energy.indexOfFirst { it > threshold }
        val last = energy.indexOfLast { it > threshold }
        if (first < 0 || last - first < 40) return null

        val frames = ArrayList<FloatArray>()
        val pitches = ArrayList<Float>()
        for (idx in first..last) {
            if (energy[idx] <= threshold) continue
            val s = starts[idx]
            val re = DoubleArray(NFFT); val im = DoubleArray(NFFT)
            for (i in 0 until FRAME) {
                val pre = x[s + i] - 0.97f * (if (s + i > 0) x[s + i - 1] else 0f)
                re[i] = (pre * window[i]).toDouble()
            }
            fft(re, im)
            val bands = DoubleArray(BANDS) { b ->
                var sum = 0.0
                for (k in 0..NFFT / 2) if (filters[b][k] > 0f) sum += filters[b][k] * (re[k] * re[k] + im[k] * im[k])
                ln(sum + 1e-9)
            }
            frames.add(FloatArray(COEFFS) { c ->
                var v = 0.0
                for (b in 0 until BANDS) v += bands[b] * cos(PI * (c + 1) * (b + 0.5) / BANDS)
                (v * sqrt(2.0 / BANDS)).toFloat()
            })
            if (idx % 3 == 0) pitchOf(x.copyOfRange(s, s + FRAME)).let { if (it > 0f) pitches.add(it) }
        }
        if (frames.size < 30) return null
        val mean = FloatArray(COEFFS) { c -> frames.sumOf { it[c].toDouble() }.toFloat() / frames.size }
        for (f in frames) for (c in 0 until COEFFS) f[c] -= mean[c]
        pitches.sort()
        return Features(frames, mean, if (pitches.isEmpty()) 0f else pitches[pitches.size / 2])
    }

    private fun dist(a: FloatArray, b: FloatArray): Double {
        var s = 0.0
        for (i in a.indices) s += (a[i] - b[i]).toDouble().pow(2)
        return sqrt(s)
    }

    fun dtw(a: List<FloatArray>, b: List<FloatArray>): Double {
        var prev = DoubleArray(b.size + 1) { Double.MAX_VALUE }.also { it[0] = 0.0 }
        val band = max(abs(a.size - b.size), max(a.size, b.size) / 4) + 1
        for (i in 1..a.size) {
            val cur = DoubleArray(b.size + 1) { Double.MAX_VALUE }
            val center = i * b.size / a.size
            for (j in max(1, center - band)..min(b.size, center + band)) {
                val best = minOf(prev[j], cur[j - 1], prev[j - 1])
                if (best < Double.MAX_VALUE) cur[j] = best + dist(a[i - 1], b[j - 1])
            }
            prev = cur
        }
        return prev[b.size] / (a.size + b.size)
    }

    /** Composite distance between two utterances; smaller is more similar. */
    fun distance(a: Features, b: Features): Double {
        val pitch = if (a.pitch > 0 && b.pitch > 0) abs(ln((a.pitch / b.pitch).toDouble())) else 0.15
        return dtw(a.frames, b.frames) + 0.25 * dist(a.timbre, b.timbre) + 6.0 * pitch
    }

    /** Acceptance threshold derived from how much the enrollment samples vary between themselves. */
    fun threshold(samples: List<Features>): Double {
        val d = ArrayList<Double>()
        for (i in samples.indices) for (j in i + 1 until samples.size) d.add(distance(samples[i], samples[j]))
        return (d.average() * 1.25).coerceIn(5.0, 14.0)
    }

    /** True when the two closest enrollment samples are, on average, within the threshold. */
    fun matches(samples: List<Features>, probe: Features, threshold: Double): Boolean {
        if (samples.isEmpty()) return false
        val best = samples.map { distance(it, probe) }.sorted().take(2)
        return best.average() <= threshold
    }
}
