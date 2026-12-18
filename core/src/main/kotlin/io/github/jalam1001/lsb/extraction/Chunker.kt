package io.github.jalam1001.lsb.extraction

import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.SourceType

/** Splits text into overlapping word windows suitable for a 256-token sentence encoder. */
object Chunker {
    /** A span of text with a human-readable section label (page number etc.). */
    data class Section(val label: String?, val text: String)

    fun chunk(
        sections: List<Section>,
        limits: Limits,
        startOrdinal: Int = 0,
        sourceType: SourceType = SourceType.EXTRACTED,
    ): List<Chunk> {
        val out = ArrayList<Chunk>()
        var ordinal = startOrdinal
        val size = limits.chunkWords.coerceAtLeast(20)
        val step = (size - limits.chunkOverlapWords).coerceAtLeast(10)
        for (s in sections) {
            val words = s.text.split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) continue
            var start = 0
            var part = 1
            val multi = words.size > size
            while (start < words.size) {
                if (out.size >= limits.maxChunksPerFile) return out
                val end = minOf(words.size, start + size)
                val text = words.subList(start, end).joinToString(" ")
                val loc = buildString {
                    if (s.label != null) append(s.label)
                    if (multi) {
                        if (isNotEmpty()) append(", ")
                        append("passage ").append(part)
                    }
                }.ifEmpty { null }
                out += Chunk(ordinal = ordinal++, sourceType = sourceType, locator = loc, text = text)
                if (end == words.size) break
                start += step; part++
            }
        }
        return out
    }
}
