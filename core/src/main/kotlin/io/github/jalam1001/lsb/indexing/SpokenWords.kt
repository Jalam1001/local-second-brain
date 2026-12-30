package io.github.jalam1001.lsb.indexing

import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.database.PendingVector
import io.github.jalam1001.lsb.inference.TextEncoder
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.model.SourceType
import io.github.jalam1001.lsb.model.Spaces
import java.util.Locale

/**
 * Spoken words (v0.5.0, the tester's drawings of Dec 30): what is said in audio files and in the sound of videos,
 * written down with TinyASR English and kept as passages of the file, each with the minute it starts ("said at 3:12"),
 * so search finds the words and the result can play from there. Whole recordings, English only: a recording in
 * another language, or with no speech, is left out and marked so it is not tried again (until the file changes).
 */
object SpokenWords {
    /** Locator of a passage: "said at 0:03", "said at 1:02:07". */
    const val PREFIX = "said at "
    /** Locator of the mark left on a recording that was left out: "spoken words: other language es", "spoken words: no speech". */
    const val LEFT_OUT = "spoken words: "
    const val NO_SPEECH = "no speech"
    const val OTHER_LANGUAGE = "other language"

    /** A passage at most this long, so a search result quotes a sentence or two and the minute is close. */
    const val MAX_SECONDS = 30.0
    const val MAX_CHARS = 400

    fun isSpoken(c: Chunk) = c.locator?.startsWith(PREFIX) == true
    fun isLeftOut(c: Chunk) = c.locator?.startsWith(LEFT_OUT) == true
    fun isOurs(c: Chunk) = isSpoken(c) || isLeftOut(c)

    fun clock(seconds: Double): String {
        val t = seconds.coerceAtLeast(0.0).toLong()
        val h = t / 3600; val m = (t % 3600) / 60; val s = t % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun locator(seconds: Double) = PREFIX + clock(seconds)

    /** The start in seconds of a passage, from its locator; null for any other chunk. */
    fun seconds(locator: String?): Double? {
        if (locator == null || !locator.startsWith(PREFIX)) return null
        val parts = locator.removePrefix(PREFIX).trim().split(":").map { it.toIntOrNull() ?: return null }
        return when (parts.size) { 2 -> parts[0] * 60.0 + parts[1]; 3 -> parts[0] * 3600.0 + parts[1] * 60 + parts[2]; else -> null }
    }

    /** One piece TinyASR returns: words and when they are said. */
    data class Piece(val text: String, val start: Double, val end: Double)

    /** Pieces joined into passages of at most [MAX_SECONDS] and [MAX_CHARS]: (start, text). */
    fun passages(pieces: List<Piece>): List<Pair<Double, String>> {
        val out = ArrayList<Pair<Double, String>>()
        var start = -1.0; val sb = StringBuilder()
        fun flush() { if (sb.isNotBlank()) out += start to sb.toString().trim().replace(Regex("\\s+"), " "); sb.setLength(0); start = -1.0 }
        for (p in pieces) {
            val t = p.text.trim(); if (t.isEmpty()) continue
            if (start >= 0 && (p.end - start > MAX_SECONDS || sb.length + t.length + 1 > MAX_CHARS)) flush()
            if (start < 0) start = p.start
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(t)
        }
        flush()
        return out
    }

    /** Parses the JSON arrays TinyASR returns ([{"text","start","end"}, ...], one per line). */
    fun parsePieces(json: String?): List<Piece> {
        if (json.isNullOrBlank()) return emptyList()
        val out = ArrayList<Piece>()
        for (line in json.lines()) {
            val arr = runCatching { org.json.JSONArray(line) }.getOrNull() ?: continue
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                out += Piece(o.optString("text"), o.optDouble("start", 0.0), o.optDouble("end", o.optDouble("start", 0.0)))
            }
        }
        return out
    }

    /** What writing down one recording came to. */
    sealed class Result {
        data class Words(val pieces: List<Piece>, val soundSeconds: Double) : Result()
        data class LeftOut(val reason: String, val soundSeconds: Double) : Result()
    }

