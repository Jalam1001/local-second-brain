package io.github.jalam1001.lsb.app

import android.content.Context
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.inference.Description
import io.github.jalam1001.lsb.inference.ImagePreprocess
import io.github.jalam1001.lsb.inference.PictureDescriber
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
 * answers and, when it has an image part, describes pictures while indexing.
 * Retrieval works without it. Each model file is downloaded once over HTTPS
 * (resuming an interrupted download) or copied from a folder, checked against
 * its pinned SHA-256, and kept in app-private storage.
 */
class LlmManager(context: Context, val dir: File) {
    data class InstallState(
        val running: Boolean = false,
        val model: String? = null,
        val source: String? = null,
        val file: String? = null,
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

    /** Whether pictures are described while indexing when the selected model can see pictures. */
    var describePictures: Boolean
        get() = prefs.getBoolean("describe_pictures", true)
        set(v) { prefs.edit().putBoolean("describe_pictures", v).apply() }

    /** Upper bound of image tokens per picture; fewer tokens make describing faster and less detailed. */
    var maxImageTokens: Int
        get() = prefs.getInt("max_image_tokens", 256)
        set(v) { prefs.edit().putInt("max_image_tokens", v.coerceIn(64, 1024)).apply(); unload() }

    val deviceRamBytes: Long = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    }.getOrDefault(0L)
    val recommended: LlmCatalog.LlmModel get() = LlmCatalog.recommendedFor(deviceRamBytes)

    var selectedId: String
        get() = prefs.getString("selected", null)?.takeIf { LlmCatalog.byId(it) != null } ?: (installed().firstOrNull()?.id ?: recommended.id)
        set(v) { require(LlmCatalog.byId(v) != null); prefs.edit().putString("selected", v).apply(); unload() }

    fun fileOf(f: LlmCatalog.LlmFile) = File(dir, f.localName)
    fun fileOf(m: LlmCatalog.LlmModel) = fileOf(m.main)
    private fun present(f: LlmCatalog.LlmFile) = fileOf(f).let { it.isFile && it.length() == f.bytes }
    fun isInstalled(m: LlmCatalog.LlmModel) = m.files.all { present(it) }
    fun installed() = LlmCatalog.models.filter { isInstalled(it) }
    fun ready(): Boolean = enabled && LlmCatalog.byId(selectedId)?.let { isInstalled(it) } == true

    /** Why pictures are or are not being described, for the app and the API. */
    fun describeStatus(): String {
        val m = LlmCatalog.byId(selectedId)
        return when {
            !describePictures -> "off"
            m == null || !m.vision -> "selected model cannot see pictures"
            !isInstalled(m) -> "model not installed"
            !enabled -> "answer model switched off"
            else -> "on"
        }
    }

    /** The model to answer with, loaded on first use; null when none is installed or answers are switched off. */
    @Synchronized fun model(): LanguageModel? {
        if (!ready()) return null
        val m = LlmCatalog.byId(selectedId) ?: return null
        loaded?.let { if (it.id == m.id) return it; it.close(); loaded = null }
        return try {
            LlamaModel.load(fileOf(m), m.id, noThink = m.noThink).also { loaded = it; lastLoadError = null }
        } catch (e: Throwable) {
            lastLoadError = e.message ?: e.toString(); null
        }
    }

    @Volatile var lastVisionError: String? = null; private set

    /** The selected model with its image part loaded, or null when pictures are not described now. */
    @Synchronized private fun visionModel(): LlamaModel? {
        if (describeStatus() != "on") return null
        val m = LlmCatalog.byId(selectedId) ?: return null
        val lm = model() as? LlamaModel ?: return null
        if (lm.vision) return lm
        val ok = runCatching { lm.loadVision(fileOf(m.projector!!), maxImageTokens) }.getOrElse { lastVisionError = it.toString(); false }
        if (!ok) { lastVisionError = lastVisionError ?: "llama.cpp could not load ${m.projector!!.localName}"; return null }
        lastVisionError = null
        return lm
    }

    /** Describes pictures with the selected model; null when it cannot see pictures or describing is off. */
    fun describer(): PictureDescriber? {
        val lm = visionModel() ?: return null
        return object : PictureDescriber {
            override val id = lm.id
            override fun describe(img: Rgb): Description? {
                val long = maxOf(img.width, img.height)
                val small = if (long > DESCRIBE_SIDE) ImagePreprocess.resizeBicubic(img, img.width * DESCRIBE_SIDE / long, img.height * DESCRIBE_SIDE / long) else img
                return lm.describe(small)
            }
        }
    }

    @Synchronized fun unload() { loaded?.close(); loaded = null }

    fun remove(m: LlmCatalog.LlmModel): Boolean {
        if (state.running) return false
        if (loaded?.id == m.id) unload()
        var removed = false
        for (f in m.files) { File(dir, f.localName + ".part").delete(); if (fileOf(f).delete()) removed = true }
        return removed
    }

    @Synchronized fun startDownload(m: LlmCatalog.LlmModel): Boolean = start(m, "download") { f, tmp, base -> download(f, tmp, base) }

