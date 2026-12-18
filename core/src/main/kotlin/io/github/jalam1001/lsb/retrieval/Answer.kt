package io.github.jalam1001.lsb.retrieval

import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.SourceType

/**
 * Conversational answer composition (PRD sections 8 and 9). v0.1 does not use
 * a generative language model: the answer sentence is assembled from the
 * retrieved records, so it can only name files that really exist in the
 * index. The sentence itself is marked as generated; the evidence it cites is
 * verified file content or metadata.
 */
object Answer {
    data class Composed(val text: String, val found: Boolean)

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

    fun compose(q: ParsedQuery, hits: List<Hit>, indexEmpty: Boolean, modelsMissing: Boolean): Composed {
        val topic = q.subject.ifBlank { q.original }
        if (indexEmpty) return Composed("Nothing has been indexed yet, so I can't answer. Add folders and start indexing first.", false)
        if (hits.isEmpty()) {
            val scope = if (q.categories.isEmpty()) "your indexed files" else "your indexed " + q.categories.joinToString(" or ") { catName(it, 2).substringAfter(' ') }
            val tail = if (modelsMissing) " Semantic search is off because the models are not installed, so only exact words were matched." else ""
            return Composed("I could not find anything about \"$topic\" in $scope.$tail", false)
        }
        val counts = hits.groupingBy { it.file.category }.eachCount().entries.sortedBy { it.key.ordinal }
        val summary = counts.joinToString(", ") { catName(it.key, it.value) }
        val names = hits.take(3).joinToString(", ") { it.file.name }
        val more = if (hits.size > 3) " and ${hits.size - 3} more" else ""
        return Composed("I found ${plural(hits.size, "item")} about \"$topic\": $summary. Best matches: $names$more. Each result lists the file it came from.", true)
    }
}
