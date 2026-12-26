package io.github.jalam1001.lsb.indexing

import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.model.SourceType
import java.util.concurrent.atomic.AtomicBoolean

/** Embeds one picture with an optional picture model (v0.4.0: WeMM-Embedding-Omni 0.9B). */
interface PictureEmbedder {
    val dim: Int
    fun embedPicture(img: Rgb): FloatArray?
}

/** Live progress of a pass that indexes pictures with the picked picture model. */
data class PicturePassProgress(
    val running: Boolean = false,
    /** Pictures this pass has to embed, and how many it did; [alreadyIndexed] had a vector before it started. */
    val total: Int = 0,
    val done: Int = 0,
    val failed: Int = 0,
    val alreadyIndexed: Int = 0,
    val current: String? = null,
    val startedAtMillis: Long? = null,
    val finishedAtMillis: Long? = null,
    /** Average time per picture, known once [PictureIndexer.MEASURE_AFTER] pictures are done (it is measured on this phone). */
    val millisPerPicture: Long? = null,
    val cancelled: Boolean = false,
    val error: String? = null,
) {
    val left get() = (total - done - failed).coerceAtLeast(0)
    /** Time left from the measured speed; null until it is known. */
    val millisLeft: Long? get() = millisPerPicture?.let { it * left }
}

/**
 * Indexes pictures with a second picture model beside CLIP (v0.4.0). Every indexed picture has a CLIP passage (its look);
 * this pass adds the picked model's vector to that same passage in its own space, one picture at a time, so search can
 * use either model and switching back costs nothing. Pictures that already have the vector are skipped, so a pass that
 * was stopped, or new pictures indexed later, continue where it left off. Videos are not included.
 */
class PictureIndexer(
    private val store: IndexStore,
    val space: String,
    private val embedder: () -> PictureEmbedder?,
    private val decode: (String) -> Rgb?,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private val cancel = AtomicBoolean(false)
    @Volatile var progress = PicturePassProgress(); private set
    private val listeners = ArrayList<(PicturePassProgress) -> Unit>()
    fun addListener(l: (PicturePassProgress) -> Unit) = synchronized(listeners) { listeners += l }
    private fun update(p: PicturePassProgress) { progress = p; synchronized(listeners) { listeners.toList() }.forEach { it(p) } }

    fun cancel() = cancel.set(true)

    /** Indexed pictures and the passage that holds their look (the CLIP one), each with or without this model's vector. */
    fun pictures(): List<Pair<FileRecord, Long>> = store.files(Category.IMAGE, IndexStatus.INDEXED, limit = 10_000_000).mapNotNull { f ->
        store.chunksOf(f.id).firstOrNull { it.sourceType == SourceType.VISUAL }?.let { f to it.id }
    }

    data class Coverage(val pictures: Int, val indexed: Int) { val complete get() = indexed >= pictures }

    /** How many indexed pictures have this model's vector. */
    fun coverage(): Coverage {
        val have = store.chunkIdsWithVector(space)
        val pics = pictures()
        return Coverage(pics.size, pics.count { it.second in have })
    }

    /** Embeds every picture that has no vector of this model yet. Blocking; call from a worker thread. */
    fun run() {
        cancel.set(false)
        val have = store.chunkIdsWithVector(space)
        val all = pictures()
        val todo = all.filter { it.second !in have }
        val started = clock()
        var p = PicturePassProgress(running = true, total = todo.size, alreadyIndexed = all.size - todo.size, startedAtMillis = started)
        update(p)
        try {
            val e = embedder() ?: throw IllegalStateException("the picture model is not on this phone")
            var spent = 0L
            for ((f, chunkId) in todo) {
                if (cancel.get()) { p = p.copy(cancelled = true); break }
                update(p.copy(current = f.name))
                val t0 = clock()
                val v = try { decode(f.location)?.let { e.embedPicture(it) } } catch (x: OutOfMemoryError) { null } catch (x: Exception) { null }
                val took = clock() - t0
                if (v == null || v.size != e.dim) { p = p.copy(failed = p.failed + 1, current = null); update(p); continue }
                store.putVectors(listOf(Triple(chunkId, space, v)))
                spent += took
                val done = p.done + 1
                p = p.copy(done = done, current = null, millisPerPicture = if (done >= MEASURE_AFTER) spent / done else null)
                update(p)
            }
        } catch (t: Throwable) {
            p = p.copy(error = t.message ?: t.toString())
        }
        update(p.copy(running = false, current = null, finishedAtMillis = clock()))
    }

    /** Deletes this model's vectors; the CLIP index stays. */
    fun clear() = store.deleteSpace(space)

    companion object {
        /** The time left is shown once this many pictures were measured on the phone (the drawing of Dec 26). */
        const val MEASURE_AFTER = 20
    }
}
