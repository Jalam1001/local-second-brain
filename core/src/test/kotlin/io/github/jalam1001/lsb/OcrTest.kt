package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.inference.PpOcr
import org.junit.Assume.assumeTrue
import java.awt.Color
import java.awt.Font
import java.awt.RenderingHints
import java.awt.image.BufferedImage
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** PP-OCRv5 on pictures drawn here. Runs when LSB_MODELS_DIR holds the OCR files (CI); skipped otherwise. */
class OcrTest {
    private val models = System.getenv("LSB_MODELS_DIR")?.takeIf { it.isNotBlank() }?.let(::File)
    private val ocrDir get() = File(models, "ocr")
    private val ocr by lazy { PpOcr(ocrDir, threads = 2) }
    private val report = StringBuilder()

    private fun ready() = assumeTrue(models != null && File(ocrDir, "rec.onnx").isFile)

    private fun picture(w: Int, h: Int, lines: List<String>, size: Int, tilt: Double = 0.0, noise: Boolean = false): Rgb {
        val img = BufferedImage(w, h, BufferedImage.TYPE_INT_RGB)
        val g = img.createGraphics()
        g.setRenderingHint(RenderingHints.KEY_TEXT_ANTIALIASING, RenderingHints.VALUE_TEXT_ANTIALIAS_ON)
        g.color = if (noise) Color(236, 230, 214) else Color.WHITE
        g.fillRect(0, 0, w, h)
        if (noise) {
            val r = java.util.Random(7)
            repeat(w * h / 40) { g.color = Color(200 + r.nextInt(40), 195 + r.nextInt(40), 180 + r.nextInt(40)); g.fillRect(r.nextInt(w), r.nextInt(h), 1, 1) }
        }
        g.rotate(tilt, w / 2.0, h / 2.0)
        g.color = Color(25, 25, 30)
        g.font = Font(Font.SANS_SERIF, Font.PLAIN, size)
        lines.forEachIndexed { i, s -> g.drawString(s, size, (i + 1) * (size * 1.8).toInt()) }
        g.dispose()
        val px = IntArray(w * h); img.getRGB(0, 0, w, h, px, 0, w)
        return Rgb(w, h, px)
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("\\s+"), " ")

    @Test fun dictionaryFormat() {
        val yml = listOf("PostProcess:", "  name: CTCLabelDecode", "  character_dict:", "  - a", "  - ''''", "  - ' '", "  - \"\\u00e9\"", "  - '#'", "Other: 1")
        assertEquals(listOf("a", "'", " ", "\u00e9", "#"), PpOcr.parseDictionary(yml))
    }

    @Test fun dictionaryParses() {
        ready()
        val dict = PpOcr.loadDictionary(File(ocrDir, "rec.yml"))
        report.append("dictionary entries ${dict.size}\n")
        assertTrue(dict.size > 6000, "dictionary too small: ${dict.size}")
        for (c in listOf("a", "Z", "7", "$", ".")) assertTrue(c in dict, "dictionary lacks '$c'")
    }

    @Test fun readsAScreenshotLikePicture() {
        ready()
        val lines = listOf("Invoice 4471 from Harbor Plumbing", "Total due: $128.50", "Pay by March 14, 2025")
        val t0 = System.nanoTime()
        val got = ocr.read(picture(1080, 420, lines, 40), 1280)
        val ms = (System.nanoTime() - t0) / 1e6
        report.append("screenshot: %.0f ms, ${got.lines.size} lines: %s\n".format(ms, got.text.replace("\n", " | ")))
        write()
        val text = norm(got.text)
        for (w in listOf("invoice", "4471", "harbor", "plumbing", "128.50", "march")) assertTrue(w in text, "'$w' not read: ${got.text}")
        assertEquals(3, got.lines.size, "line count: ${got.text}")
    }

    @Test fun readsAScannedPage() {
        ready()
        val lines = listOf("LEASE AGREEMENT", "Tenant: Maria Lopez", "Monthly rent 1450 dollars", "Deposit returned within 30 days", "Signed in Youngstown, Ohio")
        val got = ocr.read(picture(1240, 1754, lines, 44, tilt = 0.02, noise = true), 1600)
        report.append("scanned page: ${got.lines.size} lines: %s\n".format(got.text.replace("\n", " | ")))
        write()
        val text = norm(got.text)
        for (w in listOf("lease", "tenant", "1450", "deposit", "youngstown")) assertTrue(w in text, "'$w' not read: ${got.text}")
    }

    @Test fun readsTiltedLines() {
        ready()
        val lines = listOf("MAPLE STREET BAKERY", "Sourdough loaf 6.50", "Cinnamon rolls 7.75", "TOTAL 14.25")
        val got = ocr.read(picture(1200, 900, lines, 46, tilt = 0.12, noise = true), 1280)
        report.append("tilted 7 degrees: ${got.lines.size} lines: %s\n".format(got.text.replace("\n", " | ")))
        write()
        val text = norm(got.text)
        for (w in listOf("maple", "bakery", "sourdough", "6.50", "14.25")) assertTrue(w in text, "'$w' not read: ${got.text}")
    }

    @Test fun picturesWithoutTextGiveLittle() {
        ready()
        val w = 800; val h = 600
        val px = IntArray(w * h) { i -> val x = i % w; val y = i / w; (0xff shl 24) or ((x * 255 / w) shl 16) or ((y * 255 / h) shl 8) or 120 }
        val got = ocr.read(Rgb(w, h, px), 960)
        report.append("no-text picture: '${got.text}'\n")
        write()
        assertTrue(got.text.count { it.isLetterOrDigit() } < 3, "text found in a picture without text: ${got.text}")
    }

    private fun write() {
        System.getenv("LSB_REPORT_DIR")?.takeIf { it.isNotBlank() }?.let { File(it).mkdirs(); File(it, "ocr.txt").appendText(report.toString()); report.clear() }
    }
}
