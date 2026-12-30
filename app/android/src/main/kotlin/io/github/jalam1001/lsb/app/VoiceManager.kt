package io.github.jalam1001.lsb.app

import android.content.Context
import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.k2fsa.sherpa.onnx.GenerationConfig
import com.k2fsa.sherpa.onnx.OfflineModelConfig
import com.k2fsa.sherpa.onnx.OfflineRecognizer
import com.k2fsa.sherpa.onnx.OfflineRecognizerConfig
import com.k2fsa.sherpa.onnx.OfflineTts
import com.k2fsa.sherpa.onnx.OfflineTtsConfig
import com.k2fsa.sherpa.onnx.OfflineTtsKokoroModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsPocketModelConfig
import com.k2fsa.sherpa.onnx.OfflineTtsSupertonicModelConfig
import com.k2fsa.sherpa.onnx.OfflineWhisperModelConfig
import io.github.jalam1001.lsb.inference.ModelCache
import io.github.jalam1001.lsb.translate.Translator
import io.github.jalam1001.lsb.voice.VoiceCatalog
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.Locale
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import kotlin.concurrent.thread

/**
 * Voice in and out (v0.3.2), all on the phone: three voices that read answers aloud (Supertonic 3, Kokoro, Pocket TTS,
 * through sherpa-onnx), Android's own voice as the fallback, and Whisper small, which writes down what is said into
 * the microphone. Model files are downloaded once, checked against their pinned SHA-256 and can be removed again.
 */
class VoiceManager(private val context: Context, private val cache: ModelCache) {
    data class InstallState(
        val running: Boolean = false, val model: String? = null, val file: String? = null, val bytesDone: Long = 0,
        val bytesTotal: Long = 0, val phase: String? = null, val error: String? = null, val finishedAtMillis: Long? = null,
    )

    /** What one spoken text took: who spoke it, in which language, and how fast. */
    data class Spoken(
        val voice: String, val lang: String, val millis: Long, val firstAudioMillis: Long, val audioSeconds: Double,
        val fellBackFrom: String? = null, val reason: String? = null, val file: String? = null, val stopped: Boolean = false,
    ) {
        val rtf: Double get() = if (audioSeconds > 0) millis / 1000.0 / audioSeconds else 0.0
    }

    /** What a listener wrote down; [by] is the listener that did (v0.5.0: Whisper small or TinyASR English). */
    data class Heard(val text: String, val millis: Long, val audioSeconds: Double, val lang: String?, val by: String = VoiceCatalog.WHISPER)

    private val prefs = context.getSharedPreferences("voice", Context.MODE_PRIVATE)
    @Volatile var state = InstallState(); private set
    @Volatile private var cancel = false
    @Volatile private var stopSpeaking = false
    @Volatile var speaking: String? = null; private set
    @Volatile var lastError: String? = null; private set
    private var tts: Pair<String, OfflineTts>? = null
    private var asr: Pair<String, OfflineRecognizer>? = null

    /** The voice that reads answers: a downloaded voice the person picked, else Android's voice. */
    var selectedId: String
        get() = prefs.getString("selected", null)?.takeIf { it == VoiceCatalog.ANDROID || (VoiceCatalog.byId(it)?.let { m -> m.kind == "speak" && isInstalled(m) } == true) }
            ?: VoiceCatalog.ANDROID
        set(v) { require(v == VoiceCatalog.ANDROID || VoiceCatalog.byId(v)?.kind == "speak"); prefs.edit().putString("selected", v).apply() }

    /**
     * The listener picked for the mic (v0.5.0): Whisper small, as before, or TinyASR English. A listener that is not on
     * the phone is never in use; then the one that is, Whisper first.
     */
    var listenerId: String
        get() {
            val want = prefs.getString("listener", null)
            val on = VoiceCatalog.listeners.filter { isInstalled(it) }.map { it.id }
            return want?.takeIf { it in on } ?: on.firstOrNull() ?: VoiceCatalog.WHISPER
        }
        set(v) { require(VoiceCatalog.byId(v)?.kind == "listen"); prefs.edit().putString("listener", v).apply() }

