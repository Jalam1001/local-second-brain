package io.github.jalam1001.lsb.app

import io.github.jalam1001.lsb.chat.Chat
import io.github.jalam1001.lsb.classification.Classifier
import io.github.jalam1001.lsb.extraction.Extractor
import io.github.jalam1001.lsb.extraction.Limits
import io.github.jalam1001.lsb.extraction.LocalFileAccess
import io.github.jalam1001.lsb.inference.ImagePreprocess
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.model.SourceType
import io.github.jalam1001.lsb.rag.LlmCatalog
import io.github.jalam1001.lsb.translate.Translator
import java.io.File

/**
 * Chat mode and the translator (v0.3.0). Talks to the answer model without searching the index;
 * an attached picture goes to a model that reads pictures, an attached document is read the same way
 * indexing reads it (text layer, or text read from scanned pages) and cut to the passages closest to
 * the question. Nothing is added to the index.
 */
class ChatEngine(private val app: LsbApp, private val extractors: () -> List<Extractor>) {
    data class Attachment(val file: File, val name: String, val category: Category, val format: String) {
        val picture get() = category == Category.IMAGE
    }

    data class Message(val user: String, val reply: String, val attachment: String?, val model: String?,
                       val tokensPerSecond: Double, val millis: Long, val note: String? = null,
                       /** "answer" from the model, or "text" read from the attachment (OCR or its text layer), not written by a model. */
                       val kind: String = "answer", val attachmentPath: String? = null,
                       /** Why the phone wrote an answer meant for the cloud model (no internet, the key refused, the free limit). */
                       val fallbackNote: String? = null,
                       /** Tokens the model read for this answer (v0.4.1, to show what the context size holds); 0 when not known. */
                       val promptTokens: Int = 0) {
        /** Written by a cloud model on the provider's servers (v0.3.3). */
        val cloud get() = io.github.jalam1001.lsb.cloud.CloudLanguageModel.isCloud(model)
    }

    /** Text read from a picture (by OCR, line by line) or a document (its text, and OCR for scanned pages). */
    data class ReadText(val name: String, val text: String, val lines: Int, val pages: Int?, val byOcr: Boolean, val millis: Long)

    @Volatile var messages: List<Message> = emptyList(); private set

    /** A chat answer translated in place (v0.3.3, the tester's idea of Dec 25): shown under the answer, which stays. */
    data class Translation(val to: Translator.Language, val text: String, val model: String, val millis: Long, val stopped: Boolean = false)
    /** Translations by the index of the message they translate; they leave with their message. */
    @Volatile var translations: Map<Int, Translation> = emptyMap(); private set
    @Volatile private var stop = false
    private val docCache = HashMap<String, Chat.Document>()

    fun reset() { messages = emptyList(); translations = emptyMap(); synchronized(docCache) { docCache.clear() } }
    fun stop() { stop = true; app.tables.stop() }

    fun attachment(file: File, name: String = file.name): Attachment {
        val c = Classifier.classify(name, runCatching { file.inputStream().use { it.readNBytes(64) } }.getOrNull())
        return Attachment(file, name, c.category, c.format)
    }

    /** The document's passages as indexing would read them (text in scanned pages included). */
    fun read(a: Attachment): Chat.Document = synchronized(docCache) { docCache[a.file.absolutePath + a.file.lastModified()] } ?: run {
        val ex = extractors().firstOrNull { it.supports(a.format) } ?: throw IllegalArgumentException("${a.name}: this kind of file (${a.format}) cannot be read")
        val rec = FileRecord(0, a.file.absolutePath, a.name, "chat", a.category, a.format, a.file.length(), a.file.lastModified(), IndexStatus.PENDING)
        val x = ex.extract(rec, LocalFileAccess, Limits())
        val passages = x.chunks.filter { it.text.isNotBlank() && it.sourceType != SourceType.METADATA }.map { Chat.Passage(it.text, it.locator) }
        val pages = x.metadata["pages"]?.toIntOrNull() ?: x.metadata["page_count"]?.toIntOrNull()
        Chat.Document(a.name, pages, passages).also { d -> synchronized(docCache) { docCache[a.file.absolutePath + a.file.lastModified()] = d } }
    }

