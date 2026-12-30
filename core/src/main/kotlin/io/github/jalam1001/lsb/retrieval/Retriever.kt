package io.github.jalam1001.lsb.retrieval

import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.extraction.image.ImageExtractor
import io.github.jalam1001.lsb.indexing.Indexer
import io.github.jalam1001.lsb.database.Keywords
import io.github.jalam1001.lsb.database.VectorMatrix
import io.github.jalam1001.lsb.inference.TextEncoder
import io.github.jalam1001.lsb.inference.VisualEncoder
import io.github.jalam1001.lsb.inference.l2normalize
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.model.Spaces

/** Thresholds for deciding relevance. Defaults were calibrated with tools/verify/calibrate.py on raw scores from the emulator run over the controlled test collection (docs/benchmarks.md). */
data class RetrievalConfig(
    /** Text (MiniLM) cosine at which a passage starts to count as relevant, and at which it is certainly relevant. */
    val textLow: Float = 0.30f,
    val textHigh: Float = 0.55f,
    /**
     * Lower bound for descriptions the app wrote itself (pictures). They all share wording such as
     * "a photo of", which lifts every picture a little toward any request, so they must match more
     * closely than text taken from the file (v0.1.1 run: an unrelated "Eiffel Tower" request reached 0.30).
     */
    val generatedLow: Float = 0.33f,
    /** CLIP text-to-image cosine bounds when the request is about pictures or video ("photos of ...", "screenshots ..."). */
    val visualLow: Float = 0.24f,
    val visualHigh: Float = 0.30f,
    /**
     * Stricter bounds for requests that name only a topic ("what do I have about X"). CLIP gives every
     * picture a similarity of 0.2 to 0.28 with almost any phrase, so a topic-only request should match a
     * picture only when the picture clearly shows the topic.
     */
    val visualLowPlain: Float = 0.32f,
    val visualHighPlain: Float = 0.38f,
    /** A visual hit must also be within this margin of the best visual hit for the query. */
    val visualMargin: Float = 0.045f,
    /** Minimum share of query terms a keyword-only hit must contain. */
    val keywordCoverage: Float = 0.99f,
    val maxResults: Int = 20,
    /**
     * Relevance cutoff: results below it are not shown at all (first phone test of v0.1.1: "rose picture"
     * also showed a different flower at 0.15, second behind the right rose). The best result is
     * always kept, marked as a weak match when it is below [Answer.WEAK]: the full emulator run of
     * v0.2.0 showed that a floor of 0.15 for it hid the only food photo ("pictures of food") and
     * the only kitten ("a kitten"), which match at lower confidence.
     */
    val minScore: Float = 0.25f,
    val minScoreBest: Float = 0f,
)

/** Why a file matched: one piece of evidence with its provenance. */
data class Evidence(
    val chunk: Chunk,
    /** "semantic_text", "visual", or "keyword". */
    val matchedBy: String,
    val similarity: Float,
)

data class Hit(
    val file: FileRecord,
    val score: Float,
    val evidence: List<Evidence>,
)

data class SearchTimings(val encodeMillis: Long, val searchMillis: Long)

/** Where a picture model's similarities sit, mapped onto the 0..1 confidence scale like [RetrievalConfig]'s CLIP bounds. */
data class VisualBounds(val low: Float, val high: Float, val lowPlain: Float, val highPlain: Float, val margin: Float)

/**
 * A picture model used for how pictures look instead of CLIP (v0.4.0: WeMM-Embedding-Omni 0.9B, picked by the person).
 * Its vectors are in their own [space]; CLIP's stay where they are. [encodeQuery] gets the request as it was typed.
 */
class PictureModel(val id: String, val space: String, val dim: Int, val bounds: VisualBounds, val encodeQuery: (String) -> FloatArray)

/** Finds the [k] nearest vectors of a space, best first; null when it cannot, and the in-memory search is used (v0.4.0: sqlite-vector). */
fun interface VectorSearch { fun topK(space: String, dim: Int, q: FloatArray, k: Int): List<Pair<Long, Float>>? }

/**
 * Retrieval and ranking engine (PRD section 11, item 8): hybrid search over
 * the TEXT space (MiniLM), the VISUAL space (CLIP) and the keyword index,
 * grouped per file. Scores from different spaces are mapped onto a common
 * 0..1 confidence scale before being combined.
 */
