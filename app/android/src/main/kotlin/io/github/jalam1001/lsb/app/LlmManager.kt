package io.github.jalam1001.lsb.app

import android.content.Context
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.inference.Description
import io.github.jalam1001.lsb.inference.ImagePreprocess
import io.github.jalam1001.lsb.inference.ModelCache
import io.github.jalam1001.lsb.inference.PictureDescriber
import io.github.jalam1001.lsb.rag.LanguageModel
import io.github.jalam1001.lsb.rag.LlmCatalog
import java.io.File
import java.io.RandomAccessFile
import java.net.HttpURLConnection
import java.net.URL
import kotlin.concurrent.thread

/**
 * Installs, selects and loads the optional local language model that writes
 * answers and, when it has an image part, describes pictures while indexing.
 * Retrieval works without it. Each model file is downloaded once over HTTPS
 * (resuming an interrupted download) or copied from a folder, checked against
 * its pinned SHA-256. With All files access the files are kept in shared storage
 * (LocalSecondBrain/models/answer) so an uninstall does not delete them; see [ModelCache].
 */
class LlmManager(private val context: Context, private val cache: ModelCache) {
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

    /**
     * Context size of the answer model (v0.4.1, the tester's drawing of Dec 26): how many tokens it reads at once.
     * The translator keeps the default. Changing it loads the model again at the new size on its next use.
     */
    var contextTokens: Int
        get() = io.github.jalam1001.lsb.advice.ContextSize.clamp(prefs.getInt("context_tokens", io.github.jalam1001.lsb.advice.ContextSize.DEFAULT))
        set(v) { val n = io.github.jalam1001.lsb.advice.ContextSize.clamp(v); if (n != contextTokens) { prefs.edit().putInt("context_tokens", n).apply(); unload() } }

    /** For the verification run only: free memory to assume instead of the phone's, kept in memory (never saved). */
    @Volatile var testFreeBytes: Long? = null

