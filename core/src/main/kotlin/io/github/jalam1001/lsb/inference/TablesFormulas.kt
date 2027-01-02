package io.github.jalam1001.lsb.inference

// The files' commit, sizes and SHA-256 on Hugging Face, checked with tools/verify/dtocr_pin.py (run 53236567429, Jan 2, 2027):
// the same scores on the test pages as our own conversion, through the app's own page-reading code, on the emulator.
private const val PIN_REV = "1edc6347ced89a5f206839968eb4551a5da706c8"
private const val PIN_MODEL_SHA256 = "eab5a4d9fc27de2f32ab959036f3b4a05a018f73ccf57adb3841f164b993509e"
private const val PIN_MODEL_BYTES = 811_847_168L
private const val PIN_MMPROJ_SHA256 = "28b0dfd5f04f30740fed1ec8629d2ca696b5540ef3e458e73f5b63bd51918b90"
private const val PIN_MMPROJ_BYTES = 204_986_912L

/**
 * Tables and formulas (v0.5.1, the tester's "Build it" of Jan 2, 2027 to the drawings of that night): DT-OCR-1.0, an
 * optional second reader beside PP-OCRv5. PP-OCRv5 stays the reader for search, Translate and OCR's Words; DT-OCR
 * reads a picture or a PDF in Chat only when the person picks "Tables and formulas" on the OCR button.
 *
 * The check of Jan 1 (tools/ocr-probe/results/DTOCR.md, emulator): tables came out with every cell in place and
 * formulas as correct LaTeX, where PP-OCRv5 gives lines of words; it is 40 to 100 times slower.
 */
object TablesFormulas {
    const val OFF = "off"
    const val DTOCR = "dtocr"
    const val NAME = "DT-OCR-1.0"
    /** inclusionAI (Ant Group) made the model; bartowski's GGUF files, checked with the app's llama.cpp (tools/verify/dtocr_pin.py). */
    const val REPO = "bartowski/DT-OCR-1.0-GGUF"
    const val REV = PIN_REV
    const val LICENSE = "Apache-2.0"
    /** DT-OCR's own prompt for a page or a text part (its recognition/prompts.py, Jan 1). Tables come out in Markdown, formulas in LaTeX. */
    const val PROMPT = "Extract the text in the image."
    /** DT-OCR's pipeline shrinks a picture to at most 2048 pixels on its longer side (its cropping.py). */
    const val MAX_EDGE = 2048
    /** Room for a full page: about 2,050 picture tokens and the page's text. */
    const val CONTEXT_TOKENS = 8192
    /** Peak memory while reading a page, measured on the emulator (1.33 GB for parts, 1.59 GB for a full page). */
    const val MEMORY_BYTES = 1_600_000_000L

    private fun hf(name: String) = "https://huggingface.co/$REPO/resolve/$REV/$name"

    val files = listOf(
        ModelCatalog.ModelFile("dtocr", "dtocr/DT-OCR-1.0-Q8_0.gguf", hf("DT-OCR-1.0-Q8_0.gguf"), PIN_MODEL_SHA256, PIN_MODEL_BYTES, LICENSE),
        ModelCatalog.ModelFile("dtocr", "dtocr/mmproj-DT-OCR-1.0-f16.gguf", hf("mmproj-DT-OCR-1.0-f16.gguf"), PIN_MMPROJ_SHA256, PIN_MMPROJ_BYTES, LICENSE),
    )
    val bytes: Long get() = files.sumOf { it.bytes }

    /** How many tables and formulas DT-OCR wrote in [md] (Markdown tables, HTML tables, display formulas). */
    fun counts(md: String): Pair<Int, Int> {
        val blocks = OcrMarkdown.blocks(md)
        return blocks.count { it is OcrMarkdown.Block.Table } to blocks.count { it is OcrMarkdown.Block.Formula }
    }
}

/**
 * What DT-OCR writes, as blocks the chat can show: headings, paragraphs, tables (Markdown pipes or HTML) and display
 * formulas (\[ \] or $$ $$). [toHtml] builds a page for the chat's viewer from these blocks only, with every text
 * escaped, so nothing the model wrote runs as HTML or script; formulas are left as LaTeX for KaTeX to draw.
 */
object OcrMarkdown {
    sealed class Block {
        data class Heading(val level: Int, val text: String) : Block()
        data class Para(val text: String) : Block()
        data class Table(val header: List<String>?, val rows: List<List<String>>) : Block()
        data class Formula(val latex: String) : Block()
    }

    private val sepRow = Regex("^\\|?\\s*:?-{2,}:?\\s*(\\|\\s*:?-{2,}:?\\s*)*\\|?$")

