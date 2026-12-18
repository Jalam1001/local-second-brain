package io.github.jalam1001.lsb.classification

import io.github.jalam1001.lsb.model.Category

/**
 * File classification engine (PRD section 11, item 3). Classifies by file
 * extension first and, where the extension is missing or unknown, by the
 * leading "magic" bytes of the file. Content is never executed.
 */
object Classifier {
    data class Result(val category: Category, val format: String)

    private val byExt: Map<String, Result> = buildMap {
        fun put(cat: Category, vararg exts: String) = exts.forEach { put(it, Result(cat, it)) }
        put(Category.DOCUMENT, "txt", "text", "md", "markdown", "html", "htm", "xhtml", "pdf", "docx", "csv", "tsv", "json", "log", "srt", "vtt")
        put(Category.IMAGE, "jpg", "jpeg", "png", "webp", "gif", "heic", "heif", "bmp")
        put(Category.AUDIO, "mp3", "wav", "m4a", "aac", "flac", "ogg", "oga", "opus")
        put(Category.VIDEO, "mp4", "m4v", "mkv", "webm", "mov", "3gp")
        put(Category.APK, "apk")
    }

    /** Extensions whose files are read as text documents. */
    val documentFormats: Set<String> get() = byExt.filterValues { it.category == Category.DOCUMENT }.keys

    /** Extensions of transcript and subtitle files that belong to a recording or video with the same base name. */
    val sidecarFormats = setOf("srt", "vtt", "lrc", "txt")

    /** True for a transcript or subtitle file whose recording or video sits in the same folder under the same base name. */
    fun isSidecar(name: String, siblings: Collection<String>): Boolean {
        val ext = extensionOf(name)
        if (ext !in sidecarFormats) return false
        val stem = name.substring(0, name.length - ext.length - 1)
        return siblings.any { sib ->
            sib != name && sib.startsWith("$stem.") && extensionOf(sib).length == sib.length - stem.length - 1 &&
                byExt[extensionOf(sib)]?.category.let { it == Category.AUDIO || it == Category.VIDEO }
        }
    }

    fun extensionOf(name: String): String {
        val dot = name.lastIndexOf('.')
        return if (dot <= 0 || dot == name.length - 1) "" else name.substring(dot + 1).lowercase()
    }

    fun classify(name: String, head: ByteArray? = null): Result {
        val ext = extensionOf(name)
        byExt[ext]?.let { return normalise(it) }
        if (head != null) sniff(head)?.let { return it }
        return Result(Category.OTHER, ext.ifEmpty { "unknown" })
    }

    private fun normalise(r: Result): Result = when (r.format) {
        "jpeg" -> r.copy(format = "jpg")
        "htm", "xhtml" -> r.copy(format = "html")
        "markdown" -> r.copy(format = "md")
        "text" -> r.copy(format = "txt")
        "heif" -> r.copy(format = "heic")
        else -> r
    }

    /** Recognise common formats from their first bytes. */
    fun sniff(b: ByteArray): Result? {
        fun startsWith(vararg sig: Int, offset: Int = 0) =
            b.size >= offset + sig.size && sig.indices.all { (b[offset + it].toInt() and 0xff) == sig[it] }
        fun ascii(s: String, offset: Int = 0) = startsWith(*s.map { it.code }.toIntArray(), offset = offset)
        return when {
            ascii("%PDF") -> Result(Category.DOCUMENT, "pdf")
            startsWith(0xFF, 0xD8, 0xFF) -> Result(Category.IMAGE, "jpg")
            startsWith(0x89, 0x50, 0x4E, 0x47) -> Result(Category.IMAGE, "png")
            ascii("GIF8") -> Result(Category.IMAGE, "gif")
            ascii("RIFF") && ascii("WEBP", 8) -> Result(Category.IMAGE, "webp")
            ascii("RIFF") && ascii("WAVE", 8) -> Result(Category.AUDIO, "wav")
            ascii("ftypheic", 4) || ascii("ftypheix", 4) || ascii("ftypmif1", 4) -> Result(Category.IMAGE, "heic")
            ascii("ftypM4A", 4) -> Result(Category.AUDIO, "m4a")
            ascii("ftypqt", 4) -> Result(Category.VIDEO, "mov")
            ascii("ftyp", 4) -> Result(Category.VIDEO, "mp4")
            ascii("ID3") || startsWith(0xFF, 0xFB) || startsWith(0xFF, 0xF3) -> Result(Category.AUDIO, "mp3")
            ascii("fLaC") -> Result(Category.AUDIO, "flac")
            ascii("OggS") -> Result(Category.AUDIO, "ogg")
            startsWith(0x1A, 0x45, 0xDF, 0xA3) -> Result(Category.VIDEO, "mkv")
            else -> null
        }
    }
}
