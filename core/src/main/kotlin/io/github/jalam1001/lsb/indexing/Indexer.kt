package io.github.jalam1001.lsb.indexing

import io.github.jalam1001.lsb.classification.Classifier
import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.database.PendingVector
import io.github.jalam1001.lsb.discovery.Differ
import io.github.jalam1001.lsb.discovery.StorageSource
import io.github.jalam1001.lsb.extraction.Extractor
import io.github.jalam1001.lsb.extraction.FileAccess
import io.github.jalam1001.lsb.extraction.Limits
import io.github.jalam1001.lsb.extraction.UnsupportedFormatException
import io.github.jalam1001.lsb.inference.TextEncoder
import io.github.jalam1001.lsb.inference.VisualEncoder
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.DiscoveredFile
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.model.SourceType
import io.github.jalam1001.lsb.model.Spaces
import java.util.concurrent.atomic.AtomicBoolean

/** Live progress of an indexing run (PRD section 15). */
data class IndexProgress(
    val running: Boolean = false,
    val phase: String = "idle",
    val scanned: Int = 0,
    val added: Int = 0,
    val modified: Int = 0,
    val unchanged: Int = 0,
    val removed: Int = 0,
    val toProcess: Int = 0,
    val processed: Int = 0,
    val indexed: Int = 0,
    val failed: Int = 0,
    val unsupported: Int = 0,
    val current: String? = null,
    val startedAtMillis: Long? = null,
    val finishedAtMillis: Long? = null,
    val cancelled: Boolean = false,
    val error: String? = null,
    val recentErrors: List<String> = emptyList(),
    /** Pictures waiting for a description, and how many got one in this run (the describing pass runs after indexing). */
    val toDescribe: Int = 0,
    val described: Int = 0,
    val describeFailed: Int = 0,
    val lastDescribeMillis: Long? = null,
    /** Time spent describing in this run (the rest of the run is reading and indexing files). */
    val describeMillisTotal: Long = 0,
) {
    val elapsedMillis: Long? get() = startedAtMillis?.let { (finishedAtMillis ?: System.currentTimeMillis()) - it }
}

/**
 * Semantic indexing engine (PRD section 11, item 6). Scans sources, works out
 * what changed, and processes pending files one at a time. A file's results
 * are written in one transaction, so an interrupted run leaves unfinished
 * files PENDING and the next run picks them up (recovery). Originals are
 * only ever opened for reading.
 */
