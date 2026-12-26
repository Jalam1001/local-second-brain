package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.database.MemoryIndexStore
import io.github.jalam1001.lsb.database.SqlIndexStore
import io.github.jalam1001.lsb.engine.ModelStatus
import io.github.jalam1001.lsb.engine.SecondBrain
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.extraction.image.ImageExtractor
import io.github.jalam1001.lsb.extraction.text.TextExtractor
import io.github.jalam1001.lsb.indexing.Indexer
import io.github.jalam1001.lsb.indexing.PictureEmbedder
import io.github.jalam1001.lsb.indexing.PictureIndexer
import io.github.jalam1001.lsb.inference.PictureModels
import io.github.jalam1001.lsb.inference.l2normalize
import io.github.jalam1001.lsb.model.Spaces
import io.github.jalam1001.lsb.retrieval.PictureModel
import io.github.jalam1001.lsb.retrieval.RetrievalConfig
import io.github.jalam1001.lsb.retrieval.Retriever
import io.github.jalam1001.lsb.retrieval.VectorSearch
import io.github.jalam1001.lsb.retrieval.VisualBounds
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** A second picture model for tests: it "knows" that a red picture is a rose, which the colour CLIP fake cannot tell. */
class FakeWemm : PictureEmbedder {
    override val dim = 4
    var calls = 0
    override fun embedPicture(img: Rgb): FloatArray {
        calls++
        var r = 0.0; var g = 0.0; var b = 0.0
        for (p in img.argb) { r += (p shr 16) and 0xff; g += (p shr 8) and 0xff; b += p and 0xff }
        return l2normalize(floatArrayOf(r.toFloat(), g.toFloat(), b.toFloat(), 0f))
    }
    fun text(t: String): FloatArray = l2normalize(when {
        "rose" in t -> floatArrayOf(1f, 0f, 0f, 0f); "grass" in t -> floatArrayOf(0f, 1f, 0f, 0f); "sky" in t -> floatArrayOf(0f, 0f, 1f, 0f)
        else -> floatArrayOf(0f, 0f, 0f, 1f)
    })
}

/** v0.4.0: WeMM as an optional picture model beside CLIP, and an optional search storage (the tester's drawings of Dec 26). */
class PictureSearchTest {
    private val bounds = VisualBounds(0.7f, 0.9f, 0.8f, 0.95f, 0.05f)

    private class Setup(val store: IndexStore, val brain: SecondBrain, val wemm: FakeWemm, val pass: PictureIndexer, val dir: File) {
        var useWemm = false
        var storage: VectorSearch? = null
    }

    private fun setup(store: IndexStore): Setup {
        val dir = Files.createTempDirectory("lsb-pics").toFile()
        File(dir, "red.png").writeText("red"); File(dir, "green.png").writeText("green"); File(dir, "blue.png").writeText("blue")
        File(dir, "note.txt").writeText("Rose garden planting notes for June.")
        val te = HashTextEncoder(); val ve = ColourVisualEncoder(); val wemm = FakeWemm()
        val pass = PictureIndexer(store, Spaces.VISUAL_WEMM, { wemm }, { ColourImages.decode(it, 448) })
        lateinit var s: Setup
        val retriever = Retriever(store, { te }, { ve }, RetrievalConfig(textLow = 0.2f, textHigh = 0.6f, visualLow = 0.7f, visualHigh = 0.9f, visualLowPlain = 0.8f, visualHighPlain = 0.95f),
            pictureModel = { if (s.useWemm) PictureModel(PictureModels.WEMM, Spaces.VISUAL_WEMM, 4, bounds) { t -> wemm.text(t) } else null },
            vectorSearch = { s.storage })
        val indexer = Indexer(store, listOf(TextExtractor(null), ImageExtractor(ColourImages)), { te }, { ve }, LocalAccess)
        val brain = SecondBrain(store, indexer, retriever, object : ModelStatus {
            override fun textReady() = true; override fun visualReady() = true; override fun describe() = emptyMap<String, Any?>()
        })
        store.addRoot(dir.absolutePath, "pics")
        brain.indexBlocking()
        s = Setup(store, brain, wemm, pass, dir)
        return s
    }

