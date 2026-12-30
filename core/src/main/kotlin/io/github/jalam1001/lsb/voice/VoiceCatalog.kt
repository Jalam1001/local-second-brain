package io.github.jalam1001.lsb.voice

/**
 * The voice models (v0.3.2): three voices that read answers aloud, compared side by side as the tester chose on
 * Dec 22 (Supertonic 3, Kokoro, Pocket TTS), with Android's own voice as the fallback, and Whisper small, which
 * writes down what is said into the microphone. All run on the phone through sherpa-onnx. Each file is downloaded
 * once from the makers' Hugging Face mirrors at a pinned revision and checked against its SHA-256
 * (tools/voice-probe/results/pins.json, where the files were also compared with the GitHub release archives).
 */
object VoiceCatalog {
    data class VoiceFile(val repo: String, val revision: String, val file: String, val bytes: Long, val sha256: String,
                         /** Where the file comes from when it is not on Hugging Face (TinyASR's files are on GitHub). */
                         val source: String? = null,
                         /** The size of the file unpacked, for a .gz file the app unpacks once after the download. */
                         val unpackedBytes: Long? = null) {
        val url get() = source ?: "https://huggingface.co/$repo/resolve/$revision/$file"
        val packed get() = file.endsWith(".gz")
        /** The name of the unpacked file (the .gz name without .gz). */
        val unpackedName get() = if (packed) file.removeSuffix(".gz") else file
    }

    data class VoiceModel(
        val id: String,
        val displayName: String,
        /** "speak" for a voice, "listen" for speech to text. */
        val kind: String,
        /** supertonic, kokoro, pocket or whisper: how sherpa-onnx loads it; tinyasr: TinyASR (v0.5.0). */
        val engine: String,
        /** Language codes as the translator uses them (Translator.languages). */
        val languages: List<String>,
        val license: String,
        val note: String,
        val files: List<VoiceFile>,
    ) {
        val bytes: Long get() = files.sumOf { it.bytes }
        fun localName(f: VoiceFile) = "$id/${f.file}"
        fun speaks(lang: String) = lang in languages
    }

    /** Android's own voice (TextToSpeech): nothing to download, every language whose voice Android has; the fallback. */
    const val ANDROID = "android"
    const val ANDROID_NAME = "Android's voice"

    val models: List<VoiceModel> = VoicePins.models

    fun byId(id: String) = models.firstOrNull { it.id == id }
    val voices: List<VoiceModel> get() = models.filter { it.kind == "speak" }
    /** Whisper small, the listener since v0.3.2 and the default. */
    val listener: VoiceModel get() = models.first { it.id == WHISPER }
    /** The listeners in the order the Voice menu shows them: Whisper small, then TinyASR English (v0.5.0). */
    val listeners: List<VoiceModel> get() = models.filter { it.kind == "listen" }
    val tinyasr: VoiceModel get() = models.first { it.id == TINYASR }

    const val WHISPER = "whisper-small"
    const val TINYASR = "tinyasr-en"

    /**
     * Which listener writes down a recording (v0.5.0, the drawing of Dec 30: "For other languages, the mic uses Whisper
     * small, which is on this phone"). [chosen] is the listener picked for the mic, [lang] the language the screen asks
     * for ("" when it lets the listener work it out), [heard] the language TinyASR's check heard (null when not checked
     * or no speech), [installed] the listeners on the phone. Null when none can.
     */
    fun listenRoute(chosen: String, lang: String, heard: String?, installed: Set<String>): String? {
        val tiny = TINYASR in installed
        val whisper = WHISPER in installed
        if (chosen != TINYASR || !tiny) return if (whisper) WHISPER else if (tiny) TINYASR else null
        val want = lang.ifBlank { heard ?: "en" }
        return when {
            tinyasr.languages.contains(want) -> TINYASR
            whisper -> WHISPER
            else -> TINYASR
        }
    }

    fun displayName(id: String) = if (id == ANDROID) ANDROID_NAME else byId(id)?.displayName ?: id

    /**
     * The voices to try for [lang], in order: the chosen one if it speaks [lang], then the other installed voices
     * that do (Kokoro for Chinese, which Supertonic 3 does not speak), then Android's voice, which also takes over
     * when a voice fails (the tester's words: "optional in case TTS blow up").
     */
    fun route(chosen: String, lang: String, installed: Set<String>): List<String> {
        val out = ArrayList<String>()
        byId(chosen)?.takeIf { it.kind == "speak" && it.id in installed && it.speaks(lang) }?.let { out += it.id }
        voices.filter { it.id in installed && it.speaks(lang) && it.id !in out }.forEach { out += it.id }
        out += ANDROID
        return out
    }
}
