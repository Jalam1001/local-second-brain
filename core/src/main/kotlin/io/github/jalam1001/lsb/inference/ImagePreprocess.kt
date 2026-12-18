package io.github.jalam1001.lsb.inference

import io.github.jalam1001.lsb.extraction.Rgb
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

/**
 * CLIP image preprocessing, matching the reference CLIPImageProcessor:
 * resize so the short side is 224 with antialiased bicubic resampling,
 * centre-crop 224 x 224, scale to [0, 1], normalise with CLIP mean/std,
 * channel-first float layout.
 */
object ImagePreprocess {
    const val SIZE = 224
    private val MEAN = floatArrayOf(0.48145466f, 0.4578275f, 0.40821073f)
    private val STD = floatArrayOf(0.26862954f, 0.26130258f, 0.27577711f)

    fun clip(img: Rgb): FloatArray {
        val (w, h) = img.width to img.height
        // Same output size rule as transformers' CLIPImageProcessor: the short side
        // becomes 224 and the long side is truncated, not rounded.
        val nw = if (w <= h) SIZE else max(SIZE, (SIZE.toLong() * w / h).toInt())
        val nh = if (h <= w) SIZE else max(SIZE, (SIZE.toLong() * h / w).toInt())
        val resized = resizeBicubic(img, nw, nh)
        val left = (nw - SIZE) / 2
        val top = (nh - SIZE) / 2
        val out = FloatArray(3 * SIZE * SIZE)
        val plane = SIZE * SIZE
        for (y in 0 until SIZE) for (x in 0 until SIZE) {
            val p = resized.argb[(y + top) * nw + (x + left)]
            val r = ((p shr 16) and 0xff) / 255f
            val g = ((p shr 8) and 0xff) / 255f
            val b = (p and 0xff) / 255f
            val idx = y * SIZE + x
            out[idx] = (r - MEAN[0]) / STD[0]
            out[plane + idx] = (g - MEAN[1]) / STD[1]
            out[2 * plane + idx] = (b - MEAN[2]) / STD[2]
        }
        return out
    }

    private fun cubic(x: Double): Double {
        val a = -0.5
        val t = abs(x)
        return when {
            t < 1 -> ((a + 2) * t - (a + 3)) * t * t + 1
            t < 2 -> (((t - 5) * t + 8) * t - 4) * a
            else -> 0.0
        }
    }

    /** Pillow-style separable bicubic resampling with a support widened when downscaling (antialiasing). */
    fun resizeBicubic(src: Rgb, nw: Int, nh: Int): Rgb {
        val horiz = resample1d(src.argb, src.width, src.height, nw, horizontal = true)
        val both = resample1d(horiz, nw, src.height, nh, horizontal = false)
        return Rgb(nw, nh, both)
    }

    private fun resample1d(px: IntArray, w: Int, h: Int, outSize: Int, horizontal: Boolean): IntArray {
        val inSize = if (horizontal) w else h
        val scale = inSize.toDouble() / outSize
        val filterScale = max(scale, 1.0)
        val support = 2.0 * filterScale
        val out = IntArray(if (horizontal) outSize * h else w * outSize)
        val kmax = ceil(support).toInt() * 2 + 1
        val weights = DoubleArray(kmax)
        for (o in 0 until outSize) {
            val center = (o + 0.5) * scale
            val xmin = max(0, floor(center - support + 0.5).toInt())
            val xmax = min(inSize, floor(center + support + 0.5).toInt())
            var total = 0.0
            val count = xmax - xmin
            for (k in 0 until count) {
                val wgt = cubic((k + xmin - center + 0.5) / filterScale)
                weights[k] = wgt; total += wgt
            }
            if (total != 0.0) for (k in 0 until count) weights[k] /= total
            val lines = if (horizontal) h else w
            for (line in 0 until lines) {
                var r = 0.0; var g = 0.0; var b = 0.0
                for (k in 0 until count) {
                    val p = if (horizontal) px[line * w + xmin + k] else px[(xmin + k) * w + line]
                    val wgt = weights[k]
                    r += ((p shr 16) and 0xff) * wgt
                    g += ((p shr 8) and 0xff) * wgt
                    b += (p and 0xff) * wgt
                }
                val v = (0xff shl 24) or (clamp(r) shl 16) or (clamp(g) shl 8) or clamp(b)
                if (horizontal) out[line * outSize + o] = v else out[o * w + line] = v
            }
        }
        return out
    }

    private fun clamp(v: Double) = v.roundToInt().coerceIn(0, 255)
}
