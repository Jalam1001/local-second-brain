package io.github.jalam1001.lsb.extraction.video

import io.github.jalam1001.lsb.extraction.Extraction
import io.github.jalam1001.lsb.extraction.Extractor
import io.github.jalam1001.lsb.extraction.FileAccess
import io.github.jalam1001.lsb.extraction.Limits
import io.github.jalam1001.lsb.extraction.UnsupportedFormatException
import io.github.jalam1001.lsb.extraction.VisualItem
import io.github.jalam1001.lsb.extraction.audio.MediaPlatform
import io.github.jalam1001.lsb.extraction.audio.MediaText
import io.github.jalam1001.lsb.extraction.text.Subtitles
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.SourceType

/**
 * Video extraction (PRD section 5.4): metadata, sidecar subtitles, and a few
 * evenly spaced keyframes that are embedded with CLIP. Every frame is never
 * decoded; [Limits.videoFrames] bounds the work per file.
 */
class VideoExtractor(private val media: MediaPlatform) : Extractor {
    override fun supports(format: String) = format in setOf("mp4", "m4v", "mkv", "webm", "mov", "3gp")

    override fun extract(file: FileRecord, access: FileAccess, limits: Limits): Extraction {
        val meta = media.probe(file.location)?.toMutableMap()
            ?: throw UnsupportedFormatException("video could not be read (corrupt or unsupported container)")
        val (sidecar, subs) = MediaText.sidecarChunks(file.location, access, limits, startOrdinal = 1)
        if (sidecar != null) meta["subtitle_file"] = sidecar
        val durationMs = meta["duration_ms"]?.toLongOrNull() ?: 0L
        val text = buildString {
            append("Video ").append(file.name).append(" (").append(file.format.uppercase()).append(")")
            val w = meta["width"]; val h = meta["height"]
            if (w != null && h != null) append(", ").append(w).append(" x ").append(h)
            MediaText.duration(durationMs)?.let { append(", duration ").append(it) }
            append(".")
            val tags = MediaText.tags(meta)
            if (tags.isNotEmpty()) append(' ').append(tags).append('.')
            if (sidecar != null) append(" Subtitles available in ").append(sidecar).append('.')
        }
        val chunks = listOf(Chunk(ordinal = 0, sourceType = SourceType.METADATA, locator = null, text = text)) + subs
        val visuals = ArrayList<VisualItem>()
        val hasVideo = meta["has_video"] != "false"
        if (hasVideo && limits.videoFrames > 0) {
            val n = limits.videoFrames
            for (k in 0 until n) {
                // Positions at 10%, 35%, 60%, 85% of the duration (for n = 4).
                val frac = (0.1 + k * (0.8 / maxOf(1, n - 1))).coerceAtMost(0.95)
                val tMs = if (durationMs > 0) (durationMs * (if (n == 1) 0.5 else frac)).toLong() else 0L
                val loc = "frame at " + (Subtitles.stamp(tMs) ?: "00:00:00")
                visuals += VisualItem(loc) { media.frame(file.location, tMs * 1000, 448) }
                if (durationMs <= 0) break
            }
        }
        val warnings = buildList {
            if (subs.isEmpty()) add("no subtitles or transcript found")
        }
        return Extraction(meta, chunks, visuals, warnings)
    }
}