    /** Copies the model's files from [path], a folder that holds them or the main .gguf file (its image part beside it). */
    @Synchronized fun startImport(m: LlmCatalog.LlmModel, path: File): Boolean = start(m, "import:${path.absolutePath}") { f, tmp, base ->
        val folder = if (path.isDirectory) path else path.parentFile
        val src = when {
            !path.isDirectory && f == m.main -> path
            File(folder, f.localName).isFile -> File(folder, f.localName)
            else -> File(folder, f.file)
        }
        if (!src.isFile) throw IllegalStateException("${f.file} not found at ${folder?.absolutePath}")
        if (src.length() != f.bytes) throw IllegalStateException("${src.name} has ${src.length()} bytes, expected ${f.bytes}")
        tmp.delete()
        src.inputStream().use { copy(it, tmp, f, 0, base) }
    }

    fun cancelInstall() { cancel = true }

    private fun start(m: LlmCatalog.LlmModel, source: String, fetch: (LlmCatalog.LlmFile, File, Long) -> Unit): Boolean {
        if (state.running) return false
        cancel = false
        state = InstallState(running = true, model = m.id, source = source, bytesTotal = m.bytes, phase = "copying")
        thread(name = "lsb-llm-install", isDaemon = true) {
            try {
                dir.mkdirs()
                var base = 0L
                for (f in m.files) {
                    if (!present(f)) {
                        val tmp = File(dir, f.localName + ".part")
                        state = state.copy(file = f.localName)
                        fetch(f, tmp, base)
                        state = state.copy(phase = "checking")
                        val digest = sha256(tmp)
                        if (digest != f.sha256) { tmp.delete(); throw IllegalStateException("checksum mismatch for ${f.file}") }
                        if (!tmp.renameTo(fileOf(f))) throw IllegalStateException("could not save ${f.localName}")
                    }
                    base += f.bytes
                    state = state.copy(bytesDone = base)
                }
                // The model just installed is the one to use (first phone test of v0.1.1: Qwen3.5 4B was installed but the old model stayed selected).
                if (prefs.getString("selected", null) != m.id) { prefs.edit().putString("selected", m.id).apply(); unload() }
                state = state.copy(running = false, phase = "done", bytesDone = m.bytes, finishedAtMillis = System.currentTimeMillis())
            } catch (e: Throwable) {
                state = state.copy(running = false, phase = "failed", error = e.message ?: e.toString(), finishedAtMillis = System.currentTimeMillis())
            }
        }
        return true
    }

    private fun download(m: LlmCatalog.LlmFile, tmp: File, base: Long) {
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
            conn.inputStream.use { copy(it, tmp, m, offset, base) }
            conn.disconnect()
            return
        }
    }

    private fun copy(input: java.io.InputStream, tmp: File, m: LlmCatalog.LlmFile, offset: Long, base: Long) {
        RandomAccessFile(tmp, "rw").use { out ->
            out.seek(offset)
            val buf = ByteArray(1 shl 20); var n: Int; var written = offset
            while (input.read(buf).also { n = it } >= 0) {
                if (cancel) throw InterruptedException("cancelled")
                out.write(buf, 0, n); written += n
                if (written > m.bytes) throw IllegalStateException("${m.file} is larger than expected")
                state = state.copy(bytesDone = base + written)
            }
            out.setLength(written)
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { s -> val buf = ByteArray(1 shl 20); var n: Int; while (s.read(buf).also { n = it } >= 0) md.update(buf, 0, n) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    companion object {
        /** Pictures are scaled to this longer side before describing; the model's own limit is [maxImageTokens]. */
        const val DESCRIBE_SIDE = 768
    }

    fun describe(): Map<String, Any?> = mapOf(
        "enabled" to enabled,
        "selected" to selectedId,
        "ready" to ready(),
        "loaded" to loaded?.let { mapOf("id" to it.id, "context_tokens" to it.contextTokens, "threads" to it.threads, "load_ms" to it.loadMillis,
            "vision" to it.vision, "vision_load_ms" to it.visionLoadMillis) },
        "load_error" to lastLoadError,
        "vision_error" to lastVisionError,
        "describe_pictures" to describePictures,
        "describe_status" to describeStatus(),
        "max_image_tokens" to maxImageTokens,
        "device_ram_bytes" to deviceRamBytes,
        "recommended" to recommended.id,
        "runtime" to "llama.cpp b13468 (CPU)",
        "models" to LlmCatalog.models.map { m ->
            mapOf("id" to m.id, "name" to m.displayName, "file" to m.file, "bytes" to m.bytes, "sha256" to m.sha256,
                "license" to m.license, "source" to m.url, "installed" to isInstalled(m), "note" to m.note, "vision" to m.vision,
                "files" to m.files.map { f -> mapOf("file" to f.localName, "bytes" to f.bytes, "sha256" to f.sha256, "source" to f.url, "present" to present(f)) })
        },
        "install" to state.let { s ->
            mapOf("running" to s.running, "model" to s.model, "source" to s.source, "file" to s.file, "phase" to s.phase, "bytes_done" to s.bytesDone,
                "bytes_total" to s.bytesTotal, "error" to s.error, "finished_at_ms" to s.finishedAtMillis)
        },
    )
}
