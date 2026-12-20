package io.github.jalam1001.lsb.rag

import io.github.jalam1001.lsb.engine.AnswerMode
import io.github.jalam1001.lsb.engine.SecondBrain
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.inference.PictureDescriber

/**
 * The test bench: every chosen answer model gets the same questions over the same
 * search results and describes the same pictures, so models can be compared on this
 * device by time, memory and what they wrote. The person rates answers afterwards;
 * ratings are kept with the results.
 */
class ModelBench(private val brain: SecondBrain) {
    data class Picture(val fileId: Long, val name: String, val load: () -> Rgb?)

    data class Row(
        val model: String,
        val kind: String,          // "load", "answer", "describe" or "translate"
        val input: String,
        val ok: Boolean,
        val text: String = "",
        val millis: Long = 0,
        val promptTokens: Int = 0,
        val outputTokens: Int = 0,
        val outputTokensPerSecond: Double = 0.0,
        val prefillTokensPerSecond: Double = 0.0,
        val peakMemoryMb: Long = 0,
        val cited: List<Int> = emptyList(),
        val citesFirstResult: Boolean = false,
        val citedByApp: Boolean = false,
        val stoppedByLimit: Boolean = false,
        val error: String? = null,
        val rating: Int? = null,   // the person's verdict: 1 good, 0 so-so, -1 wrong
        /** For a translation: whether the check word (Friday in the target language) is in it. */
        val checkPassed: Boolean? = null,
    ) {
        fun toMap(): Map<String, Any?> = mapOf(
            "model" to model, "kind" to kind, "input" to input, "ok" to ok, "text" to text, "ms" to millis,
            "prompt_tokens" to promptTokens, "output_tokens" to outputTokens,
            "output_tokens_per_s" to Math.round(outputTokensPerSecond * 10) / 10.0, "prefill_tokens_per_s" to Math.round(prefillTokensPerSecond * 10) / 10.0,
            "peak_memory_mb" to peakMemoryMb, "cited" to cited, "cites_first_result" to citesFirstResult, "cited_by_app" to citedByApp,
            "stopped_by_limit" to stoppedByLimit, "error" to error, "rating" to rating, "check_passed" to checkPassed,
        )
    }

    /** What one model needs for the bench: its answer model loaded, and its picture reader if it has one. */
    data class Loaded(val model: LanguageModel?, val describer: PictureDescriber?)

    /**
     * Runs the bench. [use] switches the app to a model and loads it; [memoryMb] reads the
     * app's memory use; [progress] gets a line for each step. Returns one row per step.
     */
    fun run(
        models: List<String>,
        questions: List<String>,
        pictures: List<Picture>,
        use: (String) -> Loaded,
        memoryMb: () -> Long = { 0 },
        progress: (String) -> Unit = {},
        cancelled: () -> Boolean = { false },
        translations: List<Translation> = emptyList(),
    ): List<Row> {
        val rows = ArrayList<Row>()
        for (id in models) {
            if (cancelled()) break
            progress("$id: loading")
            val (loadMs, loaded) = timed { runCatching { use(id) }.getOrElse { Loaded(null, null) } }
            rows += Row(id, "load", "", loaded.model != null, millis = loadMs, peakMemoryMb = memoryMb(),
                error = if (loaded.model == null) "the model did not load" else null)
            if (loaded.model == null) continue
            val only = LlmCatalog.byId(id)?.translationOnly == true
            for (q in if (only) emptyList() else questions) {
                if (cancelled()) break
                progress("$id: $q")
                rows += peak(memoryMb) { answer(id, q) }
            }
            val d = loaded.describer
            for (p in if (only) emptyList() else pictures) {
                if (cancelled() || d == null) break
                progress("$id: describing ${p.name}")
                rows += peak(memoryMb) { describe(id, p, d) }
            }
            for (t in translations) {
                if (cancelled()) break
                progress("$id: translating into ${t.to.english}")
                rows += peak(memoryMb) { translate(id, loaded.model, t) }
            }
        }
        return rows
    }

    /** One translation for the bench, with words of which one must appear (the check). */
    data class Translation(val text: String, val from: io.github.jalam1001.lsb.translate.Translator.Language,
                           val to: io.github.jalam1001.lsb.translate.Translator.Language, val expect: List<String>)

    private fun translate(id: String, model: LanguageModel, t: Translation): Row {
        val t0 = System.currentTimeMillis()
        return try {
            val m = LlmCatalog.byId(id)
            val r = io.github.jalam1001.lsb.translate.Translator.translate(model, io.github.jalam1001.lsb.translate.Translator.kindOf(id, m?.displayName ?: ""), t.text, t.from, t.to)
            val pass = t.expect.isEmpty() || t.expect.any { r.text.lowercase().contains(it) }
            Row(id, "translate", "${t.from.code}->${t.to.code}: ${t.text}", r.text.isNotBlank(), r.text, System.currentTimeMillis() - t0,
                outputTokens = r.outputTokens, outputTokensPerSecond = if (r.generateMillis > 0) r.outputTokens * 1000.0 / r.generateMillis else 0.0, checkPassed = pass)
        } catch (e: Throwable) {
            Row(id, "translate", "${t.from.code}->${t.to.code}: ${t.text}", false, millis = System.currentTimeMillis() - t0, error = e.message ?: e.toString())
        }
    }

