package io.github.jalam1001.lsb.chat

import io.github.jalam1001.lsb.rag.LlmCatalog

/**
 * Chat mode (v0.3.0): talk to the answer model directly, without searching the index, and attach a
 * picture or a PDF to ask about it. A document's passages closest to the question are kept so the
 * prompt fits the model's context; earlier turns are kept while they fit.
 */
object Chat {
    const val SYSTEM = "You are a helpful assistant that runs offline on the user's phone. Answer clearly and briefly. " +
        "When a document is attached, answer from it and say so when it does not contain the answer; quote page numbers when they help."
    const val PICTURE_SYSTEM = "You are a helpful assistant that runs offline on the user's phone. Answer clearly and briefly about the picture."

    data class Turn(val user: String, val assistant: String)

    /** One passage of an attached document, with where it is ("page 3"). */
    data class Passage(val text: String, val locator: String?)

    data class Document(val name: String, val pages: Int?, val passages: List<Passage>)

    private val stop = setOf("the", "and", "for", "are", "was", "with", "that", "this", "what", "which", "who", "how", "does", "did", "from",
        "about", "have", "has", "you", "your", "can", "could", "would", "there", "their", "they", "them", "into", "tell", "please", "give", "say")

    private fun words(s: String) = Regex("[\\p{L}\\p{N}]+").findAll(s.lowercase()).map { it.value }.filter { it.length >= 3 && it !in stop }.toList()

    /**
     * Picks passages for [question] within [budgetTokens], best first by meaning ([embed], when given) or by shared
     * words, always starting with the document's first passage (its title and start), returned in document order.
     */
    fun select(question: String, doc: Document, budgetTokens: Int, count: (String) -> Int,
               embed: ((List<String>) -> List<FloatArray>)? = null): List<Int> {
        val ps = doc.passages
        if (ps.isEmpty()) return emptyList()
        val scores: DoubleArray = if (embed != null) {
            val v = embed(listOf(question) + ps.map { it.text })
            DoubleArray(ps.size) { i -> dot(v[0], v[i + 1]) }
        } else {
            val q = words(question).toSet()
            val df = HashMap<String, Int>()
            val docs = ps.map { words(it.text) }
            for (d in docs) for (w in d.toSet()) df[w] = (df[w] ?: 0) + 1
            DoubleArray(ps.size) { i ->
                val tf = docs[i].groupingBy { it }.eachCount()
                q.sumOf { w -> val f = tf[w] ?: 0; if (f == 0) 0.0 else (1 + kotlin.math.ln(f.toDouble())) * kotlin.math.ln(1.0 + ps.size.toDouble() / (df[w] ?: 1)) }
            }
        }
        val order = listOf(0) + ps.indices.filter { it != 0 }.sortedByDescending { scores[it] }
        val chosen = ArrayList<Int>(); var used = 0
        for (i in order) {
            val t = count(block(ps[i])) + 4
            if (used + t > budgetTokens) { if (chosen.isEmpty()) continue else if (t > budgetTokens / 4) continue else break }
            chosen += i; used += t
        }
        return chosen.sorted()
    }

    private fun dot(a: FloatArray, b: FloatArray): Double { var s = 0.0; for (i in a.indices) s += a[i] * b[i]; return s }

    private fun block(p: Passage) = (p.locator?.let { "($it) " } ?: "") + p.text.trim()

    data class Prompt(val system: String, val user: String, val passages: List<Int>, val turnsKept: Int)

    /**
     * The prompt for [question]: the attached document's passages, then earlier turns (newest kept first) and the
     * question, within [contextTokens] less [answerTokens] for the reply.
     */
    fun prompt(question: String, history: List<Turn>, doc: Document?, count: (String) -> Int, contextTokens: Int, answerTokens: Int,
               embed: ((List<String>) -> List<FloatArray>)? = null, picture: Boolean = false): Prompt {
        val system = if (picture) PICTURE_SYSTEM else SYSTEM
        var room = contextTokens - answerTokens - count(system) - count(question) - 64
        val docBudget = if (doc != null) (room * 0.7).toInt() else 0
        val chosen = if (doc != null) select(question, doc, docBudget, count, embed) else emptyList()
        val docText = if (doc != null && chosen.isNotEmpty()) buildString {
            append("Attached document: ${doc.name}")
            doc.pages?.let { append(" ($it pages)") }
            append(". Passages from it:\n")
            for (i in chosen) append("\n").append(block(doc.passages[i])).append("\n")
        } else if (doc != null) "Attached document: ${doc.name}. No text could be read from it.\n" else ""
        room -= count(docText)
        val kept = ArrayList<Turn>()
        for (t in history.asReversed()) {
            val c = count(t.user) + count(t.assistant) + 12
            if (c > room) break
            kept.add(0, t); room -= c
        }
        val user = buildString {
            if (docText.isNotEmpty()) append(docText).append("\n")
            if (kept.isNotEmpty()) {
                append("Earlier in this chat:\n")
                for (t in kept) append("User: ").append(t.user.trim()).append("\nAssistant: ").append(LlmCatalog.withoutThinking(t.assistant).trim()).append("\n")
                append("\n")
            }
            if (docText.isNotEmpty() || kept.isNotEmpty()) append("Question: ")
            append(question.trim())
        }
        return Prompt(system, user, chosen, kept.size)
    }
}
