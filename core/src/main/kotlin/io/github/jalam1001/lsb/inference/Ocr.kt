package io.github.jalam1001.lsb.inference

import ai.onnxruntime.OnnxTensor
import io.github.jalam1001.lsb.extraction.Rgb
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.atan2
import kotlin.math.ceil
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin

/** Reads printed text in pictures: screenshots, photos of signs or papers, scanned pages. */
interface TextReader : AutoCloseable {
    /** The text found, one line per text line, top to bottom; empty when there is none. maxSide caps the detector's input size. */
    fun read(img: Rgb, maxSide: Int = 960): OcrResult
}

data class OcrLine(val text: String, val confidence: Float, val left: Int, val top: Int, val right: Int, val bottom: Int)

data class OcrResult(val lines: List<OcrLine>) {
    val text: String get() = lines.joinToString("\n") { it.text }
}

/**
 * PP-OCRv5 mobile (PaddleOCR, Apache-2.0) on ONNX Runtime: a DB text detector finds
 * text regions, and a CTC recogniser reads each one. Pre- and post-processing follow
 * PaddleOCR's defaults (BGR input, ImageNet normalisation for detection, height 48 for
 * recognition, box threshold 0.6, unclip ratio 1.5), simplified to upright boxes, so
 * rotated or curved text is read less well. Files: ocr/det.onnx, ocr/rec.onnx and
 * ocr/rec.yml (the recogniser's character list).
 */
class PpOcr(dir: File, threads: Int = 4) : TextReader {
    private val det = Ort.session(File(dir, "det.onnx"), threads)
    private val rec = Ort.session(File(dir, "rec.onnx"), threads)
    private val chars: List<String> = loadDictionary(File(dir, "rec.yml"))

    var boxThreshold = 0.6f
    var pixelThreshold = 0.3f
    var minLineConfidence = 0.5f

    override fun read(img: Rgb, maxSide: Int): OcrResult {
        val boxes = detect(img, maxSide)
        val lines = ArrayList<OcrLine>()
        for (b in boxes) {
            val (text, conf) = recognise(img, b)
            if (text.isNotBlank() && conf >= minLineConfidence) {
                val (l, t, r, bt) = b.bounds(img)
                lines += OcrLine(text.trim(), conf, l, t, r, bt)
            }
        }
        return OcrResult(order(lines))
    }

    /** Reading order: rows top to bottom (boxes whose centres are within half a line height share a row), then left to right. */
    private fun order(lines: List<OcrLine>): List<OcrLine> {
        val sorted = lines.sortedBy { it.top }
        val rows = ArrayList<MutableList<OcrLine>>()
        for (l in sorted) {
            val cy = (l.top + l.bottom) / 2
            val row = rows.lastOrNull()?.takeIf { r -> val f = r.first(); kotlin.math.abs(cy - (f.top + f.bottom) / 2) < (f.bottom - f.top) / 2 }
            if (row != null) row += l else rows += mutableListOf(l)
        }
        return rows.flatMap { r -> if (r.size == 1) r else listOf(r.sortedBy { it.left }.let { s -> s.first().copy(text = s.joinToString(" ") { it.text }, right = s.last().right, confidence = s.minOf { it.confidence }) }) }
    }

    // ---------------------------------------------------------------- detection

    /**
     * A text line as a rotated rectangle in detector coordinates: centre, the unit vector
     * along the line, and the extents along it (u) and across it (v). [sx], [sy] scale
     * detector coordinates to picture coordinates.
     */
    private class Box(val cx: Float, val cy: Float, val ex: Float, val ey: Float,
                      val u0: Float, val u1: Float, val v0: Float, val v1: Float, val sx: Float, val sy: Float) {
        val length get() = u1 - u0
        val height get() = v1 - v0
        /** Picture coordinates of the point at (u, v) along and across the line. */
        fun at(u: Float, v: Float): Pair<Float, Float> = ((cx + u * ex - v * ey) * sx) to ((cy + u * ey + v * ex) * sy)
        fun bounds(img: Rgb): List<Int> {
            val pts = listOf(at(u0, v0), at(u1, v0), at(u0, v1), at(u1, v1))
            return listOf(pts.minOf { it.first }.toInt().coerceIn(0, img.width - 1), pts.minOf { it.second }.toInt().coerceIn(0, img.height - 1),
                pts.maxOf { it.first }.toInt().coerceIn(1, img.width), pts.maxOf { it.second }.toInt().coerceIn(1, img.height))
        }
    }