    private fun answer(id: String, q: String): Row {
        val t0 = System.currentTimeMillis()
        return try {
            val r = brain.query(q, conversation = "bench:$id", mode = AnswerMode.LLM)
            val rag = r.rag
            if (rag == null) Row(id, "answer", q, false, r.answer, System.currentTimeMillis() - t0, error = r.llmNote ?: "no answer from the model")
            else Row(id, "answer", q, true, rag.text, System.currentTimeMillis() - t0, rag.stats.promptTokens, rag.stats.outputTokens,
                rag.stats.outputTokensPerSecond, rag.stats.prefillTokensPerSecond, cited = rag.cited, citesFirstResult = 1 in rag.cited,
                citedByApp = rag.addedCitations.isNotEmpty(), stoppedByLimit = rag.stoppedByLimit)
        } catch (e: Throwable) {
            Row(id, "answer", q, false, millis = System.currentTimeMillis() - t0, error = e.message ?: e.toString())
        }
    }

    private fun describe(id: String, p: Picture, d: PictureDescriber): Row {
        val t0 = System.currentTimeMillis()
        return try {
            val img = p.load() ?: return Row(id, "describe", p.name, false, error = "picture could not be read")
            val r = d.describe(img) ?: return Row(id, "describe", p.name, false, millis = System.currentTimeMillis() - t0, error = "no description")
            Row(id, "describe", p.name, true, r.text, r.millis, promptTokens = r.imageTokens, outputTokens = r.outputTokens)
        } catch (e: Throwable) {
            Row(id, "describe", p.name, false, millis = System.currentTimeMillis() - t0, error = e.message ?: e.toString())
        }
    }

    private inline fun <T> timed(f: () -> T): Pair<Long, T> { val t0 = System.currentTimeMillis(); val v = f(); return (System.currentTimeMillis() - t0) to v }

    /** Runs [f] while sampling memory every 250 ms; the row gets the highest reading. */
    private fun peak(memoryMb: () -> Long, f: () -> Row): Row {
        val top = java.util.concurrent.atomic.AtomicLong(runCatching { memoryMb() }.getOrDefault(0))
        val running = java.util.concurrent.atomic.AtomicBoolean(true)
        val sampler = Thread {
            while (running.get()) {
                runCatching { memoryMb() }.getOrNull()?.let { m -> top.accumulateAndGet(m) { a, b -> maxOf(a, b) } }
                try { Thread.sleep(250) } catch (_: InterruptedException) { break }
            }
        }.apply { isDaemon = true; start() }
        val row = try { f() } finally { running.set(false); sampler.interrupt() }
        return row.copy(peakMemoryMb = maxOf(top.get(), runCatching { memoryMb() }.getOrDefault(0)))
    }

    companion object {
        /** Questions asked when the person gives none: they touch pictures, documents and screenshots. */
        val DEFAULT_QUESTIONS = listOf(
            "Find a picture of a flower",
            "Which documents mention a payment or an invoice, and how much?",
            "What do my screenshots show?",
        )

        /** The translation check of the v0.3.0 comparison: one sentence from English into each of the other 10 languages. */
        val DEFAULT_TRANSLATIONS: List<Translation> by lazy {
            val T = io.github.jalam1001.lsb.translate.Translator
            val friday = mapOf("es" to listOf("viernes"), "zh" to listOf("星期五", "周五", "礼拜五", "週五"), "hi" to listOf("शुक्रवार"), "ar" to listOf("الجمعة", "جمعة"),
                "fr" to listOf("vendredi"), "pt" to listOf("sexta"), "ru" to listOf("пятниц"), "ja" to listOf("金曜"), "de" to listOf("freitag"), "ko" to listOf("금요일"))
            friday.map { (c, w) -> Translation("The meeting is on Friday at three in the afternoon.", T.byCode("en")!!, T.byCode(c)!!, w) }
        }

        /** Per-model totals for the comparison table. */
        fun summary(rows: List<Row>): List<Map<String, Any?>> = rows.groupBy { it.model }.map { (m, rs) ->
            val answers = rs.filter { it.kind == "answer" && it.ok }
            val pics = rs.filter { it.kind == "describe" && it.ok }
            val rated = rs.mapNotNull { it.rating }
            mapOf(
                "model" to m,
                "loaded" to (rs.firstOrNull { it.kind == "load" }?.ok == true),
                "load_ms" to rs.firstOrNull { it.kind == "load" }?.millis,
                "answers" to answers.size, "answers_asked" to rs.count { it.kind == "answer" },
                "answer_ms_median" to median(answers.map { it.millis }),
                "output_tokens_per_s_median" to median(answers.map { Math.round(it.outputTokensPerSecond * 10) }).let { if (it == null) null else it / 10.0 },
                "cites_first_result" to answers.count { it.citesFirstResult },
                "cited_by_model" to answers.count { it.cited.isNotEmpty() && !it.citedByApp },
                "descriptions" to pics.size, "describe_ms_median" to median(pics.map { it.millis }),
                "peak_memory_mb" to rs.maxOfOrNull { it.peakMemoryMb },
                "translations" to rs.count { it.kind == "translate" && it.ok }, "translations_checked" to rs.count { it.kind == "translate" && it.checkPassed == true },
                "translate_ms_median" to median(rs.filter { it.kind == "translate" && it.ok }.map { it.millis }),
                "rated" to rated.size, "rating_score" to if (rated.isEmpty()) null else rated.sum(),
            )
        }

        private fun median(xs: List<Long>): Long? = if (xs.isEmpty()) null else xs.sorted().let { s -> if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2 }
    }
}
