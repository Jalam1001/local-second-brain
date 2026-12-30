package io.github.jalam1001.lsb.app

import android.content.Context
import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.indexing.SpokenWords
import io.github.jalam1001.lsb.indexing.SpokenWordsIndexer
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.voice.Resample16k
import io.github.jalam1001.lsb.voice.VoiceCatalog
import kotlin.concurrent.thread

/**
 * Spoken words on the Models page (v0.5.0, the tester's drawings of Dec 30, his words "Both uses"): Off, as before, or
 * TinyASR English, which writes down everything said in audio files and in the sound of videos, in the background,
 * with Stop. It is the same download as the mic's TinyASR (Setup, Voice). English only: a recording whose language
 * check hears another language is left out. Off keeps the words written down but search leaves them out; Remove
 * deletes the download and the words.
 */
class SpokenWordsManager(context: Context, private val store: IndexStore, private val voice: VoiceManager,
                         private val textEncoder: () -> io.github.jalam1001.lsb.inference.TextEncoder?,
                         private val indexingRunning: () -> Boolean, private val afterChange: () -> Unit = {}) {
    private val prefs = context.getSharedPreferences("spoken_words", Context.MODE_PRIVATE)

    /** "off" or "tinyasr". */
    var picked: String
        get() = prefs.getString("picked", OFF) ?: OFF
        private set(v) { prefs.edit().putString("picked", v).apply() }

    /** The person pressed Stop; it goes on only when they press Continue or pick TinyASR again. */
    var stopped: Boolean
        get() = prefs.getBoolean("stopped", false)
        private set(v) { prefs.edit().putBoolean("stopped", v).apply() }

    fun on() = picked == TINYASR
    fun filesReady() = voice.isInstalled(VoiceCatalog.tinyasr)
    fun downloading() = voice.state.running && voice.state.model == VoiceCatalog.TINYASR

    val pass = SpokenWordsIndexer(store, textEncoder, { if (filesReady()) transcriber else null }) { f -> AndroidMediaDecode.seconds(f.location) }
    @Volatile private var passThread: Thread? = null
    @Volatile private var versionAfterPass = -1L
    @Volatile var lastError: String? = null; private set

    /** What search may use: everything, or everything but spoken words while Off. */
    fun usable(): (Chunk) -> Boolean = if (on()) { _ -> true } else { c -> !SpokenWords.isSpoken(c) }

    fun pick(choice: String): Boolean {
        require(choice == OFF || choice == TINYASR) { "unknown choice $choice" }
        picked = choice
        afterChange()
        if (choice == OFF) { pass.cancel(); return true }
        stopped = false
        if (!filesReady()) return downloading() || voice.startDownload(VoiceCatalog.tinyasr, pickForMic = false)
        versionAfterPass = -1L
        tick()
        return true
    }

    fun stop() { stopped = true; pass.cancel() }
    fun continuePass() { stopped = false; versionAfterPass = -1L; tick() }

    /** Starts the pass when TinyASR is picked, its files are there, nothing else indexes and recordings are not done. Called every second. */
    fun tick() {
        if (!on() || stopped || !filesReady() || downloading()) return
        if (passThread?.isAlive == true || indexingRunning()) return
        if (store.version() == versionAfterPass) return
        passThread = thread(name = "lsb-spoken-words", isDaemon = true) {
            val p = try { pass.run() } catch (e: Throwable) { lastError = e.message ?: e.toString(); null }
            if (p != null && !p.cancelled) versionAfterPass = store.version()
            if (p?.error != null) lastError = p.error
            afterChange()
        }
    }

    /** Deletes TinyASR English (for the mic too) and every word written down; Spoken words goes back to Off. */
    @Synchronized fun remove(): Boolean {
        pass.cancel(); passThread?.join(30_000)
        val removed = voice.remove(VoiceCatalog.tinyasr)
        pass.clear()
        picked = OFF; stopped = false; versionAfterPass = -1L
        afterChange()
        return removed
    }

    /** Words written down so far, to tell whether Remove in Setup, Voice also takes words away. */
    fun hasWords() = counts().first.let { it.audioFiles + it.videos > 0 }

    private val transcriber = SpokenWords.Transcriber { f, cancelled, progress -> transcribe(f, cancelled, progress) }

    /**
     * One recording: its sound is read a block at a time and written down; the first 90 s (or less) are kept back until
     * the language check has heard them, so a recording in another language costs only that much.
     */
    private fun transcribe(f: FileRecord, cancelled: () -> Boolean, progress: (Double) -> Unit): SpokenWords.Result {
        val t = voice.tinyAsr() ?: throw IllegalStateException("TinyASR English is not on this phone")
        var resample: Resample16k? = null
        val head = FloatArray(16000 * CHECK_SECONDS); var headN = 0
        var checked = false; var leftOut: String? = null
        var rec: TinyAsr.Recording? = null
        var read = 0.0
        var rateSeen = 0
        var heardLang: TinyAsr.Heard? = null
        fun check(): Boolean {
            checked = true
            val pcm = head.copyOf(headN)
            val heard = t.detect(pcm)
            heardLang = heard
            android.util.Log.i("LSB", "spoken words: ${f.name}: rate $rateSeen, ${"%.1f".format(read)} s read, language ${heard?.lang} ${heard?.p}")
            if (heard != null && heard.lang != "en" && heard.p >= OTHER_LANGUAGE_P) { leftOut = SpokenWords.OTHER_LANGUAGE + " " + heard.lang; return false }
            rec = t.recording("en").also { r -> var i = 0; while (i < headN) { val n = minOf(16000, headN - i); r.push(pcm.copyOfRange(i, i + n)); i += n } }
            return true
        }
        try {
            val had = AndroidMediaDecode.stream(f.location) { s, n, rate ->
                if (cancelled()) return@stream false
                val rs = resample ?: Resample16k(rate).also { resample = it; rateSeen = rate }
                val pcm = rs.push(s, n)
                read += n.toDouble() / rate
                if (!checked) {
                    val k = minOf(pcm.size, head.size - headN)
                    pcm.copyInto(head, headN, 0, k); headN += k
                    if (headN >= head.size) {
                        if (!check()) return@stream false
                        if (k < pcm.size) rec!!.push(pcm.copyOfRange(k, pcm.size))
                    }
                } else rec!!.push(pcm)
                progress(read)
                true
            }
            if (cancelled()) { rec?.abandon(); throw InterruptedException("stopped") }
            if (!had) { android.util.Log.i("LSB", "spoken words: ${f.name}: no sound read"); return SpokenWords.Result.LeftOut(SpokenWords.NO_SPEECH, read) }
            // The resampler's last samples.
            resample?.finish()?.takeIf { it.isNotEmpty() && leftOut == null }?.let { tail ->
                if (!checked) { val k = minOf(tail.size, head.size - headN); tail.copyInto(head, headN, 0, k); headN += k }
                else rec?.push(tail)
            }
            if (!checked && !check()) return SpokenWords.Result.LeftOut(leftOut!!, read)
            leftOut?.let { return SpokenWords.Result.LeftOut(it, read) }
            val pieces = rec!!.finish()
            android.util.Log.i("LSB", "spoken words: ${f.name}: ${pieces.size} words")
            // The English model writes nothing down in another language. Where the check heard another one (even unsure
            // of it), say so instead of "no speech".
            if (pieces.isEmpty() && heardLang != null && heardLang!!.lang != "en")
                return SpokenWords.Result.LeftOut(SpokenWords.OTHER_LANGUAGE + " " + heardLang!!.lang, read)
            return SpokenWords.Result.Words(pieces, read)
        } catch (e: Throwable) { rec?.abandon(); throw e }
    }

    // The counts read every recording's passages, so they are kept until the index changes (the screen asks every second).
    private var counted: Triple<Long, io.github.jalam1001.lsb.indexing.SpokenProgress, Pair<Int, Int>>? = null
    @Synchronized private fun counts(): Pair<io.github.jalam1001.lsb.indexing.SpokenProgress, Pair<Int, Int>> {
        val v = store.version()
        counted?.takeIf { it.first == v }?.let { return it.second to it.third }
        val sum = pass.summary(); val todo = pass.todo().size; val all = pass.recordings().size
        counted = Triple(v, sum, todo to all)
        return sum to (todo to all)
    }

    fun describe(): Map<String, Any?> {
        val p = pass.progress
        val (summary, todoAll) = counts()
        val sum = if (p.running) p else summary
        return mapOf(
            "picked" to picked, "on" to on(), "stopped" to stopped, "files_ready" to filesReady(), "downloading" to downloading(),
            "bytes" to VoiceCatalog.tinyasr.bytes, "model" to VoiceCatalog.TINYASR, "language" to "en", "error" to (p.error ?: lastError),
            "pass" to mapOf("running" to p.running, "total" to p.total, "done" to p.done, "current" to p.current,
                "sound_s_total" to p.soundSecondsTotal, "sound_s_done" to p.soundSecondsDone, "ms_per_sound_s" to p.millisPerSoundSecond,
                "ms_left" to p.millisLeft, "failed" to p.failed, "cancelled" to p.cancelled, "started_at_ms" to p.startedAtMillis, "finished_at_ms" to p.finishedAtMillis),
            "written" to mapOf("audio" to sum.audioFiles, "videos" to sum.videos, "speech_s" to sum.speechSeconds,
                "other_language" to sum.otherLanguage, "no_speech" to sum.noSpeech),
            "to_do" to if (p.running) p.total - p.done else todoAll.first,
            "recordings" to todoAll.second,
        )
    }

    companion object {
        const val OFF = "off"
        const val TINYASR = "tinyasr"
        /** Seconds of sound the language check hears before the rest is written down. */
        const val CHECK_SECONDS = 90
        /** How sure the check must be of another language to leave a recording out. */
        const val OTHER_LANGUAGE_P = 0.6f
    }
}
