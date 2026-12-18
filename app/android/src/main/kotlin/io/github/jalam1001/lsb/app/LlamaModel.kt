package io.github.jalam1001.lsb.app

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
) : LanguageModel, AutoCloseable {

    /** Called from native code after every token with all bytes written so far. */
    fun interface ByteSink { fun onBytes(bytes: ByteArray): Boolean }

    override fun countTokens(text: String): Int = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        nativeCountTokens(handle, text.toByteArray())
    }

    override fun generate(system: String, user: String, maxTokens: Int, onText: ((String) -> Boolean)?): Generation = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        val sink = onText?.let { cb -> ByteSink { b -> cb(decodePartial(b)) } }
        val bytes = nativeGenerate(handle, system.toByteArray(), user.toByteArray(), maxTokens, sink)
            ?: throw IllegalStateException("generation failed (prompt too long or decode error)")
        val s = nativeLastStats(handle)
        Generation(String(bytes, Charsets.UTF_8), GenerationStats(s[0].toInt(), s[1].toInt(), s[2] / 1000, s[3] / 1000), s[4] == 1L)
    }

    override fun close() = synchronized(this) {
        if (handle != 0L) { nativeFree(handle); handle = 0L }
    }

    companion object {
        init { System.loadLibrary("lsb_llm") }

        /** Decodes UTF-8 written so far, leaving out a character that is not complete yet. */
        fun decodePartial(b: ByteArray): String = String(b, Charsets.UTF_8).trimEnd('\uFFFD')

        fun defaultThreads(): Int = Runtime.getRuntime().availableProcessors().coerceIn(2, 4)

        fun load(file: File, id: String, contextTokens: Int = 4096, threads: Int = defaultThreads()): LlamaModel {
            val t0 = System.currentTimeMillis()
            val h = nativeLoad(file.absolutePath, contextTokens, threads)
            if (h == 0L) throw IllegalStateException("llama.cpp could not load ${file.name}")
            return LlamaModel(h, id, contextTokens, threads, System.currentTimeMillis() - t0)
        }

        @JvmStatic private external fun nativeLoad(path: String, nCtx: Int, nThreads: Int): Long
        @JvmStatic private external fun nativeFree(handle: Long)
        @JvmStatic private external fun nativeCountTokens(handle: Long, text: ByteArray): Int
        @JvmStatic private external fun nativeLastStats(handle: Long): LongArray
        @JvmStatic private external fun nativeGenerate(handle: Long, system: ByteArray, user: ByteArray, maxTokens: Int, sink: ByteSink?): ByteArray?
    }
}