    private fun pin(m: VoiceCatalog.VoiceModel, f: VoiceCatalog.VoiceFile) = ModelCache.Pinned(m.localName(f), f.bytes, f.sha256)
    private fun present(m: VoiceCatalog.VoiceModel, f: VoiceCatalog.VoiceFile) = cache.locate(pin(m, f)) != null
    fun isInstalled(m: VoiceCatalog.VoiceModel) = m.files.all { present(m, it) }
    fun installed() = VoiceCatalog.models.filter { isInstalled(it) }
    private fun path(m: VoiceCatalog.VoiceModel, name: String): String {
        val f = m.files.first { it.file == name }
        return (cache.locate(pin(m, f)) ?: throw IllegalStateException("${m.displayName} is not installed")).absolutePath
    }
    private fun pathOf(m: VoiceCatalog.VoiceModel, re: Regex) = m.files.firstOrNull { re.matches(it.file) }?.let { path(m, it.file) } ?: ""

    /** Whether a listener is on the phone, so the mic can be used. */
    fun listenerReady() = VoiceCatalog.listeners.any { isInstalled(it) }
    fun listenerName() = VoiceCatalog.displayName(listenerId)

    // ---------------------------------------------------------------- install and remove

    fun cancelInstall() { cancel = true }

    /** Whether TinyASR, once downloaded, becomes the mic's listener (true from Setup, Voice; Spoken words sets false). */
    @Volatile private var pickListenerOnDownload = true

    @Synchronized fun startDownload(m: VoiceCatalog.VoiceModel, pickForMic: Boolean = true): Boolean {
        if (state.running) return false
        pickListenerOnDownload = pickForMic
        cancel = false
        state = InstallState(running = true, model = m.id, bytesTotal = m.bytes, phase = "downloading")
        thread(name = "lsb-voice-install", isDaemon = true) {
            try {
                var base = 0L
                for (f in m.files) {
                    val p = pin(m, f)
                    cache.unchecked(p)?.let { found -> state = state.copy(phase = "checking", file = f.file); cache.check(found, p, { state = state.copy(bytesDone = base + it) }, { cancel }) }
                    if (cache.toMove(p) != null) cache.move(p, { state = state.copy(bytesDone = base + it) }, { cancel })
                    if (!present(m, f)) {
                        val dest = cache.target(p); dest.parentFile?.mkdirs()
                        val tmp = File(dest.path + ".part")
                        state = state.copy(file = f.file, phase = "downloading")
                        download(f, tmp, base)
                        state = state.copy(phase = "checking")
                        if (ModelCache.sha256(tmp) != f.sha256) { tmp.delete(); throw IllegalStateException("checksum mismatch for ${f.file}") }
                        dest.delete()
                        if (!tmp.renameTo(dest)) throw IllegalStateException("could not save ${f.file}")
                        cache.markChecked(dest, p)
                    }
                    base += f.bytes
                    state = state.copy(bytesDone = base)
                }
                // A voice just downloaded is the one to use, as with the answer models.
                if (m.kind == "speak") prefs.edit().putString("selected", m.id).apply()
                // TinyASR English, downloaded from Setup, Voice, is then the mic's listener (drawing 4 of Dec 30).
                if (m.id == VoiceCatalog.TINYASR) {
                    state = state.copy(phase = "unpacking")
                    for (f in m.files) if (f.packed) TinyAsr.unpacked(cache.locate(pin(m, f))!!, f.unpackedBytes)
                    if (pickListenerOnDownload) prefs.edit().putString("listener", m.id).apply()
                }
                state = state.copy(running = false, phase = "done", bytesDone = m.bytes, finishedAtMillis = System.currentTimeMillis())
            } catch (e: Throwable) {
                if (cancel) {
                    for (f in m.files) runCatching { File(cache.target(pin(m, f)).path + ".part").delete() }
                    state = state.copy(running = false, phase = "stopped", error = null, finishedAtMillis = System.currentTimeMillis())
                } else state = state.copy(running = false, phase = "failed", error = e.message ?: e.toString(), finishedAtMillis = System.currentTimeMillis())
            }
        }
        return true
    }

    /** Takes [m] off the phone to free its space (the tester's ask: "remove option too"). */
    @Synchronized fun remove(m: VoiceCatalog.VoiceModel): Boolean {
        if (state.running && state.model == m.id) return false
        if (tts?.first == m.id) { tts?.second?.release(); tts = null }
        if (asr?.first?.startsWith(m.id) == true) { asr?.second?.release(); asr = null }
        if (m.id == VoiceCatalog.TINYASR) closeTiny()
        var removed = false
        for (f in m.files) {
            if (f.packed) cache.locate(pin(m, f))?.let { gz -> File(gz.parentFile, f.unpackedName).delete() }
            if (cache.remove(pin(m, f))) removed = true
        }
        if (prefs.getString("listener", null) == m.id) prefs.edit().remove("listener").apply()
        if (prefs.getString("selected", null) == m.id) prefs.edit().remove("selected").apply()
        return removed
    }

