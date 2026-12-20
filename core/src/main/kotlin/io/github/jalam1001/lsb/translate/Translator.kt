package io.github.jalam1001.lsb.translate

import io.github.jalam1001.lsb.rag.LanguageModel
import io.github.jalam1001.lsb.rag.LlmCatalog

/**
 * The translator (v0.3.0): typed text, or the text read from a picture or PDF, translated on the phone
 * by the answer model or a translation model. The 11 languages were chosen by the tester on Dec 20.
 */
object Translator {
    data class Language(val code: String, val english: String, val native: String, val rtl: Boolean = false, val chinese: String)

    val languages = listOf(
        Language("en", "English", "English", chinese = "英语"),
        Language("es", "Spanish", "Español", chinese = "西班牙语"),
        Language("zh", "Chinese", "中文", chinese = "中文"),
        Language("hi", "Hindi", "हिन्दी", chinese = "印地语"),
        Language("ar", "Arabic", "العربية", rtl = true, chinese = "阿拉伯语"),
        Language("fr", "French", "Français", chinese = "法语"),
        Language("pt", "Portuguese", "Português", chinese = "葡萄牙语"),
        Language("ru", "Russian", "Русский", chinese = "俄语"),
        Language("ja", "Japanese", "日本語", chinese = "日语"),
        Language("de", "German", "Deutsch", chinese = "德语"),
        Language("ko", "Korean", "한국어", chinese = "韩语"),
    )

    fun byCode(code: String?): Language? = languages.firstOrNull { it.code.equals(code?.trim(), true) }

    /** How a model wants to be asked. */
    enum class Kind { GENERAL, HY_MT, TRANSLATE_GEMMA }

    fun kindOf(modelId: String, name: String = ""): Kind {
        val s = "$modelId $name".lowercase()
        return when {
            "hy-mt" in s || "hunyuan-mt" in s -> Kind.HY_MT
            "translategemma" in s -> Kind.TRANSLATE_GEMMA
            else -> Kind.GENERAL
        }
    }

    const val GENERAL_SYSTEM = "You are a translator. Translate the user's text faithfully, keeping its meaning and tone. Write only the translation."

    /**
     * System and user text for one piece. GENERAL is the app's own prompt; HY_MT follows the Hy-MT2 model page
     * (Chinese prompt when Chinese is involved, no system turn); TRANSLATE_GEMMA is what TranslateGemma's own
     * chat template writes (tools/translate-probe, rendered from the GGUF file).
     */
    fun prompt(kind: Kind, from: Language, to: Language, text: String): Pair<String, String> = when (kind) {
        Kind.GENERAL -> GENERAL_SYSTEM to "Translate this text from ${from.english} to ${to.english}. Write only the ${to.english} translation.\n\n$text"
        Kind.HY_MT -> "" to (if (from.code == "zh" || to.code == "zh") "将以下文本翻译为${to.chinese}，注意只需要输出翻译后的结果，不要额外解释：\n\n$text"
            else "Translate the following text into ${to.english}. Note that you should only output the translated result without any additional explanation:\n\n$text")
        Kind.TRANSLATE_GEMMA -> "" to gemmaPrompt(from, to, text)
    }

    fun gemmaPrompt(from: Language, to: Language, text: String) =
        "You are a professional ${from.english} (${from.code}) to ${to.english} (${to.code}) translator. Your goal is to accurately convey the meaning and nuances " +
            "of the original ${from.english} text while adhering to ${to.english} grammar, vocabulary, and cultural sensitivities.\n" +
            "Produce only the ${to.english} translation, without any additional explanations or commentary. Please translate the following ${from.english} text into ${to.english}:\n\n\n$text"

    // ---- language detection: by script, then by common words for the Latin-script languages ----

    private val latinWords = mapOf(
        "en" to setOf("the", "and", "is", "are", "of", "to", "in", "that", "it", "you", "for", "with", "this", "was", "on", "have", "be", "not", "what", "my"),
        "es" to setOf("el", "la", "los", "las", "de", "que", "y", "en", "es", "un", "una", "por", "con", "para", "del", "está", "no", "se", "lo", "muy", "pero"),
        "fr" to setOf("le", "la", "les", "des", "et", "est", "un", "une", "que", "pour", "dans", "pas", "avec", "du", "je", "vous", "il", "elle", "nous", "ce", "sur", "au"),
        "pt" to setOf("o", "a", "os", "as", "de", "que", "e", "em", "um", "uma", "para", "com", "não", "do", "da", "é", "você", "no", "na", "mais", "por", "isso"),
        "de" to setOf("der", "die", "das", "und", "ist", "nicht", "ich", "sie", "es", "ein", "eine", "mit", "für", "auf", "den", "dem", "zu", "wir", "auch", "sind"),
    )

    /** The language of [text] among the 11, or null when it cannot tell (too little text, or another language). */
    fun detect(text: String): Language? {
        var latin = 0; var han = 0; var kana = 0; var hangul = 0; var cyr = 0; var arab = 0; var deva = 0
        for (ch in text) {
            if (!Character.isLetter(ch)) continue
            when (Character.UnicodeScript.of(ch.code)) {
                Character.UnicodeScript.LATIN -> latin++
                Character.UnicodeScript.HAN -> han++
                Character.UnicodeScript.HIRAGANA, Character.UnicodeScript.KATAKANA -> kana++
                Character.UnicodeScript.HANGUL -> hangul++
                Character.UnicodeScript.CYRILLIC -> cyr++
                Character.UnicodeScript.ARABIC -> arab++
                Character.UnicodeScript.DEVANAGARI -> deva++
                else -> {}
            }
        }
        val counts = mapOf("latin" to latin, "cjk" to han + kana, "ko" to hangul, "ru" to cyr, "ar" to arab, "hi" to deva)
        val top = counts.maxByOrNull { it.value } ?: return null
        if (top.value < 2) return null
        return when (top.key) {
            "cjk" -> if (kana * 10 >= han + kana) byCode("ja") else byCode("zh")
            "latin" -> latinLanguage(text)
            else -> byCode(top.key)
        }
    }