    fun blocks(md: String): List<Block> {
        val out = ArrayList<Block>()
        val lines = md.replace("\r\n", "\n").split("\n")
        var i = 0
        val para = StringBuilder()
        fun flush() { if (para.isNotBlank()) out += Block.Para(para.toString().trim()); para.setLength(0) }
        while (i < lines.size) {
            val raw = lines[i]; val l = raw.trim()
            when {
                l.isEmpty() -> { flush(); i++ }
                l.startsWith("<table", ignoreCase = true) -> {
                    flush()
                    val sb = StringBuilder()
                    while (i < lines.size) { sb.append(lines[i]).append('\n'); if (lines[i].contains("</table>", ignoreCase = true)) { i++; break }; i++ }
                    out += htmlTable(sb.toString())
                }
                l.startsWith("\\[") || l.startsWith("$$") -> {
                    flush()
                    val close = if (l.startsWith("\\[")) "\\]" else "$$"
                    val sb = StringBuilder(l.removePrefix(if (close == "\\]") "\\[" else "$$"))
                    var done = sb.contains(close)
                    i++
                    while (!done && i < lines.size) { sb.append('\n').append(lines[i]); done = lines[i].contains(close); i++ }
                    val s = sb.toString(); val at = s.indexOf(close)
                    out += Block.Formula((if (at >= 0) s.substring(0, at) else s).trim())
                    if (at >= 0) s.substring(at + close.length).trim().takeIf { it.isNotEmpty() }?.let { para.append(it).append(' ') }
                }
                l.startsWith("#") -> {
                    flush()
                    val level = l.takeWhile { it == '#' }.length.coerceAtMost(6)
                    out += Block.Heading(level, l.drop(level).trim())
                    i++
                }
                // A pipe table, with or without the outer pipes (DT-OCR wrote both on the emulator, Jan 2).
                l.contains("|") && i + 1 < lines.size && sepRow.matches(lines[i + 1].trim()) -> {
                    flush()
                    val header = cells(l); i += 2
                    val rows = ArrayList<List<String>>()
                    while (i < lines.size && lines[i].trim().let { it.isNotEmpty() && it.contains("|") }) { rows += cells(lines[i].trim()); i++ }
                    out += Block.Table(header, rows)
                }
                else -> { para.append(l).append(' '); i++ }
            }
        }
        flush()
        return out
    }

    private fun cells(row: String): List<String> = row.trim().removePrefix("|").removeSuffix("|").split("|").map { it.trim() }

    /** An HTML table the model wrote, read into rows of cell text (tags dropped, entities decoded); th cells in the first row make its header. */
    private fun htmlTable(h: String): Block.Table {
        val rows = Regex("<tr[^>]*>(.*?)</tr>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(h).map { tr ->
            Regex("<(t[dh])([^>]*)>(.*?)</t[dh]>", setOf(RegexOption.IGNORE_CASE, RegexOption.DOT_MATCHES_ALL)).findAll(tr.groupValues[1]).flatMap { c ->
                val span = Regex("colspan\\s*=\\s*\"?(\\d+)").find(c.groupValues[2])?.groupValues?.get(1)?.toIntOrNull()?.coerceIn(1, 20) ?: 1
                val text = decode(c.groupValues[3].replace(Regex("<[^>]+>"), " ")).replace(Regex("\\s+"), " ").trim()
                listOf(text) + List(span - 1) { "" }
            }.toList() to tr.groupValues[1].contains("<th", ignoreCase = true)
        }.toList()
        val header = rows.firstOrNull()?.takeIf { it.second }?.first
        return Block.Table(header, (if (header != null) rows.drop(1) else rows).map { it.first })
    }

    private fun decode(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&#39;", "'").replace("&nbsp;", " ").replace("&amp;", "&")

    fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /** The page body for the chat's viewer: escaped text; tables as tables (numbers set right); formulas in \[ \] for KaTeX. */
    fun toHtml(md: String): String = buildString {
        for (b in blocks(md)) when (b) {
            is Block.Heading -> append("<p class=\"h\">").append(esc(b.text)).append("</p>")
            is Block.Para -> append("<p>").append(esc(b.text)).append("</p>")
            is Block.Formula -> append("<div class=\"f\">\\[").append(esc(b.latex)).append("\\]</div>")
            is Block.Table -> {
                append("<table>")
                b.header?.let { h -> append("<tr>"); h.forEach { append("<th>").append(esc(it)).append("</th>") }; append("</tr>") }
                for (r in b.rows) {
                    append("<tr>")
                    r.forEach { c -> append(if (number(c)) "<td class=\"n\">" else "<td>").append(esc(c)).append("</td>") }
                    append("</tr>")
                }
                append("</table>")
            }
        }
    }

    private val num = Regex("^[-+]?[$€£¥]?\\d[\\d,. ]*%?$")
    private fun number(c: String) = num.matches(c.trim())
}