    fun usedBytes(): Long = installed().sumOf { it.bytes }

    private fun download(f: VoiceCatalog.VoiceFile, tmp: File, base: Long) {
        val have = if (tmp.isFile && tmp.length() < f.bytes) tmp.length() else { tmp.delete(); 0L }
        var url = URL(f.url)
        var redirects = 0
        while (true) {
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000; conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "LocalSecondBrain/0.3")
            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
            val code = conn.responseCode
            if (code in 300..399 && redirects < 8) {
                val next = URL(url, conn.getHeaderField("Location") ?: throw IllegalStateException("redirect without location"))
                if (next.protocol != "https") throw IllegalStateException("refusing non-HTTPS redirect")
                url = next; redirects++; conn.disconnect(); continue
            }
            val offset = when (code) { 206 -> have; 200 -> { tmp.delete(); 0L }; else -> throw IllegalStateException("HTTP $code for ${f.file}") }
            conn.inputStream.use { input ->
                RandomAccessFile(tmp, "rw").use { out ->
                    out.seek(offset)
                    val buf = ByteArray(1 shl 20); var n: Int; var written = offset
                    while (input.read(buf).also { n = it } >= 0) {
                        if (cancel) throw InterruptedException("cancelled")
                        out.write(buf, 0, n); written += n
                        if (written > f.bytes) throw IllegalStateException("${f.file} is larger than expected")
                        state = state.copy(bytesDone = base + written)
                    }
                    out.setLength(written)
                }
            }
            conn.disconnect()
            return
        }
    }

    // ---------------------------------------------------------------- speaking

    private fun threads() = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

    @Synchronized private fun engine(m: VoiceCatalog.VoiceModel): OfflineTts {
        tts?.let { if (it.first == m.id) return it.second; it.second.release(); tts = null }
        val model = when (m.engine) {
            "supertonic" -> OfflineTtsModelConfig(supertonic = OfflineTtsSupertonicModelConfig(
                durationPredictor = path(m, "duration_predictor.int8.onnx"), textEncoder = path(m, "text_encoder.int8.onnx"),
                vectorEstimator = path(m, "vector_estimator.int8.onnx"), vocoder = path(m, "vocoder.int8.onnx"),
                ttsJson = path(m, "tts.json"), unicodeIndexer = path(m, "unicode_indexer.bin"), voiceStyle = path(m, "voice.bin")), numThreads = threads())
            "kokoro" -> OfflineTtsModelConfig(kokoro = OfflineTtsKokoroModelConfig(model = pathOf(m, Regex("model.*\\.onnx")), voices = path(m, "voices.bin"),
                tokens = path(m, "tokens.txt"), lexicon = m.files.filter { it.file.startsWith("lexicon") }.joinToString(",") { path(m, it.file) }), numThreads = threads())
            "pocket" -> OfflineTtsModelConfig(pocket = OfflineTtsPocketModelConfig(lmFlow = pathOf(m, Regex("lm_flow.*\\.onnx")), lmMain = pathOf(m, Regex("lm_main.*\\.onnx")),
                encoder = pathOf(m, Regex("encoder.*\\.onnx")), decoder = pathOf(m, Regex("decoder.*\\.onnx")), textConditioner = pathOf(m, Regex("text_conditioner.*\\.onnx")),
                vocabJson = path(m, "vocab.json"), tokenScoresJson = path(m, "token_scores.json")), numThreads = threads())
            else -> throw IllegalArgumentException("${m.id} is not a voice")
        }
        val rules = if (m.engine == "kokoro") m.files.filter { it.file.endsWith(".fst") }.joinToString(",") { path(m, it.file) } else ""
        return OfflineTts(config = OfflineTtsConfig(model = model, ruleFsts = rules)).also { tts = m.id to it }
    }

    private var pocketRef: Pair<FloatArray, Int>? = null
    private fun pocketReference(m: VoiceCatalog.VoiceModel): Pair<FloatArray, Int>? {
        pocketRef?.let { return it }
        val f = m.files.firstOrNull { it.file.endsWith(".wav") } ?: return null
        return Wav.read(File(path(m, f.file))).also { pocketRef = it }
    }

    private fun generation(m: VoiceCatalog.VoiceModel, lang: String): GenerationConfig = GenerationConfig().apply {
        when (m.engine) {
            "supertonic" -> { sid = prefs.getInt("supertonic_sid", 0); numSteps = 5; extra = mapOf("lang" to lang) }
            // Kokoro v1.1: English voices first (sid 0 to 2), then Chinese ones.
            "kokoro" -> sid = if (lang == "zh") 3 else 0
            "pocket" -> pocketReference(m)?.let { (s, r) -> referenceAudio = s; referenceSampleRate = r }
        }
    }

    /** The language of [text] for the voice: the translator's own detector, English when it cannot tell. */
    fun languageOf(text: String): String = Translator.detect(text)?.code ?: "en"

    fun stop() { stopSpeaking = true; androidTts?.stop() }

    /**
     * Speaks [text] with the chosen voice ([voice] picks another), falling back to the next voice that speaks the
     * language and then to Android's voice when a voice is missing, does not speak the language or fails.
     * With [play] false the audio is only made (and saved to [saveTo] when given), for the tests and the comparison.
     */
    fun speak(text: String, voice: String? = null, lang: String? = null, play: Boolean = true, saveTo: File? = null): Spoken {
        val l = lang ?: languageOf(text)
        val chosen = voice ?: selectedId
        val order = when (voice) {
            null -> VoiceCatalog.route(chosen, l, installed().map { it.id }.toSet())
            VoiceCatalog.ANDROID -> listOf(VoiceCatalog.ANDROID)
            else -> listOf(voice, VoiceCatalog.ANDROID)
        }
        var reason: String? = null
        if (voice == null && chosen != VoiceCatalog.ANDROID && order.first() != chosen)
            reason = "${VoiceCatalog.displayName(chosen)} does not speak ${Translator.byCode(l)?.english ?: l}"
        for (id in order) {
            try {
                val s = if (id == VoiceCatalog.ANDROID) speakAndroid(text, l, play, saveTo) else speakWith(VoiceCatalog.byId(id)!!, text, l, play, saveTo)
                lastError = null
                return if (id != chosen) s.copy(fellBackFrom = chosen, reason = reason) else s
            } catch (e: Throwable) {
                reason = "${VoiceCatalog.displayName(id)} failed: ${e.message ?: e}"
                lastError = reason
            }
        }
        throw IllegalStateException(reason ?: "no voice could speak")
    }

    private fun speakWith(m: VoiceCatalog.VoiceModel, text: String, lang: String, play: Boolean, saveTo: File?): Spoken {
        if (!isInstalled(m)) throw IllegalStateException("not downloaded")
        if (!m.speaks(lang)) throw IllegalStateException("does not speak $lang")
        stopSpeaking = false
        speaking = m.id
        val t0 = System.currentTimeMillis()
        try {
            val e = engine(m)
            val rate = e.sampleRate()
            var track = if (play) openTrack(rate) else null
            var first = -1L
            // Audio is played as it is made, so speech starts before the whole answer is ready.
            val audio = e.generateWithConfigAndCallback(text, generation(m, lang)) { chunk ->
                if (first < 0) first = System.currentTimeMillis() - t0
                track?.let { if (it.write(chunk, 0, chunk.size, AudioTrack.WRITE_BLOCKING) < 0) { runCatching { it.release() }; track = null; noSpeaker = true } }
                if (stopSpeaking) 0 else 1
            }
            val made = System.currentTimeMillis() - t0
            if (audio.samples.isEmpty()) throw IllegalStateException("no audio was made")
            track?.let { runCatching { it.stop() }; it.release() }
            saveTo?.let { Wav.write(it, audio.samples, rate) }
            return Spoken(m.id, lang, made, if (first < 0) made else first, audio.samples.size.toDouble() / rate, file = saveTo?.absolutePath, stopped = stopSpeaking)
        } finally { speaking = null }
    }

    // Android's own voice: the fallback, and the voice for languages no downloaded voice speaks.
    @Volatile private var androidTts: TextToSpeech? = null
    private fun android(): TextToSpeech {
        androidTts?.let { return it }
        val ready = CountDownLatch(1); var status = TextToSpeech.ERROR
        val t = TextToSpeech(context.applicationContext) { s -> status = s; ready.countDown() }
        if (!ready.await(15, TimeUnit.SECONDS) || status != TextToSpeech.SUCCESS) { t.shutdown(); throw IllegalStateException("Android's voice is not available on this phone") }
        androidTts = t
        return t
    }

    private fun speakAndroid(text: String, lang: String, play: Boolean, saveTo: File?): Spoken {
        val t = android()
        val loc = Locale.forLanguageTag(if (lang == "zh") "zh-CN" else lang)
        val avail = t.setLanguage(loc)
        if (avail == TextToSpeech.LANG_MISSING_DATA || avail == TextToSpeech.LANG_NOT_SUPPORTED) throw IllegalStateException("Android has no ${loc.displayLanguage} voice on this phone")
        speaking = VoiceCatalog.ANDROID
        val t0 = System.currentTimeMillis()
        val done = CountDownLatch(1); var first = -1L; var failed: String? = null
        t.setOnUtteranceProgressListener(object : UtteranceProgressListener() {
            override fun onStart(id: String?) { first = System.currentTimeMillis() - t0 }
            override fun onDone(id: String?) { done.countDown() }
            @Deprecated("Deprecated in Java") override fun onError(id: String?) { failed = "Android's voice failed"; done.countDown() }
            override fun onError(id: String?, code: Int) { failed = "Android's voice failed ($code)"; done.countDown() }
            override fun onStop(id: String?, interrupted: Boolean) { done.countDown() }
        })
        try {
            val id = "lsb-${System.nanoTime()}"
            val file = saveTo ?: if (!play) File(context.cacheDir, "android-voice.wav") else null
            file?.parentFile?.mkdirs()
            if (file != null) t.synthesizeToFile(text, null, file, id) else t.speak(text, TextToSpeech.QUEUE_FLUSH, null, id)
            done.await(maxOf(30L, text.length / 5L), TimeUnit.SECONDS)
            failed?.let { throw IllegalStateException(it) }
            val secs = file?.let { runCatching { Wav.read(it).let { (s, r) -> s.size.toDouble() / r } }.getOrNull() } ?: 0.0
            // A file was made for a test or the comparison: play it when asked.
            if (file != null && play) runCatching { Wav.read(file).let { (s, r) -> playSamples(s, r) } }
            val ms = System.currentTimeMillis() - t0
            return Spoken(VoiceCatalog.ANDROID, lang, ms, if (first < 0) ms else first, secs, file = file?.absolutePath)
        } finally { speaking = null }
    }

    /** Plays saved audio (the comparison's Play button). */
    fun playSamples(samples: FloatArray, rate: Int) {
        stopSpeaking = false
        val track = openTrack(rate) ?: return
        var i = 0
        while (i < samples.size && !stopSpeaking) {
            val n = minOf(4096, samples.size - i)
            if (track.write(samples, i, n, AudioTrack.WRITE_BLOCKING) < 0) { noSpeaker = true; break }
            i += n
        }
        runCatching { track.stop() }; track.release()
    }

    /** True once the phone refused to play audio (no speaker, or one in use); the text is still made and saved. */
    @Volatile var noSpeaker = false
        private set

    /** A stream to the speaker, or null when the phone has none that will open (the emulator runs without audio). */
    private fun openTrack(rate: Int): AudioTrack? = runCatching {
        AudioTrack.Builder()
            .setAudioAttributes(AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_ASSISTANT).setContentType(AudioAttributes.CONTENT_TYPE_SPEECH).build())
            .setAudioFormat(AudioFormat.Builder().setEncoding(AudioFormat.ENCODING_PCM_FLOAT).setSampleRate(rate).setChannelMask(AudioFormat.CHANNEL_OUT_MONO).build())
            .setBufferSizeInBytes(AudioTrack.getMinBufferSize(rate, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_FLOAT) * 4)
            .setTransferMode(AudioTrack.MODE_STREAM).build()
    }.getOrNull()?.let { t ->
        if (t.state != AudioTrack.STATE_INITIALIZED) { t.release(); noSpeaker = true; null }
        else runCatching { t.play(); t }.getOrElse { t.release(); noSpeaker = true; null }
    }

    // ---------------------------------------------------------------- listening

    @Synchronized private fun recognizer(lang: String): OfflineRecognizer {
        val m = VoiceCatalog.listener
        if (!isInstalled(m)) throw IllegalStateException("${m.displayName} is not downloaded yet. Download it in Setup, Voice.")
        val key = "${m.id}:$lang"
        asr?.let { if (it.first == key) return it.second; it.second.release(); asr = null }
        val cfg = OfflineRecognizerConfig(modelConfig = OfflineModelConfig(
            whisper = OfflineWhisperModelConfig(encoder = pathOf(m, Regex(".*encoder.*\\.onnx")), decoder = pathOf(m, Regex(".*decoder.*\\.onnx")), language = lang, task = "transcribe"),
            tokens = pathOf(m, Regex(".*tokens\\.txt")), numThreads = threads()))
        return OfflineRecognizer(config = cfg).also { asr = key to it }
    }

    // ---- TinyASR English (v0.5.0): one engine for the mic and for Spoken words.
    private var tiny: TinyAsr? = null

    /** TinyASR, loaded once; null when it is not on the phone. */
    @Synchronized fun tinyAsr(): TinyAsr? {
        tiny?.let { return it }
        val m = VoiceCatalog.tinyasr
        if (!isInstalled(m)) return null
        val files = m.files.map { f -> TinyAsr.unpacked(cache.locate(pin(m, f))!!, f.unpackedBytes) }
        return TinyAsr.load(files[0], files[1], files[2]).also { tiny = it }
    }

    @Synchronized private fun closeTiny() { tiny?.close(); tiny = null }

    /**
     * Writes down what is said in [samples]; [lang] empty lets the listener find the language. The listener is the one
     * picked for the mic, or [listener] when given (REST API). TinyASR English hears English: for another language the
     * mic uses Whisper small when it is on the phone (drawing of Dec 30).
     */
    fun listen(samples: FloatArray, rate: Int, lang: String = "", listener: String? = null): Heard {
        val t0 = System.currentTimeMillis()
        val installed = VoiceCatalog.listeners.filter { isInstalled(it) }.map { it.id }.toSet()
        val chosen = listener ?: listenerId
        var heard: String? = null
        if (chosen == VoiceCatalog.TINYASR && VoiceCatalog.TINYASR in installed && lang.isBlank()) {
            val t = tinyAsr()
            heard = t?.detect(io.github.jalam1001.lsb.voice.Resample16k.all(samples, rate))?.takeIf { it.p >= 0.5f }?.lang
        }
        val by = VoiceCatalog.listenRoute(chosen, lang, heard, installed)
            ?: throw IllegalStateException("${VoiceCatalog.listener.displayName} is not downloaded yet. Download it in Setup, Voice.")
        if (by == VoiceCatalog.TINYASR) {
            val pieces = tinyAsr()!!.transcribe(samples, rate, "en")
            val text = pieces.joinToString(" ") { it.text.trim() }.replace(Regex("\\s+"), " ").trim()
            return Heard(text, System.currentTimeMillis() - t0, samples.size.toDouble() / rate, "en", by)
        }
        val r = recognizer(lang)
        val s = r.createStream()
        s.acceptWaveform(samples, rate)
        r.decode(s)
        val res = r.getResult(s)
        s.release()
        return Heard(res.text.trim(), System.currentTimeMillis() - t0, samples.size.toDouble() / rate, res.lang.ifBlank { null }, VoiceCatalog.WHISPER)
    }

    // The microphone: recording runs until stopRecording(), then Whisper writes it down.
    @Volatile private var recording = false
    @Volatile var level: Float = 0f; private set
    val isRecording get() = recording

    @Synchronized fun record(maxSeconds: Int = 60): RecordingHandle {
        if (recording) throw IllegalStateException("already recording")
        val rate = 16000
        val min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT)
        @Suppress("MissingPermission")
        val rec = AudioRecord(MediaRecorder.AudioSource.VOICE_RECOGNITION, rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_FLOAT, maxOf(min, rate))
        if (rec.state != AudioRecord.STATE_INITIALIZED) { rec.release(); throw IllegalStateException("The microphone could not be opened") }
        recording = true
        val h = RecordingHandle(rate)
        rec.startRecording()
        h.thread = thread(name = "lsb-mic", isDaemon = true) {
            val buf = FloatArray(1600)
            try {
                while (recording && h.size() < rate * maxSeconds) {
                    val n = rec.read(buf, 0, buf.size, AudioRecord.READ_BLOCKING)
                    if (n > 0) { h.add(buf, n); var peak = 0f; for (i in 0 until n) peak = maxOf(peak, kotlin.math.abs(buf[i])); level = peak }
                }
            } finally { rec.stop(); rec.release(); recording = false; level = 0f }
        }
        return h
    }

    fun stopRecording() { recording = false }

    class RecordingHandle(val rate: Int) {
        internal var thread: Thread? = null
        private var data = FloatArray(16000 * 10); private var n = 0
        @Synchronized internal fun add(b: FloatArray, k: Int) { if (n + k > data.size) data = data.copyOf(maxOf(data.size * 2, n + k)); System.arraycopy(b, 0, data, n, k); n += k }
        @Synchronized fun size() = n
        fun samples(): FloatArray { thread?.join(3000); return synchronized(this) { data.copyOf(n) } }
        val seconds get() = size().toDouble() / rate
    }

    fun describe(): Map<String, Any?> = mapOf(
        "selected" to selectedId,
        "speaking" to speaking,
        "recording" to recording,
        "listener" to listenerId,
        "listener_ready" to listenerReady(),
        "listeners" to VoiceCatalog.listeners.map { mapOf("id" to it.id, "name" to it.displayName, "installed" to isInstalled(it), "languages" to it.languages) },
        "last_error" to lastError,
        "no_speaker" to noSpeaker,
        "runtime" to "sherpa-onnx 2.0.4 (CPU)",
        "used_bytes" to usedBytes(),
        "kept_in" to cache.targetDir().absolutePath,
        "models" to (VoiceCatalog.models.map { m ->
            mapOf("id" to m.id, "name" to m.displayName, "kind" to m.kind, "engine" to m.engine, "languages" to m.languages, "bytes" to m.bytes,
                "license" to m.license, "note" to m.note, "installed" to isInstalled(m))
        } + listOf(mapOf("id" to VoiceCatalog.ANDROID, "name" to VoiceCatalog.ANDROID_NAME, "kind" to "speak", "engine" to "android", "bytes" to 0, "installed" to true))),
        "install" to state.let { s -> mapOf("running" to s.running, "model" to s.model, "file" to s.file, "phase" to s.phase, "bytes_done" to s.bytesDone,
            "bytes_total" to s.bytesTotal, "error" to s.error, "finished_at_ms" to s.finishedAtMillis) },
    )
}

