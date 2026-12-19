package io.github.jalam1001.lsb.inference

import ai.onnxruntime.OnnxTensor
import io.github.jalam1001.lsb.extraction.Rgb
import java.io.File
import java.nio.FloatBuffer
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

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
            if (text.isNotBlank() && conf >= minLineConfidence) lines += OcrLine(text.trim(), conf, b[0], b[1], b[2], b[3])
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

    private fun detect(img: Rgb, maxSide: Int): List<IntArray> {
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
        return boxes(prob, w, h).map { b ->
            // Back to the picture's own coordinates.
            intArrayOf(
                (b[0] * img.width / w).coerceIn(0, img.width - 1), (b[1] * img.height / h).coerceIn(0, img.height - 1),
                (b[2] * img.width / w).coerceIn(1, img.width), (b[3] * img.height / h).coerceIn(1, img.height),
            )
        }.filter { it[2] - it[0] >= 4 && it[3] - it[1] >= 4 }
    }

    /** Connected regions of the probability map above the pixel threshold, scored and grown by the unclip ratio. */
    private fun boxes(prob: FloatArray, w: Int, h: Int): List<IntArray> {
        val seen = BooleanArray(w * h)
        val out = ArrayList<IntArray>()
        val stack = IntArray(w * h)
        for (start in 0 until w * h) {
            if (seen[start] || prob[start] < pixelThreshold) continue
            var sp = 0; stack[sp++] = start; seen[start] = true
            var x0 = w; var y0 = h; var x1 = 0; var y1 = 0; var sum = 0.0; var n = 0
            while (sp > 0) {
                val i = stack[--sp]; val x = i % w; val y = i / w
                x0 = min(x0, x); y0 = min(y0, y); x1 = max(x1, x); y1 = max(y1, y); sum += prob[i]; n++
                for (d in intArrayOf(-1, 1, -w, w)) {
                    val j = i + d
                    if (j < 0 || j >= w * h || seen[j] || prob[j] < pixelThreshold) continue
                    if ((d == -1 && x == 0) || (d == 1 && x == w - 1)) continue
                    seen[j] = true; stack[sp++] = j
                }
            }
            val bw = x1 - x0 + 1; val bh = y1 - y0 + 1
            if (min(bw, bh) < 3 || sum / n < boxThreshold) continue
            val offset = ceil((bw * bh) * 1.5 / (2.0 * (bw + bh))).toInt()
            out += intArrayOf(max(0, x0 - offset), max(0, y0 - offset), min(w, x1 + 1 + offset), min(h, y1 + 1 + offset))
        }
        return out
    }

    // ---------------------------------------------------------------- recognition

    private fun recognise(img: Rgb, b: IntArray): Pair<String, Float> {
        val bw = b[2] - b[0]; val bh = b[3] - b[1]
        val h = 48
        val w = min(1280, max(16, ceil(h * bw.toFloat() / bh).toInt()))
        val input = FloatArray(3 * w * h)
        for (y in 0 until h) {
            val sy = b[1] + min(bh - 1, y * bh / h)
            for (x in 0 until w) {
                val p = img.argb[sy * img.width + b[0] + min(bw - 1, x * bw / w)]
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
