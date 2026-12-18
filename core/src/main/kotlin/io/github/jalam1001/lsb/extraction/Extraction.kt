package io.github.jalam1001.lsb.extraction

import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.FileRecord
import java.io.InputStream

/** Decoded image pixels (packed ARGB, row-major). */
class Rgb(val width: Int, val height: Int, val argb: IntArray)

/** Something to embed in the visual space, with its position in the file. */
class VisualItem(val locator: String?, val pixels: () -> Rgb?)

/** Everything an extractor produced for one file. */
class Extraction(
    val metadata: Map<String, String>,
    val chunks: List<Chunk>,
    val visuals: List<VisualItem> = emptyList(),
    /** Non-fatal problems worth showing (e.g. "no text layer found"). */
    val warnings: List<String> = emptyList(),
)

/** Read-only access to the file being extracted and its neighbours. */
interface FileAccess {
    fun open(location: String): InputStream
    fun exists(location: String): Boolean
    /** Reads at most [max] bytes. */
    fun readBytes(location: String, max: Int): ByteArray = open(location).use { s ->
        val out = java.io.ByteArrayOutputStream()
        val buf = ByteArray(64 * 1024)
        var total = 0
        while (total < max) {
            val n = s.read(buf, 0, minOf(buf.size, max - total))
            if (n < 0) break
            out.write(buf, 0, n); total += n
        }
        out.toByteArray()
    }
}

/** Processing limits (PRD section 15: configurable processing limits). */
data class Limits(
    val maxDocumentBytes: Long = 64L * 1024 * 1024,
    val maxImageBytes: Long = 64L * 1024 * 1024,
    val maxTextChars: Int = 2_000_000,
    val maxChunksPerFile: Int = 400,
    val chunkWords: Int = 150,
    val chunkOverlapWords: Int = 30,
    val videoFrames: Int = 4,
)

/** An information extraction module for one category (PRD section 11, item 4). */
interface Extractor {
    fun supports(format: String): Boolean
    fun extract(file: FileRecord, access: FileAccess, limits: Limits): Extraction
}

class UnsupportedFormatException(msg: String) : Exception(msg)

/** Reads files directly from the local filesystem by absolute path. */
object LocalFileAccess : FileAccess {
    override fun open(location: String): InputStream = java.io.File(location).inputStream()
    override fun exists(location: String) = java.io.File(location).isFile
}