    private fun latinLanguage(text: String): Language? {
        val lower = text.lowercase()
        val words = Regex("[\\p{L}']+").findAll(lower).map { it.value }.toList()
        if (words.isEmpty()) return null
        val score = latinWords.mapValues { (_, set) -> words.count { it in set }.toDouble() }.toMutableMap()
        // Letters that only one or two of the five use.
        fun add(code: String, chars: String, w: Double) { score[code] = score.getValue(code) + lower.count { it in chars } * w }
        add("es", "ñ¿¡", 3.0); add("pt", "ãõ", 3.0); add("de", "ßäöü", 2.0); add("fr", "èêëîœûù", 1.5); add("fr", "ç", 0.7); add("pt", "ç", 0.7)
        val best = score.maxByOrNull { it.value } ?: return null
        if (best.value <= 0.0) return if (words.size >= 3) byCode("en") else null
        return byCode(best.key)
    }

    // ---- long text in pieces ----

    /** Splits [text] into pieces of at most [maxTokens], at paragraph, then sentence boundaries. */
    fun pieces(text: String, maxTokens: Int, count: (String) -> Int): List<String> {
        val out = ArrayList<String>()
        val cur = StringBuilder()
        fun flush() { if (cur.isNotBlank()) out += cur.toString().trim(); cur.clear() }
        val paragraphs = text.replace("\r\n", "\n").split(Regex("\n\\s*\n")).map { it.trim() }.filter { it.isNotEmpty() }
        for (p in paragraphs) {
            val parts = if (count(p) <= maxTokens) listOf(p) else p.split(Regex("(?<=[.!?。！？])\\s*")).filter { it.isNotBlank() }
            for (s in parts) {
                val piece = if (count(s) > maxTokens) hardSplit(s, maxTokens, count) else listOf(s)
                for (x in piece) {
                    val joined = if (cur.isEmpty()) x else cur.toString() + (if (parts.size == 1) "\n\n" else " ") + x
                    if (cur.isNotEmpty() && count(joined) > maxTokens) { flush(); cur.append(x) } else { cur.clear(); cur.append(joined) }
                }
            }
            flush()
        }
        return out
    }

    private fun hardSplit(s: String, maxTokens: Int, count: (String) -> Int): List<String> {
        val out = ArrayList<String>(); var rest = s
        while (rest.isNotEmpty()) {
            var n = rest.length
            while (n > 1 && count(rest.substring(0, n)) > maxTokens) n = n * 3 / 4
            out += rest.substring(0, n); rest = rest.substring(n)
        }
        return out
    }

    /** What a model writes around the translation and should not be shown. */
    fun clean(raw: String): String {
        var t = LlmCatalog.withoutThinking(raw).trim()
        t = t.replace(Regex("^(?i)(translation|translated text|here is the translation)[^:\\n]{0,40}:\\s*"), "")
        if (t.length >= 2 && t.first() == '"' && t.last() == '"' && t.count { it == '"' } == 2) t = t.substring(1, t.length - 1)
        return t.trim()
    }

    data class Result(val text: String, val from: Language, val detected: Boolean, val to: Language, val pieces: Int,
                      val outputTokens: Int, val generateMillis: Long, val millis: Long, val stopped: Boolean)

    /**
     * Translates [text] with [model]. [from] null detects the language. [onText] gets the translation so far and
     * returns false to stop. Long text is translated piece by piece.
     */
    fun translate(model: LanguageModel, kind: Kind, text: String, from: Language?, to: Language,
                  onText: ((String) -> Boolean)? = null): Result {
        val t0 = System.currentTimeMillis()
        val src = from ?: detect(text) ?: byCode("en")!!
        val budget = (model.contextTokens / 3).coerceIn(200, 1200)
        val parts = pieces(text, budget, model::countTokens)
        val done = StringBuilder()
        var outTokens = 0; var genMs = 0L; var stopped = false
        for ((i, p) in parts.withIndex()) {
            if (src.code == to.code) { if (done.isNotEmpty()) done.append("\n\n"); done.append(p); continue }
            val (system, user) = prompt(kind, src, to, p)
            val before = done.toString()
            val g = model.generate(system, user, (budget * 2).coerceAtMost(model.contextTokens / 2)) { so ->
                val keep = onText?.invoke((if (before.isEmpty()) "" else "$before\n\n") + clean(so)) ?: true
                if (!keep) stopped = true
                keep
            }
            outTokens += g.stats.outputTokens; genMs += g.stats.generateMillis
            if (done.isNotEmpty()) done.append("\n\n")
            done.append(clean(g.text))
            if (stopped && i < parts.lastIndex) break
        }
        return Result(done.toString(), src, from == null, to, parts.size, outTokens, genMs, System.currentTimeMillis() - t0, stopped)
    }
}
