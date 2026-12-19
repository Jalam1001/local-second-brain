package io.github.jalam1001.lsb.extraction.text

import io.github.jalam1001.lsb.extraction.Chunker
import io.github.jalam1001.lsb.extraction.Extraction
import io.github.jalam1001.lsb.extraction.Extractor
import io.github.jalam1001.lsb.extraction.FileAccess
import io.github.jalam1001.lsb.extraction.Limits
import io.github.jalam1001.lsb.extraction.UnsupportedFormatException
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.SourceType
import org.jsoup.Jsoup
import java.io.ByteArrayInputStream
import java.nio.charset.Charset
import java.util.zip.ZipInputStream

/** Reads the text layer of a PDF, page by page. Implemented per platform (PDFBox on Android). */
fun interface PdfTextReader {
    /** Returns one string per page, and the document title if the PDF declares one. */
    fun read(bytes: ByteArray, maxChars: Int): Pair<List<String>, String?>
}

/** Renders one page of a PDF as a picture, for reading scanned pages with OCR (PdfRenderer on Android). */
fun interface PdfPageRenderer {
    /** Page index from 0; longSide is the picture's longer side in pixels. Null if the page cannot be rendered. */
    fun render(location: String, page: Int, longSide: Int): io.github.jalam1001.lsb.extraction.Rgb?
}

/**
 * Text and document extraction (PRD section 5.1): TXT, Markdown, HTML, PDF,
 * DOCX, CSV/TSV, JSON, plus subtitle files. File content is treated purely as
 * data; nothing in it is interpreted as an instruction.
 */