    private fun names(s: Setup, q: String) = s.brain.search(q, setOf(io.github.jalam1001.lsb.model.Category.IMAGE)).map { it.file.name }

    private fun passIndexesEveryPictureOnceAndKeepsClip(store: IndexStore) {
        val s = setup(store)
        val clipBefore = store.vectors(Spaces.VISUAL, 3).size
        assertEquals(PictureIndexer.Coverage(3, 0), s.pass.coverage())
        s.pass.run()
        assertEquals(3, s.pass.progress.done); assertFalse(s.pass.progress.running)
        assertEquals(PictureIndexer.Coverage(3, 3), s.pass.coverage())
        assertEquals(clipBefore, store.vectors(Spaces.VISUAL, 3).size, "the CLIP index is not touched")
        // Again: nothing left to do, so nothing is embedded twice.
        s.wemm.calls = 0; s.pass.run()
        assertEquals(0, s.pass.progress.total); assertEquals(0, s.wemm.calls)
        // A picture that changes is indexed again by the main pass and loses its WeMM vector; the next WeMM pass adds it back.
        File(s.dir, "green.png").writeText("blue"); File(s.dir, "green.png").setLastModified(System.currentTimeMillis() + 5000)
        s.brain.indexBlocking()
        assertEquals(PictureIndexer.Coverage(3, 2), s.pass.coverage())
        s.pass.run(); assertEquals(1, s.pass.progress.done); assertEquals(PictureIndexer.Coverage(3, 3), s.pass.coverage())
    }

    @Test fun passMemory() = passIndexesEveryPictureOnceAndKeepsClip(MemoryIndexStore())
    @Test fun passSqlite() { val db = File.createTempFile("lsb", ".db"); db.delete(); passIndexesEveryPictureOnceAndKeepsClip(SqlIndexStore(JdbcSqlDb(db))) }

    @Test fun searchUsesThePickedModelAndSwitchesBackInstantly() {
        val s = setup(MemoryIndexStore()); s.pass.run()
        assertTrue("red.png" !in names(s, "photo of a rose"), "CLIP (the fake) cannot tell a rose")
        assertEquals("clip", s.brain.retriever.lastPictureModel)
        s.useWemm = true
        assertEquals("red.png", names(s, "photo of a rose").firstOrNull(), "WeMM finds the red picture")
        assertEquals("wemm", s.brain.retriever.lastPictureModel)
        s.wemm.calls = 0
        s.useWemm = false
        assertTrue("red.png" !in names(s, "photo of a rose")); assertEquals("clip", s.brain.retriever.lastPictureModel)
        assertEquals(listOf("red.png"), names(s, "red").take(1), "CLIP still answers as before")
        assertEquals(0, s.wemm.calls, "switching back indexes nothing")
    }

    @Test fun aFailingPictureModelFallsBackToClip() {
        val store = MemoryIndexStore()
        val s = setup(store); s.pass.run()
        val r = Retriever(store, { HashTextEncoder() }, { ColourVisualEncoder() }, s.brain.retriever.config,
            pictureModel = { PictureModel(PictureModels.WEMM, Spaces.VISUAL_WEMM, 4, bounds) { throw IllegalStateException("not loaded") } })
        val q = io.github.jalam1001.lsb.retrieval.QueryParser.parse("red")
        assertEquals("red.png", r.search(q, setOf(io.github.jalam1001.lsb.model.Category.IMAGE)).first().file.name)
        assertEquals("clip", r.lastPictureModel)
    }

    @Test fun searchStorageGivesTheSameResults() {
        val s = setup(MemoryIndexStore()); s.pass.run(); s.useWemm = true
        val before = names(s, "photo of a rose") + names(s, "rose garden notes")
        var used = 0
        // An exact copy of the in-memory search, as sqlite-vector's rescored results are.
        s.storage = VectorSearch { space, dim, q, k ->
            used++
            val m = s.store.vectors(space, dim)
            (0 until m.size).map { i -> m.chunkIds[i] to (0 until dim).sumOf { j -> (m.data[i * dim + j] * q[j]).toDouble() }.toFloat() }.sortedByDescending { it.second }.take(k)
        }
        assertEquals(before, names(s, "photo of a rose") + names(s, "rose garden notes"))
        assertTrue(used > 0); assertEquals("sqlite-vector", s.brain.retriever.lastStorage)
        // A storage that is not ready (null) leaves the search to memory.
        s.storage = VectorSearch { _, _, _, _ -> null }
        assertEquals(before, names(s, "photo of a rose") + names(s, "rose garden notes")); assertEquals("standard", s.brain.retriever.lastStorage)
    }