class Indexer(
    private val store: IndexStore,
    private val extractors: List<Extractor>,
    private val textEncoder: () -> TextEncoder?,
    private val visualEncoder: () -> VisualEncoder?,
    private val access: FileAccess,
    var limits: Limits = Limits(),
    /** The picture describer when it is installed and allowed to run now; null skips the describing pass. */
    private val describer: () -> io.github.jalam1001.lsb.inference.PictureDescriber? = { null },
    /** Decodes a picture for the describer (downsampled; the describer limits its own resolution). */
    private val decodePicture: (String) -> io.github.jalam1001.lsb.extraction.Rgb? = { null },
    /** Indexed files to read again although they did not change, e.g. pictures and PDFs indexed before the text reader was installed. */
    private val needsRedo: (io.github.jalam1001.lsb.model.FileRecord) -> Boolean = { false },
) {
    companion object {
        const val DESCRIPTION = "description"
        const val FINGERPRINT = "fingerprint"
    }
    private val cancel = AtomicBoolean(false)
    @Volatile var progress = IndexProgress(); private set
    private val listeners = ArrayList<(IndexProgress) -> Unit>()

    fun addListener(l: (IndexProgress) -> Unit) = synchronized(listeners) { listeners += l }
    private fun update(p: IndexProgress) { progress = p; synchronized(listeners) { listeners.toList() }.forEach { it(p) } }

    fun cancel() = cancel.set(true)

    /** Shows a run as started before its worker thread picks it up, so a caller polling progress never reads the previous run's end state. */
    fun markQueued() {
        cancel.set(false)
        update(IndexProgress(running = true, phase = "starting", startedAtMillis = System.currentTimeMillis()))
    }

    /** Runs a full incremental pass over [sources]. Blocking; call from a worker thread. A cancel requested after [markQueued] still applies. */
    fun run(sources: List<StorageSource>, queued: Boolean = false) {
        if (!queued) cancel.set(false)
        val started = System.currentTimeMillis()
        var p = IndexProgress(running = true, phase = "scanning", startedAtMillis = started)
        update(p)
        try {
            val scanned = ArrayList<DiscoveredFile>()
            for (s in sources) s.walk({ cancel.get() }) { f ->
                scanned += f
                if (scanned.size % 50 == 0) update(p.copy(scanned = scanned.size, current = f.name))
            }
            if (cancel.get()) { finish(p.copy(scanned = scanned.size, cancelled = true)); return }
            val owned: (String) -> Boolean = { loc -> sources.any { it.owns(loc) } }
            val diff = Differ.diff(scanned, store.knownStates(), owned)
            store.removeLocations(diff.removed)
            for (f in diff.added + diff.modified) {
                val head = runCatching { access.readBytes(f.location, 16) }.getOrNull()
                val c = Classifier.classify(f.name, head)
                store.upsertPending(f, c.category, c.format)
            }
            val redo = (store.files(Category.IMAGE, IndexStatus.INDEXED, limit = 1_000_000) + store.files(Category.DOCUMENT, IndexStatus.INDEXED, limit = 1_000_000))
                .filter { owned(it.location) && needsRedo(it) }
            if (redo.isNotEmpty()) store.requeue(redo.map { it.id })
            val pending = store.pending(owned)
            p = p.copy(phase = "processing", scanned = scanned.size, added = diff.added.size, modified = diff.modified.size,
                unchanged = diff.unchanged.size, removed = diff.removed.size, toProcess = pending.size)
            update(p)
            val errors = ArrayList<String>()
            for (file in pending) {
                if (cancel.get()) { p = p.copy(cancelled = true); break }
                update(p.copy(current = file.name))
                val (status, err) = processOne(file.id)
                when (status) {
                    IndexStatus.INDEXED -> p = p.copy(indexed = p.indexed + 1)
                    IndexStatus.FAILED -> { p = p.copy(failed = p.failed + 1); errors += "${file.name}: $err" }
                    IndexStatus.UNSUPPORTED -> p = p.copy(unsupported = p.unsupported + 1)
                    else -> {}
                }
                p = p.copy(processed = p.processed + 1, recentErrors = errors.takeLast(20))
                update(p)
            }
            if (!p.cancelled) p = describePass(p)
            finish(p)
        } catch (t: Throwable) {
            finish(p.copy(error = t.toString()))
        } finally {
            runCatching { visualEncoder()?.releaseImageModel() }
        }
    }

    /**
     * Describes one picture now (for a result the person is looking at) and stores the description like the
     * describing pass does. Returns the description, the one already stored, or null when no picture model is ready.
     */
    fun describeFile(fileId: Long): String? {
        val f = store.file(fileId) ?: return null
        if (f.category != Category.IMAGE || f.status != IndexStatus.INDEXED) return null
        store.chunksOf(fileId).firstOrNull { it.locator == DESCRIPTION && it.text.isNotBlank() }?.let { return it.text }
        val d = runCatching { describer() }.getOrNull() ?: return null
        val desc = try { decodePicture(f.location)?.let { d.describe(it) } } catch (e: OutOfMemoryError) { null } catch (e: Exception) { null } ?: return null
        val clean = io.github.jalam1001.lsb.inference.PictureDescriber.clean(desc.text)
        if (clean.length < 3) return null
        synchronized(this) {
            store.chunksOf(fileId).firstOrNull { it.locator == DESCRIPTION && it.text.isNotBlank() }?.let { return it.text }
            val ordinal = (store.chunksOf(fileId).maxOfOrNull { it.ordinal } ?: -1) + 1
            val chunk = Chunk(ordinal = ordinal, sourceType = SourceType.GENERATED, locator = DESCRIPTION, text = clean)
            val vecs = textEncoder()?.encode(listOf(io.github.jalam1001.lsb.inference.PictureDescriber.forSearch(clean)))
                ?.let { listOf(PendingVector(ordinal, Spaces.TEXT, it[0])) } ?: emptyList()
            store.appendChunks(fileId, listOf(chunk), vecs)
        }
        return clean
    }

    /** Pictures that are indexed but have no description yet, newest file names first. */
    fun undescribed(): List<io.github.jalam1001.lsb.model.FileRecord> =
        store.files(Category.IMAGE, IndexStatus.INDEXED, limit = 100000).filter { f -> store.chunksOf(f.id).none { it.locator == DESCRIPTION } }

    /**
     * Describes pictures that have no description yet, one at a time, and adds each description
     * as a passage of the picture (searchable by words, shown with results, read by the answer model).
     * Audio and video are not described. Stops on cancel; the next run continues with the rest.
     */
    private fun describePass(start: IndexProgress): IndexProgress {
        val d = runCatching { describer() }.getOrNull() ?: return start
        val todo = undescribed()
        var p = start.copy(phase = "describing", toDescribe = todo.size)
        update(p)
        val text = textEncoder()
        for (f in todo) {
            if (cancel.get()) { p = p.copy(cancelled = true); break }
            if (store.chunksOf(f.id).any { it.locator == DESCRIPTION }) { p = p.copy(described = p.described + 1); continue }
            update(p.copy(current = f.name))
            val desc = try {
                decodePicture(f.location)?.let { d.describe(it) }
            } catch (e: OutOfMemoryError) { null } catch (e: Exception) { null }
            val clean = desc?.text?.let { io.github.jalam1001.lsb.inference.PictureDescriber.clean(it) }.orEmpty()
            if (desc == null || clean.length < 3) { p = p.copy(describeFailed = p.describeFailed + 1); update(p); continue }
            val ordinal = (store.chunksOf(f.id).maxOfOrNull { it.ordinal } ?: -1) + 1
            val chunk = Chunk(ordinal = ordinal, sourceType = SourceType.GENERATED, locator = DESCRIPTION, text = clean)
            val vecs = text?.encode(listOf(io.github.jalam1001.lsb.inference.PictureDescriber.forSearch(clean)))?.let { listOf(PendingVector(ordinal, Spaces.TEXT, it[0])) } ?: emptyList()
            store.appendChunks(f.id, listOf(chunk), vecs)
            p = p.copy(described = p.described + 1, lastDescribeMillis = desc.millis, describeMillisTotal = p.describeMillisTotal + desc.millis)
            update(p)
        }
        return p
    }

    private fun finish(p: IndexProgress) = update(p.copy(running = false, phase = if (p.cancelled) "cancelled" else "done", current = null, finishedAtMillis = System.currentTimeMillis()))

    /** Extracts, embeds and stores one file. Returns its new status and any error. */
    fun processOne(fileId: Long): Pair<IndexStatus, String?> {
        val file = store.file(fileId) ?: return IndexStatus.FAILED to "file record missing"
        val extractor = extractors.firstOrNull { it.supports(file.format) }
        if (file.category == Category.OTHER || extractor == null) {
            val chunk = Chunk(ordinal = 0, sourceType = SourceType.METADATA, locator = null,
                text = "File ${file.name} (${file.format}), format not supported for content indexing.")
            store.storeResult(fileId, IndexStatus.UNSUPPORTED, "format ${file.format} is not supported", emptyMap(), listOf(chunk), emptyList())
            return IndexStatus.UNSUPPORTED to null
        }
        return try {
            val ex = extractor.extract(file, access, limits)
            val vectors = ArrayList<PendingVector>()
            val text = textEncoder()
            val textChunks = ex.chunks.filter { it.text.isNotBlank() }
            if (text != null && textChunks.isNotEmpty()) {
                val vs = text.encode(textChunks.map { it.text })
                textChunks.forEachIndexed { i, c -> vectors += PendingVector(c.ordinal, Spaces.TEXT, vs[i]) }
            }
            val chunks = ArrayList(ex.chunks)
            if (ex.visuals.isNotEmpty()) {
                val vis = visualEncoder()
                var ordinal = (chunks.maxOfOrNull { it.ordinal } ?: -1) + 1
                var decoded = 0
                for (item in ex.visuals) {
                    if (cancel.get()) break
                    val px = runCatching { item.pixels() }.getOrNull() ?: continue
                    decoded++
                    if (vis == null) continue
                    val v = vis.encodeImage(px)
                    chunks += Chunk(ordinal = ordinal, sourceType = SourceType.VISUAL, locator = item.locator, text = "")
                    vectors += PendingVector(ordinal, Spaces.VISUAL, v)
                    ordinal++
                }
                if (decoded == 0 && file.category == Category.IMAGE) throw UnsupportedFormatException("image pixels could not be decoded")
            }
            var meta = ex.metadata + (if (ex.warnings.isNotEmpty()) mapOf("warnings" to ex.warnings.joinToString("; ")) else emptyMap())
            if (file.category == Category.IMAGE) {
                // A picture whose bytes did not change (only its date, e.g. after a copy) keeps its description,
                // which is slow to write again.
                val fp = runCatching { fingerprint(file) }.getOrNull()
                if (fp != null) {
                    meta = meta + (FINGERPRINT to fp)
                    if (file.metadata[FINGERPRINT] == fp) {
                        store.chunksOf(fileId).firstOrNull { it.locator == DESCRIPTION && it.text.isNotBlank() }?.let { old ->
                            val ord = (chunks.maxOfOrNull { it.ordinal } ?: -1) + 1
                            chunks += Chunk(ordinal = ord, sourceType = SourceType.GENERATED, locator = DESCRIPTION, text = old.text)
                            text?.encode(listOf(io.github.jalam1001.lsb.inference.PictureDescriber.forSearch(old.text)))?.let { vectors += PendingVector(ord, Spaces.TEXT, it[0]) }
                        }
                    }
                }
            }
            store.storeResult(fileId, IndexStatus.INDEXED, null, meta, chunks, vectors)
            IndexStatus.INDEXED to null
        } catch (e: UnsupportedFormatException) {
            store.storeResult(fileId, IndexStatus.FAILED, e.message, emptyMap(), listOf(nameChunk(file.name, file.format)), emptyList())
            IndexStatus.FAILED to e.message
        } catch (e: Exception) {
            val msg = (e.message ?: e.javaClass.simpleName).take(300)
            store.storeResult(fileId, IndexStatus.FAILED, msg, emptyMap(), listOf(nameChunk(file.name, file.format)), emptyList())
            IndexStatus.FAILED to msg
        } catch (e: OutOfMemoryError) {
            store.storeResult(fileId, IndexStatus.FAILED, "ran out of memory", emptyMap(), listOf(nameChunk(file.name, file.format)), emptyList())
            IndexStatus.FAILED to "ran out of memory"
        }
    }

    /** SHA-256 of the size, the first 256 KB and the last 64 KB: cheap, and changes when the picture is edited. */
    private fun fingerprint(file: io.github.jalam1001.lsb.model.FileRecord): String {
        val md = java.security.MessageDigest.getInstance("SHA-256")
        md.update(file.size.toString().toByteArray())
        access.open(file.location).use { s ->
            val buf = ByteArray(1 shl 16); var total = 0L; var n: Int
            val tail = ByteArray(1 shl 16); var tailLen = 0
            while (s.read(buf).also { n = it } > 0) {
                if (total < (1 shl 18)) md.update(buf, 0, minOf(n.toLong(), (1L shl 18) - total).toInt())
                total += n
                // keep the last 64 KB seen
                if (n >= tail.size) { System.arraycopy(buf, n - tail.size, tail, 0, tail.size); tailLen = tail.size }
                else { val keep = minOf(tailLen, tail.size - n); System.arraycopy(tail, tailLen - keep, tail, 0, keep); System.arraycopy(buf, 0, tail, keep, n); tailLen = keep + n }
            }
            md.update(tail, 0, tailLen)
        }
        return md.digest().joinToString("") { "%02x".format(it) }.take(32)
    }

    private fun nameChunk(name: String, format: String) =
        Chunk(ordinal = 0, sourceType = SourceType.METADATA, locator = null, text = "File $name ($format) could not be processed.")
}
