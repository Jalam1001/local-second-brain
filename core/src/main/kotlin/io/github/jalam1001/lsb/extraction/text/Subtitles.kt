package io.github.jalam1001.lsb.extraction.text

/** Parser for SRT, WebVTT and LRC (lyrics) timed text. */
object Subtitles {
    data class Cue(val startMs: Long, val text: String)

    private val srtTime = Regex("(\\d{1,2}):(\\d{2}):(\\d{2})[,.](\\d{1,3})\\s*-->")
    private val vttShort = Regex("^(\\d{1,2}):(\\d{2})[.](\\d{1,3})\\s*-->")
    private val lrc = Regex("^\\[(\\d{1,2}):(\\d{2})(?:[.:](\\d{1,3}))?](.*)$")

    fun parse(text: String): List<Cue> {
        val lines = text.replace("\r", "").lines()
        val cues = ArrayList<Cue>()
        if (lines.any { lrc.matches(it.trim()) } && lines.none { it.contains("-->") }) {
            for (l in lines) {
                val m = lrc.matchEntire(l.trim()) ?: continue
                val ms = m.groupValues[1].toLong() * 60_000 + m.groupValues[2].toLong() * 1000 + (m.groupValues[3].ifEmpty { "0" }.padEnd(3, '0').take(3).toLong())
                val t = m.groupValues[4].trim()
                if (t.isNotEmpty()) cues += Cue(ms, t)
            }
            return cues
        }
        var i = 0
        while (i < lines.size) {
            val l = lines[i]
            val m = srtTime.find(l)
            val ms = when {
                m != null -> m.groupValues[1].toLong() * 3_600_000 + m.groupValues[2].toLong() * 60_000 + m.groupValues[3].toLong() * 1000 + m.groupValues[4].padEnd(3, '0').toLong()
                else -> vttShort.find(l.trim())?.let { v -> v.groupValues[1].toLong() * 60_000 + v.groupValues[2].toLong() * 1000 + v.groupValues[3].padEnd(3, '0').toLong() }
            }
            if (ms != null) {
                val sb = StringBuilder()
                i++
                while (i < lines.size && lines[i].isNotBlank()) {
                    if (sb.isNotEmpty()) sb.append(' ')
                    sb.append(lines[i].replace(Regex("<[^>]+>"), "").trim())
                    i++
                }
                if (sb.isNotBlank()) cues += Cue(ms, sb.toString())
            }
            i++
        }
        if (cues.isEmpty()) {
            // A plain text transcript: one cue without a timestamp.
            val t = text.trim()
            if (t.isNotEmpty() && !t.startsWith("WEBVTT")) cues += Cue(-1, t.replace(Regex("\\s+"), " "))
        }
        return cues
    }

    fun stamp(ms: Long): String? {
        if (ms < 0) return null
        val s = ms / 1000
        return "%02d:%02d:%02d".format(s / 3600, (s / 60) % 60, s % 60)
    }
}
