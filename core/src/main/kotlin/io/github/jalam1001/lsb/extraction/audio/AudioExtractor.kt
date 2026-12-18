package io.github.jalam1001.lsb.extraction.audio

import io.github.jalam1001.lsb.extraction.Extraction
import io.github.jalam1001.lsb.extraction.Extractor
import io.github.jalam1001.lsb.extraction.FileAccess
import io.github.jalam1001.lsb.extraction.Limits
import io.github.jalam1001.lsb.extraction.UnsupportedFormatException
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.SourceType

/**
 * Audio extraction (PRD section 5.3): tags, duration and any existing
 * transcript next to the file. On-device speech recognition is not part of
 * v0.1 (see docs/limitations.md).
 */
class AudioExtractor(private val media: MediaPlatform) : Extractor {
    override fun supports(format: String) = format in setOf("mp3", "wav", "m4a", "aac", "flac", "ogg", "oga", "opus")

    override fun extract(file: FileRecord, access: FileAccess, limits: Limits): Extraction {
        val meta = media.probe(file.location)?.toMutableMap()
            ?: throw UnsupportedFormatException("audio could not be read (corrupt or unsupported codec)")
        val (sidecar, transcript) = MediaText.sidecarChunks(file.location, access, limits, startOrdinal = 1)
        if (sidecar != null) meta["transcript_file"] = sidecar
        val text = buildString {
            append("Audio recording ").append(file.name).append(" (").append(file.format.uppercase()).append(")")
            MediaText.duration(meta["duration_ms"]?.toLongOrNull())?.let { append(", duration ").append(it) }
            append(".")
            val tags = MediaText.tags(meta)
            if (tags.isNotEmpty()) append(' ').append(tags).append('.')
            if (sidecar != null) append(" Transcript available in ").append(sidecar).append('.')
        }
        val chunks = listOf(Chunk(ordinal = 0, sourceType = SourceType.METADATA, locator = null, text = text)) + transcript
        val warnings = if (transcript.isEmpty()) listOf("no transcript: indexed by metadata only") else emptyList()
        return Extraction(meta, chunks, warnings = warnings)
    }
}