    /** Memory free right now for a model, as Android reports it. */
    fun freeBytes(): Long = testFreeBytes ?: runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.availMem
    }.getOrDefault(0L)

    /** Memory the loaded model gives back when it is loaded again at another size. */
    fun heldBytes(): Long = loaded?.let { l -> LlmCatalog.byId(l.id)?.let { io.github.jalam1001.lsb.advice.ContextSize.memoryNeed(it, l.contextTokens) } } ?: 0L

        val deviceRamBytes: Long = runCatching {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as android.app.ActivityManager
        android.app.ActivityManager.MemoryInfo().also { am.getMemoryInfo(it) }.totalMem
    }.getOrDefault(0L)
    val recommended: LlmCatalog.LlmModel get() = LlmCatalog.recommendedFor(deviceRamBytes)

    var selectedId: String
        get() = prefs.getString("selected", null)?.takeIf { LlmCatalog.byId(it) != null } ?: (installed().firstOrNull { !it.translationOnly }?.id ?: recommended.id)
        set(v) { require(LlmCatalog.byId(v) != null); prefs.edit().putString("selected", v).apply(); unload() }

    // ---- models added from Hugging Face (v0.3.0) ----

    /** The saved list of models added from Hugging Face, kept beside the model files so a reinstall finds it. */
    private fun addedList(): File = File(cache.targetDir(), "hugging-face-models.json")

    @Synchronized fun loadAdded() {
        val f = listOf(addedList(), File(context.filesDir, "hugging-face-models.json")).firstOrNull { it.isFile }
        LlmCatalog.added = f?.let { io.github.jalam1001.lsb.hf.HuggingFace.loadList(it.readText()) } ?: emptyList()
    }

    @Synchronized private fun saveAdded(list: List<LlmCatalog.LlmModel>) {
        LlmCatalog.added = list
        val text = io.github.jalam1001.lsb.hf.HuggingFace.saveList(list)
        for (f in listOf(addedList(), File(context.filesDir, "hugging-face-models.json"))) runCatching { f.parentFile?.mkdirs(); f.writeText(text) }
    }

    /** Adds [m] (from a Hugging Face search) to the library and starts its download. */
    @Synchronized fun addFromHuggingFace(m: LlmCatalog.LlmModel): Boolean {
        require(m.fromHuggingFace)
        if (state.running) return false
        // A Hugging Face file that is a built-in model's own file is that built-in model (same SHA-256): the built-in one is
        // downloaded, with its own picture part, and shows as such everywhere. Before v0.3.3 such a file was downloaded under
        // its Hugging Face name and listed under no model, so it never showed as on the phone and every later tap "finished"
        // at once (the tester's S26, LFM3-VL 2B Q4_K_M, Dec 24; reproduced on Android 16, run 51694323184).
        builtInFor(m)?.let { return startDownload(it) }
        if (LlmCatalog.added.none { it.id == m.id }) saveAdded(LlmCatalog.added + m)
        return startDownload(m)
    }

    /** The built-in model whose main file is [m]'s main file, if any. */
    fun builtInFor(m: LlmCatalog.LlmModel): LlmCatalog.LlmModel? = LlmCatalog.builtIn.firstOrNull { it.sha256 == m.sha256 }

    /** The built-in model whose main file has this SHA-256, if any (a Hugging Face file that is a built-in model). */
    fun builtInWithSha(sha: String?): LlmCatalog.LlmModel? = sha?.let { h -> LlmCatalog.builtIn.firstOrNull { it.sha256 == h } }

    /**
     * Model files in the models folder that no model uses: what v0.3.2 left when it downloaded a Hugging Face file that is a
     * built-in model's file (about 1.5 GB for LFM3-VL 2B Q4_K_M), and anything else left there. Shown so they can be removed.
     */
    fun leftovers(): List<File> {
        val used = LlmCatalog.models.flatMap { m -> m.files.map { it.localName } }.toSet()
        return listOfNotNull(cache.sharedDir(), File(context.filesDir, "llm"), cache.targetDir()).distinct()
            .flatMap { d -> d.listFiles()?.toList().orEmpty() }
            .filter { it.isFile && it.name.endsWith(".gguf") && it.name !in used }
            .distinctBy { it.absolutePath }
    }

    /** Deletes [leftovers] (and any part file beside them); the number of bytes freed. */
    @Synchronized fun removeLeftovers(): Long {
        if (state.running) return 0
        var freed = 0L
        for (f in leftovers()) { val n = f.length(); if (f.delete()) freed += n; File(f.path + ".part").delete() }
        return freed
    }

    /**
     * Which model translates: the one chosen, else Hy-MT2 1.8B (the default the tester chose on Dec 20),
     * which the translator offers to download when it is not on the phone yet.
     */
    var translatorId: String
        get() = prefs.getString("translator", null)?.takeIf { LlmCatalog.byId(it) != null } ?: LlmCatalog.DEFAULT_TRANSLATOR
        set(v) { require(LlmCatalog.byId(v) != null); prefs.edit().putString("translator", v).apply() }

    private fun pin(f: LlmCatalog.LlmFile) = ModelCache.Pinned(f.localName, f.bytes, f.sha256)
    fun fileOf(f: LlmCatalog.LlmFile): File = cache.locate(pin(f)) ?: cache.target(pin(f))
    fun fileOf(m: LlmCatalog.LlmModel) = fileOf(m.main)
    private fun present(f: LlmCatalog.LlmFile) = cache.locate(pin(f)) != null

    /** Model files found in shared storage that still need their one-time check, or app-private ones to move there. */
    fun adoptPending() = LlmCatalog.models.any { m -> m.files.any { cache.unchecked(pin(it)) != null || cache.toMove(pin(it)) != null } }

    /**
     * Takes up models kept in shared storage from an earlier install (checking each file
     * once) and moves app-private copies there. Downloads nothing.
     */
    @Synchronized fun adopt(): Boolean {
        if (state.running) return false
        val todo = LlmCatalog.models.filter { m -> m.files.any { cache.unchecked(pin(it)) != null || cache.toMove(pin(it)) != null } }
        if (todo.isEmpty()) return false
        cancel = false
        state = InstallState(running = true, source = "found on phone", phase = "checking", bytesTotal = todo.sumOf { it.bytes })
        val hadSelection = prefs.getString("selected", null) != null
        thread(name = "lsb-llm-adopt", isDaemon = true) {
            try {
                var base = 0L
                for (m in todo) for (f in m.files) {
                    val p = pin(f)
                    state = state.copy(model = m.id, file = f.localName)
                    cache.unchecked(p)?.let { found -> state = state.copy(phase = "checking"); cache.check(found, p, { state = state.copy(bytesDone = base + it) }, { cancel }) }
                    if (cache.toMove(p) != null) {
                        if (loaded?.id == m.id) unload()
                        state = state.copy(phase = "moving")
                        cache.move(p, { state = state.copy(bytesDone = base + it) }, { cancel })
                    }
                    base += f.bytes
                    state = state.copy(bytesDone = base)
                }
                // After a reinstall nothing is selected yet: use the largest model found that fits this device.
                if (!hadSelection) installed().firstOrNull { !it.translationOnly && (deviceRamBytes == 0L || deviceRamBytes >= it.minDeviceRamBytes) }?.let { prefs.edit().putString("selected", it.id).apply() }
                state = state.copy(running = false, phase = "done", finishedAtMillis = System.currentTimeMillis())
            } catch (e: Throwable) {
                state = state.copy(running = false, phase = "failed", error = e.message ?: e.toString(), finishedAtMillis = System.currentTimeMillis())
            }
        }
        return true
    }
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
        return loadModel(LlmCatalog.byId(selectedId) ?: return null)
    }

    /** Loads [m] (one model is kept in memory at a time); null when it is not installed or does not load. */
    @Synchronized fun loadModel(m: LlmCatalog.LlmModel): LlamaModel? {
        if (!isInstalled(m)) return null
        val want = if (m.translationOnly) io.github.jalam1001.lsb.advice.ContextSize.DEFAULT else contextTokens
        loaded?.let { if (it.id == m.id && it.contextTokens == want) return it; it.close(); loaded = null }
        return try {
            LlamaModel.load(fileOf(m), m.id, contextTokens = if (m.translationOnly) io.github.jalam1001.lsb.advice.ContextSize.DEFAULT else contextTokens,
                noThink = m.noThink).also { loaded = it; lastLoadError = null }
        } catch (e: Throwable) {
            lastLoadError = e.message ?: e.toString(); null
        }
    }

    /**
     * The model for chat: the selected answer model, with its image part loaded when [picture] is true.
     * Returns the model and, when a picture was asked for but the model cannot read pictures, why.
     */
    @Synchronized fun chatModel(picture: Boolean): Pair<LlamaModel?, String?> {
        val m = LlmCatalog.byId(selectedId) ?: return null to "No answer model is chosen."
        if (!isInstalled(m)) return null to "${m.displayName} is not installed yet. Download it in Setup."
        val lm = loadModel(m) ?: return null to ("The model did not load: " + (lastLoadError ?: "unknown error"))
        if (!picture) return lm to null
        if (m.projector == null) return lm to "${m.displayName} cannot read pictures. Choose a model with picture reading in Setup."
        if (lm.vision) return lm to null
        val ok = runCatching { lm.loadVision(fileOf(m.projector!!), maxImageTokens) }.getOrElse { lastVisionError = it.toString(); false }
        return if (ok) lm to null else lm to "The picture part did not load: " + (lastVisionError ?: m.projector!!.localName)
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
        for (f in m.files) if (cache.remove(pin(f))) removed = true
        // A model added from Hugging Face leaves the library with its files.
        if (m.fromHuggingFace) { saveAdded(LlmCatalog.added.filter { it.id != m.id }); removed = true }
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
                var base = 0L
                for (f in m.files) {
                    val p = pin(f)
                    cache.unchecked(p)?.let { found -> state = state.copy(phase = "checking", file = f.localName); cache.check(found, p, { state = state.copy(bytesDone = base + it) }, { cancel }) }
                    if (!present(f)) {
                        val dest = cache.target(p)
                        dest.parentFile?.mkdirs()
                        val tmp = File(dest.path + ".part")
                        state = state.copy(file = f.localName)
                        fetch(f, tmp, base)
                        state = state.copy(phase = "checking")
                        val digest = ModelCache.sha256(tmp)
                        if (digest != f.sha256) { tmp.delete(); throw IllegalStateException("checksum mismatch for ${f.file}") }
                        dest.delete()
                        if (!tmp.renameTo(dest)) throw IllegalStateException("could not save ${f.localName}")
                        cache.markChecked(dest, p)
                    }
                    base += f.bytes
                    state = state.copy(bytesDone = base)
                }
                // The person picks the model in use (v0.3.3, the tester, Dec 25: "No, I'll pick myself", replacing his v0.1.1 ask that
                // a new download be used at once). A download changes it only when no answer model was in use, so the first one works.
                // A translation model becomes the translator, as before.
                if (m.translationOnly) prefs.edit().putString("translator", m.id).apply()
                else {
                    val cur = prefs.getString("selected", null)?.let { LlmCatalog.byId(it) }
                    if (cur == null || cur.translationOnly || !isInstalled(cur)) { prefs.edit().putString("selected", m.id).apply(); unload() }
                }
                state = state.copy(running = false, phase = "done", bytesDone = m.bytes, finishedAtMillis = System.currentTimeMillis())
            } catch (e: Throwable) {
                if (cancel) {
                    // Stop (v0.3.3, the tester: "There should be a button to interrupt"): the part already downloaded is deleted,
                    // and a model added from Hugging Face that never finished leaves the library again.
                    for (f in m.files) runCatching { File(cache.target(pin(f)).path + ".part").delete() }
                    if (m.fromHuggingFace && !isInstalled(m)) saveAdded(LlmCatalog.added.filter { it.id != m.id })
                    state = state.copy(running = false, phase = "stopped", error = null, finishedAtMillis = System.currentTimeMillis())
                } else state = state.copy(running = false, phase = "failed", error = e.message ?: e.toString(), finishedAtMillis = System.currentTimeMillis())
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
        "context_tokens" to contextTokens,
        "context_choices" to io.github.jalam1001.lsb.advice.ContextSize.CHOICES,
        "context_memory" to LlmCatalog.byId(selectedId)?.takeIf { !it.translationOnly }?.let { m ->
            io.github.jalam1001.lsb.advice.ContextSize.CHOICES.associate { n -> n.toString() to mapOf("bytes" to io.github.jalam1001.lsb.advice.ContextSize.memoryNeed(m, n),
                "fit" to io.github.jalam1001.lsb.advice.ContextSize.fit(m, n, deviceRamBytes).name.lowercase()) } },
        "free_bytes" to freeBytes(),
        "device_ram_bytes" to deviceRamBytes,
        "recommended" to recommended.id,
        "runtime" to "llama.cpp b13468 (CPU)",
        "translator" to translatorId,
        "kept_in" to cache.targetDir().absolutePath,
        "leftovers" to leftovers().map { mapOf("file" to it.name, "bytes" to it.length(), "location" to it.absolutePath) },
        "models" to LlmCatalog.models.map { m ->
            mapOf("id" to m.id, "name" to m.displayName, "file" to m.file, "bytes" to m.bytes, "sha256" to m.sha256,
                "license" to m.license, "source" to m.url, "installed" to isInstalled(m), "note" to m.note, "vision" to m.vision, "family" to m.family, "no_think" to m.noThink,
                "params_b" to m.paramsBillions, "from_hugging_face" to m.fromHuggingFace,
                "files" to m.files.map { f -> mapOf("file" to f.localName, "bytes" to f.bytes, "sha256" to f.sha256, "source" to f.url, "present" to present(f), "location" to cache.locate(pin(f))?.absolutePath) })
        },
        "install" to state.let { s ->
            mapOf("running" to s.running, "model" to s.model, "source" to s.source, "file" to s.file, "phase" to s.phase, "bytes_done" to s.bytesDone,
                "bytes_total" to s.bytesTotal, "error" to s.error, "finished_at_ms" to s.finishedAtMillis)
        },
    )
}
