package io.github.jalam1001.lsb.database

import io.github.jalam1001.lsb.discovery.KnownState
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.DiscoveredFile
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.model.SourceType
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.math.ln

/** One result row: values by column position. */
interface Row {
    fun long(i: Int): Long
    fun longOrNull(i: Int): Long?
    fun string(i: Int): String?
    fun blob(i: Int): ByteArray?
}

/**
 * The few SQLite operations the index needs, so the same store runs on
 * Android (android.database.sqlite) and on the desktop JVM (sqlite-jdbc, tests).
 */
interface SqlDb {
    fun exec(sql: String, args: List<Any?> = emptyList())
    /** Executes an INSERT and returns the new rowid. */
    fun insert(sql: String, args: List<Any?> = emptyList()): Long
    fun <T> query(sql: String, args: List<Any?> = emptyList(), map: (Row) -> T): List<T>
    fun <T> transaction(block: () -> T): T
    /** Size of the database file(s) in bytes. */
    fun sizeBytes(): Long
}

/**
 * Persistent [IndexStore] on SQLite. Chunk text is in an FTS4 table (FTS4 is
 * present in every Android SQLite build; FTS5 is not), ranked with BM25
 * computed from matchinfo(). Vectors are little-endian float32 BLOBs, loaded
 * into memory once per space and searched by brute-force cosine similarity.
 */
class SqlIndexStore(private val db: SqlDb) : IndexStore {
    private var version = 0L
    private val cache = HashMap<String, Pair<Long, VectorMatrix>>()

    init {
        db.transaction {
            db.exec("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY, value TEXT)")
            db.exec("CREATE TABLE IF NOT EXISTS roots (id INTEGER PRIMARY KEY, location TEXT UNIQUE NOT NULL, label TEXT NOT NULL, enabled INTEGER NOT NULL DEFAULT 1)")
            db.exec("""CREATE TABLE IF NOT EXISTS files (id INTEGER PRIMARY KEY, location TEXT UNIQUE NOT NULL, name TEXT NOT NULL,
                source_id TEXT NOT NULL, category TEXT NOT NULL, format TEXT NOT NULL, size INTEGER NOT NULL, mtime INTEGER NOT NULL,
                status TEXT NOT NULL, error TEXT, indexed_at INTEGER, metadata TEXT)""")
            db.exec("CREATE INDEX IF NOT EXISTS files_status ON files(status)")
            db.exec("CREATE INDEX IF NOT EXISTS files_category ON files(category)")
            db.exec("""CREATE TABLE IF NOT EXISTS chunks (id INTEGER PRIMARY KEY, file_id INTEGER NOT NULL REFERENCES files(id),
                ordinal INTEGER NOT NULL, source_type TEXT NOT NULL, locator TEXT, text TEXT NOT NULL)""")
            db.exec("CREATE INDEX IF NOT EXISTS chunks_file ON chunks(file_id)")
            try {
                db.exec("CREATE VIRTUAL TABLE IF NOT EXISTS chunk_fts USING fts4(text, tokenize=unicode61)")
            } catch (e: Exception) {
                // Some SQLite builds lack the unicode61 tokenizer; "simple" folds ASCII case only.
                db.exec("CREATE VIRTUAL TABLE IF NOT EXISTS chunk_fts USING fts4(text)")
            }
            db.exec("CREATE TABLE IF NOT EXISTS vectors (chunk_id INTEGER NOT NULL, space TEXT NOT NULL, vec BLOB NOT NULL, PRIMARY KEY (chunk_id, space))")
            db.exec("CREATE INDEX IF NOT EXISTS vectors_space ON vectors(space)")
            db.exec("INSERT OR IGNORE INTO meta(key, value) VALUES ('schema', '1')")
        }
    }

    private fun bump() { version++ }

