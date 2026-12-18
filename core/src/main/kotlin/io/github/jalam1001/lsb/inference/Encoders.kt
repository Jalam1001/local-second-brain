package io.github.jalam1001.lsb.inference

import ai.onnxruntime.OnnxTensor
import ai.onnxruntime.OrtEnvironment
import ai.onnxruntime.OrtSession
import io.github.jalam1001.lsb.extraction.Rgb
import java.io.File
import java.nio.FloatBuffer
import java.nio.LongBuffer
import kotlin.math.sqrt

/** Encodes text into the TEXT vector space. */
interface TextEncoder : AutoCloseable {
    val dim: Int
    fun encode(texts: List<String>): List<FloatArray>
}

/** Encodes images and text into the shared VISUAL (CLIP) vector space. */
interface VisualEncoder : AutoCloseable {
    val dim: Int
    fun encodeImage(img: Rgb): FloatArray
    fun encodeText(texts: List<String>): List<FloatArray>
    /** Frees the image tower (the largest model) when indexing is over. */
    fun releaseImageModel() {}
}

fun l2normalize(v: FloatArray): FloatArray {
    var s = 0.0
    for (x in v) s += x * x
    val n = sqrt(s).toFloat().takeIf { it > 0 } ?: 1f
    for (i in v.indices) v[i] /= n
    return v
}

internal object Ort {
    val env: OrtEnvironment by lazy { OrtEnvironment.getEnvironment() }
    fun session(file: File, threads: Int): OrtSession {
        val opts = OrtSession.SessionOptions().apply {
            setIntraOpNumThreads(threads)
            setOptimizationLevel(OrtSession.SessionOptions.OptLevel.ALL_OPT)
        }
        return env.createSession(file.absolutePath, opts)
    }
}

/** all-MiniLM-L6-v2: WordPiece, mean pooling over the attention mask, L2 normalisation. */
class MiniLmEncoder(dir: File, threads: Int = 4) : TextEncoder {
    private val tokenizer = WordPieceTokenizer(File(dir, "vocab.txt").readLines(), maxLen = 256)
    private val session = Ort.session(File(dir, "model.onnx"), threads)
    override val dim = 384

    override fun encode(texts: List<String>): List<FloatArray> {
        val out = ArrayList<FloatArray>(texts.size)
        for (batch in texts.chunked(8)) out += encodeBatch(batch)
        return out
    }

    private fun encodeBatch(texts: List<String>): List<FloatArray> {
        val encoded = texts.map { tokenizer.encode(it) }
        val len = encoded.maxOf { it.size }
        val n = encoded.size
        val ids = LongArray(n * len) { tokenizer.padId.toLong() }
        val mask = LongArray(n * len)
        for (i in 0 until n) for (j in encoded[i].indices) { ids[i * len + j] = encoded[i][j].toLong(); mask[i * len + j] = 1 }
        val shape = longArrayOf(n.toLong(), len.toLong())
        val env = Ort.env
        val inputs = HashMap<String, OnnxTensor>()
        try {
            for (name in session.inputNames) {
                inputs[name] = when (name) {
                    "input_ids" -> OnnxTensor.createTensor(env, LongBuffer.wrap(ids), shape)
                    "attention_mask" -> OnnxTensor.createTensor(env, LongBuffer.wrap(mask), shape)
                    "token_type_ids" -> OnnxTensor.createTensor(env, LongBuffer.wrap(LongArray(n * len)), shape)
                    else -> error("unexpected model input $name")
                }
            }
            session.run(inputs).use { res ->
                val t = res.get(0) as OnnxTensor
                val fb = t.floatBuffer
                val hidden = t.info.shape[2].toInt()
                return (0 until n).map { i ->
                    val v = FloatArray(hidden)
                    var count = 0
                    for (j in 0 until len) {
                        if (mask[i * len + j] == 0L) continue
                        count++
                        val base = (i * len + j) * hidden
                        for (k in 0 until hidden) v[k] += fb.get(base + k)
                    }
                    for (k in 0 until hidden) v[k] /= maxOf(1, count)
                    l2normalize(v)
                }
            }
        } finally {
            inputs.values.forEach { it.close() }
        }
    }

    override fun close() = session.close()
}

/** CLIP ViT-B/32 with separate text and image towers, each loaded on first use. */
class ClipEncoder(private val dir: File, private val threads: Int = 4) : VisualEncoder {
    private val tokenizer by lazy { ClipTokenizer(File(dir, "vocab.json").readText(), File(dir, "merges.txt").readLines()) }
    private var textSession: OrtSession? = null
    private var visionSession: OrtSession? = null
    override val dim = 512

    @Synchronized private fun text(): OrtSession = textSession ?: Ort.session(File(dir, "text_model.onnx"), threads).also { textSession = it }
    @Synchronized private fun vision(): OrtSession = visionSession ?: Ort.session(File(dir, "vision_model.onnx"), threads).also { visionSession = it }

    private fun pickEmbeds(res: OrtSession.Result, key: String): OnnxTensor {
        for (e in res) if (e.key.contains(key)) return e.value as OnnxTensor
        return res.get(0) as OnnxTensor
    }

    override fun encodeImage(img: Rgb): FloatArray {
        val pixels = ImagePreprocess.clip(img)
        val s = vision()
        OnnxTensor.createTensor(Ort.env, FloatBuffer.wrap(pixels), longArrayOf(1, 3, 224, 224)).use { t ->
            s.run(mapOf(s.inputNames.first() to t)).use { res ->
                val e = pickEmbeds(res, "image_embeds")
                val v = FloatArray(e.info.shape.last().toInt())
                e.floatBuffer.get(v)
                return l2normalize(v)
            }
        }
    }

    override fun encodeText(texts: List<String>): List<FloatArray> {
        val s = text()
        return texts.map { text ->
            val ids = tokenizer.encode(text)
            val shape = longArrayOf(1, ids.size.toLong())
            val inputs = HashMap<String, OnnxTensor>()
            try {
                for (name in s.inputNames) inputs[name] = when (name) {
                    "input_ids" -> OnnxTensor.createTensor(Ort.env, LongBuffer.wrap(LongArray(ids.size) { ids[it].toLong() }), shape)
                    "attention_mask" -> OnnxTensor.createTensor(Ort.env, LongBuffer.wrap(LongArray(ids.size) { 1 }), shape)
                    else -> error("unexpected model input $name")
                }
                s.run(inputs).use { res ->
                    val e = pickEmbeds(res, "text_embeds")
                    val v = FloatArray(e.info.shape.last().toInt())
                    e.floatBuffer.get(v)
                    l2normalize(v)
                }
            } finally { inputs.values.forEach { it.close() } }
        }
    }

    @Synchronized override fun releaseImageModel() { visionSession?.close(); visionSession = null }
    @Synchronized override fun close() { textSession?.close(); textSession = null; releaseImageModel() }
}
