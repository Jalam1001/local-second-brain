package io.github.jalam1001.lsb.app

import io.github.jalam1001.lsb.indexing.SpokenWords
import io.github.jalam1001.lsb.voice.Resample16k
import java.io.File
import java.io.FileOutputStream
import java.util.zip.GZIPInputStream

/** The native side (lsb_asr.cpp): Telegram's TinyASR library and its language check (v0.5.0). */
internal object TinyAsrNative {
    init { System.loadLibrary("lsb_asr") }
    @JvmStatic external fun nativeLoad(tzf: String, vad: String, lid: String, err: Array<String?>): Long
    @JvmStatic external fun nativeFree(h: Long)
    @JvmStatic external fun nativeFileNew(h: Long, lang: String, err: Array<String?>): Long
    @JvmStatic external fun nativeFilePush(h: Long, f: Long, pcm: FloatArray, n: Int): String?
    @JvmStatic external fun nativeFileFinish(h: Long, f: Long): String?
    @JvmStatic external fun nativeFileFree(f: Long)
    @JvmStatic external fun nativeDetect(h: Long, pcm: FloatArray, n: Int): String?
    @JvmStatic external fun nativeSpeechSeconds(h: Long, pcm: FloatArray, n: Int): Float
    @JvmStatic external fun nativeBigCores(h: Long): Int
}

/**
 * TinyASR English, loaded once from its three files (the .gz downloads, unpacked once beside them): writes down sound
 * of any length, a second at a time, and tells which language is spoken. Used by the mic (when picked in Setup, Voice)
 * and by Spoken words on the Models page.
 */
class TinyAsr private constructor(private var handle: Long) {
    /** What the language check heard: a code ("en", "es") and how sure it is, or null for no speech. */
    data class Heard(val lang: String, val p: Float)

    val bigCores: Int get() = TinyAsrNative.nativeBigCores(handle)

    /**
     * One recording written down piece by piece: push 16 kHz sound, then finish. A second of quiet goes before and after
     * it: without it TinyASR missed a sentence that starts or ends right at the edge (Dec 30, the budget sentence of the
     * emulator test); the times it returns are then moved back by that second.
     */
    inner class Recording internal constructor(private var f: Long) {
        private val pieces = ArrayList<SpokenWords.Piece>()
        init { add(TinyAsrNative.nativeFilePush(handle, f, QUIET, QUIET.size)) }
        private fun add(json: String?) {
            for (p in SpokenWords.parsePieces(json)) pieces += p.copy(start = (p.start - PAD_S).coerceAtLeast(0.0), end = (p.end - PAD_S).coerceAtLeast(0.0))
        }
        fun push(pcm16k: FloatArray, n: Int = pcm16k.size) {
            check(f != 0L) { "finished" }
            if (n <= 0) return
            synchronized(this@TinyAsr) { add(TinyAsrNative.nativeFilePush(handle, f, pcm16k, n)) }
        }
        fun finish(): List<SpokenWords.Piece> {
            if (f != 0L) synchronized(this@TinyAsr) {
                add(TinyAsrNative.nativeFilePush(handle, f, QUIET, QUIET.size))
                add(TinyAsrNative.nativeFileFinish(handle, f)); f = 0L
            }
            return pieces
        }
        fun abandon() { if (f != 0L) { TinyAsrNative.nativeFileFree(f); f = 0L } }
    }

    fun recording(lang: String = "en"): Recording {
        val err = arrayOfNulls<String>(1)
        val f = TinyAsrNative.nativeFileNew(handle, lang, err)
        if (f == 0L) throw IllegalStateException("TinyASR could not start: ${err[0] ?: "unknown"}")
        return Recording(f)
    }

    /** All of [samples] (any rate) at once: the words, with when they are said. */
    fun transcribe(samples: FloatArray, rate: Int, lang: String = "en"): List<SpokenWords.Piece> {
        val pcm = Resample16k.all(samples, rate)
        val r = recording(lang)
        try {
            var i = 0
            while (i < pcm.size) { val n = minOf(16000, pcm.size - i); r.push(pcm.copyOfRange(i, i + n)); i += n }
            return r.finish()
        } catch (e: Throwable) { r.abandon(); throw e }
    }

    /** The language spoken in 16 kHz sound (its first 30 s of speech), or null when no speech is heard. */
    fun detect(pcm16k: FloatArray): Heard? {
        val s = TinyAsrNative.nativeDetect(handle, pcm16k, pcm16k.size) ?: return null
        if (s.isBlank()) return null
        val (lang, p) = s.split(' ').let { it[0] to (it.getOrNull(1)?.toFloatOrNull() ?: 0f) }
        return Heard(lang, p)
    }

    /** Seconds of speech in 16 kHz sound (Silero VAD), or -1 when the check is missing. */
    fun speechSeconds(pcm16k: FloatArray): Float = TinyAsrNative.nativeSpeechSeconds(handle, pcm16k, pcm16k.size)

    @Synchronized fun close() { if (handle != 0L) { TinyAsrNative.nativeFree(handle); handle = 0L } }

    companion object {
        private const val PAD_S = 1.0
        private val QUIET = FloatArray(16000)

        /** Unpacks a downloaded .gz file once, beside it; returns the unpacked file. */
        fun unpacked(gz: File, expectedBytes: Long?): File {
            val out = File(gz.parentFile, gz.name.removeSuffix(".gz"))
            if (out.isFile && (expectedBytes == null || expectedBytes <= 0 || out.length() == expectedBytes)) return out
            val tmp = File(out.path + ".part")
            GZIPInputStream(gz.inputStream().buffered(1 shl 16)).use { i -> FileOutputStream(tmp).use { o -> i.copyTo(o, 1 shl 16) } }
            if (expectedBytes != null && expectedBytes > 0 && tmp.length() != expectedBytes) { tmp.delete(); throw IllegalStateException("${gz.name} unpacked to ${tmp.length()} bytes, expected $expectedBytes") }
            out.delete()
            if (!tmp.renameTo(out)) throw IllegalStateException("could not unpack ${gz.name}")
            return out
        }

        fun load(tzf: File, vad: File, lid: File?): TinyAsr {
            val err = arrayOfNulls<String>(1)
            val h = TinyAsrNative.nativeLoad(tzf.absolutePath, vad.absolutePath, lid?.absolutePath ?: "", err)
            if (h == 0L) throw IllegalStateException("TinyASR could not load: ${err[0] ?: "unknown"}")
            return TinyAsr(h)
        }
    }
}