    @Synchronized override fun roots() = db.query("SELECT id, location, label, enabled FROM roots ORDER BY id") {
        Root(it.long(0), it.string(1)!!, it.string(2)!!, it.long(3) != 0L)
    }

    @Synchronized override fun addRoot(location: String, label: String): Root {
        roots().firstOrNull { it.location == location }?.let { return it }
        val id = db.insert("INSERT INTO roots(location, label) VALUES (?, ?)", listOf(location, label))
        bump()
        return Root(id, location, label)
    }

    @Synchronized override fun removeRoot(id: Long) { db.exec("DELETE FROM roots WHERE id = ?", listOf(id)); bump() }

    @Synchronized override fun knownStates(): Map<String, KnownState> = db.query("SELECT location, size, mtime, status FROM files") {
        it.string(0)!! to KnownState(it.long(1), it.long(2), it.string(3) == IndexStatus.PENDING.name)
    }.toMap()

    @Synchronized override fun upsertPending(d: DiscoveredFile, category: Category, format: String): Long {
        val existing = db.query("SELECT id FROM files WHERE location = ?", listOf(d.location)) { it.long(0) }.firstOrNull()
        bump()
        return if (existing != null) {
            db.exec("UPDATE files SET name=?, source_id=?, category=?, format=?, size=?, mtime=?, status=? WHERE id=?",
                listOf(d.name, d.sourceId, category.name, format, d.size, d.modifiedMillis, IndexStatus.PENDING.name, existing))
            existing
        } else {
            db.insert("INSERT INTO files(location, name, source_id, category, format, size, mtime, status) VALUES (?,?,?,?,?,?,?,?)",
                listOf(d.location, d.name, d.sourceId, category.name, format, d.size, d.modifiedMillis, IndexStatus.PENDING.name))
        }
    }

    private fun dropContent(fileId: Long) {
        db.exec("DELETE FROM chunk_fts WHERE docid IN (SELECT id FROM chunks WHERE file_id = ?)", listOf(fileId))
        db.exec("DELETE FROM vectors WHERE chunk_id IN (SELECT id FROM chunks WHERE file_id = ?)", listOf(fileId))
        db.exec("DELETE FROM chunks WHERE file_id = ?", listOf(fileId))
    }

    @Synchronized override fun removeLocations(locations: Collection<String>): Int = db.transaction {
        var n = 0
        for (loc in locations) {
            val id = db.query("SELECT id FROM files WHERE location = ?", listOf(loc)) { it.long(0) }.firstOrNull() ?: continue
            dropContent(id)
            db.exec("DELETE FROM files WHERE id = ?", listOf(id))
            n++
        }
        bump()
        n
    }

    private val fileCols = "id, location, name, source_id, category, format, size, mtime, status, error, indexed_at, metadata"
    private fun fileRow(r: Row) = FileRecord(
        id = r.long(0), location = r.string(1)!!, name = r.string(2)!!, sourceId = r.string(3)!!,
        category = Category.valueOf(r.string(4)!!), format = r.string(5)!!, size = r.long(6), modifiedMillis = r.long(7),
        status = IndexStatus.valueOf(r.string(8)!!), error = r.string(9), indexedAtMillis = r.longOrNull(10),
        metadata = decodeMap(r.string(11)),
    )

    @Synchronized override fun pending(sourceFilter: (String) -> Boolean) =
        db.query("SELECT $fileCols FROM files WHERE status = ? ORDER BY id", listOf(IndexStatus.PENDING.name), ::fileRow)
            .filter { sourceFilter(it.location) }

