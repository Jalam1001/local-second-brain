package io.github.jalam1001.lsb.app

import io.github.jalam1001.lsb.inference.ModelCatalog
import io.github.jalam1001.lsb.inference.ModelDir
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.security.MessageDigest
import kotlin.concurrent.thread

/**
 * Installs the pinned model files into app-private storage, either by a
 * one-time download (the only network use of the app) or by copying them
 * from a folder on the device, and verifies every file's SHA-256.
 */
class ModelManager(dir: File) : ModelDir(dir) {
    data class InstallState(
        val running: Boolean = false,
        val source: String? = null,
        val currentFile: String? = null,
        val bytesDone: Long = 0,
        val bytesTotal: Long = ModelCatalog.totalBytes,
        val error: String? = null,
        val finishedAtMillis: Long? = null,
    )

    @Volatile var state = InstallState(); private set
    @Volatile private var cancel = false

    private fun installedOk(f: ModelCatalog.ModelFile): Boolean {
        val file = File(dir, f.path)
        return file.isFile && file.length() == f.bytes
    }

    fun missingFiles() = ModelCatalog.files.filterNot { installedOk(it) }

    @Synchronized fun startDownload(): Boolean = start("download") { f, dest -> download(f, dest) }

    /** Copies model files from [folder], which holds minilm/ and clip/ laid out as in the catalog. */
    @Synchronized fun startImport(folder: File): Boolean = start("import:${folder.absolutePath}") { f, dest ->
        val src = File(folder, f.path)
        if (!src.isFile) throw IllegalStateException("${f.path} not found in ${folder.absolutePath}")
        copy(src.inputStream(), dest, f)
    }

    fun cancelInstall() { cancel = true }

    private fun start(source: String, fetch: (ModelCatalog.ModelFile, File) -> Unit): Boolean {
        if (state.running) return false
        cancel = false
        state = InstallState(running = true, source = source)
        thread(name = "lsb-models", isDaemon = true) {
            try {
                var done = 0L
                for (f in ModelCatalog.files) {
                    if (cancel) throw InterruptedException("cancelled")
                    state = state.copy(currentFile = f.path, bytesDone = done)
                    val dest = File(dir, f.path)
                    if (!installedOk(f)) {
                        dest.parentFile?.mkdirs()
                        val tmp = File(dest.path + ".part")
                        fetch(f, tmp)
                        val digest = sha256(tmp)
                        if (digest != f.sha256) { tmp.delete(); throw IllegalStateException("checksum mismatch for ${f.path}") }
                        if (!tmp.renameTo(dest)) throw IllegalStateException("could not save ${f.path}")
                    }
                    done += f.bytes
                    state = state.copy(bytesDone = done)
                }
                unload()
                state = state.copy(running = false, currentFile = null, finishedAtMillis = System.currentTimeMillis())
            } catch (e: Throwable) {
                state = state.copy(running = false, error = e.message ?: e.toString(), finishedAtMillis = System.currentTimeMillis())
            }
        }
        return true
    }

    private fun download(f: ModelCatalog.ModelFile, tmp: File) {
        var url = URL(f.url)
        var conn: HttpURLConnection
        var redirects = 0
        while (true) {
            conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000; conn.readTimeout = 60_000
            conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "LocalSecondBrain/0.1")
            val code = conn.responseCode
            if (code in 300..399 && redirects < 8) {
                val loc = conn.getHeaderField("Location") ?: throw IllegalStateException("redirect without location")
                val next = URL(url, loc)
                if (next.protocol != "https") throw IllegalStateException("refusing non-HTTPS redirect")
                url = next; redirects++; conn.disconnect(); continue
            }
            if (code != 200) throw IllegalStateException("HTTP $code for ${f.path}")
            break
        }
        conn.inputStream.use { copy(it, tmp, f) }
        conn.disconnect()
    }

    private fun copy(input: java.io.InputStream, tmp: File, f: ModelCatalog.ModelFile) {
        val base = state.bytesDone
        input.use { ins ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(256 * 1024); var n: Int; var written = 0L
                while (ins.read(buf).also { n = it } >= 0) {
                    if (cancel) throw InterruptedException("cancelled")
                    out.write(buf, 0, n); written += n
                    if (written > f.bytes) throw IllegalStateException("${f.path} is larger than expected")
                    state = state.copy(bytesDone = base + written)
                }
            }
        }
    }

    private fun sha256(file: File): String {
        val md = MessageDigest.getInstance("SHA-256")
        file.inputStream().use { s -> val buf = ByteArray(1 shl 20); var n: Int; while (s.read(buf).also { n = it } >= 0) md.update(buf, 0, n) }
        return md.digest().joinToString("") { "%02x".format(it) }
    }

    override fun describe(): Map<String, Any?> = super.describe() + mapOf(
        "install" to state.let { s ->
            mapOf("running" to s.running, "source" to s.source, "current_file" to s.currentFile, "bytes_done" to s.bytesDone,
                "bytes_total" to s.bytesTotal, "error" to s.error, "finished_at_ms" to s.finishedAtMillis)
        },
        "total_bytes" to ModelCatalog.totalBytes,
    )
}
