package io.github.jalam1001.lsb.app

import android.content.Context
import io.github.jalam1001.lsb.rag.LanguageModel
import io.github.jalam1001.lsb.rag.LlmCatalog
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Installs, selects and loads the optional local language model that writes
 * answers. Retrieval works without it. The model file is downloaded once over
 * HTTPS (resuming an interrupted download) or copied from a folder, checked
 * against its pinned SHA-256, and kept in app-private storage.
 */
class LlmManager(context: Context, val dir: File) {
    data class InstallState(
        val running: Boolean = false,
        val model: String? = null,
        val source: String? = null,
        val bytesDone: Long = 0,
        val bytesTotal: Long = 0,
        val phase: String? = null,
        val error: String? = null,
        val finishedAtMillis: Long? = null,
    )

    private val prefs = context.getSharedPreferences("llm", Context.MODE_PRIVATE)
    @Volatile var state = InstallState(); private set
    @Volatile private var cancel = false
    @Volatile private var loaded: LlamaModel? = null
    @Volatile var lastLoadError: String? = null; private set

    /** Whether answers should be written by the model when one is installed. */
    var enabled: Boolean
        get() = prefs.getBoolean("enabled", true)
        set(v) { prefs.edit().putBoolean("enabled", v).apply() }

    var selectedId: String
        get() = prefs.getString("selected", null)?.takeIf { LlmCatalog.byId(it) != null } ?: (installed().firstOrNull()?.id ?: LlmCatalog.default.id)
        set(v) { require(LlmCatalog.byId(v) != null); prefs.edit().putString("selected", v).apply(); unload() }

    fun fileOf(m: LlmCatalog.LlmModel) = File(dir, m.file)
    fun isInstalled(m: LlmCatalog.LlmModel) = fileOf(m).let { it.isFile && it.length() == m.bytes }
    fun installed() = LlmCatalog.models.filter { isInstalled(it) }
    fun ready(): Boolean = enabled && LlmCatalog.byId(selectedId)?.let { isInstalled(it) } == true

    /** The model to answer with, loaded on first use; null when none is installed or answers are switched off. */
    @Synchronized fun model(): LanguageModel? {
        if (!ready()) return null
        val m = LlmCatalog.byId(selectedId) ?: return null
        loaded?.let { if (it.id == m.id) return it; it.close(); loaded = null }
        return try {
            LlamaModel.load(fileOf(m), m.id).also { loaded = it; lastLoadError = null }
        } catch (e: Throwable) {
            lastLoadError = e.message ?: e.toString(); null
        }
    }

    @Synchronized fun unload() { loaded?.close(); loaded = null }

    fun remove(m: LlmCatalog.LlmModel): Boolean {
        if (state.running) return false
        if (loaded?.id == m.id) unload()
        File(dir, m.file + ".part").delete()
        return fileOf(m).delete()
    }

    @Synchronized fun startDownload(m: LlmCatalog.LlmModel): Boolean = start(m, "download") { tmp -> download(m, tmp) }

    /** Copies the model from [path], a .gguf file or a folder that holds it. */
    @Synchronized fun startImport(m: LlmCatalog.LlmModel, path: File): Boolean = start(m, "import:${path.absolutePath}") { tmp ->
        val src = if (path.isDirectory) File(path, m.file) else path
        if (!src.isFile) throw IllegalStateException("${m.file} not found at ${path.absolutePath}")
        if (src.length() != m.bytes) throw IllegalStateException("${src.name} has ${src.length()} bytes, expected ${m.bytes}")
        tmp.delete()
        src.inputStream().use { copy(it, tmp, m, 0) }
    }

    fun cancelInstall() { cancel = true }

