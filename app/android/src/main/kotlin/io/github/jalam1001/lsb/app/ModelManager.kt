package io.github.jalam1001.lsb.app

import io.github.jalam1001.lsb.inference.ModelCache
import io.github.jalam1001.lsb.inference.ModelCatalog
import io.github.jalam1001.lsb.inference.ModelDir
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Installs the pinned model files, either by a one-time download (the only network
 * use of the app) or by copying them from a folder on the device, and verifies every
 * file's SHA-256. With All files access the files are kept in shared storage
 * (LocalSecondBrain/models/search) so they survive an uninstall; see [ModelCache].
 */
class ModelManager(internal: File, private val cache: ModelCache) : ModelDir(internal) {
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

    private fun pin(f: ModelCatalog.ModelFile) = ModelCache.Pinned(f.path, f.bytes, f.sha256)

    override fun baseFor(model: String): File? {
        val files = ModelCatalog.files.filter { it.model == model }
        val bases = files.map { f -> cache.locate(pin(f))?.let { File(it.path.removeSuffix(f.path)) } ?: return null }
        return bases.distinct().singleOrNull()
    }

    private fun installedOk(f: ModelCatalog.ModelFile) = cache.locate(pin(f)) != null

    fun missingFiles() = ModelCatalog.files.filterNot { installedOk(it) }

    /** Files found in shared storage that still need their check, or app-private files to move there. */
    fun adoptPending() = ModelCatalog.files.any { cache.unchecked(pin(it)) != null || cache.toMove(pin(it)) != null }

    /**
     * Takes up model files kept in shared storage from an earlier install (checking them
     * once) and moves app-private ones there. Downloads nothing.
     */
    @Synchronized fun adopt(): Boolean {
        if (state.running || !adoptPending()) return false
        return start("found on phone", onlyFound = true) { f, _ -> throw IllegalStateException("${f.path} on the phone is damaged; download the models again") }
    }

    @Synchronized fun startDownload(): Boolean = start("download") { f, dest -> download(f, dest) }

    /** Copies model files from [folder], which holds minilm/ and clip/ laid out as in the catalog. */
    @Synchronized fun startImport(folder: File): Boolean = start("import:${folder.absolutePath}") { f, dest ->
        val src = File(folder, f.path)
        if (!src.isFile) throw IllegalStateException("${f.path} not found in ${folder.absolutePath}")
        copy(src.inputStream(), dest, f)
    }

    fun cancelInstall() { cancel = true }

    /**
     * Installs every catalog file that is not usable yet. With [onlyFound] (taking up files after an
     * update or reinstall) a file that is not on the phone at all is left for a later download:
     * an update from 0.1.0, which had no picture-text models, must not report them as damaged.
     */
    private fun start(source: String, onlyFound: Boolean = false, fetch: (ModelCatalog.ModelFile, File) -> Unit): Boolean {
        if (state.running) return false
        cancel = false
        state = InstallState(running = true, source = source)
        thread(name = "lsb-models", isDaemon = true) {
            try {
                var done = 0L
                for (f in ModelCatalog.files) {
                    if (cancel) throw InterruptedException("cancelled")
                    state = state.copy(currentFile = f.path, bytesDone = done)
                    val p = pin(f)
                    val damaged = cache.unchecked(p)?.let { found -> !cache.check(found, p, { state = state.copy(bytesDone = done + it) }, { cancel }) } ?: false
                    if (cache.toMove(p) != null) cache.move(p, { state = state.copy(bytesDone = done + it) }, { cancel })
                    if (!installedOk(f) && onlyFound && !damaged) { done += f.bytes; continue }
                    if (!installedOk(f)) {
                        val dest = cache.target(p)
                        dest.parentFile?.mkdirs()
                        val tmp = File(dest.path + ".part")
                        state = state.copy(bytesDone = done)
                        fetch(f, tmp)
                        val digest = ModelCache.sha256(tmp)
                        if (digest != f.sha256) { tmp.delete(); throw IllegalStateException("checksum mismatch for ${f.path}") }
                        dest.delete()
                        if (!tmp.renameTo(dest)) throw IllegalStateException("could not save ${f.path}")
                        cache.markChecked(dest, p)
                    }
                    done += f.bytes
                    state = state.copy(bytesDone = done)
                }
                unload()
                state = state.copy(running = false, currentFile = null, finishedAtMillis = System.currentTimeMillis())
            } catch (e: Throwable) {
                unload()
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


    override fun describe(): Map<String, Any?> = super.describe() + mapOf(
        "install" to state.let { s ->
            mapOf("running" to s.running, "source" to s.source, "current_file" to s.currentFile, "bytes_done" to s.bytesDone,
                "bytes_total" to s.bytesTotal, "error" to s.error, "finished_at_ms" to s.finishedAtMillis)
        },
        "total_bytes" to ModelCatalog.totalBytes,
        "kept_in" to cache.targetDir().absolutePath,
    )
}
