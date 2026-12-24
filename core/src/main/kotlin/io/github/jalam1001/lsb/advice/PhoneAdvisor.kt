package io.github.jalam1001.lsb.advice

import io.github.jalam1001.lsb.rag.LlmCatalog
import java.util.Locale

/**
 * "Recommended for this phone" (v0.3.0): reads memory, free storage and the chip, explains in plain
 * words how large a model the phone can run, and picks one model with a faster and a more accurate
 * alternative. Speeds measured on a real phone are quoted only for that phone.
 */
object PhoneAdvisor {
    data class Phone(val ramBytes: Long, val freeStorageBytes: Long, val chip: String?, val cores: Int, val maker: String? = null, val model: String? = null)

    enum class Fit { FITS, TIGHT, TOO_LARGE }

    data class Pick(val model: LlmCatalog.LlmModel, val fit: Fit, val why: String)

    data class Advice(
        val summary: String,
        val sizes: String,
        val quantization: String,
        val best: Pick?,
        val faster: Pick?,
        val moreAccurate: Pick?,
        val storageNote: String?,
        val measured: String?,
    )

    private const val GB = 1_000_000_000.0

    /** Memory a model takes while it runs: its files, plus about 0.6 GB for the context and the runtime. */
    fun memoryNeed(bytes: Long): Long = (bytes * 1.1 + 0.6 * GB).toLong()

    /** About half of a phone's memory is free for one app while Android and other apps keep the rest. */
    fun budget(ramBytes: Long): Long = ramBytes / 2

    fun fit(bytes: Long, ramBytes: Long): Fit {
        val need = memoryNeed(bytes); val b = budget(ramBytes)
        return when { need <= b * 0.8 -> Fit.FITS; need <= b -> Fit.TIGHT; else -> Fit.TOO_LARGE }
    }

    private fun gb(b: Long) = String.format(Locale.US, "%.1f GB", b / GB)
    private fun gbRam(b: Long) = String.format(Locale.US, "%.0f GB", Math.ceil(b / 1.073741824e9 - 0.3))

    /** Measured by the tester on a OnePlus 8 Pro (Snapdragon 865, 12 GB), Dec 19 and 20. */
    private val measured865 = mapOf(
        "qwen3.5-4b-q4_k_m" to "3.4 tokens per second",
        "lfm3-vl-2b-q4_k_m" to "9.8 tokens per second",
        "minicpm-v-4.6-q4_k_m" to "12.9 tokens per second",
    )

