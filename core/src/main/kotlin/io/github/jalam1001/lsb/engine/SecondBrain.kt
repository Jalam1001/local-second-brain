package io.github.jalam1001.lsb.engine

import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.database.Root
import io.github.jalam1001.lsb.database.Stats
import io.github.jalam1001.lsb.discovery.LocalFileSource
import io.github.jalam1001.lsb.discovery.StorageSource
import io.github.jalam1001.lsb.indexing.IndexProgress
import io.github.jalam1001.lsb.indexing.Indexer
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.retrieval.Answer
import io.github.jalam1001.lsb.retrieval.Hit
import io.github.jalam1001.lsb.retrieval.ParsedQuery
import io.github.jalam1001.lsb.retrieval.QueryParser
import io.github.jalam1001.lsb.retrieval.Retriever
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Answer to a natural-language query. */
data class QueryResult(
    val query: String,
    val parsed: ParsedQuery,
    val answer: String,
    val found: Boolean,
    val hits: List<Hit>,
    val tookMillis: Long,
    /** True when the answer is about the previous result set ("where is this stored?"). */
    val aboutPrevious: Boolean = false,
)

/** Information about installed models, provided by the platform. */
interface ModelStatus {
    fun textReady(): Boolean
    fun visualReady(): Boolean
    fun describe(): Map<String, Any?>
}

/**
 * The single engine shared by the graphical interface and the REST API
 * (PRD section 12: both use the same retrieval engine).
 */
class SecondBrain(
    val store: IndexStore,
    val indexer: Indexer,
    val retriever: Retriever,
    val models: ModelStatus,
    private val sourceFor: (Root) -> StorageSource = { LocalFileSource(File(it.location), id = "local:${it.location}", label = it.label) },
) {
    private val worker = Executors.newSingleThreadExecutor { r -> Thread(r, "lsb-indexer").apply { isDaemon = true } }
    private val previous = ConcurrentHashMap<String, List<Hit>>()
    val startedAtMillis = System.currentTimeMillis()

    fun progress(): IndexProgress = indexer.progress
    fun stats(): Stats = store.stats()
    fun roots(): List<Root> = store.roots()

    /** Starts an indexing run in the background. Returns false if one is already running. */
    @Synchronized fun startIndexing(rootIds: Set<Long>? = null): Boolean {
        if (indexer.progress.running) return false
        val roots = store.roots().filter { it.enabled && (rootIds == null || it.id in rootIds) }
        val sources = roots.map(sourceFor)
        // Mark as running immediately so callers polling progress see the run.
        worker.submit { indexer.run(sources) }
        return true
    }

    /** Runs indexing on the calling thread (tests, scripts). */
    fun indexBlocking() {
        val sources = store.roots().filter { it.enabled }.map(sourceFor)
        indexer.run(sources)
    }

    fun cancelIndexing() = indexer.cancel()

    fun search(text: String, categories: Set<Category>? = null, limit: Int = 20): List<Hit> {
        val q = QueryParser.parse(text)
        return retriever.search(q, categories ?: q.categories, limit)
    }

    fun query(text: String, conversation: String = "default", categories: Set<Category>? = null, limit: Int = 20): QueryResult {
        val t0 = System.currentTimeMillis()
        val q = QueryParser.parse(text)
        val prev = previous[conversation]
        if (q.refersToPrevious && prev != null && prev.isNotEmpty()) {
            val lines = prev.joinToString("; ") { "${it.file.name} is at ${it.file.location}" }
            return QueryResult(text, q, "The previous results are stored here: $lines.", true, prev, System.currentTimeMillis() - t0, aboutPrevious = true)
        }
        val hits = retriever.search(q, categories ?: q.categories, limit)
        val stats = store.stats()
        val composed = Answer.compose(q, hits, indexEmpty = stats.files == 0, modelsMissing = !models.textReady())
        if (hits.isNotEmpty()) previous[conversation] = hits
        return QueryResult(text, q, composed.text, composed.found, hits, System.currentTimeMillis() - t0)
    }

    fun file(id: Long): FileRecord? = store.file(id)
}
