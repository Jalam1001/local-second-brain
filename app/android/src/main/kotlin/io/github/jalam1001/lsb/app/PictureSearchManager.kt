package io.github.jalam1001.lsb.app

import android.content.Context
import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.indexing.PictureIndexer
import io.github.jalam1001.lsb.inference.ModelCache
import io.github.jalam1001.lsb.inference.ModelCatalog
import io.github.jalam1001.lsb.inference.PictureModels
import io.github.jalam1001.lsb.model.Spaces
import io.github.jalam1001.lsb.retrieval.PictureModel
import io.github.jalam1001.lsb.retrieval.VectorSearch
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * The two search choices of v0.4.0 on the Models page (the tester's drawings of Dec 26, his words: "It's not a
 * replacement, it's an option"):
 *  - Picture search: CLIP ViT-B/32, built in and the default, or WeMM-Embedding-Omni 0.9B. The first pick of WeMM
 *    downloads it (1.57 GB with its sound part, once) and indexes the pictures, then videos and sound files, again with it in
 *    the background (the first 60 s of sound, 16 frames a video); search keeps using CLIP
 *    until that is done. Both picture indexes are kept, so switching back and forth is instant.
 *  - Search storage: Standard (built in, vectors searched in memory) or sqlite-vector for large collections.
 */
class PictureSearchManager(private val context: Context, private val cache: ModelCache, private val store: IndexStore,
                           private val indexingRunning: () -> Boolean) {
    data class InstallState(val running: Boolean = false, val currentFile: String? = null, val bytesDone: Long = 0,
                            val bytesTotal: Long = PictureModels.wemmBytes, val error: String? = null, val finishedAtMillis: Long? = null)

    private val prefs = context.getSharedPreferences("picture_search", Context.MODE_PRIVATE)
    @Volatile var install = InstallState(); private set
    @Volatile private var cancel = false
    @Volatile private var model: EmbedModel? = null
    @Volatile var lastLoadError: String? = null; private set
    // With WeMM's sound part on the phone, videos and sound files follow the pictures (the drawing of Dec 26).
    val pass = PictureIndexer(store, Spaces.VISUAL_WEMM, { encoder() }, { AndroidImagePlatform.decode(it, 448) }, media = { filesReady() })
    val storage = SqliteVectorStorage(context, store)
    @Volatile private var passThread: Thread? = null

    // ---- choices ----

    /** The picture model the person picked ("clip" or "wemm"). WeMM answers searches only once its index is done. */
    var picked: String
        get() = prefs.getString("picked", PictureModels.CLIP) ?: PictureModels.CLIP
        private set(v) { prefs.edit().putString("picked", v).apply() }

    /** Whether WeMM's first full pass finished, so search can use it. */
    var wemmIndexed: Boolean
        get() = prefs.getBoolean("wemm_indexed", false)
        private set(v) { prefs.edit().putBoolean("wemm_indexed", v).apply() }

    /** The person pressed Stop on the indexing row; it continues only when they press Continue or pick WeMM again. */
    var stopped: Boolean
        get() = prefs.getBoolean("wemm_stopped", false)
        private set(v) { prefs.edit().putBoolean("wemm_stopped", v).apply() }

    /** "standard" or "sqlite-vector". */
    var storageChoice: String
        get() = prefs.getString("storage", STANDARD) ?: STANDARD
        private set(v) { prefs.edit().putString("storage", v).apply() }

    /** The picture model searches use now. */
    fun active(): String = if (picked == PictureModels.WEMM && wemmIndexed && filesReady() && pass.ready()) PictureModels.WEMM else PictureModels.CLIP

    /** Picks a picture model. WeMM without its files starts the download; its pass starts when the files are there. */
    fun pick(id: String): Boolean {
        require(id == PictureModels.CLIP || id == PictureModels.WEMM) { "unknown picture model $id" }
        picked = id
        if (id == PictureModels.CLIP) { pass.cancel(); return true }
        stopped = false
        if (!filesReady()) return startDownload()
        tick()
        return true
    }

    fun pickStorage(choice: String) {
        require(choice == STANDARD || choice == SQLITE_VECTOR) { "unknown storage $choice" }
        storageChoice = choice
        if (choice == SQLITE_VECTOR) storage.requestSync() else storage.clear()
    }

    /** For the Retriever: WeMM when it is active, else null (CLIP). */
    fun retrievalModel(): PictureModel? {
        if (active() != PictureModels.WEMM) return null
        val m = encoder() ?: return null
        return PictureModel(PictureModels.WEMM, Spaces.VISUAL_WEMM, PictureModels.WEMM_DIM, PictureModels.wemmBounds) { t ->
            m.embedText(t) ?: throw IllegalStateException("WeMM could not read the request")
        }
    }

    fun vectorSearch(): VectorSearch? = if (storageChoice == SQLITE_VECTOR) storage else null

    // ---- the pass ----

    /** Starts WeMM's indexing pass when it is picked, its files are there, nothing else indexes and pictures are missing. Called every second. */
    fun tick() {
        if (picked != PictureModels.WEMM || stopped || !filesReady() || install.running) return
        if (passThread?.isAlive == true || indexingRunning()) return
        val last = pass.progress
        // After a finished pass, look again only when the index changed (new pictures).
        if (last.finishedAtMillis != null && !last.cancelled && last.error == null && store.version() == versionAfterPass) return
        passThread = thread(name = "lsb-wemm-pass", isDaemon = true) {
            pass.run()
            val p = pass.progress
            if (!p.cancelled && p.error == null) { wemmIndexed = true; versionAfterPass = store.version() }
            if (p.error != null) lastLoadError = p.error
        }
    }
    @Volatile private var versionAfterPass = -1L

    fun stopPass() { stopped = true; pass.cancel() }
    fun continuePass() { stopped = false; tick() }

    // ---- files ----

    private fun pin(f: ModelCatalog.ModelFile) = ModelCache.Pinned(f.path, f.bytes, f.sha256)
    fun fileOf(f: ModelCatalog.ModelFile): File? = cache.locate(pin(f))
    fun filesReady() = PictureModels.wemmFiles.all { fileOf(it) != null }
    fun filesOnPhoneBytes() = PictureModels.wemmFiles.sumOf { f -> fileOf(f)?.length() ?: 0L }

    @Synchronized fun encoder(): EmbedModel? {
        model?.let { return it }
        if (!filesReady()) return null
        return try {
            EmbedModel.load(fileOf(PictureModels.wemmFiles[0])!!, fileOf(PictureModels.wemmFiles[1])!!, fileOf(PictureModels.wemmFiles[2])).also { model = it; lastLoadError = null }
        } catch (e: Throwable) { lastLoadError = e.message ?: e.toString(); null }
    }

    /** Gives WeMM's memory back; it loads again when it is needed. */
    @Synchronized fun unload() { if (passThread?.isAlive == true) return; model?.close(); model = null }

    @Synchronized fun startDownload(): Boolean {
        if (install.running) return false
        cancel = false
        install = InstallState(running = true)
        thread(name = "lsb-wemm-download", isDaemon = true) {
            try {
                var done = 0L
                for (f in PictureModels.wemmFiles) {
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
                if (cancel && picked == PictureModels.WEMM && !filesReady()) picked = PictureModels.CLIP
            }
        }
        return true
    }

    fun cancelDownload() { cancel = true }

    /** Resumes an interrupted download (HTTP Range), so a dropped connection does not start 1.35 GB again. */
    private fun download(f: ModelCatalog.ModelFile, tmp: File, base: Long) {
        var url = URL(f.url); var redirects = 0
        val have = if (tmp.isFile && tmp.length() < f.bytes) tmp.length() else { tmp.delete(); 0L }
        var conn: HttpURLConnection
        while (true) {
            conn = url.openConnection() as HttpURLConnection
            conn.connectTimeout = 30_000; conn.readTimeout = 60_000; conn.instanceFollowRedirects = false
            conn.setRequestProperty("User-Agent", "LocalSecondBrain/0.4")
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

    /** Deletes WeMM's files and its picture index; picture search goes back to CLIP, whose index was never touched. */
    @Synchronized fun remove(): Boolean {
        cancel = true; pass.cancel()
        passThread?.join(30_000)
        model?.close(); model = null
        var removed = false
        for (f in PictureModels.wemmFiles) if (cache.remove(pin(f))) removed = true
        pass.clear()
        wemmIndexed = false; stopped = false; picked = PictureModels.CLIP; versionAfterPass = -1L
        return removed
    }

    fun describe(): Map<String, Any?> {
        val p = pass.progress
        return mapOf(
            "picked" to picked, "active" to active(), "wemm_files_ready" to filesReady(), "wemm_indexed" to wemmIndexed, "stopped" to stopped,
            "wemm_bytes" to PictureModels.wemmBytes, "wemm_on_phone_bytes" to filesOnPhoneBytes(), "kept_in" to cache.targetDir().absolutePath,
            "load_error" to lastLoadError,
            "download" to mapOf("running" to install.running, "file" to install.currentFile, "bytes_done" to install.bytesDone,
                "bytes_total" to install.bytesTotal, "error" to install.error, "finished_at_ms" to install.finishedAtMillis),
            "pass" to mapOf("running" to p.running, "total" to p.total, "done" to p.done, "failed" to p.failed, "already_indexed" to p.alreadyIndexed,
                "ms_per_picture" to p.millisPerPicture, "ms_left" to p.millisLeft, "cancelled" to p.cancelled, "error" to p.error,
                "started_at_ms" to p.startedAtMillis, "finished_at_ms" to p.finishedAtMillis,
                "kind" to p.kind?.name?.lowercase(), "ms_per_video" to p.millisPerVideo, "ms_per_audio" to p.millisPerAudio,
                "totals" to p.totals.mapKeys { it.key.name.lowercase() }, "indexed" to p.indexed.mapKeys { it.key.name.lowercase() },
                "failed_by" to p.failedBy.mapKeys { it.key.name.lowercase() }),
            "limits" to mapOf("sound_seconds" to PictureModels.WEMM_SOUND_SECONDS, "video_frames" to PictureModels.WEMM_VIDEO_FRAMES),
            "storage" to storageChoice, "sqlite_vector" to storage.describe(),
        )
    }

    companion object {
        const val STANDARD = "standard"
        const val SQLITE_VECTOR = "sqlite-vector"
    }
}
