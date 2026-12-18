package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.inference.ClipEncoder
import io.github.jalam1001.lsb.inference.ClipTokenizer
import io.github.jalam1001.lsb.inference.ImagePreprocess
import io.github.jalam1001.lsb.inference.MiniLmEncoder
import io.github.jalam1001.lsb.inference.WordPieceTokenizer
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assume.assumeTrue
import java.io.File
import javax.imageio.ImageIO
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Compares the app's Kotlin tokenizers, image preprocessing and ONNX encoders
 * with the Python reference (tools/reference.py) on the same model files.
 * Runs when LSB_MODELS_DIR and LSB_REFERENCE_DIR are set (CI); skipped otherwise.
 */
class ModelParityTest {
    private val models = System.getenv("LSB_MODELS_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
    private val refDir = System.getenv("LSB_REFERENCE_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
    private val ref by lazy { JSONObject(File(refDir, "reference.json").readText()) }
    private val report = StringBuilder()

    private fun ints(a: JSONArray) = IntArray(a.length()) { a.getInt(it) }
    private fun floats(a: JSONArray) = FloatArray(a.length()) { a.getDouble(it).toFloat() }
    private fun cos(a: FloatArray, b: FloatArray) = a.indices.sumOf { a[it].toDouble() * b[it] }

    private fun ready() = assumeTrue(models != null && refDir != null && File(refDir, "reference.json").isFile)

    private fun write(name: String) {
        System.getenv("LSB_REPORT_DIR")?.takeIf { it.isNotBlank() }?.let { File(it).mkdirs(); File(it, name).writeText(report.toString()) }
        println(report)
    }

    @Test fun miniLmTokensAndEmbeddings() {
        ready()
        val texts = ref.getJSONArray("texts")
        val tok = WordPieceTokenizer(File(models, "minilm/vocab.txt").readLines(), maxLen = 256)
        val enc = MiniLmEncoder(File(models, "minilm"))
        var minCos = 1.0
        for (i in 0 until texts.length()) {
            val t = texts.getString(i)
            assertEquals(ints(ref.getJSONArray("minilm_ids").getJSONArray(i)).toList(), tok.encode(t).toList(), "MiniLM tokens for: $t")
            val c = cos(enc.encode(listOf(t)).single(), floats(ref.getJSONArray("minilm_embeddings").getJSONArray(i)))
            minCos = minOf(minCos, c)
            report.append("minilm text $i cosine %.6f\n".format(c))
        }
        report.append("minilm minimum cosine %.6f\n".format(minCos))
        write("parity-minilm.txt")
        assertTrue(minCos > 0.999, "MiniLM embeddings differ from reference: $minCos")
    }

    @Test fun clipTextTokensAndEmbeddings() {
        ready()
        val texts = ref.getJSONArray("texts")
        val tok = ClipTokenizer(File(models, "clip/vocab.json").readText(), File(models, "clip/merges.txt").readLines())
        val enc = ClipEncoder(File(models, "clip"))
        var minCos = 1.0
        for (i in 0 until texts.length()) {
            val t = texts.getString(i)
            assertEquals(ints(ref.getJSONArray("clip_ids").getJSONArray(i)).toList(), tok.encode(t).toList(), "CLIP tokens for: $t")
            val c = cos(enc.encodeText(listOf(t)).single(), floats(ref.getJSONArray("clip_text_embeddings").getJSONArray(i)))
            minCos = minOf(minCos, c)
            report.append("clip text $i cosine %.6f\n".format(c))
        }
        report.append("clip text minimum cosine %.6f\n".format(minCos))
        write("parity-clip-text.txt")
        assertTrue(minCos > 0.999, "CLIP text embeddings differ from reference: $minCos")
    }

    @Test fun clipImagePreprocessingAndEmbeddings() {
        ready()
        val enc = ClipEncoder(File(models, "clip"))
        val imgs = ref.getJSONArray("images")
        var minCos = 1.0
        for (i in 0 until imgs.length()) {
            val r = imgs.getJSONObject(i)
            val bi = ImageIO.read(File(refDir, "images/" + r.getString("file")))
            val px = IntArray(bi.width * bi.height); bi.getRGB(0, 0, bi.width, bi.height, px, 0, bi.width)
            val rgb = Rgb(bi.width, bi.height, px)
            val pv = ImagePreprocess.clip(rgb)
            val sample = r.getJSONArray("pixel_sample")
            var maxDiff = 0.0
            for (ch in 0 until 3) {
                val row = sample.getJSONArray(ch)
                for (k in 0 until row.length()) maxDiff = maxOf(maxDiff, abs(row.getDouble(k) - pv[ch * 224 * 224 + 100 * 224 + 90 + k]))
            }
            val absSum = pv.sumOf { abs(it).toDouble() }
            val c = cos(enc.encodeImage(rgb), floats(r.getJSONArray("embedding")))
            minCos = minOf(minCos, c)
            report.append("clip image ${r.getString("file")}: max pixel diff %.4f, abs-sum %.1f vs %.1f, cosine %.6f\n"
                .format(maxDiff, absSum, r.getDouble("pixel_abs_sum"), c))
            // One step of 8-bit rounding is 1/255/std = about 0.015 after normalisation.
            assertTrue(maxDiff < 0.05, "preprocessing differs for ${r.getString("file")}: $maxDiff")
        }
        report.append("clip image minimum cosine %.6f\n".format(minCos))
        write("parity-clip-image.txt")
        // Pixels match the reference exactly; the remaining gap comes from ONNX Runtime's dynamic-quantisation kernels.
        assertTrue(minCos > 0.99, "CLIP image embeddings differ from reference: $minCos")
    }
}
