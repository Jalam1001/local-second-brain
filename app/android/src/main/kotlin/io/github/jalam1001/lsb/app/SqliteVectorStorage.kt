package io.github.jalam1001.lsb.app

import android.content.Context
import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.retrieval.VectorSearch
import io.requery.android.database.sqlite.SQLiteCustomExtension
import io.requery.android.database.sqlite.SQLiteDatabase
import io.requery.android.database.sqlite.SQLiteDatabaseConfiguration
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import kotlin.concurrent.thread

/**
 * sqlite-vector as the optional search storage (v0.4.0), for large collections. The index stays where it is; this keeps
 * a copy of its vectors in a database of its own (vectors-sqlite-vector.db, opened with the requery SQLite that can load
 * the sqlite-vector extension; the index database is never opened by two SQLite libraries). Each space is a table that
 * sqlite-vector compresses (8-bit) and searches without loading the vectors into the app's memory; the best few hundred
 * are then scored exactly from their stored vectors, so the scores and the bounds are the same as with Standard storage.
 * The copy follows the index in the background: new vectors are added and removed ones dropped.
 */
class SqliteVectorStorage(private val context: Context, private val store: IndexStore) : VectorSearch {
    data class State(val running: Boolean = false, val done: Long = 0, val total: Long = 0, val error: String? = null,
                     val readyAtMillis: Long? = null, val lastScanMillis: Long? = null)

    private val file = File(context.filesDir, "vectors-sqlite-vector.db")
    @Volatile var state = State(); private set
    @Volatile private var db: SQLiteDatabase? = null
    /** Store version each space's copy was last brought up to. */
    private val synced = HashMap<String, Long>()
    private val dims = HashMap<String, Int>()
    private val lock = Any()
    @Volatile private var syncing = false
    @Volatile private var stop = false

    private fun open(): SQLiteDatabase = db ?: synchronized(lock) {
        db ?: run {
            val ext = SQLiteCustomExtension(context.applicationInfo.nativeLibraryDir + "/libvector", null)
            val config = SQLiteDatabaseConfiguration(file.path, SQLiteDatabase.CREATE_IF_NECESSARY or SQLiteDatabase.OPEN_READWRITE,
                emptyList(), emptyList(), listOf(ext))
            SQLiteDatabase.openDatabase(config, null, null).also { db = it }
        }
    }

    private fun table(space: String) = "v_" + space.replace(Regex("[^A-Za-z0-9_]"), "_")

    /** The extension's version, which also shows that it loaded. */
    fun version(): String? = runCatching { open().rawQuery("SELECT vector_version()", null).use { c -> if (c.moveToFirst()) c.getString(0) else null } }.getOrNull()

    fun ready(space: String) = synchronized(lock) { space in synced }

    override fun topK(space: String, dim: Int, q: FloatArray, k: Int): List<Pair<Long, Float>>? {
        if (!ready(space) || dims[space] != dim) { requestSync(); return null }
        if (synchronized(lock) { synced[space] } != store.version()) requestSync()
        val t0 = System.currentTimeMillis()
        val d = open()
        val t = table(space)
        val qj = q.joinToString(",", "[", "]")
        val ids = ArrayList<Long>()
        synchronized(lock) {
            d.rawQuery("SELECT rowid FROM vector_quantize_scan('$t', 'v', vector_as_f32(?), ${k * 2})", arrayOf(qj)).use { c -> while (c.moveToNext()) ids += c.getLong(0) }
        }
        // Exact scores for the candidates, from the copy's own vectors (same floats as the index).
        val out = ArrayList<Pair<Long, Float>>(ids.size)
        for (part in ids.chunked(400)) {
            val marks = part.joinToString(",") { "?" }
            synchronized(lock) {
                d.rawQuery("SELECT rowid, v FROM $t WHERE rowid IN ($marks)", part.map { it.toString() }.toTypedArray()).use { c ->
                    while (c.moveToNext()) {
                        val fb = ByteBuffer.wrap(c.getBlob(1)).order(ByteOrder.LITTLE_ENDIAN).asFloatBuffer()
                        var s = 0f
                        for (j in 0 until dim) s += fb.get(j) * q[j]
                        out += c.getLong(0) to s
                    }
                }
            }
        }
        state = state.copy(lastScanMillis = System.currentTimeMillis() - t0)
        return out.sortedByDescending { it.second }.take(k)
    }

