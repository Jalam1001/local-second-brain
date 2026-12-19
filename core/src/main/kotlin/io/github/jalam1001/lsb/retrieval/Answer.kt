package io.github.jalam1001.lsb.retrieval

import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.SourceType

/**
 * The answer written without the language model (PRD sections 8 and 9): a
 * summary of what the person has about the topic and where each file is,
 * assembled from the retrieved records, so it can only name files that
 * really exist in the index. It is used when no local language model is
 * installed, when the caller asks for it, and while the model is writing.
 * With a model installed, [io.github.jalam1001.lsb.rag.Rag] writes the answer.
 */
object Answer {
    data class Composed(val text: String, val found: Boolean)

    /** Below this confidence a result is shown as a weak match, and the summary says nothing clearly matches. */
    const val WEAK = 0.15f

    const val NEEDS_TOPIC = "Tell me what the files are about or what the pictures show, for example \"photos of a dog on a beach\" or \"notes about taxes\". " +
        "Words like \"good\" or \"nice\" don't describe content, so there is nothing to compare with your files."

    fun provenance(t: SourceType) = when (t) {
        SourceType.EXTRACTED -> "text extracted from the file"
        SourceType.METADATA -> "file metadata"
        SourceType.GENERATED -> "generated description"
        SourceType.VISUAL -> "visual content match (no text)"
    }

    private fun plural(n: Int, one: String, many: String = one + "s") = "$n " + if (n == 1) one else many

    private fun catName(c: Category, n: Int) = when (c) {
        Category.DOCUMENT -> plural(n, "document")
        Category.IMAGE -> plural(n, "image")
        Category.AUDIO -> plural(n, "audio file")
        Category.VIDEO -> plural(n, "video")
        Category.APK -> plural(n, "Android app package")
        Category.OTHER -> plural(n, "other file")
    }

    fun joinAnd(items: List<String>): String = when (items.size) {
        0 -> ""
        1 -> items[0]
        2 -> "${items[0]} and ${items[1]}"
        else -> items.dropLast(1).joinToString(", ") + " and " + items.last()
    }

    fun compose(q: ParsedQuery, hits: List<Hit>, indexEmpty: Boolean, modelsMissing: Boolean): Composed {
        val topic = q.subject.ifBlank { q.original }
        if (q.needsTopic) return Composed(NEEDS_TOPIC, false)
        if (indexEmpty) return Composed("Nothing has been indexed yet, so I can't answer. Add folders and start indexing first.", false)
        if (hits.isEmpty()) {
            val scope = if (q.categories.isEmpty()) "your indexed files" else "your indexed " + q.categories.joinToString(" or ") { catName(it, 2).substringAfter(' ') }
            val tail = if (modelsMissing) " Semantic search is off because the models are not installed, so only exact words were matched." else ""
            return Composed("I could not find anything about \"$topic\" in $scope.$tail", false)
        }
        val counts = hits.groupingBy { it.file.category }.eachCount().entries.sortedBy { it.key.ordinal }
        val summary = joinAnd(counts.map { catName(it.key, it.value) })
        // "What you have and where it is": the best files, grouped by the folder that holds them.
        val shown = hits.take(5)
        val byFolder = LinkedHashMap<String, MutableList<String>>()
        for (h in shown) byFolder.getOrPut(h.file.location.substringBeforeLast('/', "")) { ArrayList() } += h.file.name
        val where = byFolder.entries.joinToString(" ") { (folder, names) -> "In ${folder.ifBlank { "/" }}: ${joinAnd(names)}." }
        val more = if (hits.size > shown.size) " There ${if (hits.size - shown.size == 1) "is 1 more result" else "are ${hits.size - shown.size} more results"} below." else ""
        if (hits.all { it.score < WEAK })
            return Composed("Nothing clearly matches \"$topic\". The closest ${plural(hits.size, "file")} ($summary) are below, but they are weak matches. $where$more", true)
        return Composed("You have ${plural(hits.size, "file")} about \"$topic\": $summary. $where$more", true)
    }
}
