package io.github.jalam1001.lsb.voice

/**
 * Mono sound at any rate to 16 kHz, a block at a time (v0.5.0: TinyASR takes 16 kHz, and a whole recording is read
 * piece by piece, so the sound never has to be held at once). Going down, each output sample is the mean of the input
 * samples around it (a box filter as wide as the step, which keeps most of the noise above 8 kHz out); going up it is
 * read between its two neighbours.
 */
class Resample16k(private val rate: Int) {
    private val step = rate / 16000.0
    private var pos = 0.0            // position of the next output sample, in input samples from the start of [tail]
    private var tail = FloatArray(0) // input samples kept from the last block

    /** The 16 kHz samples that [input] (its first [n] samples) completes. */
    fun push(input: FloatArray, n: Int = input.size): FloatArray {
        if (rate == 16000) return input.copyOf(n)
        val buf = FloatArray(tail.size + n)
        tail.copyInto(buf); input.copyInto(buf, tail.size, 0, n)
        val half = if (step > 1.0) step / 2 else 0.0
        val out = FloatArray(((buf.size - pos - half - 1) / step).toInt().coerceAtLeast(0) + 1)
        var k = 0
        while (pos + half + 1 < buf.size && k < out.size) {
            out[k++] = if (step > 1.0) {
                val a = maxOf(0, (pos - half).toInt()); val b = minOf(buf.size - 1, (pos + half).toInt())
                var s = 0f; for (i in a..b) s += buf[i]; s / (b - a + 1)
            } else {
                val i = pos.toInt(); val f = (pos - i).toFloat()
                buf[i] * (1 - f) + buf[i + 1] * f
            }
            pos += step
        }
        // Keep what the next output samples still need.
        val keepFrom = maxOf(0, (pos - half).toInt() - 1).coerceAtMost(buf.size)
        tail = buf.copyOfRange(keepFrom, buf.size)
        pos -= keepFrom
        return out.copyOf(k)
    }

    companion object {
        /** A whole recording at once. */
        fun all(samples: FloatArray, rate: Int): FloatArray = if (rate == 16000) samples else Resample16k(rate).push(samples)
    }
}