/** 16-bit PCM WAV files for the voice tests and the comparison. */
object Wav {
    fun write(f: File, s: FloatArray, rate: Int) {
        f.parentFile?.mkdirs()
        val b = ByteBuffer.allocate(44 + s.size * 2).order(ByteOrder.LITTLE_ENDIAN)
        b.put("RIFF".toByteArray()); b.putInt(36 + s.size * 2); b.put("WAVEfmt ".toByteArray()); b.putInt(16); b.putShort(1); b.putShort(1)
        b.putInt(rate); b.putInt(rate * 2); b.putShort(2); b.putShort(16); b.put("data".toByteArray()); b.putInt(s.size * 2)
        for (x in s) b.putShort((x.coerceIn(-1f, 1f) * 32767).toInt().toShort())
        f.writeBytes(b.array())
    }

    /** Reads a PCM WAV (16-bit or float, first channel). */
    fun read(f: File): Pair<FloatArray, Int> {
        val b = ByteBuffer.wrap(f.readBytes()).order(ByteOrder.LITTLE_ENDIAN)
        b.position(12)
        var rate = 16000; var ch = 1; var bits = 16; var fmt = 1
        while (b.remaining() >= 8) {
            val id = String(ByteArray(4).also { b.get(it) }); val len = b.int
            if (id == "fmt ") { val p = b.position(); fmt = b.short.toInt(); ch = b.short.toInt(); rate = b.int; b.int; b.short; bits = b.short.toInt(); b.position(p + len) }
            else if (id == "data") {
                val n = minOf(len, b.remaining()) / (bits / 8) / ch
                val out = FloatArray(n)
                for (i in 0 until n) {
                    out[i] = if (fmt == 3 && bits == 32) b.float else b.short / 32768f
                    for (c in 1 until ch) { if (fmt == 3 && bits == 32) b.float else b.short }
                }
                return out to rate
            } else b.position(b.position() + len + (len and 1))
        }
        throw IllegalArgumentException("${f.name} has no audio")
    }
}