    @Synchronized override fun storeResult(fileId: Long, status: IndexStatus, error: String?, metadata: Map<String, String>, chunks: List<Chunk>, vectors: List<PendingVector>) {
        db.transaction {
            if (db.query("SELECT 1 FROM files WHERE id = ?", listOf(fileId)) { 1 }.isEmpty()) return@transaction
            dropContent(fileId)
            val byOrdinal = HashMap<Int, Long>()
            for (c in chunks) {
                val id = db.insert("INSERT INTO chunks(file_id, ordinal, source_type, locator, text) VALUES (?,?,?,?,?)",
                    listOf(fileId, c.ordinal, c.sourceType.name, c.locator, c.text))
                if (c.text.isNotBlank()) db.exec("INSERT INTO chunk_fts(docid, text) VALUES (?, ?)", listOf(id, c.text))
                byOrdinal[c.ordinal] = id
            }
            for (v in vectors) {
                val cid = byOrdinal[v.ordinal] ?: continue
                db.exec("INSERT OR REPLACE INTO vectors(chunk_id, space, vec) VALUES (?,?,?)", listOf(cid, v.space, toBlob(v.vector)))
            }
            db.exec("UPDATE files SET status=?, error=?, metadata=?, indexed_at=? WHERE id=?",
                listOf(status.name, error, encodeMap(metadata), System.currentTimeMillis(), fileId))
        }
        bump()
    }

    @Synchronized override fun requeue(fileIds: Collection<Long>) {
        db.transaction { for (id in fileIds) db.exec("UPDATE files SET status=? WHERE id=?", listOf(IndexStatus.PENDING.name, id)) }
        bump()
    }

    @Synchronized override fun appendChunks(fileId: Long, chunks: List<Chunk>, vectors: List<PendingVector>) {
        db.transaction {
            if (db.query("SELECT 1 FROM files WHERE id = ?", listOf(fileId)) { 1 }.isEmpty()) return@transaction
            val byOrdinal = HashMap<Int, Long>()
            for (c in chunks) {
                val id = db.insert("INSERT INTO chunks(file_id, ordinal, source_type, locator, text) VALUES (?,?,?,?,?)",
                    listOf(fileId, c.ordinal, c.sourceType.name, c.locator, c.text))
                if (c.text.isNotBlank()) db.exec("INSERT INTO chunk_fts(docid, text) VALUES (?, ?)", listOf(id, c.text))
                byOrdinal[c.ordinal] = id
            }
            for (v in vectors) {
                val cid = byOrdinal[v.ordinal] ?: continue
                db.exec("INSERT OR REPLACE INTO vectors(chunk_id, space, vec) VALUES (?,?,?)", listOf(cid, v.space, toBlob(v.vector)))
            }
        }
        bump()
    }

    @Synchronized override fun file(id: Long) = db.query("SELECT $fileCols FROM files WHERE id = ?", listOf(id), ::fileRow).firstOrNull()
    @Synchronized override fun fileByLocation(location: String) =
        db.query("SELECT $fileCols FROM files WHERE location = ?", listOf(location), ::fileRow).firstOrNull()

    @Synchronized override fun files(category: Category?, status: IndexStatus?, limit: Int, offset: Int): List<FileRecord> {
        val where = ArrayList<String>(); val args = ArrayList<Any?>()
        if (category != null) { where += "category = ?"; args += category.name }
        if (status != null) { where += "status = ?"; args += status.name }
        val w = if (where.isEmpty()) "" else "WHERE " + where.joinToString(" AND ")
        return db.query("SELECT $fileCols FROM files $w ORDER BY location LIMIT ${limit.coerceIn(0, 100000)} OFFSET ${offset.coerceAtLeast(0)}", args, ::fileRow)
    }

    private fun chunkRow(r: Row) = Chunk(r.long(0), r.long(1), r.long(2).toInt(), SourceType.valueOf(r.string(3)!!), r.string(4), r.string(5)!!)
    private val chunkCols = "id, file_id, ordinal, source_type, locator, text"

    @Synchronized override fun chunks(ids: Collection<Long>): Map<Long, Chunk> {
        val out = HashMap<Long, Chunk>()
        ids.distinct().chunked(500).forEach { part ->
            db.query("SELECT $chunkCols FROM chunks WHERE id IN (${part.joinToString(",") { "?" }})", part, ::chunkRow).forEach { out[it.id] = it }
        }
        return out
    }

