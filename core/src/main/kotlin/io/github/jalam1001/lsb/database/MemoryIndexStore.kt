package io.github.jalam1001.lsb.database

import io.github.jalam1001.lsb.discovery.KnownState
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.DiscoveredFile
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.IndexStatus
import kotlin.math.ln

/** In-memory [IndexStore] for desktop tests and the reference evaluation. Not persistent. */
class MemoryIndexStore : IndexStore {
    private val roots = ArrayList<Root>()
    private val files = LinkedHashMap<Long, FileRecord>()
    private val chunks = LinkedHashMap<Long, Chunk>()
    private val vectors = HashMap<String, LinkedHashMap<Long, FloatArray>>()
    private var nextId = 1L
    private var version = 0L

    @Synchronized override fun roots() = roots.toList()
    @Synchronized override fun addRoot(location: String, label: String): Root {
        roots.firstOrNull { it.location == location }?.let { return it }
        return Root(nextId++, location, label).also { roots += it; version++ }
    }
    @Synchronized override fun removeRoot(id: Long) { roots.removeAll { it.id == id }; version++ }

    @Synchronized override fun knownStates() = files.values.associate {
        it.location to KnownState(it.size, it.modifiedMillis, it.status == IndexStatus.PENDING)
    }

    @Synchronized override fun upsertPending(d: DiscoveredFile, category: Category, format: String): Long {
        val existing = files.values.firstOrNull { it.location == d.location }
        val id = existing?.id ?: nextId++
        files[id] = FileRecord(id, d.location, d.name, d.sourceId, category, format, d.size, d.modifiedMillis, IndexStatus.PENDING,
            metadata = existing?.metadata ?: emptyMap())
        version++
        return id
    }

    @Synchronized override fun removeLocations(locations: Collection<String>): Int {
        val set = locations.toSet()
        val ids = files.values.filter { it.location in set }.map { it.id }
        ids.forEach { dropContent(it); files.remove(it) }
        version++
        return ids.size
    }

    private fun dropContent(fileId: Long) {
        val cids = chunks.values.filter { it.fileId == fileId }.map { it.id }
        cids.forEach { c -> chunks.remove(c); vectors.values.forEach { it.remove(c) } }
    }

    @Synchronized override fun deleteChunksWithLocator(prefixes: List<String>): Int {
        val cids = chunks.values.filter { c -> prefixes.any { c.locator?.startsWith(it) == true } }.map { it.id }
        cids.forEach { c -> chunks.remove(c); vectors.values.forEach { it.remove(c) } }
        if (cids.isNotEmpty()) version++
        return cids.size
    }

    @Synchronized override fun pending(sourceFilter: (String) -> Boolean) =
        files.values.filter { it.status == IndexStatus.PENDING && sourceFilter(it.location) }

    @Synchronized override fun storeResult(fileId: Long, status: IndexStatus, error: String?, metadata: Map<String, String>, chunks: List<Chunk>, vectors: List<PendingVector>) {
        val f = files[fileId] ?: return
        dropContent(fileId)
        val byOrdinal = HashMap<Int, Long>()
        for (c in chunks) {
            val id = nextId++
            this.chunks[id] = c.copy(id = id, fileId = fileId)
            byOrdinal[c.ordinal] = id
        }
        for (v in vectors) {
            val cid = byOrdinal[v.ordinal] ?: continue
            this.vectors.getOrPut(v.space) { LinkedHashMap() }[cid] = v.vector
        }
        files[fileId] = f.copy(status = status, error = error, metadata = metadata, indexedAtMillis = System.currentTimeMillis())
        version++
    }

    @Synchronized override fun requeue(fileIds: Collection<Long>) {
        for (id in fileIds) files[id]?.let { files[id] = it.copy(status = IndexStatus.PENDING) }
        version++
    }

    @Synchronized override fun appendChunks(fileId: Long, chunks: List<Chunk>, vectors: List<PendingVector>) {
        if (files[fileId] == null) return
        val byOrdinal = HashMap<Int, Long>()
        for (c in chunks) { val id = nextId++; this.chunks[id] = c.copy(id = id, fileId = fileId); byOrdinal[c.ordinal] = id }
        for (v in vectors) { val cid = byOrdinal[v.ordinal] ?: continue; this.vectors.getOrPut(v.space) { LinkedHashMap() }[cid] = v.vector }
        version++
    }

    @Synchronized override fun file(id: Long) = files[id]
    @Synchronized override fun fileByLocation(location: String) = files.values.firstOrNull { it.location == location }
    @Synchronized override fun files(category: Category?, status: IndexStatus?, limit: Int, offset: Int) =
        files.values.filter { (category == null || it.category == category) && (status == null || it.status == status) }.drop(offset).take(limit)
    @Synchronized override fun chunks(ids: Collection<Long>) = ids.mapNotNull { id -> chunks[id]?.let { id to it } }.toMap()
    @Synchronized override fun chunksOf(fileId: Long) = chunks.values.filter { it.fileId == fileId }.sortedBy { it.ordinal }

