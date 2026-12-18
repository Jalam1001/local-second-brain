package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.database.MemoryIndexStore
import io.github.jalam1001.lsb.database.SqlIndexStore
import io.github.jalam1001.lsb.engine.ModelStatus
import io.github.jalam1001.lsb.engine.SecondBrain
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.extraction.image.ImageExtractor
import io.github.jalam1001.lsb.extraction.image.ImagePlatform
import io.github.jalam1001.lsb.extraction.text.TextExtractor
import io.github.jalam1001.lsb.indexing.Indexer
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.retrieval.RetrievalConfig
import io.github.jalam1001.lsb.retrieval.Retriever
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** "Images" are tiny text files naming a colour; the fake platform turns them into solid pixels. */
object ColourImages : ImagePlatform {
    private fun colour(location: String) = when (File(location).readText().trim()) { "red" -> 0xffff0000.toInt(); "green" -> 0xff00ff00.toInt(); "blue" -> 0xff0000ff.toInt(); else -> null }
    override fun metadata(location: String) = if (colour(location) != null) mapOf("width" to "8", "height" to "8") else emptyMap()
    override fun decode(location: String, minShortSide: Int) = colour(location)?.let { c -> Rgb(8, 8, IntArray(64) { c }) }
}

class PipelineTest {
    private fun brain(store: IndexStore): SecondBrain {
        val te = HashTextEncoder(); val ve = ColourVisualEncoder()
        val indexer = Indexer(store, listOf(TextExtractor(null), ImageExtractor(ColourImages)), { te }, { ve }, LocalAccess)
        val retriever = Retriever(store, { te }, { ve }, RetrievalConfig(textLow = 0.2f, textHigh = 0.6f, visualLow = 0.7f, visualHigh = 0.9f, visualLowPlain = 0.8f, visualHighPlain = 0.95f))
        return SecondBrain(store, indexer, retriever, object : ModelStatus {
            override fun textReady() = true; override fun visualReady() = true; override fun describe() = emptyMap<String, Any?>()
        })
    }

    @Test fun memoryStore() = indexSearchIncrementalAndPreservation { MemoryIndexStore() }

    @Test fun sqliteStore() {
        val db = File.createTempFile("lsb", ".db"); db.delete()
        indexSearchIncrementalAndPreservation { SqlIndexStore(JdbcSqlDb(db)) }
    }

    @Test fun sqlitePersistsAcrossRestart() {
        val dir = Files.createTempDirectory("lsb").toFile()
        File(dir, "a.txt").writeText("Claude Shannon founded information theory with the entropy of a source.")
        File(dir, "b.txt").writeText("Sourdough bread needs a starter and a long proof.")
        val dbFile = File.createTempFile("lsb", ".db"); dbFile.delete()
        JdbcSqlDb(dbFile).use { db ->
            val store = SqlIndexStore(db); store.addRoot(dir.absolutePath, "t")
            brain(store).indexBlocking()
        }
        JdbcSqlDb(dbFile).use { db ->
            val store = SqlIndexStore(db)
            val b = brain(store)
            assertEquals(2, store.stats().files)
            assertEquals("a.txt", b.query("Find documents discussing information theory").hits.first().file.name)
            assertTrue(store.keywordSearch(listOf("entrop"), 5).isNotEmpty())
            b.indexBlocking()
            assertEquals(0, b.progress().added); assertEquals(2, b.progress().unchanged)
        }
    }

    private fun indexSearchIncrementalAndPreservation(newStore: () -> IndexStore) {
        val dir = Files.createTempDirectory("lsb").toFile()
        File(dir, "n1.txt").writeText("Backpropagation trains neural networks by gradient descent over layers of neurons.")
        File(dir, "n2.md").writeText("# Garden\nTomatoes need sun and water.")
        File(dir, "p1.jpg").writeText("red")
        File(dir, "p2.jpg").writeText("blue")
        File(dir, "bad.jpg").writeText("not an image")
        File(dir, "x.xyz").writeText("?")
        val before = dir.listFiles()!!.associate { it.name to it.readBytes().contentHashCode() }

        val store = newStore()
        store.addRoot(dir.absolutePath, "test")
        val b = brain(store)
        b.indexBlocking()
        val p = b.progress()
        assertEquals(6, p.scanned); assertEquals(4, p.indexed); assertEquals(1, p.failed); assertEquals(1, p.unsupported)

        val r = b.query("Find everything I have about neural networks")
        assertTrue(r.found)
        assertEquals("n1.txt", r.hits.first().file.name)
        assertEquals(File(dir, "n1.txt").absolutePath, r.hits.first().file.location)

        val img = b.search("show me pictures of something red")
        assertEquals(listOf("p1.jpg"), img.map { it.file.name })
        assertTrue(img.all { it.file.category == Category.IMAGE })

        val none = b.query("quantum chromodynamics lattice")
        assertTrue(!none.found && none.hits.isEmpty())
        assertTrue("could not find" in none.answer)

        val loc = b.query("Find everything I have about neural networks").let { b.query("Show me the original location of this information") }
        assertTrue(loc.aboutPrevious && dir.absolutePath in loc.answer)

        // Incremental: nothing changed -> nothing reprocessed.
        b.indexBlocking()
        assertEquals(6, b.progress().unchanged + b.progress().modified)
        assertEquals(0, b.progress().added)

        // Add, modify, delete.
        File(dir, "n3.txt").writeText("Carl Jung described archetypes and the collective unconscious.")
        File(dir, "n2.md").writeText("# Garden\nTomatoes need sun, water and compost.")
        File(dir, "n2.md").setLastModified(System.currentTimeMillis() + 5000)
        File(dir, "p2.jpg").delete()
        b.indexBlocking()
        assertEquals(1, b.progress().added); assertEquals(1, b.progress().removed); assertTrue(b.progress().modified >= 1)
        assertEquals("n3.txt", b.query("What information do I have about Carl Jung?").hits.first().file.name)
        assertTrue(store.fileByLocation(File(dir, "p2.jpg").absolutePath) == null)

        // Originals untouched (except the ones the test itself changed).
        dir.listFiles()!!.filter { it.name in before && it.name != "n2.md" }.forEach {
            assertEquals(before[it.name], it.readBytes().contentHashCode(), it.name)
        }
        assertEquals(IndexStatus.FAILED, store.fileByLocation(File(dir, "bad.jpg").absolutePath)!!.status)
    }
}