class Retriever(
    private val store: IndexStore,
    private val textEncoder: () -> TextEncoder?,
    private val visualEncoder: () -> VisualEncoder?,
    var config: RetrievalConfig = RetrievalConfig(),
    /** The picked picture model when it is not CLIP and its index is complete; null uses CLIP, as before v0.4.0. */
    private val pictureModel: () -> PictureModel? = { null },
    /** The picked search storage when it is not the built-in one; null searches in memory, as before v0.4.0. */
    private val vectorSearch: () -> VectorSearch? = { null },
    /** Chunks search may use; v0.5.0 leaves out spoken words while Spoken words is Off (they are kept, as WeMM's index is). */
    private val usable: () -> (Chunk) -> Boolean = { { true } },
) {
    /** The picture model the last search used for how pictures look ("clip" or the picked model's id). */
    @Volatile var lastPictureModel: String = "clip"; private set
    /** Whether the last search's vectors were found by the picked search storage. */
    @Volatile var lastStorage: String = "standard"; private set
    private var cacheVersion = -1L
    private val cache = HashMap<String, VectorMatrix>()

    @Synchronized private fun matrix(space: String, dim: Int): VectorMatrix {
        val v = store.version()
        if (v != cacheVersion) { cache.clear(); cacheVersion = v }
        return cache.getOrPut(space) { store.vectors(space, dim) }
    }

    /** Raw per-file similarity scores, exposed for the evaluation harness. */
    data class Scores(val text: Map<Long, Pair<Long, Float>>, val visual: Map<Long, Pair<Long, Float>>, val keyword: Map<Long, Pair<Long, Float>>,
                      /** The picked picture model's bounds when [visual] came from it, else null (CLIP's are in [config]). */
                      val bounds: VisualBounds? = null)

    var lastTimings: SearchTimings? = null; private set

    /**
     * A request for pictures only ("photos of a rose", or any request with the Pictures filter) is about
     * what the pictures show: they match by their look and by the description the app wrote, not by
     * words read in them or their file name (phone test of v0.2.0: "rose" also found pages and
     * screenshots with the word rose in them). Requests for screenshots, posters or scans keep the
     * text read in them, since that is what they show.
     */
    fun byLook(q: ParsedQuery, categories: Set<Category>) = categories == setOf(Category.IMAGE) && !q.textInPictures

    /**
     * A picture that is mostly text (a photo of a page, a screenshot), judged by the words read in it.
     * Its description quotes those words ("a page titled The Rose Garden"), so for a request about
     * how things look it can match only by its look.
     */
    private fun pictureText(fileId: Long) = store.chunksOf(fileId).filter { it.locator == ImageExtractor.TEXT_IN_PICTURE }.joinToString(" ") { it.text }
    private fun description(fileId: Long) = store.chunksOf(fileId).filter { it.locator == Indexer.DESCRIPTION }.joinToString(" ") { it.text }
    private fun mostlyText(text: String) = text.split(Regex("\\s+")).count { w -> w.count(Char::isLetter) >= 2 } >= TEXT_PICTURE_WORDS

    fun scores(q: ParsedQuery, looks: Boolean = false): Scores {
        val t0 = System.nanoTime()
        val te = textEncoder()
        val pm = runCatching { pictureModel() }.getOrNull()
        // The picked picture model reads the whole request (step 2 of v0.4.0 measured it that way); if it fails, CLIP answers.
        val qPm = pm?.let { m -> runCatching { m.encodeQuery(q.original) }.getOrNull()?.takeIf { it.size == m.dim }?.let { l2normalize(it.copyOf()) } }
        val ve = if (qPm == null) visualEncoder() else null
        val qText = te?.encode(listOf(q.subject))?.first()
        val qVis = qPm ?: ve?.let { enc ->
            val vs = enc.encodeText(listOf(q.visualPhrase, q.subject))
            // Average the phrase and the bare subject (a light prompt ensemble).
            val v = FloatArray(vs[0].size) { (vs[0][it] + vs[1][it]) / 2f }
            l2normalize(v)
        }
        lastPictureModel = if (qPm != null) pm!!.id else "clip"
        val t1 = System.nanoTime()
        val vs = runCatching { vectorSearch() }.getOrNull()
        var usedStorage = false
        fun nearest(space: String, dim: Int, qv: FloatArray, k: Int): List<Pair<Long, Float>> {
            vs?.let { s -> runCatching { s.topK(space, dim, qv, k) }.getOrNull()?.let { usedStorage = true; return it } }
            return topK(matrix(space, dim), qv, k)
        }
        // A request about looks matches pictures by their description, and by the words read in them only when there are a
        // few (a card saying "Happy birthday" is a birthday card); search() leaves those out when they name the thing asked for.
        val ok = usable()
        val allow: (Chunk) -> Boolean = if (looks) { c -> c.locator == Indexer.DESCRIPTION || c.locator == ImageExtractor.TEXT_IN_PICTURE } else { c -> ok(c) }
        val text = if (qText != null) bestPerFile(nearest(Spaces.TEXT, te.dim, qText, if (looks) 3000 else 300), allow) else emptyMap()
        val visual = when {
            qPm != null -> bestPerFile(nearest(pm!!.space, pm.dim, qPm, 300))
            qVis != null && ve != null -> bestPerFile(nearest(Spaces.VISUAL, ve.dim, qVis, 300))
            else -> emptyMap()
        }
        lastStorage = if (usedStorage) "sqlite-vector" else "standard"
        val bounds = if (qPm != null) pm!!.bounds else null
        val terms = Keywords.queryTerms(q.subject)
        val kwRaw = store.keywordSearch(terms, 300)
        val kw = HashMap<Long, Pair<Long, Float>>()
        if (terms.isNotEmpty()) {
            val chunks = store.chunks(kwRaw.map { it.first })
            for ((cid, _) in kwRaw) {
                val c = chunks[cid] ?: continue
                if (!allow(c)) continue
                val toks = Keywords.tokens(c.text)
                val covered = terms.count { t -> toks.any { it.startsWith(t) } }.toFloat() / terms.size
                val prev = kw[c.fileId]
                if (prev == null || covered > prev.second) kw[c.fileId] = cid to covered
            }
        }
        lastTimings = SearchTimings((t1 - t0) / 1_000_000, (System.nanoTime() - t1) / 1_000_000)
        return Scores(text, visual, kw, bounds)
    }

    private fun topK(m: VectorMatrix, q: FloatArray, k: Int): List<Pair<Long, Float>> {
        if (m.size == 0) return emptyList()
        val sims = FloatArray(m.size)
        val d = m.dim
        for (i in 0 until m.size) {
            var s = 0f
            val base = i * d
            for (j in 0 until d) s += m.data[base + j] * q[j]
            sims[i] = s
        }
        return sims.indices.sortedByDescending { sims[it] }.take(k).map { m.chunkIds[it] to sims[it] }
    }

    private fun bestPerFile(hits: List<Pair<Long, Float>>, allow: (Chunk) -> Boolean = { true }): Map<Long, Pair<Long, Float>> {
        val chunks = store.chunks(hits.map { it.first })
        val best = HashMap<Long, Pair<Long, Float>>()
        for ((cid, s) in hits) {
            val ch = chunks[cid] ?: continue
            if (!allow(ch)) continue
            val fid = ch.fileId
            if ((best[fid]?.second ?: -2f) < s) best[fid] = cid to s
        }
        return best
    }

    private fun conf(s: Float, low: Float, high: Float) = ((s - low) / (high - low)).coerceIn(0f, 1f)

    fun search(q: ParsedQuery, categories: Set<Category> = q.categories, limit: Int = config.maxResults): List<Hit> {
        val looks = byLook(q, categories)
        val sc = scores(q, looks)
        val c = config
        val terms = if (looks) Keywords.queryTerms(q.subject) else emptyList()
        // Pictures of text whose words name what was asked for are left out of a request about looks, before
        // the best look is taken, so that a page saying "rose" does not set the bar for real rose photos.
        // Pictures with the asked-for word read in them (v0.4.0, the rose fix: a birthday card saying "Rose" came up for
        // "photo of a rose"). Mostly text: left out. A few words: they match only by their look, and only when it beats
        // every picture without the word, since the picture model reads the word too and the description quotes it.
        // Pictures whose own words are the request, read in the same order (the tester's S26, Dec 26: "on-device AI test"
        // with the Pictures filter found nothing, though a picture of his says "On-Device AI Test"). Asking for a picture by
        // the words printed on it is asking for that picture, so it is found by those words. One word is not enough:
        // "rose" still leaves out a page or a card that says Rose.
        val quoted = if (looks && terms.size >= 2) sc.text.keys.union(sc.keyword.keys).union(sc.visual.keys).filter { fid ->
            store.file(fid)?.category == Category.IMAGE && Keywords.hasPhrase(pictureText(fid), terms)
        }.toSet() else emptySet()
        val worded = if (looks) sc.visual.keys.union(sc.text.keys).mapNotNull { fid ->
            if (store.file(fid)?.category != Category.IMAGE || fid in quoted) return@mapNotNull null
            val t = pictureText(fid)
            val read = Keywords.tokens(t)
            val inText = terms.filter { term -> read.any { it.startsWith(term) } }
            if (inText.isEmpty()) return@mapNotNull null
            if (mostlyText(t)) return@mapNotNull fid to true
            // A few words: what the request asks for is its last word ("a red rose" asks for a rose, "a birthday card"
            // for a card). When that word is read in the picture, the picture only names it. The description can't
            // settle it: on the emulator it said "red" and left out "card" (verify run 51889509423).
            val head = terms.lastOrNull()
            if (head != null && head in inText) fid to false else null
        }.toMap() else emptyMap()
        val named = worded.filterValues { it }.keys
        val fewWords = worded.filterValues { !it }.keys
        val bestVisual = sc.visual.filterKeys { it !in worded }.values.maxOfOrNull { it.second } ?: 0f
        // A request limited to pictures or videos (by its words or by the Images and Video filters) is about how things look;
        // one limited to them or to Audio is about what the files hold, which the picture model's vectors carry (v0.4.0:
        // WeMM listens to sound files; CLIP has no vectors for them, so for CLIP nothing changes).
        val visual = q.visualIntent || (categories.isNotEmpty() && categories.all { it == Category.IMAGE || it == Category.VIDEO || it == Category.AUDIO })
        val b = sc.bounds ?: VisualBounds(c.visualLow, c.visualHigh, c.visualLowPlain, c.visualHighPlain, c.visualMargin)
        val (vLow, vHigh) = if (visual) b.low to b.high else b.lowPlain to b.highPlain
        val fileIds = sc.text.keys + sc.visual.keys + sc.keyword.keys
        val chunkIds = (sc.text.values + sc.visual.values + sc.keyword.values).map { it.first }
        val chunks = store.chunks(chunkIds)
        val hits = ArrayList<Hit>()
        for (fid in fileIds) {
            val file = store.file(fid) ?: continue
            if (file.status != IndexStatus.INDEXED) continue
            if (categories.isNotEmpty() && file.category !in categories) continue
            // A picture of text (a page, a notice) whose words name what was asked for: the picture model
            // reads written words too, so its look matches the word, not the thing (emulator run of
            // v0.2.0: a photo of a page titled "The Rose Garden" came second for "photo of a red rose").
            // Other pictures of text match only by their look: their description quotes their words.
            val picText = if (looks && file.category == Category.IMAGE) pictureText(fid) else ""
            if (fid in named) continue
            if (fid in fewWords && (sc.visual[fid]?.second ?: -2f) <= bestVisual) continue
            val textPicture = ((picText.isNotEmpty() && mostlyText(picText)) || fid in fewWords) && fid !in quoted
            val ev = ArrayList<Evidence>()
            var score = 0f
            sc.text[fid]?.takeUnless { textPicture }?.let { (cid, s) ->
                val low = if (chunks[cid]?.sourceType == io.github.jalam1001.lsb.model.SourceType.GENERATED) c.generatedLow else c.textLow
                val conf = conf(s, low, c.textHigh)
                if (conf > 0f) { score = maxOf(score, conf); chunks[cid]?.let { ev += Evidence(it, "semantic_text", s) } }
            }
            sc.visual[fid]?.let { (cid, s) ->
                val conf = conf(s, vLow, vHigh)
                if (conf > 0f && s >= bestVisual - b.margin) { score = maxOf(score, conf); chunks[cid]?.let { ev += Evidence(it, "visual", s) } }
            }
            sc.keyword[fid]?.takeUnless { textPicture }?.let { (cid, cov) ->
                if (cov >= c.keywordCoverage) {
                    score = maxOf(score, 0.35f) + 0.1f
                    if (ev.none { it.chunk.id == cid }) chunks[cid]?.let { ev += Evidence(it, "keyword", cov) }
                }
            }
            if (ev.isNotEmpty() && score > 0f) hits += Hit(file, score.coerceAtMost(1f), ev.sortedByDescending { it.similarity })
        }
        return hits.sortedWith(compareByDescending<Hit> { it.score }.thenBy { it.file.name })
            .filterIndexed { i, h -> h.score >= c.minScore || (i == 0 && h.score >= c.minScoreBest) }
            .take(limit).map(::withPictureText)
    }

    /**
     * A picture found by its look still has its description and the text read from it attached,
     * so results can show what the picture is and the answer model can read it.
     */
    private fun withPictureText(h: Hit): Hit {
        if (h.file.category != Category.IMAGE) return h
        val have = h.evidence.map { it.chunk.id }.toSet()
        val extra = store.chunksOf(h.file.id).filter { it.id !in have && it.text.isNotBlank() &&
            (it.locator == Indexer.DESCRIPTION || it.locator == ImageExtractor.TEXT_IN_PICTURE) }
            .sortedBy { if (it.locator == Indexer.DESCRIPTION) 0 else 1 }.take(2)
        if (extra.isEmpty()) return h
        val matched = h.evidence.filter { it.chunk.text.isNotBlank() }
        val looks = h.evidence.filter { it.chunk.text.isBlank() }
        return h.copy(evidence = matched + extra.map { Evidence(it, "attached", 0f) } + looks)
    }

    companion object {
        /** Words read in a picture from which it counts as a picture of text. */
        const val TEXT_PICTURE_WORDS = 6
    }
}