    /** Writes down one recording; [progress] gets the seconds of sound read so far. */
    fun interface Transcriber {
        fun transcribe(file: FileRecord, cancelled: () -> Boolean, progress: (Double) -> Unit): Result
    }

    /** How long a recording is, in seconds of sound, before it is read (null when unknown). */
    fun interface Duration { fun seconds(file: FileRecord): Double? }
}

/** Live progress of a spoken-words pass. */
data class SpokenProgress(
    val running: Boolean = false,
    val total: Int = 0,
    val done: Int = 0,
    val current: String? = null,
    val soundSecondsTotal: Double = 0.0,
    val soundSecondsDone: Double = 0.0,
    /** Measured: milliseconds of work per second of sound, from what this pass has read. */
    val millisPerSoundSecond: Double? = null,
    val audioFiles: Int = 0,
    val videos: Int = 0,
    val speechSeconds: Double = 0.0,
    val otherLanguage: Int = 0,
    val noSpeech: Int = 0,
    val failed: Int = 0,
    val cancelled: Boolean = false,
    val error: String? = null,
    val startedAtMillis: Long? = null,
    val finishedAtMillis: Long? = null,
) {
    val millisLeft: Long? get() = millisPerSoundSecond?.let { ((soundSecondsTotal - soundSecondsDone).coerceAtLeast(0.0) * it).toLong() }
}

/**
 * The pass that writes down the recordings that have no spoken words yet. One file at a time; Stop keeps what is done
 * and the next pass goes on with the rest. A file indexed again (changed) loses its passages with its other chunks,
 * so it is written down again.
 */
