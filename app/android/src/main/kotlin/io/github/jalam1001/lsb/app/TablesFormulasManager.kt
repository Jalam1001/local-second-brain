package io.github.jalam1001.lsb.app

import android.content.Context
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.inference.ImagePreprocess
import io.github.jalam1001.lsb.inference.ModelCache
import io.github.jalam1001.lsb.inference.ModelCatalog
import io.github.jalam1001.lsb.inference.TablesFormulas
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Tables and formulas on the Models page (v0.5.1, the tester's drawings of Jan 2, his words "Build it"): Off, as before,
 * or DT-OCR-1.0, which asks first, downloads with Stop and is then offered on the OCR button in Chat as
 * "Tables and formulas". PP-OCRv5 stays the reader everywhere else. Picking Off removes the download after asking.
 */
class TablesFormulasManager(context: Context, private val cache: ModelCache, private val freeMemory: () -> Unit) {
    data class InstallState(val running: Boolean = false, val currentFile: String? = null, val bytesDone: Long = 0,
                            val bytesTotal: Long = TablesFormulas.bytes, val error: String? = null, val finishedAtMillis: Long? = null)

    private val prefs = context.getSharedPreferences("tables_formulas", Context.MODE_PRIVATE)
    @Volatile var install = InstallState(); private set
    @Volatile private var cancel = false
    @Volatile private var stopRead = false
    @Volatile var reading = false; private set
    @Volatile var lastError: String? = null; private set
    @Volatile private var current: LlamaModel? = null

    /** "off" or "dtocr": what the drop-down shows. DT-OCR is offered in Chat once its files are on the phone. */
    var picked: String
        get() = prefs.getString("picked", TablesFormulas.OFF) ?: TablesFormulas.OFF
        private set(v) { prefs.edit().putString("picked", v).apply() }

    private fun pin(f: ModelCatalog.ModelFile) = ModelCache.Pinned(f.path, f.bytes, f.sha256)
    fun fileOf(f: ModelCatalog.ModelFile): File? = cache.locate(pin(f))
    fun filesReady() = TablesFormulas.files.all { fileOf(it) != null }
    fun filesOnPhoneBytes() = TablesFormulas.files.sumOf { f -> fileOf(f)?.length() ?: 0L }
    /** Whether Chat offers "Tables and formulas" on the OCR button. */
    fun ready() = picked == TablesFormulas.DTOCR && filesReady()

    /** Picks DT-OCR (starts the download when its files are not there) or Off (which [remove] follows, after the person's yes). */
    fun pick(choice: String): Boolean {
        require(choice == TablesFormulas.OFF || choice == TablesFormulas.DTOCR) { "unknown choice $choice" }
        if (choice == TablesFormulas.OFF) { remove(); return true }
        picked = choice
        return filesReady() || install.running || startDownload()
    }

    @Synchronized fun startDownload(): Boolean {
        if (install.running) return false
        cancel = false
        install = InstallState(running = true)
        thread(name = "lsb-dtocr-download", isDaemon = true) {
            try {
                var done = 0L
                for (f in TablesFormulas.files) {
                    if (cancel) throw InterruptedException("cancelled")
                    val p = pin(f)
                    install = install.copy(currentFile = f.path, bytesDone = done)
                    cache.unchecked(p)?.let { found -> cache.check(found, p, { install = install.copy(bytesDone = done + it) }, { cancel }) }
                    if (cache.toMove(p) != null) cache.move(p, { install = install.copy(bytesDone = done + it) }, { cancel })
                    if (cache.locate(p) == null) {
                        val dest = cache.target(p); dest.parentFile?.mkdirs()
                        val tmp = File(dest.path + ".part")
                        download(f, tmp, done)
                        if (ModelCache.sha256(tmp) != f.sha256) { tmp.delete(); throw IllegalStateException("checksum mismatch for ${f.path}") }
                        dest.delete()
                        if (!tmp.renameTo(dest)) throw IllegalStateException("could not save ${f.path}")
                        cache.markChecked(dest, p)
                    }
                    done += f.bytes
                    install = install.copy(bytesDone = done)
                }
                install = install.copy(running = false, currentFile = null, finishedAtMillis = System.currentTimeMillis())
            } catch (e: Throwable) {
                install = install.copy(running = false, error = if (cancel) "stopped" else (e.message ?: e.toString()), finishedAtMillis = System.currentTimeMillis())
                // Stop before the files are all there leaves the drop-down at Off, as before the pick.
                if (!filesReady()) picked = TablesFormulas.OFF
            }
        }
        return true
    }

    fun cancelDownload() { cancel = true }

    /** Resumes an interrupted download (HTTP Range), as the other model downloads do. */
    private fun download(f: ModelCatalog.ModelFile, tmp: File, base: Long) {
        var url = URL(f.url); var redirects = 0
        val have = if (tmp.isFile && tmp.length() < f.bytes) tmp.length() else { tmp.delete(); 0L }
        var conn: HttpURLConnection
        while (true) {
            conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000; conn.readTimeout = 60_000; conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "LocalSecondBrain/0.5")
            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
            val code = conn.responseCode
            if (code in 300..399 && redirects < 8) {
                val next = URL(url, conn.getHeaderField("Location") ?: throw IllegalStateException("redirect without location"))
                if (next.protocol != "https") throw IllegalStateException("refusing non-HTTPS redirect")
                url = next; redirects++; conn.disconnect(); continue
            }
            if (code != 200 && code != 206) throw IllegalStateException("HTTP $code for ${f.path}")
            break
        }
        val append = conn.responseCode == 206 && have > 0
        var written = if (append) have else 0L
        conn.inputStream.use { ins ->
            java.io.FileOutputStream(tmp, append).use { out ->
                val buf = ByteArray(256 * 1024); var n: Int
                while (ins.read(buf).also { n = it } >= 0) {
                    if (cancel) throw InterruptedException("cancelled")
                    out.write(buf, 0, n); written += n
                    if (written > f.bytes) throw IllegalStateException("${f.path} is larger than expected")
                    install = install.copy(bytesDone = base + written)
                }
            }
        }
        conn.disconnect()
    }

    /** Deletes DT-OCR's files; OCR in Chat goes back to PP-OCRv5 only. */
    fun remove(): Boolean { cancel = true; stopRead = true; return removeFiles() }

    @Synchronized private fun removeFiles(): Boolean {
        var removed = false
        for (f in TablesFormulas.files) if (cache.remove(pin(f))) removed = true
        picked = TablesFormulas.OFF
        return removed
    }

    /** Stop: ends the page being read at once, also while DT-OCR still reads the picture, and keeps what was written. */
    fun stop() { stopRead = true; current?.abort() }

    /**
     * Reads [pages] (one picture, or the pages of a PDF, made when asked for) with DT-OCR and gives back its text:
     * Markdown with tables and LaTeX formulas, "[Page n]" before each page of a PDF. The phone holds one big model at a
     * time, so the answer model and WeMM give their memory back first; DT-OCR is closed again when it is done.
     * [onText] gets the text so far. Stopped readings give back what was read.
     */
    fun read(pageCount: Int?, page: (Int) -> Rgb?, onText: ((String) -> Unit)? = null): Pair<String, Boolean> {
        if (!filesReady()) throw IllegalStateException("${TablesFormulas.NAME} is not on this phone. Pick it in Setup, Models, Tables and formulas.")
        synchronized(this) {
            stopRead = false; reading = true
            try {
                freeMemory()
                val lm = LlamaModel.load(fileOf(TablesFormulas.files[0])!!, TablesFormulas.NAME, TablesFormulas.CONTEXT_TOKENS, noThink = true)
                current = lm
                try {
                    if (!lm.loadVision(fileOf(TablesFormulas.files[1])!!, 0)) throw IllegalStateException("${TablesFormulas.NAME}'s picture part did not load")
                    val out = StringBuilder()
                    var i = 0
                    while (!stopRead) {
                        if (pageCount != null && i >= pageCount) break
                        val img = page(i) ?: break
                        val fit = fit(img)
                        val label = if (pageCount != null && pageCount > 1) "[Page ${i + 1}]\n\n" else ""
                        val before = out.toString() + label
                        var so = ""
                        val text = lm.readPage(fit, TablesFormulas.PROMPT, TablesFormulas.CONTEXT_TOKENS) { t -> so = t; onText?.invoke(before + t); !stopRead }
                            ?: if (stopRead) so else throw IllegalStateException("${TablesFormulas.NAME} could not read page ${i + 1}")
                        if (stopRead && text.isBlank()) break
                        if (out.isNotEmpty()) out.append("\n\n")
                        out.append(label).append(text.trim())
                        i++
                        if (pageCount == null) break
                    }
                    lastError = null
                    return out.toString().trim() to stopRead
                } finally { current = null; lm.close() }
            } catch (e: Throwable) { lastError = e.message ?: e.toString(); throw e }
            finally { reading = false }
        }
    }

    private fun fit(img: Rgb): Rgb {
        val long = maxOf(img.width, img.height)
        if (long <= TablesFormulas.MAX_EDGE) return img
        return ImagePreprocess.resizeBicubic(img, img.width * TablesFormulas.MAX_EDGE / long, img.height * TablesFormulas.MAX_EDGE / long)
    }

    fun describe(): Map<String, Any?> = mapOf(
        "picked" to picked, "ready" to ready(), "files_ready" to filesReady(), "name" to TablesFormulas.NAME,
        "bytes" to TablesFormulas.bytes, "on_phone_bytes" to filesOnPhoneBytes(), "memory_bytes" to TablesFormulas.MEMORY_BYTES,
        "repo" to TablesFormulas.REPO, "revision" to TablesFormulas.REV, "license" to TablesFormulas.LICENSE,
        "kept_in" to cache.targetDir().absolutePath, "reading" to reading, "error" to lastError,
        "download" to mapOf("running" to install.running, "file" to install.currentFile, "bytes_done" to install.bytesDone,
            "bytes_total" to install.bytesTotal, "error" to install.error, "finished_at_ms" to install.finishedAtMillis),
    )
}