    // Only the built-in models, which were checked with this app: a model added from Hugging Face has not been, so it is never the pick.
    fun advise(p: Phone, candidates: List<LlmCatalog.LlmModel> = LlmCatalog.builtIn.filter { !it.translationOnly }): Advice {
        val b = budget(p.ramBytes)
        val fitting = candidates.filter { fit(it.bytes, p.ramBytes) != Fit.TOO_LARGE }
        val comfortable = fitting.filter { fit(it.bytes, p.ramBytes) == Fit.FITS }
        val storageOk = { m: LlmCatalog.LlmModel -> p.freeStorageBytes <= 0 || m.bytes + 300_000_000L <= p.freeStorageBytes }
        // Best: the most capable model that fits comfortably, picture reading preferred, since it also describes your photos.
        val pool = comfortable.filter(storageOk).ifEmpty { fitting.filter(storageOk) }
        val best = pool.sortedWith(compareByDescending<LlmCatalog.LlmModel> { it.vision }.thenByDescending { it.paramsBillions }.thenBy { it.bytes }).firstOrNull()
        val faster = best?.let { bm -> fitting.filter(storageOk).filter { it.id != bm.id && it.paramsBillions < bm.paramsBillions && it.paramsBillions > 0 }
            .sortedWith(compareByDescending<LlmCatalog.LlmModel> { it.vision == bm.vision }.thenByDescending { it.paramsBillions }).firstOrNull() }
        val accurate = best?.let { bm -> fitting.filter(storageOk).filter { it.id != bm.id && it.paramsBillions > bm.paramsBillions }
            .sortedBy { it.paramsBillions }.firstOrNull() }
        val chip = listOfNotNull(p.chip?.takeIf { it.isNotBlank() }?.let { chipName(it) }).firstOrNull()
        val summary = buildString {
            append("This phone has ${gbRam(p.ramBytes)} of memory")
            if (chip != null) append(" and a $chip")
            append(" with ${p.cores} processor cores")
            if (p.freeStorageBytes > 0) append(", and ${gb(p.freeStorageBytes)} of free storage")
            append(". About ${gb(b)} of memory is free for a model while it runs.")
        }
        val sizes = "A model needs about its file size in memory, plus about 0.6 GB while it writes. " +
            "On this phone that means model files up to about ${gb(((b * 0.8 - 0.6 * GB) / 1.1).toLong().coerceAtLeast(0))} run comfortably" +
            " and up to ${gb(((b - 0.6 * GB) / 1.1).toLong().coerceAtLeast(0))} at a squeeze. " +
            "Models are named by size in billions of parameters (1.5B, 4B): more parameters usually mean better answers but slower writing."
        val quant = "Files are compressed (quantized) to fewer bits per weight. Q4_K_M, about 4.5 bits, is the usual choice on phones: " +
            "about a quarter of the original size and close to it in quality. Q8_0 is almost the original but twice as large; Q2 and Q3 files are smaller and noticeably worse."
        fun pick(m: LlmCatalog.LlmModel, why: String) = Pick(m, fit(m.bytes, p.ramBytes), why)
        val bestPick = best?.let { pick(it, (if (it.vision) "Reads pictures and writes answers" else "Writes answers") + "; the largest model that fits this phone comfortably (${gb(it.bytes)} download).") }
        val fasterPick = faster?.let { pick(it, "Smaller (${String.format(Locale.US, "%.1f", it.paramsBillions)}B), so it writes faster; answers are a little less careful (${gb(it.bytes)} download).") }
        val accuratePick = accurate?.let { pick(it, "Larger (${String.format(Locale.US, "%.1f", it.paramsBillions)}B), so answers can be better, but slower" +
            (if (fit(it.bytes, p.ramBytes) == Fit.TIGHT) " and it uses most of the free memory" else "") + " (${gb(it.bytes)} download).") }
        val storageNote = if (p.freeStorageBytes > 0 && candidates.any { !storageOk(it) && fit(it.bytes, p.ramBytes) != Fit.TOO_LARGE })
            "Some models that would fit in memory need more free storage than this phone has now." else null
        val m865 = if (p.chip?.uppercase()?.contains("SM8250") == true || p.chip?.contains("865") == true)
            "Measured on a OnePlus 8 Pro with the same chip: " + measured865.mapNotNull { (id, s) -> LlmCatalog.byId(id)?.let { "${it.displayName.substringBefore(" (")} $s" } }.joinToString("; ") + "."
        else null
        return Advice(summary, sizes, quant, bestPick, fasterPick, accuratePick, storageNote, m865)
    }

    /** A chip code as people know it, where we know it. */
    fun chipName(code: String): String {
        val c = code.uppercase().trim()
        val known = mapOf(
            "SM8250" to "Snapdragon 865", "SM8350" to "Snapdragon 888", "SM8450" to "Snapdragon 8 Gen 1", "SM8475" to "Snapdragon 8+ Gen 1",
            "SM8550" to "Snapdragon 8 Gen 2", "SM8650" to "Snapdragon 8 Gen 3", "SM8750" to "Snapdragon 8 Elite",
            "SM6375" to "Snapdragon 695", "SM7325" to "Snapdragon 778G", "MT6789" to "Helio G99", "MT6769" to "Helio G85",
        )
        return known[c]?.let { "$it ($code)" } ?: "chip $code"
    }
}
