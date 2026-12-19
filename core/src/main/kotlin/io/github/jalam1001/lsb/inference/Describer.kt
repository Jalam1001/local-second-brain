package io.github.jalam1001.lsb.inference

import io.github.jalam1001.lsb.extraction.Rgb

/** A description of one picture, written on the device by a vision language model. */
data class Description(val text: String, val millis: Long, val imageTokens: Int, val outputTokens: Int)

/**
 * Writes a short description of a picture (what it shows, and the main text in it), so
 * pictures can be found by words, shown with a description, and read by the answer model.
 * The app's implementation runs Qwen3.5 4B with its image part in llama.cpp.
 */
interface PictureDescriber {
    val id: String
    fun describe(img: Rgb): Description?

    companion object {
        /** Kept short so a picture costs few output tokens on a phone; text in the picture is read by OCR separately. */
        const val PROMPT = "Describe this picture in one or two plain sentences: what it shows, where, and any notable objects, people or animals. " +
            "Mention the kind of picture (photo, screenshot, drawing, chart, document). Say only what is there, not what is missing. Do not guess names you cannot see."
        const val SYSTEM = "You describe pictures from a person's phone so they can find them later by searching. Be factual and brief."

        /**
         * The words a description is searched by: without sentences about what is absent
         * ("There are no people or animals visible"), which would match requests about people or animals.
         */
        fun forSearch(desc: String): String {
            val absent = Regex(",?\\s*(with |and )?(there (are|is) )?(no|without) (visible )?(people|persons?|animals?|humans?|text)( or (animals?|people|text))?( are| is)?( visible| present| shown)?( in the (picture|image|photo|scene))?(?=[,.;!?]|$)",
                RegexOption.IGNORE_CASE)
            val kept = desc.split(Regex("(?<=[.!?])\\s+")).mapNotNull { sentence ->
                val t = sentence.trim()
                if (Regex("^(there (are|is) no|no (people|persons?|animals?|humans?|text)\\b)", RegexOption.IGNORE_CASE).containsMatchIn(t)) null
                else t.replace(absent, "").trim().takeIf { it.any(Char::isLetter) }
            }.joinToString(" ").trim()
            return kept.ifEmpty { desc }
        }

        /** Removes thinking blocks, chat markers and line noise from a model's description. */
        fun clean(raw: String): String = raw.replace(Regex("(?s)<think>.*?</think>"), " ").replace(Regex("<\\|[^|>]*\\|>"), " ")
            .replace(Regex("\\s+"), " ").trim().take(600)
    }
}