    /** All the text of a document or a picture (read by OCR), for the translator. */
    fun textOf(a: Attachment): String = read(a).passages.joinToString("\n\n") { it.text.trim() }

    /** Reads the text of [a]: a picture with the text reader (PP-OCRv5), keeping its lines; a document as indexing reads it. */
    fun readText(a: Attachment): ReadText {
        val t0 = System.currentTimeMillis()
        if (a.picture) {
            val reader = app.models.textReader() ?: throw IllegalStateException("The text reader is not installed yet. Download the search models in Setup.")
            val img = AndroidImagePlatform.decode(a.file.absolutePath, 1080) ?: throw IllegalArgumentException("${a.name} could not be opened as a picture")
            val r = reader.read(img, 1280)  // the same sizes as indexing uses, so chat reads what search found
            return ReadText(a.name, r.text.trim(), r.lines.size, null, true, System.currentTimeMillis() - t0)
        }
        val d = read(a)
        // One block per page (or part), in order, with its page label when there is one.
        val text = d.passages.groupBy { it.locator?.takeIf { l -> l.startsWith("page") } }.entries.joinToString("\n\n") { (loc, ps) ->
            (if (loc != null && d.passages.any { it.locator != loc }) "[${loc.replaceFirstChar { it.uppercase() }}]\n" else "") + ps.joinToString("\n") { it.text.trim() }
        }.trim()
        return ReadText(a.name, text, text.lines().count { it.isNotBlank() }, d.pages, false, System.currentTimeMillis() - t0)
    }

    /** Reads the text of [a] into the chat as a message of its own (no model writes it). */
    fun readIntoChat(a: Attachment): Message {
        val r = readText(a)
        val m = Message("Read the text in ${a.name}", r.text.ifBlank { "" }, a.name, if (r.byOcr) "Text reader (PP-OCRv5)" else "Document text",
            0.0, r.millis, if (r.text.isBlank()) "No text was found in ${a.name}." else null, kind = "text", attachmentPath = a.file.absolutePath)
        messages = messages + m
        return m
    }

    /**
     * Reads [a] with DT-OCR-1.0 into the chat (v0.5.1, "Tables and formulas" on the OCR button): a picture, or each page of
     * a PDF in turn. The message holds DT-OCR's Markdown, tables and LaTeX formulas in it, so Copy gives Markdown and a
     * question after it is about that text, as after Words. [onText] gets the text so far.
     */
    fun readTablesIntoChat(a: Attachment, onText: ((String) -> Unit)? = null): Message {
        val t0 = System.currentTimeMillis()
        val (text, stopped) = if (a.picture) {
            val img = AndroidImagePlatform.decode(a.file.absolutePath, 1024) ?: throw IllegalArgumentException("${a.name} could not be opened as a picture")
            app.tables.read(null, { i -> if (i == 0) img else null }, onText)
        } else if (a.format == "pdf") {
            val n = runCatching {
                android.os.ParcelFileDescriptor.open(a.file, android.os.ParcelFileDescriptor.MODE_READ_ONLY).use { fd -> android.graphics.pdf.PdfRenderer(fd).use { it.pageCount } }
            }.getOrNull() ?: throw IllegalArgumentException("${a.name} could not be opened as a PDF")
            app.tables.read(n, { i -> AndroidPdfPageRenderer.render(a.file.absolutePath, i, io.github.jalam1001.lsb.inference.TablesFormulas.MAX_EDGE) }, onText)
        } else throw IllegalArgumentException("${io.github.jalam1001.lsb.inference.TablesFormulas.NAME} reads pictures and PDFs; ${a.name} is neither")
        val note = when { stopped && text.isBlank() -> "Stopped"; stopped -> null; text.isBlank() -> "No text was found in ${a.name}."; else -> null }
        val m = Message("Read tables and formulas in ${a.name}", text, a.name, io.github.jalam1001.lsb.inference.TablesFormulas.NAME,
            0.0, System.currentTimeMillis() - t0, note, kind = "text", attachmentPath = a.file.absolutePath,
            fallbackNote = if (stopped && text.isNotBlank()) "Stopped before the end" else null)
        messages = messages + m
        return m
    }