class TextExtractor(
    private val pdf: PdfTextReader?,
    private val renderer: PdfPageRenderer? = null,
    /** Reads scanned pages (pages without a text layer); null when the OCR model is not installed. */
    private val ocr: () -> io.github.jalam1001.lsb.inference.TextReader? = { null },
) : Extractor {
    private val plain = setOf("txt", "md", "log", "srt", "vtt")
    override fun supports(format: String) =
        format in plain || format in setOf("html", "csv", "tsv", "json", "docx") || (format == "pdf" && pdf != null)

    override fun extract(file: FileRecord, access: FileAccess, limits: Limits): Extraction {
        if (file.size > limits.maxDocumentBytes) throw UnsupportedFormatException("larger than the document size limit (${limits.maxDocumentBytes / 1048576} MB)")
        val bytes = access.readBytes(file.location, (limits.maxDocumentBytes).toInt())
        val meta = LinkedHashMap<String, String>()
        val sections: List<Chunker.Section> = when (file.format) {
            "txt", "log" -> listOf(Chunker.Section(null, decode(bytes, limits)))
            "md" -> {
                val t = decode(bytes, limits)
                Regex("^#\\s+(.+)$", RegexOption.MULTILINE).find(t)?.let { meta["title"] = it.groupValues[1].trim() }
                listOf(Chunker.Section(null, stripMarkdown(t)))
            }
            "srt", "vtt" -> {
                val cues = Subtitles.parse(decode(bytes, limits))
                cues.map { Chunker.Section(Subtitles.stamp(it.startMs), it.text) }.let { mergeCues(it) }
            }
            "html" -> {
                val doc = Jsoup.parse(decode(bytes, limits))
                doc.title().takeIf { it.isNotBlank() }?.let { meta["title"] = it.trim() }
                doc.select("script, style, noscript").remove()
                listOf(Chunker.Section(null, doc.body()?.text() ?: doc.text()))
            }
            "csv", "tsv" -> listOf(Chunker.Section(null, csvToText(decode(bytes, limits), if (file.format == "tsv") '\t' else ',')))
            "json" -> listOf(Chunker.Section(null, jsonToText(decode(bytes, limits))))
            "docx" -> docx(bytes, meta, limits)
            "pdf" -> {
                val (pages, title) = pdf!!.read(bytes, limits.maxTextChars)
                title?.takeIf { it.isNotBlank() }?.let { meta["title"] = it.trim() }
                meta["pages"] = pages.size.toString()
                val reader = if (renderer != null) runCatching { ocr() }.getOrNull() else null
                var scanned = 0
                if (reader != null) meta[io.github.jalam1001.lsb.extraction.image.ImageExtractor.TEXT_READ] = "1"
                pages.mapIndexed { i, p ->
                    if (reader != null && p.count { it.isLetterOrDigit() } < 20 && scanned < MAX_SCANNED_PAGES) {
                        // No text layer on this page: read the page as a picture.
                        val img = runCatching { renderer!!.render(file.location, i, 1600) }.getOrNull()
                        val read = img?.let { runCatching { reader.read(it, 1600).text }.getOrNull() }.orEmpty()
                        if (read.count { it.isLetterOrDigit() } >= 3) {
                            scanned++
                            return@mapIndexed Chunker.Section("page ${i + 1} (read from the page image)", read)
                        }
                    }
                    Chunker.Section("page ${i + 1}", p)
                }.also { if (scanned > 0) meta["pages_read_by_ocr"] = scanned.toString() }
            }
            else -> throw UnsupportedFormatException("format ${file.format} is not a text format")
        }
        val warnings = ArrayList<String>()
        val chunks = ArrayList<Chunk>()
        chunks += metadataChunk(file, meta)
        val body = Chunker.chunk(sections, limits, startOrdinal = 1)
        if (body.isEmpty()) warnings += if (file.format == "pdf") "no text found, neither in a text layer nor by reading the pages" else "no readable text found"
        chunks += body
        meta["passages"] = body.size.toString()
        return Extraction(meta, chunks, warnings = warnings)
    }

    private fun metadataChunk(file: FileRecord, meta: Map<String, String>): Chunk {
        val title = meta["title"]
        val text = buildString {
            append("Document ").append(file.name).append(" (").append(file.format.uppercase()).append(")")
            if (title != null) append(", titled \"").append(title).append("\"")
            meta["pages"]?.let { append(", ").append(it).append(" pages") }
            append(".")
        }
        return Chunk(ordinal = 0, sourceType = SourceType.METADATA, locator = null, text = text)
    }

    private fun mergeCues(cues: List<Chunker.Section>): List<Chunker.Section> {
        // Group consecutive subtitle cues into ~60-word sections that keep the first cue's timestamp.
        val out = ArrayList<Chunker.Section>()
        var label: String? = null
        val sb = StringBuilder()
        for (c in cues) {
            if (label == null) label = c.label
            if (sb.isNotEmpty()) sb.append(' ')
            sb.append(c.text)
            if (sb.split(' ').size >= 60) { out += Chunker.Section(label, sb.toString()); sb.clear(); label = null }
        }
        if (sb.isNotEmpty()) out += Chunker.Section(label, sb.toString())
        return out
    }

    companion object {
        /** Scanned pages read per PDF; each takes about a second or two on a phone. */
        const val MAX_SCANNED_PAGES = 50

        fun decode(bytes: ByteArray, limits: Limits): String {
            val charset = when {
                bytes.size >= 3 && bytes[0] == 0xEF.toByte() && bytes[1] == 0xBB.toByte() && bytes[2] == 0xBF.toByte() -> Charsets.UTF_8
                bytes.size >= 2 && bytes[0] == 0xFF.toByte() && bytes[1] == 0xFE.toByte() -> Charsets.UTF_16LE
                bytes.size >= 2 && bytes[0] == 0xFE.toByte() && bytes[1] == 0xFF.toByte() -> Charsets.UTF_16BE
                isUtf8(bytes) -> Charsets.UTF_8
                else -> Charset.forName("windows-1252")
            }
            var s = String(bytes, charset).removePrefix("\uFEFF")
            if (s.length > limits.maxTextChars) s = s.substring(0, limits.maxTextChars)
            // Drop control characters except whitespace.
            return s.replace(Regex("[\\u0000-\\u0008\\u000B\\u000C\\u000E-\\u001F]"), " ")
        }

        private fun isUtf8(b: ByteArray): Boolean {
            var i = 0
            val n = minOf(b.size, 1 shl 16)
            while (i < n) {
                val c = b[i].toInt() and 0xff
                val extra = when {
                    c < 0x80 -> 0
                    c in 0xC2..0xDF -> 1
                    c in 0xE0..0xEF -> 2
                    c in 0xF0..0xF4 -> 3
                    else -> return false
                }
                if (i + extra >= b.size && extra > 0) return true // truncated at the end
                for (k in 1..extra) if ((b[i + k].toInt() and 0xC0) != 0x80) return false
                i += extra + 1
            }
            return true
        }

        fun stripMarkdown(t: String): String = t
            .replace(Regex("```[\\s\\S]*?```")) { it.value.trim('`') }
            .replace(Regex("!\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            .replace(Regex("\\[([^\\]]*)]\\([^)]*\\)"), "$1")
            .replace(Regex("^[#>*\\-+ ]+", RegexOption.MULTILINE), "")
            .replace(Regex("[*_`]{1,3}"), "")

        fun csvToText(t: String, sep: Char): String {
            val lines = t.lineSequence().filter { it.isNotBlank() }.take(5000).toList()
            if (lines.isEmpty()) return ""
            val header = splitCsv(lines[0], sep)
            val sb = StringBuilder("Columns: ").append(header.joinToString(", ")).append(". ")
            for (line in lines.drop(1)) {
                val cells = splitCsv(line, sep)
                cells.forEachIndexed { i, c -> if (c.isNotBlank()) sb.append(header.getOrElse(i) { "column ${i + 1}" }).append(": ").append(c).append("; ") }
                sb.append('\n')
            }
            return sb.toString()
        }

        fun splitCsv(line: String, sep: Char): List<String> {
            val out = ArrayList<String>()
            val cur = StringBuilder()
            var quoted = false
            var i = 0
            while (i < line.length) {
                val c = line[i]
                when {
                    c == '"' && quoted && i + 1 < line.length && line[i + 1] == '"' -> { cur.append('"'); i++ }
                    c == '"' -> quoted = !quoted
                    c == sep && !quoted -> { out += cur.toString().trim(); cur.clear() }
                    else -> cur.append(c)
                }
                i++
            }
            out += cur.toString().trim()
            return out
        }

        /** Flattens JSON into "key: value" lines without evaluating anything. */
        fun jsonToText(t: String): String {
            val sb = StringBuilder()
            val keyStack = ArrayList<String>()
            // A tolerant tokenizer: string literals, numbers, literals and structure.
            var i = 0
            var lastKey: String? = null
            val n = t.length
            fun readString(): String {
                val s = StringBuilder()
                i++ // opening quote
                while (i < n && t[i] != '"') {
                    if (t[i] == '\\' && i + 1 < n) {
                        i++
                        when (t[i]) {
                            'n' -> s.append('\n'); 't' -> s.append('\t'); 'u' -> {
                                if (i + 4 < n) { t.substring(i + 1, i + 5).toIntOrNull(16)?.let { s.append(it.toChar()) }; i += 4 }
                            }
                            else -> s.append(t[i])
                        }
                    } else s.append(t[i])
                    i++
                }
                i++ // closing quote
                return s.toString()
            }
            while (i < n) {
                val c = t[i]
                when {
                    c == '"' -> {
                        val s = readString()
                        var j = i
                        while (j < n && t[j].isWhitespace()) j++
                        if (j < n && t[j] == ':') { lastKey = s; i = j + 1 }
                        else { emit(sb, keyStack, lastKey, s); lastKey = null }
                    }
                    c == '{' || c == '[' -> { keyStack += lastKey ?: ""; lastKey = null; i++ }
                    c == '}' || c == ']' -> { if (keyStack.isNotEmpty()) keyStack.removeAt(keyStack.size - 1); i++ }
                    c.isLetterOrDigit() || c == '-' -> {
                        val start = i
                        while (i < n && (t[i].isLetterOrDigit() || t[i] in ".-+eE")) i++
                        emit(sb, keyStack, lastKey, t.substring(start, i)); lastKey = null
                    }
                    else -> i++
                }
            }
            return sb.toString()
        }

        private fun emit(sb: StringBuilder, stack: List<String>, key: String?, value: String) {
            val path = (stack.filter { it.isNotEmpty() } + listOfNotNull(key)).joinToString(" ")
            if (path.isNotEmpty()) sb.append(path.replace('_', ' ')).append(": ")
            sb.append(value).append('\n')
        }

        fun docx(bytes: ByteArray, meta: MutableMap<String, String>, limits: Limits): List<Chunker.Section> {
            var body: String? = null
            ZipInputStream(ByteArrayInputStream(bytes)).use { z ->
                while (true) {
                    val e = z.nextEntry ?: break
                    when (e.name) {
                        "word/document.xml" -> body = z.readBytes().toString(Charsets.UTF_8)
                        "docProps/core.xml" -> {
                            val core = z.readBytes().toString(Charsets.UTF_8)
                            Regex("<dc:title>([^<]*)</dc:title>").find(core)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { meta["title"] = xmlUnescape(it) }
                            Regex("<dc:creator>([^<]*)</dc:creator>").find(core)?.groupValues?.get(1)?.takeIf { it.isNotBlank() }?.let { meta["author"] = xmlUnescape(it) }
                        }
                    }
                }
            }
            val xml = body ?: throw UnsupportedFormatException("not a valid DOCX file (word/document.xml missing)")
            val paragraphs = Regex("<w:p[ >][\\s\\S]*?</w:p>").findAll(xml).map { p ->
                Regex("<w:t(?: [^>]*)?>([^<]*)</w:t>").findAll(p.value).joinToString("") { xmlUnescape(it.groupValues[1]) }
            }.filter { it.isNotBlank() }.toList()
            var text = paragraphs.joinToString("\n")
            if (text.length > limits.maxTextChars) text = text.substring(0, limits.maxTextChars)
            if (meta["title"] == null) paragraphs.firstOrNull()?.takeIf { it.length < 120 }?.let { meta["title"] = it.trim() }
            return listOf(Chunker.Section(null, text))
        }

        fun xmlUnescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"").replace("&apos;", "'").replace("&amp;", "&")
    }
}
