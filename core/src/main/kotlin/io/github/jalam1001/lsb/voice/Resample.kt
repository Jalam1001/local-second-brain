package io.github.jalam1001.lsb.voice

import kotlin.math.PI
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.sin

/**
 * Mono sound at any rate to 16 kHz, a block at a time (v0.5.0: TinyASR takes 16 kHz, and a whole recording is read
 * piece by piece, so the sound never has to be held at once). Each output sample is read through a windowed sinc
 * filter cut just below 8 kHz, so the sound above it does not fold back into speech. A plain average was not enough:
 * on the emulator TinyASR heard nothing in 22,050 Hz recordings averaged that way (run 52749113672), and everything
 * with this filter (as with FFmpeg's).
 */
class Resample16k(private val rate: Int) {
    private val step = rate / 16000.0
    /** Cutoff as a fraction of the input's Nyquist frequency. */
    private val fc = minOf(1.0, 16000.0 / rate) * 0.92
    /** Taps on each side, in input samples. */
    private val half = ZEROS / fc
    /** The filter, tabulated at [PHASES] points per input sample (computing it for every tap would take as long as TinyASR). */
    private val table: FloatArray = FloatArray((2 * half * PHASES).toInt() + 2) { i ->
        val d = i.toDouble() / PHASES - half
        val x = fc * d
        val sinc = if (kotlin.math.abs(x) < 1e-9) 1.0 else sin(PI * x) / (PI * x)
        (fc * sinc * (0.5 + 0.5 * cos(PI * d / half))).toFloat()
    }
    private var t = 0.0                // time of the next output sample, in input samples from the start of [buf]
    private var buf = FloatArray(0)    // input samples still needed

    /** The 16 kHz samples that [input] (its first [n] samples) completes. */
    fun push(input: FloatArray, n: Int = input.size): FloatArray = run(input, n, end = false)

    /** The last samples, once the recording has ended. */
    fun finish(): FloatArray = run(FloatArray(0), 0, end = true)

    private fun run(input: FloatArray, n: Int, end: Boolean): FloatArray {
        if (rate == 16000) return input.copyOf(n)
        val b = FloatArray(buf.size + n)
        buf.copyInto(b); input.copyInto(b, buf.size, 0, n)
        // Outputs whose filter reaches past the samples read so far wait for the next block (or the end).
        val last = if (end) b.size - 1.0 else b.size - 1 - half
        val count = if (last < t) 0 else (floor((last - t) / step).toInt() + 1)
        val out = FloatArray(count)
        for (j in 0 until count) {
            val tt = t + j * step
            val a = maxOf(0, ceil(tt - half).toInt()); val z = minOf(b.size - 1, floor(tt + half).toInt())
            var s = 0f
            for (k in a..z) {
                val p = (tt - k + half) * PHASES
                val i = p.toInt().coerceIn(0, table.size - 2); val f = (p - i).toFloat()
                s += b[k] * (table[i] + (table[i + 1] - table[i]) * f)
            }
            out[j] = s
        }
        t += count * step
        // Keep the samples the next outputs still need.
        val keepFrom = maxOf(0, floor(t - half).toInt() - 1).coerceAtMost(b.size)
        buf = b.copyOfRange(keepFrom, b.size)
        t -= keepFrom
        return out
    }

    companion object {
        private const val ZEROS = 16
        private const val PHASES = 256
        /** A whole recording at once. */
        fun all(samples: FloatArray, rate: Int): FloatArray {
            if (rate == 16000) return samples
            val r = Resample16k(rate)
            val a = r.push(samples); val b = r.finish()
            return if (b.isEmpty()) a else a + b
        }
    }
}