    /** Answers [question], about [attachment] if given. [onText] gets the reply so far; it is not called once Stop was pressed. */
    fun send(question: String, attachment: Attachment?, maxTokens: Int = 512, onText: ((String) -> Unit)? = null): Message {
        stop = false
        val t0 = System.currentTimeMillis()
        val picture = attachment?.picture == true
        // Text questions go to the cloud model when it is turned on (v0.3.3); pictures always stay on the phone.
        val cloudLm = if (!picture) app.cloud.answerModel { app.llm.chatModel(false).first } else null
        val (localLm, problem) = if (cloudLm != null) null to null else app.llm.chatModel(picture)
        val lm: io.github.jalam1001.lsb.rag.LanguageModel? = cloudLm ?: localLm
        if (lm == null || (picture && problem != null)) {
            return Message(question, "", attachment?.name, lm?.id, 0.0, 0, problem ?: "No answer model", attachmentPath = attachment?.file?.absolutePath).also { messages = messages + it }
        }
        // Text just read into the chat is what a follow-up question is about: it is given as the document, cut to fit.
        val readBefore = messages.lastOrNull()?.takeIf { it.kind == "text" && it.note == null && attachment == null }
        val history = messages.filter { it.note == null && it !== readBefore }.map { Chat.Turn(it.user, it.reply) }
        val text: String
        var tps = 0.0
        var writer = lm.id
        var fallback: String? = null
        var promptTokens = 0
        if (picture) {
            val vl = localLm!!
            val img = AndroidImagePlatform.decode(attachment!!.file.absolutePath, 448) ?: throw IllegalArgumentException("${attachment.name} could not be opened as a picture")
            val long = maxOf(img.width, img.height)
            val small = if (long > LlmManager.DESCRIBE_SIDE) ImagePreprocess.resizeBicubic(img, img.width * LlmManager.DESCRIBE_SIDE / long, img.height * LlmManager.DESCRIBE_SIDE / long) else img
            val p = Chat.prompt(question, history, null, vl::countTokens, vl.contextTokens - 400, maxTokens, picture = true)
            text = vl.ask(small, p.system, p.user, maxTokens) { so -> if (!stop) onText?.invoke(so); !stop } ?: ""
            val s = vl.lastStats(); if (s[3] > 0) tps = s[1] * 1e6 / s[3]
            promptTokens = (s[0] + s[5]).toInt()
        } else {
            val doc = attachment?.let { read(it) } ?: readBefore?.let { m ->
                val words = m.reply.split(Regex("\\s+")).filter { it.isNotEmpty() }
                Chat.Document(m.attachment ?: "the text read before", null, words.chunked(120).map { Chat.Passage(it.joinToString(" "), null) })
            }
            val embed: ((List<String>) -> List<FloatArray>)? = app.models.textEncoder()?.let { enc -> { xs: List<String> -> enc.encode(xs) } }
            val p = Chat.prompt(question, history, doc, lm::countTokens, lm.contextTokens, maxTokens, embed)
            val g = try { lm.generate(p.system, p.user, maxTokens) { so -> if (!stop) onText?.invoke(so); !stop } }
                catch (e: io.github.jalam1001.lsb.cloud.CloudException) {
                    return Message(question, "", attachment?.name, lm.id, 0.0, System.currentTimeMillis() - t0, e.message.replaceFirstChar { it.uppercase() } + ".",
                        attachmentPath = attachment?.file?.absolutePath).also { messages = messages + it }
                }
            text = g.text; tps = g.stats.outputTokensPerSecond
            promptTokens = g.stats.promptTokens
            writer = g.modelId ?: lm.id; fallback = g.note
        }
        // Never an empty answer with no word on why (the tester's phone, Dec 26).
        val note = if (stop) "Stopped" else "The model wrote no answer. Retry, or pick another model."
        return Message(question, LlmCatalog.withoutThinking(text), attachment?.name, writer, tps, System.currentTimeMillis() - t0, note.takeIf { LlmCatalog.withoutThinking(text).isBlank() },
            attachmentPath = attachment?.file?.absolutePath, fallbackNote = fallback, promptTokens = promptTokens)
            .also { messages = messages + it }
    }