    @Synchronized override fun chunksOf(fileId: Long) = db.query("SELECT $chunkCols FROM chunks WHERE file_id = ? ORDER BY ordinal", listOf(fileId), ::chunkRow)

    @Synchronized override fun vectors(space: String, dim: Int): VectorMatrix {
        cache[space]?.let { (v, m) -> if (v == version && m.dim == dim) return m }
        val rows = db.query("SELECT chunk_id, vec FROM vectors WHERE space = ? ORDER BY chunk_id", listOf(space)) { it.long(0) to it.blob(1)!! }
            .filter { it.second.size == dim * 4 }
        val ids = LongArray(rows.size); val data = FloatArray(rows.size * dim)
        rows.forEachIndexed { i, (id, blob) ->
            ids[i] = id
            ByteBuffer.wrap(blob).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(data, i * dim, dim)
        }
        return VectorMatrix(ids, dim, data).also { cache[space] = version to it }
    }

    @Synchronized override fun putVectors(vectors: List<Triple<Long, String, FloatArray>>) {
        if (vectors.isEmpty()) return
        db.transaction {
            for ((cid, space, v) in vectors) {
                // Only for a chunk that is still there: a file indexed again meanwhile has new chunks.
                db.exec("INSERT OR REPLACE INTO vectors(chunk_id, space, vec) SELECT ?, ?, ? WHERE EXISTS (SELECT 1 FROM chunks WHERE id = ?)",
                    listOf(cid, space, toBlob(v), cid))
            }
        }
        bump()
    }

    @Synchronized override fun chunkIdsWithVector(space: String): Set<Long> =
        db.query("SELECT chunk_id FROM vectors WHERE space = ?", listOf(space)) { it.long(0) }.toHashSet()

    @Synchronized override fun vectorsOf(space: String, chunkIds: Collection<Long>): Map<Long, FloatArray> {
        val out = HashMap<Long, FloatArray>()
        for (part in chunkIds.distinct().chunked(400)) {
            val marks = part.joinToString(",") { "?" }
            db.query("SELECT chunk_id, vec FROM vectors WHERE space = ? AND chunk_id IN ($marks)", listOf<Any?>(space) + part) { it.long(0) to it.blob(1)!! }
                .forEach { (id, b) -> out[id] = FloatArray(b.size / 4).also { f -> ByteBuffer.wrap(b).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer().get(f) } }
        }
        return out
    }

