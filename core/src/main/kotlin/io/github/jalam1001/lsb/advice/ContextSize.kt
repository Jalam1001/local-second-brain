package io.github.jalam1001.lsb.advice

import io.github.jalam1001.lsb.rag.LlmCatalog

/**
 * Context size for the answer model on the phone (v0.4.1, the tester's drawing of Dec 26, "build both" on Dec 27):
 * how many tokens the model can read at once, its question, the passages and its answer included. Larger sizes keep
 * a longer cache of what was read, so they take more memory.
 */
object ContextSize {
    const val DEFAULT = 4096
    const val MIN = 2048
    const val MAX = 32768
    val CHOICES = listOf(4096, 8192, 16384, 24576, 32768)

    /**
     * Peak memory in MiB at each size in [CHOICES], measured with this app's llama.cpp on a GitHub server
     * (tools/ctx-probe/results.json, run 52020898698, Dec 26). The differences between sizes are the cache of what was read.
     */
    private val measured: Map<String, IntArray> = mapOf(
        "qwen3.5-4b-q4_k_m" to intArrayOf(5554, 5683, 5939, 6195, 6450),
        "qwen2.5-1.5b-instruct-q4_k_m" to intArrayOf(2082, 2121, 2347, 2571, 2795),
        "qwen2.5-0.5b-instruct-q4_k_m" to intArrayOf(760, 760, 811, 907, 1003),
        "lfm3-vl-2b-q4_k_m" to intArrayOf(2263, 2351, 2530, 2708, 2885),
        "lfm3-1.7b-q4_k_m" to intArrayOf(2263, 2352, 2529, 2708, 2885),
        "minicpm-v-4.6-q4_k_m" to intArrayOf(976, 1024, 1120, 1216, 1311),
        "minicpm5-2b-q4_k_m" to intArrayOf(2913, 3034, 3370, 3706, 4043),
        "gemma-4-e2b-q4_k_m" to intArrayOf(4473, 4545, 4693, 4836, 4981),
        "llama-3.2-3b-q4_k_m" to intArrayOf(4404, 4853, 5749, 6646, 7541),
        "phi-4-mini-q4_k_m" to intArrayOf(5352, 5864, 6888, 7911, 8936),
        "smollm3-3b-q4_k_m" to intArrayOf(4031, 4320, 4896, 5472, 6049),
        "granite-4.2-3b-q4_k_m" to intArrayOf(4336, 4656, 5297, 5937, 6578),
        "ministral-3-3b-q4_k_m" to intArrayOf(4602, 5019, 5852, 6684, 7516),
    )

    private const val MIB = 1_048_576L

    private fun perToken(v: IntArray): Long = (v.last() - v.first()).toLong() * MIB / (CHOICES.last() - CHOICES.first())

    /** For a model that was not measured (one added from Hugging Face): the most any measured model took, on the safe side. */
    private val unmeasuredPerToken: Long = measured.values.maxOf { perToken(it) }

    /** Memory one more token of context takes with [m]. */
    fun bytesPerToken(m: LlmCatalog.LlmModel): Long = measured[m.id]?.let(::perToken) ?: unmeasuredPerToken

    fun isMeasured(m: LlmCatalog.LlmModel) = m.id in measured

    /**
     * The memory [m] needs at [tokens] of context: the Models page's figure for the default 4,096 (its files plus about
     * 0.6 GB), plus what the larger cache added on the server. Only the increase is taken from the server, since a
     * server's total memory is not a phone's. Between measured sizes in a straight line; below 4,096 along the first
     * step. A model that was not measured adds as much as the most costly measured one, on the safe side.
     */
    fun memoryNeed(m: LlmCatalog.LlmModel, tokens: Int): Long {
        val base = PhoneAdvisor.memoryNeed(m.bytes)
        val v = measured[m.id] ?: return (base + unmeasuredPerToken * (tokens - DEFAULT)).coerceAtLeast(base * 9 / 10)
        val i = CHOICES.indexOfLast { it <= tokens }.coerceIn(0, CHOICES.size - 2)
        val x0 = CHOICES[i]; val x1 = CHOICES[i + 1]
        val mib = v[i] + (v[i + 1] - v[i]).toDouble() * (tokens - x0) / (x1 - x0) - v[0]
        return (base + (mib * MIB).toLong()).coerceAtLeast(base * 9 / 10)
    }

    fun fit(m: LlmCatalog.LlmModel, tokens: Int, ramBytes: Long): PhoneAdvisor.Fit {
        val need = memoryNeed(m, tokens); val b = PhoneAdvisor.budget(ramBytes)
        return when { ramBytes <= 0 || need <= b * 0.8 -> PhoneAdvisor.Fit.FITS; need <= b -> PhoneAdvisor.Fit.TIGHT; else -> PhoneAdvisor.Fit.TOO_LARGE }
    }

    /** Whether [m] at [tokens] fits in what is free right now: [freeBytes] plus what the loaded model gives back ([heldBytes]). */
    fun fitsNow(m: LlmCatalog.LlmModel, tokens: Int, freeBytes: Long, heldBytes: Long): Boolean = memoryNeed(m, tokens) <= freeBytes + heldBytes

    fun clamp(tokens: Int) = tokens.coerceIn(MIN, MAX)
}
