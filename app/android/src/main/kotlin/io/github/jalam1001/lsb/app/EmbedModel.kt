package io.github.jalam1001.lsb.app

import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.indexing.PictureEmbedder
import io.github.jalam1001.lsb.inference.PictureModels
import io.github.jalam1001.lsb.inference.l2normalize
import java.io.File

/**
 * WeMM-Embedding-Omni 0.9B running in-process with llama.cpp (src/main/cpp, lsb_core embed): the optional picture-search
 * model of v0.4.0. One request at a time. Prompts are built as llama-server builds them, which step 2 measured.
 */
class EmbedModel private constructor(private var handle: Long, val loadMillis: Long) : PictureEmbedder, AutoCloseable {
    override val dim = PictureModels.WEMM_DIM
    private val marker: String = nativeMarker()

    /** The vector of a request, normalized; null if it could not be embedded. */
    fun embedText(text: String): FloatArray? = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        nativeEmbed(handle, PictureModels.wemmText(text).toByteArray(), null, 0, 0)?.let { l2normalize(it) }
    }

    override fun embedPicture(img: Rgb): FloatArray? = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        val rgb = ByteArray(img.width * img.height * 3)
        var j = 0
        for (p in img.argb) { rgb[j++] = (p shr 16).toByte(); rgb[j++] = (p shr 8).toByte(); rgb[j++] = p.toByte() }
        nativeEmbed(handle, PictureModels.wemmPicture(marker).toByteArray(), rgb, img.width, img.height)?.let { l2normalize(it) }
    }

    override fun close() = synchronized(this) { if (handle != 0L) { nativeFree(handle); handle = 0L } }

    companion object {
        init { System.loadLibrary("lsb_llm") }

        fun load(model: File, mmproj: File, threads: Int = LlamaModel.defaultThreads()): EmbedModel {
            val t0 = System.currentTimeMillis()
            val h = nativeLoadEmbed(model.absolutePath, mmproj.absolutePath, 4096, threads, PictureModels.WEMM_MIN_IMAGE_TOKENS, PictureModels.WEMM_IMAGE_TOKENS)
            if (h == 0L) throw IllegalStateException("llama.cpp could not load ${model.name}")
            return EmbedModel(h, System.currentTimeMillis() - t0)
        }

        @JvmStatic private external fun nativeLoadEmbed(path: String, mmproj: String, nCtx: Int, nThreads: Int, minImageTokens: Int, maxImageTokens: Int): Long
        @JvmStatic private external fun nativeFree(handle: Long)
        @JvmStatic private external fun nativeMarker(): String
        @JvmStatic private external fun nativeEmbed(handle: Long, prompt: ByteArray, rgb: ByteArray?, width: Int, height: Int): FloatArray?
    }
}
