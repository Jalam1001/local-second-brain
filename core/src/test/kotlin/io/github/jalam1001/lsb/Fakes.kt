package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.extraction.FileAccess
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.inference.TextEncoder
import io.github.jalam1001.lsb.inference.VisualEncoder
import io.github.jalam1001.lsb.inference.l2normalize
import java.io.File
import java.io.InputStream

/** Deterministic bag-of-words "embedding" for pipeline tests (no model files needed). */
class HashTextEncoder(override val dim: Int = 8192) : TextEncoder {
    override fun encode(texts: List<String>) = texts.map { t ->
        val v = FloatArray(dim)
        t.lowercase().split(Regex("[^a-z0-9]+")).filter { it.length > 2 }.forEach { w -> v[Math.floorMod(w.removeSuffix("s").hashCode(), dim)] += 1f }
        l2normalize(v)
    }
    override fun close() {}
}

/** Encodes an image by its average colour, text by colour words. */
class ColourVisualEncoder : VisualEncoder {
    override val dim = 3
    override fun encodeImage(img: Rgb): FloatArray {
        var r = 0.0; var g = 0.0; var b = 0.0
        for (p in img.argb) { r += (p shr 16) and 0xff; g += (p shr 8) and 0xff; b += p and 0xff }
        return l2normalize(floatArrayOf(r.toFloat(), g.toFloat(), b.toFloat()))
    }
    override fun encodeText(texts: List<String>) = texts.map { t ->
        val l = t.lowercase()
        l2normalize(floatArrayOf(if ("red" in l) 1f else 0.01f, if ("green" in l) 1f else 0.01f, if ("blue" in l) 1f else 0.01f))
    }
    override fun close() {}
}

object LocalAccess : FileAccess {
    override fun open(location: String): InputStream = File(location).inputStream()
    override fun exists(location: String) = File(location).exists()
}
