package io.github.jalam1001.lsb.app

import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.inference.Description
import io.github.jalam1001.lsb.inference.PictureDescriber
import io.github.jalam1001.lsb.rag.Generation
import io.github.jalam1001.lsb.rag.GenerationStats
import io.github.jalam1001.lsb.rag.LanguageModel
import java.io.File

/** A GGUF model running in-process with llama.cpp (src/main/cpp). One generation at a time. */
class LlamaModel private constructor(
    private var handle: Long,
    override val id: String,
    override val contextTokens: Int,
    val threads: Int,
    val loadMillis: Long,
    /** Turns off Qwen3.5's thinking step (empty think block in the prompt). */
    private val noThink: Boolean,
) : LanguageModel, AutoCloseable {
    /** Whether the image part is loaded, so [describe] can see pictures. */
    @Volatile var vision = false; private set
    @Volatile var visionLoadMillis = 0L; private set

    /** Loads the image part (mmproj). [maxImageTokens] caps how many tokens one picture costs. */
    fun loadVision(mmproj: File, maxImageTokens: Int = 256): Boolean = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        val t0 = System.currentTimeMillis()
        vision = nativeLoadVision(handle, mmproj.absolutePath, maxImageTokens)
        visionLoadMillis = System.currentTimeMillis() - t0
        vision
    }

    /** Describes a picture (the model sees it through its image part). */
    fun describe(img: Rgb, prompt: String = PictureDescriber.PROMPT, system: String = PictureDescriber.SYSTEM, maxTokens: Int = 120): Description? = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        if (!vision) return null
        val rgb = ByteArray(img.width * img.height * 3)
        var j = 0
        for (p in img.argb) { rgb[j++] = (p shr 16).toByte(); rgb[j++] = (p shr 8).toByte(); rgb[j++] = p.toByte() }
        val t0 = System.currentTimeMillis()
        val bytes = nativeGenerate(handle, system.toByteArray(), prompt.toByteArray(), rgb, img.width, img.height, noThink, maxTokens, null) ?: return null
        val s = nativeLastStats(handle)
        Description(io.github.jalam1001.lsb.rag.LlmCatalog.withoutThinking(String(bytes, Charsets.UTF_8)), System.currentTimeMillis() - t0, s[5].toInt(), s[1].toInt())
    }

    /** Answers [user] about a picture (chat mode), writing as it goes; null when the model cannot see pictures. */
    fun ask(img: Rgb, system: String, user: String, maxTokens: Int, onText: ((String) -> Boolean)?): String? = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        if (!vision) return null
        val rgb = ByteArray(img.width * img.height * 3)
        var j = 0
        for (p in img.argb) { rgb[j++] = (p shr 16).toByte(); rgb[j++] = (p shr 8).toByte(); rgb[j++] = p.toByte() }
        val sink = onText?.let { cb -> ByteSink { b -> cb(io.github.jalam1001.lsb.rag.LlmCatalog.withoutThinking(decodePartial(b))) } }
        val bytes = nativeGenerate(handle, system.toByteArray(), user.toByteArray(), rgb, img.width, img.height, noThink, maxTokens, sink) ?: return null
        io.github.jalam1001.lsb.rag.LlmCatalog.withoutThinking(String(bytes, Charsets.UTF_8))
    }

    /**
     * Reads a page with DT-OCR-1.0 (v0.5.1): its prompt before the picture, thinking off, greedy with no repetition penalty,
     * as DT-OCR's own pipeline asks for it. Null when the image part is not loaded or the page did not fit.
     */
    fun readPage(img: Rgb, prompt: String, maxTokens: Int, onText: ((String) -> Boolean)?): String? = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        if (!vision) return null
        val rgb = ByteArray(img.width * img.height * 3)
        var j = 0
        for (p in img.argb) { rgb[j++] = (p shr 16).toByte(); rgb[j++] = (p shr 8).toByte(); rgb[j++] = p.toByte() }
        val sink = onText?.let { cb -> ByteSink { b -> cb(decodePartial(b)) } }
        val bytes = nativeReadPage(handle, prompt.toByteArray(), rgb, img.width, img.height, maxTokens, sink) ?: return null
        String(bytes, Charsets.UTF_8)
    }

    /** Stops the generation under way, also while it reads its prompt or picture (not synchronized: it is called while one runs). */
    fun abort() { val h = handle; if (h != 0L) nativeAbort(h) }

    /** Stats of the last call: prompt tokens, output tokens, prefill us, generation us, stopped by limit, image tokens, image us. */
    fun lastStats(): LongArray = synchronized(this) { nativeLastStats(handle) }

    /** Called from native code after every token with all bytes written so far. */
    fun interface ByteSink { fun onBytes(bytes: ByteArray): Boolean }

    override fun countTokens(text: String): Int = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        nativeCountTokens(handle, text.toByteArray())
    }

    override fun generate(system: String, user: String, maxTokens: Int, onText: ((String) -> Boolean)?): Generation = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        val sink = onText?.let { cb -> ByteSink { b -> cb(io.github.jalam1001.lsb.rag.LlmCatalog.withoutThinking(decodePartial(b))) } }
        val bytes = nativeGenerate(handle, system.toByteArray(), user.toByteArray(), null, 0, 0, noThink, maxTokens, sink)
            ?: throw IllegalStateException("generation failed (prompt too long or decode error)")
        val s = nativeLastStats(handle)
        Generation(io.github.jalam1001.lsb.rag.LlmCatalog.withoutThinking(String(bytes, Charsets.UTF_8)), GenerationStats(s[0].toInt(), s[1].toInt(), s[2] / 1000, s[3] / 1000), s[4] == 1L)
    }

    override fun close() = synchronized(this) {
        if (handle != 0L) { nativeFree(handle); handle = 0L }
    }

    companion object {
        init { System.loadLibrary("lsb_llm") }

        /** Decodes UTF-8 written so far, leaving out a character that is not complete yet. */
        fun decodePartial(b: ByteArray): String = String(b, Charsets.UTF_8).trimEnd('\uFFFD')

        fun defaultThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

        fun load(file: File, id: String, contextTokens: Int = 4096, threads: Int = defaultThreads(), noThink: Boolean = false): LlamaModel {
            val t0 = System.currentTimeMillis()
            val h = nativeLoad(file.absolutePath, contextTokens, threads)
            if (h == 0L) throw IllegalStateException("llama.cpp could not load ${file.name}")
            return LlamaModel(h, id, contextTokens, threads, System.currentTimeMillis() - t0, noThink)
        }

        @JvmStatic private external fun nativeLoad(path: String, nCtx: Int, nThreads: Int): Long
        @JvmStatic private external fun nativeFree(handle: Long)
        @JvmStatic private external fun nativeCountTokens(handle: Long, text: ByteArray): Int
        @JvmStatic private external fun nativeLastStats(handle: Long): LongArray
        @JvmStatic private external fun nativeLoadVision(handle: Long, mmproj: String, maxImageTokens: Int): Boolean
        @JvmStatic private external fun nativeGenerate(handle: Long, system: ByteArray, user: ByteArray, rgb: ByteArray?, width: Int, height: Int,
                                                       noThink: Boolean, maxTokens: Int, sink: ByteSink?): ByteArray?
        @JvmStatic private external fun nativeAbort(handle: Long)
        @JvmStatic private external fun nativeReadPage(handle: Long, user: ByteArray, rgb: ByteArray, width: Int, height: Int, maxTokens: Int, sink: ByteSink?): ByteArray?
    }
}