    @Synchronized override fun putVectors(vectors: List<Triple<Long, String, FloatArray>>) {
        for ((cid, space, v) in vectors) if (chunks.containsKey(cid)) this.vectors.getOrPut(space) { LinkedHashMap() }[cid] = v
        version++
    }
    @Synchronized override fun chunkIdsWithVector(space: String): Set<Long> = vectors[space]?.keys?.toHashSet() ?: emptySet()
    @Synchronized override fun vectorsOf(space: String, chunkIds: Collection<Long>): Map<Long, FloatArray> =
        vectors[space]?.let { m -> chunkIds.mapNotNull { id -> m[id]?.let { id to it.copyOf() } }.toMap() } ?: emptyMap()
    @Synchronized override fun deleteSpace(space: String) { vectors.remove(space); version++ }

    @Synchronized override fun vectors(space: String, dim: Int): VectorMatrix {
        val m = vectors[space] ?: return VectorMatrix.empty(dim)
        val ids = m.keys.toLongArray()
        val data = FloatArray(ids.size * dim)
        var i = 0
        for (v in m.values) { System.arraycopy(v, 0, data, i * dim, dim); i++ }
        return VectorMatrix(ids, dim, data)
    }

    @Synchronized override fun keywordSearch(terms: List<String>, limit: Int): List<Pair<Long, Double>> {
        if (terms.isEmpty()) return emptyList()
        val docs = chunks.values.filter { it.text.isNotBlank() }
        val tokenized = docs.associate { it.id to Keywords.tokens(it.text) }
        val avg = tokenized.values.map { it.size }.average().takeIf { !it.isNaN() } ?: 1.0
        val n = docs.size.toDouble()
        val scores = HashMap<Long, Double>()
        for (t in terms.distinct()) {
            val df = tokenized.values.count { toks -> toks.any { it.startsWith(t) } }
            if (df == 0) continue
            val idf = ln(1 + (n - df + 0.5) / (df + 0.5))
            for ((id, toks) in tokenized) {
                val tf = toks.count { it.startsWith(t) }
                if (tf == 0) continue
                val s = idf * tf * 2.2 / (tf + 1.2 * (0.25 + 0.75 * toks.size / avg))
                scores[id] = (scores[id] ?: 0.0) + s
            }
        }
        return scores.entries.sortedByDescending { it.value }.take(limit).map { it.key to it.value }
    }

    @Synchronized override fun stats(): Stats = Stats(
        files = files.size,
        byCategory = files.values.groupingBy { it.category }.eachCount(),
        byStatus = files.values.groupingBy { it.status }.eachCount(),
        chunks = chunks.size,
        chunksBySource = chunks.values.groupingBy { it.sourceType.label }.eachCount(),
        vectors = vectors.mapValues { it.value.size },
        databaseBytes = 0,
        lastIndexedAtMillis = files.values.mapNotNull { it.indexedAtMillis }.maxOrNull(),
    )

    @Synchronized override fun version() = version
}

/** Tokenisation shared by keyword search implementations. */
object Keywords {
    private val stop = setOf(
        "a", "an", "the", "and", "or", "of", "to", "in", "on", "for", "with", "about", "is", "are", "was", "were", "be", "by",
        "at", "as", "it", "this", "that", "these", "those", "from", "my", "me", "i", "you", "all", "any", "have", "has", "do",
        "find", "show", "everything", "anything", "what", "which", "where", "information",
    )
    fun tokens(text: String): List<String> =
        text.lowercase().split(Regex("[^\\p{L}\\p{N}]+")).filter { it.length > 1 }

    fun queryTerms(text: String): List<String> = tokens(text).filter { it !in stop }.map { stem(it) }.distinct()

    /** Whether [terms] (two or more, from [queryTerms]) are read one after another in [text], as a quoted phrase is. */
    fun hasPhrase(text: String, terms: List<String>): Boolean {
        if (terms.size < 2) return false
        val words = tokens(text).filter { it !in stop }.map { stem(it) }
        return (0..words.size - terms.size).any { i -> terms.indices.all { j -> words[i + j].startsWith(terms[j]) } }
    }

    /** A light suffix-stripping stem so "networks" matches "network" as a prefix. */
    fun stem(t: String): String = when {
        t.length > 5 && t.endsWith("ies") -> t.dropLast(3)
        t.length > 4 && t.endsWith("es") && !t.endsWith("ses") -> t.dropLast(1)
        t.length > 3 && t.endsWith("s") && !t.endsWith("ss") -> t.dropLast(1)
        else -> t
    }
}
