package io.github.jalam1001.lsb.app

import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.indexing.PictureEmbedder
import io.github.jalam1001.lsb.inference.PictureModels
import io.github.jalam1001.lsb.inference.l2normalize
import java.io.File

/**
 * WeMM-Embedding-Omni 0.9B running in-process with llama.cpp (src/main/cpp, lsb_core embed): the optional picture-search
 * model of v0.4.0. One request at a time. Prompts are built as llama-server builds them, which step 2 measured. Videos and
 * sound files (with WeMM's sound part) follow Tencent's own runner: 16 frames spread over a video, the first 60 s of sound.
 */
class EmbedModel private constructor(private var handle: Long, private var audio: Long, val loadMillis: Long) : PictureEmbedder, AutoCloseable {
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

    /** Videos and sound files come with WeMM's sound part (audio.gguf), with the tester's limits of Dec 26. */
    override val takesMedia: Boolean get() = audio != 0L

    override fun embedVideoFrames(location: String): FloatArray? = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        val f = AndroidMediaDecode.frames(location) { total, fps -> nativeFrameIndices(total, fps, PictureModels.WEMM_VIDEO_FRAMES) } ?: return null
        nativeEmbedFrames(handle, f.rgb, f.width, f.height, f.indices, f.fps)?.let { l2normalize(it) }
    }

    override fun embedSound(location: String): FloatArray? = synchronized(this) {
        check(handle != 0L) { "model is closed" }
        if (audio == 0L) return null
        // A little more than the limit is decoded, so the cut falls after resampling, as in Tencent's runner.
        val pcm = AndroidMediaDecode.pcm(location, PictureModels.WEMM_SOUND_SECONDS + 0.5) ?: return null
        nativeEmbedAudio(handle, audio, pcm.samples, pcm.rate, PictureModels.WEMM_SOUND_SECONDS)?.let { l2normalize(it) }
    }

    override fun close() = synchronized(this) {
        if (audio != 0L) { nativeFreeAudio(audio); audio = 0L }
        if (handle != 0L) { nativeFree(handle); handle = 0L }
    }

    companion object {
        init { System.loadLibrary("lsb_llm") }

        fun load(model: File, mmproj: File, audio: File?, threads: Int = LlamaModel.defaultThreads()): EmbedModel {
            val t0 = System.currentTimeMillis()
            val h = nativeLoadEmbed(model.absolutePath, mmproj.absolutePath, 4096, threads, PictureModels.WEMM_MIN_IMAGE_TOKENS, PictureModels.WEMM_IMAGE_TOKENS)
            if (h == 0L) throw IllegalStateException("llama.cpp could not load ${model.name}")
            val a = audio?.let { nativeLoadAudio(it.absolutePath, threads) } ?: 0L
            return EmbedModel(h, a, System.currentTimeMillis() - t0)
        }

        @JvmStatic private external fun nativeLoadEmbed(path: String, mmproj: String, nCtx: Int, nThreads: Int, minImageTokens: Int, maxImageTokens: Int): Long
        @JvmStatic private external fun nativeFree(handle: Long)
        @JvmStatic private external fun nativeMarker(): String
        @JvmStatic private external fun nativeEmbed(handle: Long, prompt: ByteArray, rgb: ByteArray?, width: Int, height: Int): FloatArray?
        @JvmStatic private external fun nativeLoadAudio(path: String, nThreads: Int): Long
        @JvmStatic private external fun nativeFreeAudio(audio: Long)
        @JvmStatic private external fun nativeEmbedAudio(handle: Long, audio: Long, pcm: FloatArray, rate: Int, maxSeconds: Double): FloatArray?
        @JvmStatic private external fun nativeFrameIndices(total: Long, fps: Double, maxFrames: Int): LongArray
        @JvmStatic private external fun nativeEmbedFrames(handle: Long, frames: Array<ByteArray>, width: Int, height: Int, indices: LongArray, fps: Double): FloatArray?
    }
}