    private fun detect(img: Rgb, maxSide: Int): List<Box> {
        val scale = min(1f, maxSide.toFloat() / max(img.width, img.height))
        val w = max(32, ((img.width * scale) / 32f).roundToInt() * 32)
        val h = max(32, ((img.height * scale) / 32f).roundToInt() * 32)
        val mean = floatArrayOf(0.485f, 0.456f, 0.406f); val std = floatArrayOf(0.229f, 0.224f, 0.225f)
        val input = FloatArray(3 * w * h)
        for (y in 0 until h) {
            val sy = min(img.height - 1, (y * img.height / h))
            for (x in 0 until w) {
                val p = img.argb[sy * img.width + min(img.width - 1, x * img.width / w)]
                val bgr = floatArrayOf((p and 0xff) / 255f, ((p shr 8) and 0xff) / 255f, ((p shr 16) and 0xff) / 255f)
                for (c in 0..2) input[c * w * h + y * w + x] = (bgr[c] - mean[c]) / std[c]
            }
        }
        val prob = run(det, input, longArrayOf(1, 3, h.toLong(), w.toLong())).first
        return boxes(prob, w, h, img.width.toFloat() / w, img.height.toFloat() / h)
    }

    /**
     * Connected regions of the probability map above the pixel threshold, kept when their mean
     * probability passes [boxThreshold], fitted with a rotated rectangle (principal axes of the
     * region, so tilted lines in photos are cut out straight) and grown by the unclip ratio.
     */
    private fun boxes(prob: FloatArray, w: Int, h: Int, sx: Float, sy: Float): List<Box> {
        val seen = BooleanArray(w * h)
        val out = ArrayList<Box>()
        val stack = IntArray(w * h)
        val members = IntArray(w * h)
        for (start in 0 until w * h) {
            if (seen[start] || prob[start] < pixelThreshold) continue
            var sp = 0; stack[sp++] = start; seen[start] = true
            var n = 0; var sum = 0.0; var mx = 0.0; var my = 0.0
            while (sp > 0) {
                val i = stack[--sp]; val x = i % w; val y = i / w
                members[n++] = i; sum += prob[i]; mx += x; my += y
                for (d in intArrayOf(-1, 1, -w, w)) {
                    val j = i + d
                    if (j < 0 || j >= w * h || seen[j] || prob[j] < pixelThreshold) continue
                    if ((d == -1 && x == 0) || (d == 1 && x == w - 1)) continue
                    seen[j] = true; stack[sp++] = j
                }
            }
            if (n < 6 || sum / n < boxThreshold) continue
            mx /= n; my /= n
            var sxx = 0.0; var syy = 0.0; var sxy = 0.0
            for (k in 0 until n) { val dx = members[k] % w - mx; val dy = members[k] / w - my; sxx += dx * dx; syy += dy * dy; sxy += dx * dy }
            val theta = 0.5 * atan2(2 * sxy, sxx - syy)
            var ex = cos(theta).toFloat(); var ey = sin(theta).toFloat()
            if (ex < 0) { ex = -ex; ey = -ey }
            var u0 = Float.MAX_VALUE; var u1 = -Float.MAX_VALUE; var v0 = Float.MAX_VALUE; var v1 = -Float.MAX_VALUE
            for (k in 0 until n) {
                val dx = (members[k] % w - mx).toFloat(); val dy = (members[k] / w - my).toFloat()
                val u = dx * ex + dy * ey; val v = -dx * ey + dy * ex
                u0 = min(u0, u); u1 = max(u1, u); v0 = min(v0, v); v1 = max(v1, v)
            }
            u0 -= 0.5f; u1 += 0.5f; v0 -= 0.5f; v1 += 0.5f
            val len = u1 - u0; val ht = v1 - v0
            if (min(len, ht) < 3f) continue
            val offset = (len * ht * 1.5f / (2f * (len + ht)))
            out += Box(mx.toFloat(), my.toFloat(), ex, ey, u0 - offset, u1 + offset, v0 - offset, v1 + offset, sx, sy)
        }
        return out
    }

    // ---------------------------------------------------------------- recognition

    private fun recognise(img: Rgb, b: Box): Pair<String, Float> {
        val h = 48
        val w = min(1280, max(16, ceil(h * (b.length * b.sx) / (b.height * b.sy)).toInt()))
        val input = FloatArray(3 * w * h)
        for (y in 0 until h) {
            val v = b.v0 + (y + 0.5f) * b.height / h
            for (x in 0 until w) {
                val u = b.u0 + (x + 0.5f) * b.length / w
                val (px, py) = b.at(u, v)
                val p = sample(img, px, py)
                val bgr = floatArrayOf((p and 0xff) / 255f, ((p shr 8) and 0xff) / 255f, ((p shr 16) and 0xff) / 255f)
                for (c in 0..2) input[c * w * h + y * w + x] = (bgr[c] - 0.5f) / 0.5f
            }
        }
        val (probs, shape) = run(rec, input, longArrayOf(1, 3, h.toLong(), w.toLong()))
        val steps = shape[1].toInt(); val classes = shape[2].toInt()
        val sb = StringBuilder(); var last = -1; var confSum = 0f; var confN = 0
        for (t in 0 until steps) {
            var best = 0; var bp = probs[t * classes]
            for (c in 1 until classes) { val v = probs[t * classes + c]; if (v > bp) { bp = v; best = c } }
            if (best != 0 && best != last) {
                // Index 0 is the CTC blank; the character list follows, then the space PaddleOCR appends.
                sb.append(if (best - 1 < chars.size) chars[best - 1] else " ")
                confSum += bp; confN++
            }
            last = best
        }
        return sb.toString() to (if (confN > 0) confSum / confN else 0f)
    }