    /** Brings the copy up to date in the background (no-op while a sync runs). */
    fun requestSync() {
        synchronized(lock) { if (syncing) return; syncing = true }
        stop = false
        thread(name = "lsb-sqlite-vector", isDaemon = true) {
            try { sync() } catch (t: Throwable) { state = state.copy(running = false, error = t.message ?: t.toString()) }
            finally { synchronized(lock) { syncing = false } }
        }
    }

    private fun sync() {
        val version = store.version()
        val spaces = store.stats().vectors.filterValues { it > 0 }.keys
        val total = spaces.sumOf { store.stats().vectors[it] ?: 0 }.toLong()
        state = state.copy(running = true, done = 0, total = total, error = null)
        val d = open()
        var done = 0L
        for (space in spaces) {
            if (stop) break
            val t = table(space)
            val have = store.chunkIdsWithVector(space)
            synchronized(lock) { d.execSQL("CREATE TABLE IF NOT EXISTS $t (id INTEGER PRIMARY KEY, v BLOB NOT NULL)") }
            val mine = HashSet<Long>()
            synchronized(lock) { d.rawQuery("SELECT id FROM $t", null).use { c -> while (c.moveToNext()) mine += c.getLong(0) } }
            val gone = mine - have
            val add = (have - mine).toList()
            for (part in gone.chunked(400)) synchronized(lock) { d.execSQL("DELETE FROM $t WHERE id IN (${part.joinToString(",")})") }
            done += (have.size - add.size)
            var dim = dims[space] ?: 0
            for (part in add.chunked(400)) {
                if (stop) break
                val vs = store.vectorsOf(space, part)
                synchronized(lock) {
                    d.beginTransaction()
                    try {
                        val st = d.compileStatement("INSERT OR REPLACE INTO $t (id, v) VALUES (?, ?)")
                        for ((id, v) in vs) {
                            dim = v.size
                            val b = ByteBuffer.allocate(v.size * 4).order(ByteOrder.LITTLE_ENDIAN); b.asFloatBuffer().put(v)
                            st.clearBindings(); st.bindLong(1, id); st.bindBlob(2, b.array()); st.executeInsert()
                        }
                        st.close()
                        d.setTransactionSuccessful()
                    } finally { d.endTransaction() }
                }
                done += part.size
                state = state.copy(done = done)
            }
            if (stop) break
            if (dim == 0) synchronized(lock) { d.rawQuery("SELECT length(v) / 4 FROM $t LIMIT 1", null).use { c -> if (c.moveToFirst()) dim = c.getInt(0) } }
            if (dim == 0) continue
            synchronized(lock) {
                fun one(sql: String) = d.rawQuery(sql, null).use { it.moveToFirst() }
                one("SELECT vector_init('$t', 'v', 'type=FLOAT32,dimension=$dim,distance=DOT,normalized=1')")
                one("SELECT vector_quantize('$t', 'v')")
                one("SELECT vector_quantize_preload('$t', 'v')")
                dims[space] = dim
                synced[space] = version
            }
        }
        state = state.copy(running = false, done = done, readyAtMillis = if (stop) state.readyAtMillis else System.currentTimeMillis())
    }

    /** Stops using sqlite-vector: the copy is deleted (the index itself is not touched). */
    fun clear() {
        stop = true
        synchronized(lock) {
            db?.close(); db = null; synced.clear(); dims.clear()
            listOf("", "-wal", "-shm", "-journal").forEach { File(file.path + it).delete() }
        }
        state = State()
    }

    fun describe(): Map<String, Any?> = mapOf(
        "running" to state.running, "done" to state.done, "total" to state.total, "error" to state.error,
        "ready_spaces" to synchronized(lock) { synced.keys.toList() }, "last_scan_ms" to state.lastScanMillis,
        "file_bytes" to file.length(),
    )
}