    /** Takes the message at [index] and every one after it out of the chat (Delete, and Edit question on the last turn). */
    fun removeFrom(index: Int) { if (index in messages.indices) { messages = messages.take(index); translations = translations.filterKeys { it < index } } }

    /** The attachment of message [m] again, if its file is still there (for Retry and Edit question). */
    fun attachmentOf(m: Message): Attachment? = m.attachmentPath?.let { File(it) }?.takeIf { it.isFile }?.let { attachment(it, m.attachment ?: it.name) }

    /**
     * Retry, as other chat apps offer it: the last answer is written again for the same question and attachment,
     * or the text of the attachment is read again. The new message takes the old one's place.
     */
    fun retryLast(maxTokens: Int = 512, onText: ((String) -> Unit)? = null): Message {
        val last = messages.lastOrNull() ?: throw IllegalStateException("There is nothing to retry yet.")
        val a = attachmentOf(last)
        if (last.attachmentPath != null && a == null) throw IllegalStateException("${last.attachment ?: "The attached file"} is no longer on this phone; attach it again.")
        val before = messages
        translations = translations.filterKeys { it < messages.lastIndex }   // a new answer needs a new translation
        messages = messages.dropLast(1)
        return try {
            if (last.kind == "text" && last.model == io.github.jalam1001.lsb.inference.TablesFormulas.NAME) readTablesIntoChat(a!!, onText)
            else if (last.kind == "text") readIntoChat(a!!) else send(last.user, a, maxTokens, onText)
        } catch (e: Throwable) { messages = before; throw e }
    }

    /**
     * Translates the reply of message [index] into [to] with the chosen translator (Hy-MT2 by default); the language it is in
     * is worked out from the text. The answer stays; the translation is kept under it. The phone holds one model at a time,
     * so the translator takes the answer model's place, and the answer model is loaded again for the next question.
     */
    fun translateReply(index: Int, to: Translator.Language, onText: ((String) -> Unit)? = null): Pair<Translation?, String?> {
        val m = messages.getOrNull(index) ?: return null to "There is no message $index in this chat."
        if (m.reply.isBlank()) return null to "This message has no text to translate."
        val model = LlmCatalog.byId(app.llm.translatorId)
        val (r, err) = translate(m.reply, null, null, to, null, onText)
        if (r == null) return null to err
        val t = Translation(to, r.text, model?.let { shortLabel(it) } ?: "the translator", r.millis, r.stopped)
        if (messages.getOrNull(index)?.reply == m.reply) translations = translations + (index to t)
        return t to null
    }

    private fun shortLabel(m: LlmCatalog.LlmModel) = m.displayName.substringBefore(" (").replace(" translator", "").trim()

    /** Translates [text] (or, when blank, the text of [attachment]) with the chosen translation model. */
    fun translate(text: String, attachment: Attachment?, from: Translator.Language?, to: Translator.Language, modelId: String? = null,
                  onText: ((String) -> Unit)? = null): Pair<Translator.Result?, String?> {
        stop = false
        val source = text.ifBlank { attachment?.let { textOf(it) } ?: "" }
        if (source.isBlank()) return null to (if (attachment != null) "No text could be read from ${attachment.name}." else "Nothing to translate.")
        val m = LlmCatalog.byId(modelId ?: app.llm.translatorId) ?: return null to "No translation model is chosen."
        if (!app.llm.isInstalled(m)) return null to "${m.displayName} is not installed yet. Download it in Setup."
        val lm = app.llm.loadModel(m) ?: return null to ("The model did not load: " + (app.llm.lastLoadError ?: "unknown error"))
        val r = Translator.translate(lm, Translator.kindOf(m.id, m.displayName), source, from, to) { so -> if (!stop) onText?.invoke(so); !stop }
        return r to null
    }
}
