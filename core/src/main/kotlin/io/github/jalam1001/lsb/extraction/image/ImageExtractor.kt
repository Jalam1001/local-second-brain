package io.github.jalam1001.lsb.extraction.image

import io.github.jalam1001.lsb.extraction.Extraction
import io.github.jalam1001.lsb.extraction.Extractor
import io.github.jalam1001.lsb.extraction.FileAccess
import io.github.jalam1001.lsb.extraction.Limits
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.extraction.UnsupportedFormatException
import io.github.jalam1001.lsb.extraction.VisualItem
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.SourceType

/** Platform image services: decoding and metadata (EXIF) reading. */
interface ImagePlatform {
    /** Width, height and EXIF fields such as date_taken, camera_make, camera_model, orientation. */
    fun metadata(location: String): Map<String, String>
    /** Decodes the image, downsampled so that its short side is at least [minShortSide] (if large enough). Null if undecodable. */
    fun decode(location: String, minShortSide: Int): Rgb?
}

/**
 * Image extraction (PRD section 5.2): metadata as text, and the pixels for a
 * CLIP visual embedding so images can be found by describing what they show.
 */
class ImageExtractor(
    private val platform: ImagePlatform,
    /** Reads text in the picture (screenshots, signs, papers); null when the OCR model is not installed. */
    private val ocr: () -> io.github.jalam1001.lsb.inference.TextReader? = { null },
) : Extractor {
    override fun supports(format: String) = format in setOf("jpg", "png", "webp", "gif", "heic", "bmp")

    override fun extract(file: FileRecord, access: FileAccess, limits: Limits): Extraction {
        if (file.size > limits.maxImageBytes) throw UnsupportedFormatException("larger than the image size limit")
        val meta = platform.metadata(file.location).toMutableMap()
        if (meta["width"] == null) throw UnsupportedFormatException("image could not be decoded (corrupt or unsupported encoding)")
        if (file.format == "gif") runCatching { gifFrames(access.readBytes(file.location, limits.maxImageBytes.toInt())) }.getOrNull()
            ?.takeIf { it > 1 }?.let { meta["frames"] = it.toString() }
        val text = describe(file, meta)
        val chunks = arrayListOf(Chunk(ordinal = 0, sourceType = SourceType.METADATA, locator = null, text = text))
        val reader = runCatching { ocr() }.getOrNull()
        if (reader != null) {
            meta[TEXT_READ] = "1"
            val px = runCatching { platform.decode(file.location, 1080) }.getOrNull()
            val found = px?.let { runCatching { reader.read(it, 1280) }.getOrNull() }
            val words = found?.text.orEmpty()
            if (words.count { it.isLetterOrDigit() } >= 3) {
                meta["text_lines"] = found!!.lines.size.toString()
                chunks += io.github.jalam1001.lsb.extraction.Chunker.chunk(listOf(io.github.jalam1001.lsb.extraction.Chunker.Section(TEXT_IN_PICTURE, words)), limits, startOrdinal = 1)
            }
        }
        val visual = VisualItem(null) { platform.decode(file.location, 448) }
        return Extraction(meta, chunks, listOf(visual))
    }

    companion object {
        const val TEXT_IN_PICTURE = "text in the picture"
        /** Metadata key set when the text reader looked at the file (whether or not it found text). */
        const val TEXT_READ = "text_read"

        fun describe(file: FileRecord, meta: Map<String, String>) = buildString {
            append("Image ").append(file.name).append(" (").append(file.format.uppercase()).append(")")
            val w = meta["width"]; val h = meta["height"]
            if (w != null && h != null) append(", ").append(w).append(" x ").append(h).append(" pixels")
            meta["date_taken"]?.let { append(", taken ").append(it) }
            val camera = listOfNotNull(meta["camera_make"], meta["camera_model"]).joinToString(" ")
            if (camera.isNotBlank()) append(", camera ").append(camera)
            meta["frames"]?.let { append(", an animated image (animation) with ").append(it).append(" frames") }
            meta["description"]?.let { append(". Embedded description: ").append(it) }
            append(".")
        }

        /** Counts the image frames of a GIF by walking its blocks (no decoding). Null if it is not a well-formed GIF. */
        fun gifFrames(b: ByteArray): Int? {
            if (b.size < 13 || String(b, 0, 3, Charsets.US_ASCII) != "GIF") return null
            fun u(i: Int) = b[i].toInt() and 0xff
            var i = 13
            if (u(10) and 0x80 != 0) i += 3 * (1 shl ((u(10) and 7) + 1))
            fun skipSubBlocks(start: Int): Int { var j = start; while (j < b.size) { val n = u(j); j += 1; if (n == 0) return j; j += n }; return -1 }
            var frames = 0
            while (i in 0 until b.size) {
                when (u(i)) {
                    0x2C -> {
                        if (i + 10 > b.size) return frames.takeIf { it > 0 }
                        frames++
                        val flags = u(i + 9); i += 10
                        if (flags and 0x80 != 0) i += 3 * (1 shl ((flags and 7) + 1))
                        i = skipSubBlocks(i + 1)
                    }
                    0x21 -> i = skipSubBlocks(i + 2)
                    0x3B -> return frames
                    else -> return frames.takeIf { it > 0 }
                }
            }
            return frames.takeIf { it > 0 }
        }
    }
}
