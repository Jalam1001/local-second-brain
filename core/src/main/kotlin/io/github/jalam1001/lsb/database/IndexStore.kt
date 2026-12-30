package io.github.jalam1001.lsb.database

import io.github.jalam1001.lsb.discovery.KnownState
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.DiscoveredFile
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.IndexStatus

/** All vectors of one space, packed row-major for brute-force similarity search. */
class VectorMatrix(val chunkIds: LongArray, val dim: Int, val data: FloatArray) {
    val size get() = chunkIds.size
    companion object { fun empty(dim: Int) = VectorMatrix(LongArray(0), dim, FloatArray(0)) }
}

/** A user-authorised folder to index. */
data class Root(val id: Long, val location: String, val label: String, val enabled: Boolean = true)

data class Stats(
    val files: Int,
    val byCategory: Map<Category, Int>,
    val byStatus: Map<IndexStatus, Int>,
    val chunks: Int,
    val chunksBySource: Map<String, Int>,
    val vectors: Map<String, Int>,
    val databaseBytes: Long,
    val lastIndexedAtMillis: Long?,
)

/** A stored embedding to write together with its chunk (by ordinal). */
class PendingVector(val ordinal: Int, val space: String, val vector: FloatArray)

/**
 * Persistent information database (PRD section 11, item 7). The Android app
 * uses SQLite with an FTS4 full-text index; tests use [MemoryIndexStore].
 */
interface IndexStore {
    fun roots(): List<Root>
    fun addRoot(location: String, label: String): Root
    fun removeRoot(id: Long)

    /** location -> stored size/mtime and whether the file still needs processing. */
    fun knownStates(): Map<String, KnownState>
    /** Inserts or updates a discovered file as PENDING and returns its id. */
    fun upsertPending(d: DiscoveredFile, category: Category, format: String): Long
    fun removeLocations(locations: Collection<String>): Int
    fun pending(sourceFilter: (String) -> Boolean): List<FileRecord>

    /** Atomically replaces a file's metadata, chunks and vectors, and sets its status. */
    fun storeResult(fileId: Long, status: IndexStatus, error: String?, metadata: Map<String, String>, chunks: List<Chunk>, vectors: List<PendingVector>)

    /** Marks indexed files for processing again (their content stays until the new result replaces it). */
    fun requeue(fileIds: Collection<Long>)

    /** Adds chunks (and their vectors) to a file that is already indexed, e.g. a picture's description written later. */
    fun appendChunks(fileId: Long, chunks: List<Chunk>, vectors: List<PendingVector>)

    fun file(id: Long): FileRecord?
    fun fileByLocation(location: String): FileRecord?
    fun files(category: Category? = null, status: IndexStatus? = null, limit: Int = 1000, offset: Int = 0): List<FileRecord>
    fun chunks(ids: Collection<Long>): Map<Long, Chunk>
    fun chunksOf(fileId: Long): List<Chunk>

    /** All vectors of a space; implementations may cache until the next write. */
    fun vectors(space: String, dim: Int): VectorMatrix

    /** Adds or replaces vectors of chunks that already exist (chunk id, space, vector), e.g. a second picture model's (v0.4.0). */
    fun putVectors(vectors: List<Triple<Long, String, FloatArray>>)
    /** Ids of the chunks that have a vector in [space]. */
    fun chunkIdsWithVector(space: String): Set<Long>
    /** The vectors of [space] for the given chunk ids (missing ids are left out), read without loading the whole space. */
    fun vectorsOf(space: String, chunkIds: Collection<Long>): Map<Long, FloatArray>
    /** Deletes every chunk (with its vectors and words) whose locator starts with one of [prefixes] (v0.5.0: spoken words). Returns how many. */
    fun deleteChunksWithLocator(prefixes: List<String>): Int
    /** Deletes every vector of [space] (the other spaces stay). */
    fun deleteSpace(space: String)
    /** Keyword (BM25-style) search over chunk text. Returns chunk id to score, best first. */
    fun keywordSearch(terms: List<String>, limit: Int): List<Pair<Long, Double>>

    fun stats(): Stats
    /** Monotonic counter bumped on every write, used to invalidate caches. */
    fun version(): Long
}