    @Synchronized override fun deleteChunksWithLocator(prefixes: List<String>): Int {
        if (prefixes.isEmpty()) return 0
        val where = prefixes.joinToString(" OR ") { "locator LIKE ? ESCAPE '\\'" }
        val args = prefixes.map { p -> p.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%" }
        var n = 0
        db.transaction {
            n = db.query("SELECT COUNT(*) FROM chunks WHERE $where", args) { it.long(0) }.firstOrNull()?.toInt() ?: 0
            db.exec("DELETE FROM chunk_fts WHERE docid IN (SELECT id FROM chunks WHERE $where)", args)
            db.exec("DELETE FROM vectors WHERE chunk_id IN (SELECT id FROM chunks WHERE $where)", args)
            db.exec("DELETE FROM chunks WHERE $where", args)
        }
        if (n > 0) bump()
        return n
    }

    @Synchronized override fun deleteSpace(space: String) { db.exec("DELETE FROM vectors WHERE space = ?", listOf(space)); bump() }

    /**
     * BM25 (k1 = 1.2, b = 0.75) over FTS4 prefix matches. matchinfo('pcnalx')
     * supplies phrase and column counts, row count, average and current
     * lengths, and per-phrase hit counts.
     */
    @Synchronized override fun keywordSearch(terms: List<String>, limit: Int): List<Pair<Long, Double>> {
        val clean = terms.map { t -> t.filter { it.isLetterOrDigit() } }.filter { it.isNotEmpty() }.distinct().take(16)
        if (clean.isEmpty()) return emptyList()
        val match = clean.joinToString(" OR ") { "$it*" }
        val rows = db.query("SELECT docid, matchinfo(chunk_fts, 'pcnalx') FROM chunk_fts WHERE chunk_fts MATCH ?", listOf(match)) {
            it.long(0) to it.blob(1)!!
        }
        val k1 = 1.2; val b = 0.75
        val scored = rows.map { (id, blob) ->
            val mi = ByteBuffer.wrap(blob).order(ByteOrder.nativeOrder()).asIntBuffer()
            val p = mi.get(0); val c = mi.get(1); val n = mi.get(2).toDouble()
            val avg = mi.get(3).toDouble().coerceAtLeast(1.0); val len = mi.get(3 + c).toDouble()
            var s = 0.0
            for (i in 0 until p) {
                val base = 3 + 2 * c + 3 * (i * c)
                val tf = mi.get(base).toDouble(); val df = mi.get(base + 2).toDouble()
                if (tf <= 0) continue
                val idf = ln(1 + (n - df + 0.5) / (df + 0.5))
                s += idf * tf * (k1 + 1) / (tf + k1 * (1 - b + b * len / avg))
            }
            id to s
        }
        return scored.sortedByDescending { it.second }.take(limit)
    }

    @Synchronized override fun stats(): Stats {
        fun counts(sql: String) = db.query(sql) { it.string(0)!! to it.long(1).toInt() }.toMap()
        return Stats(
            files = db.query("SELECT COUNT(*) FROM files") { it.long(0).toInt() }.first(),
            byCategory = counts("SELECT category, COUNT(*) FROM files GROUP BY category").mapKeys { Category.valueOf(it.key) },
            byStatus = counts("SELECT status, COUNT(*) FROM files GROUP BY status").mapKeys { IndexStatus.valueOf(it.key) },
            chunks = db.query("SELECT COUNT(*) FROM chunks") { it.long(0).toInt() }.first(),
            chunksBySource = counts("SELECT source_type, COUNT(*) FROM chunks GROUP BY source_type").mapKeys { SourceType.valueOf(it.key).label },
            vectors = counts("SELECT space, COUNT(*) FROM vectors GROUP BY space"),
            databaseBytes = db.sizeBytes(),
            lastIndexedAtMillis = db.query("SELECT MAX(indexed_at) FROM files") { it.longOrNull(0) }.firstOrNull(),
        )
    }

    @Synchronized override fun version() = version

    companion object {
        fun toBlob(v: FloatArray): ByteArray {
            val bb = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN)
            bb.asFloatBuffer().put(v)
            return bb.array()
        }

        /** Metadata is stored as tab-separated key/value lines with escaped tabs and newlines. */
        fun encodeMap(m: Map<String, String>): String = m.entries.joinToString("\n") { "${esc(it.key)}\t${esc(it.value)}" }
        fun decodeMap(s: String?): Map<String, String> {
            if (s.isNullOrEmpty()) return emptyMap()
            return s.split('\n').mapNotNull { line ->
                val i = line.indexOf('\t'); if (i < 0) null else unesc(line.substring(0, i)) to unesc(line.substring(i + 1))
            }.toMap()
        }
        private fun esc(s: String) = s.replace("\\", "\\\\").replace("\t", "\\t").replace("\n", "\\n")
        private fun unesc(s: String): String {
            val sb = StringBuilder(); var i = 0
            while (i < s.length) {
                val ch = s[i]
                if (ch == '\\' && i + 1 < s.length) {
                    when (s[i + 1]) { 't' -> sb.append('\t'); 'n' -> sb.append('\n'); else -> sb.append(s[i + 1]) }
                    i += 2
                } else { sb.append(ch); i++ }
            }
            return sb.toString()
        }
    }
}