    @Test fun stopKeepsWhatWasDoneAndTheEstimateComesAfterTwentyPictures() {
        val store = MemoryIndexStore()
        val dir = Files.createTempDirectory("lsb-many").toFile()
        repeat(30) { File(dir, "p$it.png").writeText(listOf("red", "green", "blue")[it % 3]) }
        val te = HashTextEncoder(); val ve = ColourVisualEncoder()
        val indexer = Indexer(store, listOf(ImageExtractor(ColourImages)), { te }, { ve }, LocalAccess)
        store.addRoot(dir.absolutePath, "many")
        SecondBrain(store, indexer, Retriever(store, { te }, { ve }), object : ModelStatus {
            override fun textReady() = true; override fun visualReady() = true; override fun describe() = emptyMap<String, Any?>()
        }).indexBlocking()
        var now = 0L
        lateinit var pass: PictureIndexer
        val slow = object : PictureEmbedder {
            override val dim = 4
            override fun embedPicture(img: Rgb): FloatArray { now += 30_000; if (pass.progress.done == 24) pass.cancel(); return FakeWemm().embedPicture(img) }
        }
        val seen = ArrayList<Long?>()
        pass = PictureIndexer(store, Spaces.VISUAL_WEMM, { slow }, { ColourImages.decode(it, 448) }, clock = { now })
        pass.addListener { seen += it.millisLeft }
        pass.run()
        assertTrue(pass.progress.cancelled); assertEquals(25, pass.progress.done)
        assertNull(seen.first(), "no estimate before 20 pictures are measured")
        assertNotNull(seen.last()); assertEquals(30_000L, pass.progress.millisPerPicture)
        assertEquals(PictureIndexer.Coverage(30, 25), pass.coverage(), "what was done stays")
        pass.run(); assertEquals(5, pass.progress.total, "continuing does only the rest")
        pass.clear(); assertEquals(PictureIndexer.Coverage(30, 0), pass.coverage()); assertEquals(30, store.vectors(Spaces.VISUAL, 3).size, "removing WeMM keeps CLIP")
    }

    @Test fun storeVectorHelpers() {
        val db = File.createTempFile("lsb", ".db"); db.delete()
        for (store in listOf(MemoryIndexStore(), SqlIndexStore(JdbcSqlDb(db)))) {
            val s = setup(store)
            val ids = store.chunkIdsWithVector(Spaces.VISUAL)
            assertEquals(3, ids.size)
            store.putVectors(listOf(Triple(999_999L, Spaces.VISUAL_WEMM, FloatArray(4))))
            assertTrue(store.chunkIdsWithVector(Spaces.VISUAL_WEMM).isEmpty(), "no vector for a passage that is gone")
            assertEquals(ids, store.vectorsOf(Spaces.VISUAL, ids + 999_999L).keys)
            s.pass.run(); store.deleteSpace(Spaces.VISUAL_WEMM)
            assertTrue(store.chunkIdsWithVector(Spaces.VISUAL_WEMM).isEmpty()); assertEquals(3, store.chunkIdsWithVector(Spaces.VISUAL).size)
        }
    }

    @Test fun wemmPinsAndFit() {
        assertEquals(1_352_737_440L, PictureModels.wemmBytes)
        assertTrue(PictureModels.wemmFiles.all { it.url.startsWith("https://huggingface.co/tencent/WeMM-Embedding-Omni-0.9B-GGUF/resolve/${PictureModels.WEMM_REV}/") && it.sha256.length == 64 })
        assertEquals(io.github.jalam1001.lsb.advice.PhoneAdvisor.Fit.FITS, PictureModels.wemmFit(12L shl 30))
        assertEquals(io.github.jalam1001.lsb.advice.PhoneAdvisor.Fit.TOO_LARGE, PictureModels.wemmFit(3L shl 30))
    }
}
