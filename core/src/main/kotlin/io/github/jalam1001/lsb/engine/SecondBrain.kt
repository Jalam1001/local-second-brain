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
import io.github.jalam1001.lsb.rag.LanguageModel
import io.github.jalam1001.lsb.rag.Rag
import io.github.jalam1001.lsb.rag.RagAnswer
import io.github.jalam1001.lsb.retrieval.Answer
import io.github.jalam1001.lsb.retrieval.Hit
import io.github.jalam1001.lsb.retrieval.ParsedQuery
import io.github.jalam1001.lsb.retrieval.QueryParser
import io.github.jalam1001.lsb.retrieval.Retriever
import java.io.File
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors

/** Who writes the answer text. */
enum class AnswerMode(val label: String) {
    /** The local language model when one is installed, otherwise the summary. */
    AUTO("auto"),
    /** The local language model; falls back to the summary (with a note) when none is installed. */
    LLM("llm"),
    /** The summary of what was found and where, without the language model. */
    SUMMARY("summary");

    companion object { fun parse(s: String?) = entries.firstOrNull { it.label.equals(s?.trim(), true) } }
}

/** Answer to a natural-language query. */
data class QueryResult(
    val query: String,
    val parsed: ParsedQuery,
    /** The answer shown to the person: written by the language model, or the summary. */
    val answer: String,
    val found: Boolean,
    val hits: List<Hit>,
    val tookMillis: Long,
    /** True when the answer is about the previous result set ("where is this stored?"). */
    val aboutPrevious: Boolean = false,
    /** "llm" when the local language model wrote [answer], "summary" otherwise. */
    val answerKind: String = "summary",
    /** The summary of what was found and where; always present. */
    val summary: String = answer,
    /** Details of the language model's answer when it wrote one. */
    val rag: RagAnswer? = null,
    /** Why the language model was not used when it was asked for. */
    val llmNote: String? = null,
    val retrievalMillis: Long = tookMillis,
    /** Folder mode: the folder listed, and its pictures that have no description yet. */
    val folder: String? = null,
    val undescribed: List<Long> = emptyList(),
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
    /** The installed local language model, or null when none is installed (retrieval still works). */
    var languageModel: () -> LanguageModel? = { null },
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
        indexer.markQueued()
        worker.submit { pruneOutsideRoots(); indexer.run(sources, queued = true); pruneOutsideRoots() }
        return true
    }

    /** Runs indexing on the calling thread (tests, scripts). */
    fun indexBlocking() {
        pruneOutsideRoots()
        val sources = store.roots().filter { it.enabled }.map(sourceFor)
        indexer.run(sources)
        pruneOutsideRoots()
    }

    /**
     * Folder mode: lists every indexed file of the folder the request names (or the only listed
     * folder) and describes each from what the index holds. Up to [describePictures] pictures
     * without a description are described first.
     */
    private fun folderQuery(text: String, q: io.github.jalam1001.lsb.retrieval.ParsedQuery, req: FolderMode.Request, categories: Set<Category>?,
                            conversation: String, describePictures: Int, t0: Long): QueryResult {
        val r = req.copy(categories = categories ?: req.categories)
        val all = store.files(limit = 1_000_000)
        return when (val where = FolderMode.resolve(store, r, all)) {
            is FolderMode.Resolved.Ask -> QueryResult(text, q, where.text, false, emptyList(), System.currentTimeMillis() - t0, answerKind = "folder")
            is FolderMode.Resolved.Folder -> {
                var listing = FolderMode.list(store, r, where.path, all)
                if (describePictures > 0 && listing.undescribed.isNotEmpty()) {
                    listing.undescribed.take(describePictures).forEach { describePicture(it.id) }
                    listing = FolderMode.list(store, r, where.path, store.files(limit = 1_000_000))
                }
                if (listing.hits.isNotEmpty()) previous[conversation] = listing.hits
                QueryResult(text, q, FolderMode.summary(listing), listing.files.isNotEmpty(), listing.hits, System.currentTimeMillis() - t0,
                    answerKind = "folder", folder = where.path, undescribed = listing.undescribed.map { it.id })
            }
            is FolderMode.Resolved.All -> {
                var ls = FolderMode.listAll(store, r, where.paths, all)
                val und = ls.flatMap { it.undescribed }
                if (describePictures > 0 && und.isNotEmpty()) {
                    und.take(describePictures).forEach { describePicture(it.id) }
                    ls = FolderMode.listAll(store, r, where.paths, store.files(limit = 1_000_000))
                }
                val hits = ls.flatMap { it.hits }
                if (hits.isNotEmpty()) previous[conversation] = hits
                QueryResult(text, q, FolderMode.summaryAll(ls), hits.isNotEmpty(), hits, System.currentTimeMillis() - t0,
                    answerKind = "folder", folder = where.paths.joinToString(", "), undescribed = ls.flatMap { it.undescribed }.map { it.id })
            }
        }
    }

    /**
     * Removes a folder from the list and takes its files (with their passages and vectors) out of
     * the index, unless another listed folder still holds them. Returns how many files were dropped.
     */
    fun removeRoot(id: Long): Int {
        store.removeRoot(id)
        return pruneOutsideRoots()
    }

    /**
     * Drops indexed files that are under no listed folder: a folder removed while it was being
     * indexed, and entries left by versions before 0.2.0, which kept a removed folder's files
     * (phone test of v0.2.0: 80 files indexed with one folder of 39 listed). Run at start-up and
     * around every indexing run. Returns how many files were dropped.
     */
    @Synchronized fun pruneOutsideRoots(): Int {
        val roots = store.roots().map { it.location.trimEnd('/') }
        val stale = store.knownStates().keys.filter { loc -> roots.none { r -> loc == r || loc.startsWith("$r/") } }
        return if (stale.isEmpty()) 0 else store.removeLocations(stale)
    }

    fun cancelIndexing() = indexer.cancel()

    fun search(text: String, categories: Set<Category>? = null, limit: Int = 20): List<Hit> {
        val q = QueryParser.parse(text)
        return retriever.search(q, categories ?: q.categories, limit)
    }

    fun query(
        text: String,
        conversation: String = "default",
        categories: Set<Category>? = null,
        limit: Int = 20,
        mode: AnswerMode = AnswerMode.AUTO,
        onText: ((String) -> Boolean)? = null,
        /** Describe up to this many of the first picture results that have no description yet, then search again. */
        describePictures: Int = 0,
    ): QueryResult {
        val t0 = System.currentTimeMillis()
        val q = QueryParser.parse(text)
        val prev = previous[conversation]
        if (q.refersToPrevious && prev != null && prev.isNotEmpty()) {
            val lines = prev.joinToString("; ") { "${it.file.name} is at ${it.file.location}" }
            return QueryResult(text, q, "The previous results are stored here: $lines.", true, prev, System.currentTimeMillis() - t0, aboutPrevious = true)
        }
        FolderMode.parse(text)?.let { req -> return folderQuery(text, q, req, categories, conversation, describePictures, t0) }
        var hits = if (q.needsTopic) emptyList() else retriever.search(q, categories ?: q.categories, limit)
        if (describePictures > 0) {
            val todo = hits.take(describePictures).filter { h -> h.file.category == Category.IMAGE && h.evidence.none { it.chunk.locator == Indexer.DESCRIPTION } }
            if (todo.map { describePicture(it.file.id) }.any { it != null }) hits = retriever.search(q, categories ?: q.categories, limit)
        }
        val stats = store.stats()
        val composed = Answer.compose(q, hits, indexEmpty = stats.files == 0, modelsMissing = !models.textReady())
        if (hits.isNotEmpty()) previous[conversation] = hits
        val base = QueryResult(text, q, composed.text, composed.found, hits, System.currentTimeMillis() - t0)
        return if (mode == AnswerMode.SUMMARY) base else writeAnswer(base, mode, onText)
    }

    /**
     * Has the local language model write the answer for a result that retrieval already produced.
     * Nothing is generated when retrieval found nothing: the "not found" answer stays as it is,
     * so the model cannot invent files.
     */
    fun writeAnswer(r: QueryResult, mode: AnswerMode = AnswerMode.AUTO, onText: ((String) -> Boolean)? = null): QueryResult {
        // A folder listing is written from the index itself, one line per file; no model is needed.
        if (mode == AnswerMode.SUMMARY || r.aboutPrevious || r.hits.isEmpty() || r.answerKind == "folder") return r
        val lm = runCatching { languageModel() }.getOrNull()
            ?: return if (mode == AnswerMode.LLM) r.copy(llmNote = "no local language model is installed; the summary is shown instead") else r
        if (r.hits.all { it.score < Answer.WEAK })
            return r.copy(llmNote = "nothing clearly matches the question, so the answer model was not asked; the closest results are shown")
        // The model reads text only; when every match is a picture or video found by its look, it has nothing to read.
        if (r.hits.take(Rag.Limits().maxSources).all { h ->
                h.file.category in setOf(Category.IMAGE, Category.VIDEO) &&
                    h.evidence.none { it.chunk.text.isNotBlank() && it.chunk.sourceType != io.github.jalam1001.lsb.model.SourceType.METADATA } })
            return r.copy(llmNote = "the matching files are pictures or videos with no description or readable text yet, so the summary of what you have and where is shown")
        val t0 = System.currentTimeMillis()
        return try {
            val a = Rag.answer(lm, r.parsed, r.hits, onText = onText)
            if (a.saysNotFound && r.hits.first().score >= STRONG_MATCH)
                return r.copy(rag = a, llmNote = "the answer model said it could not find this, although the search found closely matching files; the summary of what you have and where is shown instead",
                    tookMillis = r.retrievalMillis + (System.currentTimeMillis() - t0))
            r.copy(answer = a.text, answerKind = "llm", rag = a, tookMillis = r.retrievalMillis + (System.currentTimeMillis() - t0))
        } catch (e: Throwable) {
            r.copy(llmNote = "the language model failed: ${e.message ?: e.javaClass.simpleName}; the summary is shown instead")
        }
    }

    fun file(id: Long): FileRecord? = store.file(id)

    /** A short description of what a picture shows, written now if it has none yet; null when no picture model is ready. */
    fun describePicture(fileId: Long): String? = indexer.describeFile(fileId)

    companion object {
        /** Retrieval confidence above which a "not found" from the answer model is treated as the model's mistake. */
        const val STRONG_MATCH = 0.6f
    }
}