    private fun start(m: LlmCatalog.LlmModel, source: String, fetch: (File) -> Unit): Boolean {
        if (state.running) return false
        cancel = false
        state = InstallState(running = true, model = m.id, source = source, bytesTotal = m.bytes, phase = "copying")
        thread(name = "lsb-llm-install", isDaemon = true) {
            try {
                dir.mkdirs()
                val dest = fileOf(m)
                if (!isInstalled(m)) {
                    val tmp = File(dir, m.file + ".part")
                    fetch(tmp)
                    state = state.copy(phase = "checking")
                    val digest = sha256(tmp)
                    if (digest != m.sha256) { tmp.delete(); throw IllegalStateException("checksum mismatch for ${m.file}") }
                    if (!tmp.renameTo(dest)) throw IllegalStateException("could not save ${m.file}")
                }
                if (prefs.getString("selected", null) == null) prefs.edit().putString("selected", m.id).apply()
                state = state.copy(running = false, phase = "done", bytesDone = m.bytes, finishedAtMillis = System.currentTimeMillis())
            } catch (e: Throwable) {
                state = state.copy(running = false, phase = "failed", error = e.message ?: e.toString(), finishedAtMillis = System.currentTimeMillis())
            }
        }
        return true
    }

    private fun download(m: LlmCatalog.LlmModel, tmp: File) {
        val have = if (tmp.isFile && tmp.length() < m.bytes) tmp.length() else { tmp.delete(); 0L }
        var url = URL(m.url)
        var redirects = 0
        while (true) {
            val conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000; conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "LocalSecondBrain/0.1")
            if (have > 0) conn.setRequestProperty("Range", "bytes=$have-")
            val code = conn.responseCode
            if (code in 300..399 && redirects < 8) {
                val next = URL(url, conn.getHeaderField("Location") ?: throw IllegalStateException("redirect without location"))
                if (next.protocol != "https") throw IllegalStateException("refusing non-HTTPS redirect")
                url = next; redirects++; conn.disconnect(); continue
            }
            val offset = when (code) {
                206 -> have
                200 -> { tmp.delete(); 0L }
                else -> throw IllegalStateException("HTTP $code for ${m.file}")
            }
            state = state.copy(phase = "downloading")
            conn.inputStream.use { copy(it, tmp, m, offset) }
            conn.disconnect()
            return
        }
    }

    private fun copy(input: java.io.InputStream, tmp: File, m: LlmCatalog.LlmModel, offset: Long) {
        RandomAccessFile(tmp, "rw").use { out ->
            out.seek(offset)
            val buf = ByteArray(1 shl 20); var n: Int; var written = offset
            while (input.read(buf).also { n = it } >= 0) {
                if (cancel) throw InterruptedException("cancelled")
                out.write(buf, 0, n); written += n
                if (written > m.bytes) throw IllegalStateException("${m.file} is larger than expected")
                state = state.copy(bytesDone = written)
            }
            out.setLength(written)
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { s -> val buf = ByteArray(1 shl 20); var n: Int; while (s.read(buf).also { n = it } >= 0) md.update(buf, 0, n) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    fun describe(): Map<String, Any?> = mapOf(
        "enabled" to enabled,
        "selected" to selectedId,
        "ready" to ready(),
        "loaded" to loaded?.let { mapOf("id" to it.id, "context_tokens" to it.contextTokens, "threads" to it.threads, "load_ms" to it.loadMillis) },
        "load_error" to lastLoadError,
        "runtime" to "llama.cpp b13468 (CPU)",
        "models" to LlmCatalog.models.map { m ->
            mapOf("id" to m.id, "name" to m.displayName, "file" to m.file, "bytes" to m.bytes, "sha256" to m.sha256,
                "license" to m.license, "source" to m.url, "installed" to isInstalled(m), "note" to m.note)
        },
        "install" to state.let { s ->
            mapOf("running" to s.running, "model" to s.model, "source" to s.source, "phase" to s.phase, "bytes_done" to s.bytesDone,
                "bytes_total" to s.bytesTotal, "error" to s.error, "finished_at_ms" to s.finishedAtMillis)
        },
    )
}
