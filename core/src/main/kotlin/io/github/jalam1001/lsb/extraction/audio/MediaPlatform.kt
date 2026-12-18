package io.github.jalam1001.lsb.extraction.audio

import io.github.jalam1001.lsb.extraction.FileAccess
import io.github.jalam1001.lsb.extraction.Limits
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.extraction.text.Subtitles
import io.github.jalam1001.lsb.extraction.text.TextExtractor
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.SourceType

/** Platform media services (MediaMetadataRetriever on Android). */
interface MediaPlatform {
    /**
     * Metadata of an audio or video file: duration_ms, title, artist, album,
     * genre, year, composer, width, height, has_audio, has_video, bitrate, mime.
     * Null when the file cannot be read as media.
     */
    fun probe(location: String): Map<String, String>?
    /** A decoded frame at [timeUs], or null. */
    fun frame(location: String, timeUs: Long, minShortSide: Int): Rgb?
}

/** Helpers shared by the audio and video extractors. */
object MediaText {
    fun duration(ms: Long?): String? {
        if (ms == null || ms <= 0) return null
        val s = ms / 1000
        return when {
            s >= 3600 -> "%d h %d min %d s".format(s / 3600, (s / 60) % 60, s % 60)
            s >= 60 -> "%d min %d s".format(s / 60, s % 60)
            else -> "$s s"
        }
    }

    fun tags(meta: Map<String, String>): String = listOf(
        "title" to "Title", "artist" to "Artist", "album" to "Album", "genre" to "Genre",
        "year" to "Year", "composer" to "Composer", "comment" to "Comment",
    ).mapNotNull { (k, label) -> meta[k]?.takeIf { it.isNotBlank() }?.let { "$label: $it" } }.joinToString(". ")

    /**
     * Finds an existing transcript or subtitle file next to the media file
     * (same base name with .srt, .vtt, .lrc or .txt) and returns its cues as
     * EXTRACTED chunks with timestamps.
     */
    fun sidecarChunks(location: String, access: FileAccess, limits: Limits, startOrdinal: Int): Pair<String?, List<Chunk>> {
        val dot = location.lastIndexOf('.')
        if (dot <= location.lastIndexOf('/')) return null to emptyList()
        val base = location.substring(0, dot)
        for (ext in listOf("srt", "vtt", "lrc", "txt")) {
            val candidate = "$base.$ext"
            if (!access.exists(candidate)) continue
            val text = TextExtractor.decode(access.readBytes(candidate, 4 * 1024 * 1024), limits)
            val cues = Subtitles.parse(text)
            if (cues.isEmpty()) continue
            val out = ArrayList<Chunk>()
            var ordinal = startOrdinal
            var label: String? = null
            val sb = StringBuilder()
            fun flush() {
                if (sb.isNotEmpty() && out.size < limits.maxChunksPerFile) {
                    out += Chunk(ordinal = ordinal++, sourceType = SourceType.EXTRACTED,
                        locator = listOfNotNull("transcript", label).joinToString(" "), text = sb.toString())
                }
                sb.clear(); label = null
            }
            for (c in cues) {
                if (label == null) label = Subtitles.stamp(c.startMs)
                if (sb.isNotEmpty()) sb.append(' ')
                sb.append(c.text)
                if (sb.split(' ').size >= 60) flush()
            }
            flush()
            return candidate.substringAfterLast('/') to out
        }
        return null to emptyList()
    }
}