class SpokenWordsIndexer(
    private val store: IndexStore,
    private val textEncoder: () -> TextEncoder?,
    private val transcriber: () -> SpokenWords.Transcriber?,
    private val duration: SpokenWords.Duration = SpokenWords.Duration { null },
) {
    @Volatile var progress = SpokenProgress(); private set
    @Volatile private var cancel = false

    fun cancel() { cancel = true }

    fun recordings(): List<FileRecord> =
        (store.files(Category.AUDIO, IndexStatus.INDEXED, limit = 1_000_000) + store.files(Category.VIDEO, IndexStatus.INDEXED, limit = 1_000_000))

    fun isDone(f: FileRecord) = store.chunksOf(f.id).any { SpokenWords.isOurs(it) }

    fun todo(): List<FileRecord> = recordings().filter { !isDone(it) }

    /** Counts over everything written down so far (for the row that shows the result). */
    fun summary(): SpokenProgress {
        var audio = 0; var video = 0; var speech = 0.0; var other = 0; var none = 0
        for (f in recordings()) {
            val ch = store.chunksOf(f.id).filter { SpokenWords.isOurs(it) }
            if (ch.isEmpty()) continue
            val left = ch.firstOrNull { SpokenWords.isLeftOut(it) }
            when {
                left?.locator?.contains(SpokenWords.OTHER_LANGUAGE) == true -> other++
                left != null -> none++
                else -> {
                    if (f.category == Category.VIDEO) video++ else audio++
                    speech += ch.mapNotNull { c -> c.text.takeIf { it.isNotBlank() } }.sumOf { it.split(' ').size } / WORDS_PER_SECOND
                }
            }
        }
        return SpokenProgress(audioFiles = audio, videos = video, speechSeconds = speech, otherLanguage = other, noSpeech = none)
    }

    fun ready() = transcriber() != null

    /** Writes down every recording not done yet. */
    fun run(): SpokenProgress {
        cancel = false
        val t = transcriber() ?: return progress.also { progress = it.copy(error = "TinyASR English is not on this phone") }
        val todo = todo()
        val known = todo.map { duration.seconds(it) }
        var p = SpokenProgress(running = true, total = todo.size, soundSecondsTotal = known.sumOf { it ?: 0.0 }, startedAtMillis = System.currentTimeMillis())
        val base = summary()
        p = p.copy(audioFiles = base.audioFiles, videos = base.videos, speechSeconds = base.speechSeconds, otherLanguage = base.otherLanguage, noSpeech = base.noSpeech)
        progress = p
        var workMillis = 0L; var workSound = 0.0
        val te = textEncoder()
        for ((i, f) in todo.withIndex()) {
            if (cancel) { p = p.copy(cancelled = true); break }
            if (isDone(f)) { p = p.copy(done = p.done + 1); progress = p; continue }
            p = p.copy(current = f.name); progress = p
            val t0 = System.currentTimeMillis()
            val before = p.soundSecondsDone
            val r = try {
                t.transcribe(f, { cancel }) { s -> progress = p.copy(soundSecondsDone = before + s) }
            } catch (e: Exception) {
                if (cancel) { p = p.copy(cancelled = true); break }
                p = p.copy(failed = p.failed + 1, done = p.done + 1, error = e.message ?: e.toString()); progress = p; continue
            } catch (e: OutOfMemoryError) {
                p = p.copy(failed = p.failed + 1, done = p.done + 1, error = "out of memory on ${f.name}"); progress = p; continue
            }
            // A recording written down whole is kept even when Stop came meanwhile (the transcriber stops early by throwing).
            val sound = when (r) { is SpokenWords.Result.Words -> r.soundSeconds; is SpokenWords.Result.LeftOut -> r.soundSeconds }
            workMillis += System.currentTimeMillis() - t0; workSound += sound
            val ordinal0 = (store.chunksOf(f.id).maxOfOrNull { it.ordinal } ?: -1) + 1
            when (r) {
                is SpokenWords.Result.Words -> {
                    val ps = SpokenWords.passages(r.pieces)
                    if (ps.isEmpty()) {
                        store.appendChunks(f.id, listOf(Chunk(ordinal = ordinal0, sourceType = SourceType.METADATA, locator = SpokenWords.LEFT_OUT + SpokenWords.NO_SPEECH, text = "")), emptyList())
                        p = p.copy(noSpeech = p.noSpeech + 1)
                    } else {
                        val chunks = ps.mapIndexed { k, (s, text) -> Chunk(ordinal = ordinal0 + k, sourceType = SourceType.EXTRACTED, locator = SpokenWords.locator(s), text = text) }
                        val vecs = te?.let { enc -> chunks.chunked(16).flatMap { part -> enc.encode(part.map { it.text }).mapIndexed { k, v -> PendingVector(part[k].ordinal, Spaces.TEXT, v) } } } ?: emptyList()
                        store.appendChunks(f.id, chunks, vecs)
                        val spoken = r.pieces.sumOf { (it.end - it.start).coerceAtLeast(0.0) }
                        p = if (f.category == Category.VIDEO) p.copy(videos = p.videos + 1, speechSeconds = p.speechSeconds + spoken)
                            else p.copy(audioFiles = p.audioFiles + 1, speechSeconds = p.speechSeconds + spoken)
                    }
                }
                is SpokenWords.Result.LeftOut -> {
                    store.appendChunks(f.id, listOf(Chunk(ordinal = ordinal0, sourceType = SourceType.METADATA, locator = SpokenWords.LEFT_OUT + r.reason, text = "")), emptyList())
                    p = if (r.reason.startsWith(SpokenWords.OTHER_LANGUAGE)) p.copy(otherLanguage = p.otherLanguage + 1) else p.copy(noSpeech = p.noSpeech + 1)
                }
            }
            // A recording whose length was not known beforehand adds what was read to the total.
            val total = if (known[i] == null) p.soundSecondsTotal + sound else p.soundSecondsTotal
            p = p.copy(done = p.done + 1, soundSecondsDone = before + sound, soundSecondsTotal = maxOf(total, before + sound),
                millisPerSoundSecond = if (workSound > 0) workMillis / workSound else null)
            progress = p
        }
        p = p.copy(running = false, current = null, finishedAtMillis = System.currentTimeMillis())
        progress = p
        return p
    }

    /** Deletes every passage and mark the pass wrote (Remove on the Models page). */
    fun clear() { store.deleteChunksWithLocator(listOf(SpokenWords.PREFIX, SpokenWords.LEFT_OUT)); progress = SpokenProgress() }

    companion object {
        /** For the summary row's hours of speech, counted from the words kept (people speak about 2.5 words a second). */
        const val WORDS_PER_SECOND = 2.5
    }
}