    /** Bilinear sample of the picture; points outside it read as the nearest edge pixel. */
    private fun sample(img: Rgb, x: Float, y: Float): Int {
        val fx = (x - 0.5f).coerceIn(0f, img.width - 1f); val fy = (y - 0.5f).coerceIn(0f, img.height - 1f)
        val x0 = fx.toInt(); val y0 = fy.toInt(); val x1 = min(img.width - 1, x0 + 1); val y1 = min(img.height - 1, y0 + 1)
        val ax = fx - x0; val ay = fy - y0
        val p00 = img.argb[y0 * img.width + x0]; val p10 = img.argb[y0 * img.width + x1]
        val p01 = img.argb[y1 * img.width + x0]; val p11 = img.argb[y1 * img.width + x1]
        var out = 0xff shl 24
        for (sh in intArrayOf(16, 8, 0)) {
            val c = ((p00 shr sh) and 0xff) * (1 - ax) * (1 - ay) + ((p10 shr sh) and 0xff) * ax * (1 - ay) +
                ((p01 shr sh) and 0xff) * (1 - ax) * ay + ((p11 shr sh) and 0xff) * ax * ay
            out = out or (c.roundToInt().coerceIn(0, 255) shl sh)
        }
        return out
    }

    private fun run(session: ai.onnxruntime.OrtSession, input: FloatArray, shape: LongArray): Pair<FloatArray, LongArray> {
        val name = session.inputNames.first()
        OnnxTensor.createTensor(Ort.env, FloatBuffer.wrap(input), shape).use { t ->
            session.run(mapOf(name to t)).use { res ->
                val out = res.get(0) as OnnxTensor
                val fb = out.floatBuffer
                val arr = FloatArray(fb.remaining()); fb.get(arr)
                return arr to out.info.shape
            }
        }
    }

    override fun close() { det.close(); rec.close() }

    companion object {
        /** The character list from PaddleOCR's inference.yml (PostProcess.character_dict), one entry per "- " line. */
        fun loadDictionary(yml: File): List<String> = parseDictionary(yml.readLines())

        fun parseDictionary(lines: List<String>): List<String> {
            val out = ArrayList<String>()
            var inDict = false
            for (raw in lines) {
                val t = raw.trim()
                if (!inDict) { if (t == "character_dict:") inDict = true; continue }
                when {
                    t.startsWith("- ") -> out += unquote(raw.trimStart().substring(2))
                    t == "-" -> out += ""
                    t.isEmpty() -> {}
                    out.isNotEmpty() -> break
                }
            }
            require(out.isNotEmpty()) { "no character_dict in the recogniser's settings" }
            return out
        }

        private fun unquote(v: String): String = when {
            v.length >= 2 && v.startsWith("'") && v.endsWith("'") -> v.substring(1, v.length - 1).replace("''", "'")
            v.length >= 2 && v.startsWith("\"") && v.endsWith("\"") -> unescape(v.substring(1, v.length - 1))
            else -> v
        }

        private fun unescape(v: String): String {
            val sb = StringBuilder(); var i = 0
            while (i < v.length) {
                val c = v[i]
                if (c == '\\' && i + 1 < v.length) {
                    when (val n = v[i + 1]) {
                        'u' -> if (i + 5 < v.length) { sb.append(v.substring(i + 2, i + 6).toInt(16).toChar()); i += 6; continue }
                        'U' -> if (i + 9 < v.length) { sb.appendCodePoint(v.substring(i + 2, i + 10).toInt(16)); i += 10; continue }
                        'x' -> if (i + 3 < v.length) { sb.append(v.substring(i + 2, i + 4).toInt(16).toChar()); i += 4; continue }
                        'n' -> { sb.append('\n'); i += 2; continue }
                        't' -> { sb.append('\t'); i += 2; continue }
                        else -> { sb.append(n); i += 2; continue }
                    }
                }
                sb.append(c); i++
            }
            return sb.toString()
        }
    }
}
