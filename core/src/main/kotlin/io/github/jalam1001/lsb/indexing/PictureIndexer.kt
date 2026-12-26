package io.github.jalam1001.lsb.indexing

import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.model.SourceType
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Embeds one picture with an optional picture model (v0.4.0: WeMM-Embedding-Omni 0.9B). The model may also take videos
 * and sound files (WeMM, with the tester's limits of Dec 26): a video by 16 frames spread over it and by the first 60 s of
 * its sound, a sound file by its first 60 s. A model that does not take them leaves the defaults, and those files are skipped.
 */
interface PictureEmbedder {
    val dim: Int
    fun embedPicture(img: Rgb): FloatArray?
    /** Whether this model takes videos and sound files at all. */
    val takesMedia: Boolean get() = false
    /** A video by its frames; null if it could not be read or embedded. */
    fun embedVideoFrames(location: String): FloatArray? = null
    /** The first 60 s of a file's sound (a sound file, or a video's sound track); null if it has none or it failed. */
    fun embedSound(location: String): FloatArray? = null
}

/** The kinds of file a pass goes through, in this order (the drawing of Dec 26: pictures first, then videos, then audio). */
enum class MediaKind { PICTURE, VIDEO, AUDIO }

/** Live progress of a pass that indexes pictures (and, with WeMM, videos and audio) with the picked picture model. */
data class PicturePassProgress(
    val running: Boolean = false,
    /** Files this pass has to embed, and how many it did; [alreadyIndexed] had a vector before it started. */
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
    /** The kind of file being indexed now. */
    val kind: MediaKind? = null,
    /** Per kind: files in the pass (already indexed ones included), files with a vector, files that failed in this pass. */
    val totals: Map<MediaKind, Int> = emptyMap(),
    val indexed: Map<MediaKind, Int> = emptyMap(),
    val failedBy: Map<MediaKind, Int> = emptyMap(),
    /** Average time per video and per sound file on this phone, known after [PictureIndexer.MEASURE_MEDIA_AFTER] of each. */
    val millisPerVideo: Long? = null,
    val millisPerAudio: Long? = null,
) {
    val left get() = (total - done - failed).coerceAtLeast(0)
    private fun leftOf(k: MediaKind) = ((totals[k] ?: 0) - (indexed[k] ?: 0) - (failedBy[k] ?: 0)).coerceAtLeast(0)
    /**
     * Time left from the speed measured on this phone; null until it is known. Pictures are measured after the first 20.
     * Videos and sound files, until a few of them are measured, are counted from the picture time with the ratio measured
     * on GitHub's server on Dec 26 (a 16-frame video about 35 pictures, 60 s of sound about 12).
     */
    val millisLeft: Long? get() {
        val pic = millisPerPicture
        val vid = millisPerVideo ?: pic?.let { it * PictureIndexer.VIDEO_PER_PICTURE }
        val aud = millisPerAudio ?: pic?.let { it * PictureIndexer.AUDIO_PER_PICTURE }
        if (totals.isEmpty()) return pic?.let { it * left }
        var sum = 0L
        for (k in MediaKind.values()) {
            val n = leftOf(k)
            if (n == 0) continue
            val per = when (k) { MediaKind.PICTURE -> pic; MediaKind.VIDEO -> vid; MediaKind.AUDIO -> aud } ?: return null
            sum += per * n
        }
        return sum
    }
}

/**
 * Indexes pictures with a second picture model beside CLIP (v0.4.0). Every indexed picture has a CLIP passage (its look);
 * this pass adds the picked model's vector to that same passage in its own space, one picture at a time, so search can
 * use either model and switching back costs nothing. Files that already have the vector are skipped, so a pass that
 * was stopped, or new files indexed later, continue where it left off. With a model that takes media (WeMM), videos
 * follow the pictures and sound files come last: a video's frames go on its first frame passage and its sound on its
 * details passage, a sound file's sound on its details passage.
 */
class PictureIndexer(
    private val store: IndexStore,
    val space: String,
    private val embedder: () -> PictureEmbedder?,
    private val decode: (String) -> Rgb?,
    private val clock: () -> Long = System::currentTimeMillis,
    /** Whether videos and sound files are part of the pass; asked at the start of each pass. */
    private val media: () -> Boolean = { false },
) {
    private val cancel = AtomicBoolean(false)
    @Volatile var progress = PicturePassProgress(); private set
    private val listeners = ArrayList<(PicturePassProgress) -> Unit>()
    fun addListener(l: (PicturePassProgress) -> Unit) = synchronized(listeners) { listeners += l }
    private fun update(p: PicturePassProgress) { progress = p; synchronized(listeners) { listeners.toList() }.forEach { it(p) } }

    fun cancel() = cancel.set(true)

    /** One file of the pass: the passage its main vector goes on, and for a video the passage for its sound. */
    data class Item(val file: FileRecord, val kind: MediaKind, val chunkId: Long, val soundChunkId: Long? = null)

    /** Indexed pictures and the passage that holds their look (the CLIP one), each with or without this model's vector. */
    fun pictures(): List<Pair<FileRecord, Long>> = store.files(Category.IMAGE, IndexStatus.INDEXED, limit = 10_000_000).mapNotNull { f ->
        store.chunksOf(f.id).firstOrNull { it.sourceType == SourceType.VISUAL }?.let { f to it.id }
    }

    /** Indexed videos: frames on the first frame passage (the details passage if there is none), sound on the details passage. */
    fun videos(): List<Item> = store.files(Category.VIDEO, IndexStatus.INDEXED, limit = 10_000_000).mapNotNull { f ->
        val cs = store.chunksOf(f.id)
        val details = cs.firstOrNull { it.sourceType == SourceType.METADATA }
        val frame = cs.firstOrNull { it.sourceType == SourceType.VISUAL } ?: details ?: return@mapNotNull null
        Item(f, MediaKind.VIDEO, frame.id, details?.id?.takeIf { it != frame.id })
    }

    /** Indexed sound files, on their details passage. */
    fun audio(): List<Item> = store.files(Category.AUDIO, IndexStatus.INDEXED, limit = 10_000_000).mapNotNull { f ->
        store.chunksOf(f.id).firstOrNull { it.sourceType == SourceType.METADATA }?.let { Item(f, MediaKind.AUDIO, it.id) }
    }

    /** Everything a pass goes through, in order. */
    fun items(withMedia: Boolean = media()): List<Item> =
        pictures().map { Item(it.first, MediaKind.PICTURE, it.second) } + (if (withMedia) videos() + audio() else emptyList())

    data class Coverage(val pictures: Int, val indexed: Int, val videos: Int = 0, val videosIndexed: Int = 0, val audio: Int = 0, val audioIndexed: Int = 0) {
        val complete get() = indexed >= pictures && videosIndexed >= videos && audioIndexed >= audio
    }

    /** How many indexed files have this model's vector, by kind. */
    fun coverage(): Coverage {
        val have = store.chunkIdsWithVector(space)
        val all = items()
        fun of(k: MediaKind) = all.filter { it.kind == k }
        fun with(k: MediaKind) = of(k).count { it.chunkId in have }
        return Coverage(of(MediaKind.PICTURE).size, with(MediaKind.PICTURE), of(MediaKind.VIDEO).size, with(MediaKind.VIDEO),
            of(MediaKind.AUDIO).size, with(MediaKind.AUDIO))
    }

    /** Files the last pass could not embed (a broken picture, a video it cannot read), by the passage their vector goes on. */
    @Volatile private var failedChunks: Set<Long> = emptySet()
    @Volatile private var readyAt = -1L to false

    /**
     * Whether this model's index covers what is indexed now, so search can use it: every picture, video and sound file has
     * its vector, apart from those the last pass could not embed, and each kind present has at least one. Indexing a file
     * again drops its vectors, this model's too, so until the pass has caught up search stays with CLIP (the tester's S26,
     * Dec 26: WeMM was used with none of his 10 pictures in its index, and picture searches found nothing).
     */
    fun ready(): Boolean {
        val v = store.version()
        readyAt.let { (at, r) -> if (at == v) return r }
        val have = store.chunkIdsWithVector(space)
        val all = items()
        val missing = all.filter { it.chunkId !in have }
        val r = all.isNotEmpty() && missing.all { it.chunkId in failedChunks } &&
            MediaKind.values().all { k -> all.none { it.kind == k } || all.any { it.kind == k && it.chunkId in have } }
        readyAt = v to r
        return r
    }

    /** Embeds every file that has no vector of this model yet. Blocking; call from a worker thread. */
    fun run() {
        cancel.set(false)
        val have = store.chunkIdsWithVector(space)
        val withMedia = media()
        val all = items(withMedia)
        val todo = all.filter { it.chunkId !in have }
        val started = clock()
        val totals = MediaKind.values().associateWith { k -> all.count { it.kind == k } }.filterValues { it > 0 }
        val indexed = MediaKind.values().associateWith { k -> all.count { it.kind == k && it.chunkId in have } }.filterKeys { it in totals }
        var p = PicturePassProgress(running = true, total = todo.size, alreadyIndexed = all.size - todo.size, startedAtMillis = started,
            totals = if (withMedia) totals else emptyMap(), indexed = if (withMedia) indexed else emptyMap())
        update(p)
        val failedNow = HashSet<Long>()
        try {
            val e = embedder() ?: throw IllegalStateException("the picture model is not on this phone")
            val spent = HashMap<MediaKind, Long>()
            val count = HashMap<MediaKind, Int>()
            for (item in todo) {
                if (cancel.get()) { p = p.copy(cancelled = true); break }
                if (item.kind != MediaKind.PICTURE && !e.takesMedia) continue
                update(p.copy(current = item.file.name, kind = item.kind))
                val t0 = clock()
                val vectors = ArrayList<Triple<Long, String, FloatArray>>()
                try {
                    when (item.kind) {
                        MediaKind.PICTURE -> decode(item.file.location)?.let { e.embedPicture(it) }?.let { vectors += Triple(item.chunkId, space, it) }
                        MediaKind.VIDEO -> e.embedVideoFrames(item.file.location)?.let { v ->
                            vectors += Triple(item.chunkId, space, v)
                            // The sound is optional: a video without a sound track is indexed by its frames.
                            if (item.soundChunkId != null) e.embedSound(item.file.location)?.let { vectors += Triple(item.soundChunkId, space, it) }
                        }
                        MediaKind.AUDIO -> e.embedSound(item.file.location)?.let { vectors += Triple(item.chunkId, space, it) }
                    }
                } catch (x: OutOfMemoryError) { vectors.clear() } catch (x: Exception) { vectors.clear() }
                val took = clock() - t0
                if (vectors.isEmpty() || vectors.any { it.third.size != e.dim }) {
                    failedNow += item.chunkId
                    p = p.copy(failed = p.failed + 1, current = null, failedBy = p.failedBy + (item.kind to (p.failedBy[item.kind] ?: 0) + 1))
                    update(p); continue
                }
                store.putVectors(vectors)
                spent[item.kind] = (spent[item.kind] ?: 0L) + took
                val n = (count[item.kind] ?: 0) + 1
                count[item.kind] = n
                fun avg(k: MediaKind, after: Int) = count[k]?.takeIf { it >= after }?.let { spent[k]!! / it }
                p = p.copy(done = p.done + 1, current = null,
                    indexed = if (withMedia) p.indexed + (item.kind to (p.indexed[item.kind] ?: 0) + 1) else p.indexed,
                    millisPerPicture = avg(MediaKind.PICTURE, MEASURE_AFTER) ?: p.millisPerPicture,
                    millisPerVideo = avg(MediaKind.VIDEO, MEASURE_MEDIA_AFTER), millisPerAudio = avg(MediaKind.AUDIO, MEASURE_MEDIA_AFTER))
                update(p)
            }
        } catch (t: Throwable) {
            p = p.copy(error = t.message ?: t.toString())
        }
        if (!p.cancelled && p.error == null) failedChunks = failedNow
        readyAt = -1L to false
        update(p.copy(running = false, current = null, kind = null, finishedAtMillis = clock()))
    }

    /** Deletes this model's vectors; the CLIP index stays. */
    fun clear() { store.deleteSpace(space); failedChunks = emptySet(); readyAt = -1L to false }

    companion object {
        /** The time left is shown once this many pictures were measured on the phone (the drawing of Dec 26). */
        const val MEASURE_AFTER = 20
        /** Videos and sound files are measured on the phone after this many of each. */
        const val MEASURE_MEDIA_AFTER = 3
        /** Until then, from GitHub's server on Dec 26: a picture 1.3 s, a 16-frame video 42 to 53 s, 60 s of sound 16 s. */
        const val VIDEO_PER_PICTURE = 35L
        const val AUDIO_PER_PICTURE = 12L
    }
}
