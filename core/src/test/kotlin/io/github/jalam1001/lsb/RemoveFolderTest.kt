package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.database.MemoryIndexStore
import io.github.jalam1001.lsb.database.SqlIndexStore
import io.github.jalam1001.lsb.engine.ModelStatus
import io.github.jalam1001.lsb.engine.SecondBrain
import io.github.jalam1001.lsb.extraction.image.ImageExtractor
import io.github.jalam1001.lsb.extraction.text.TextExtractor
import io.github.jalam1001.lsb.indexing.Indexer
import io.github.jalam1001.lsb.retrieval.QueryParser
import io.github.jalam1001.lsb.retrieval.RetrievalConfig
import io.github.jalam1001.lsb.retrieval.Retriever
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/** Phone test of v0.2.0: a removed folder's files stayed in the index and came up in answers. */
class RemoveFolderTest {
    private fun brain(store: IndexStore): SecondBrain {
        val te = HashTextEncoder(); val ve = ColourVisualEncoder()
        val indexer = Indexer(store, listOf(TextExtractor(null), ImageExtractor(ColourImages)), { te }, { ve }, LocalAccess)
        val retriever = Retriever(store, { te }, { ve }, RetrievalConfig(textLow = 0.2f, textHigh = 0.6f, visualLow = 0.7f, visualHigh = 0.9f, visualLowPlain = 0.8f, visualHighPlain = 0.95f))
        return SecondBrain(store, indexer, retriever, object : ModelStatus {
            override fun textReady() = true; override fun visualReady() = true; override fun describe() = emptyMap<String, Any?>()
        })
    }

    private fun check(store: IndexStore) {
        val top = Files.createTempDirectory("lsb-rm").toFile()
        val old = File(top, "Facebook").apply { mkdirs() }; val keep = File(top, "second_brain").apply { mkdirs() }
        val nested = File(top, "Facebook2").apply { mkdirs() }  // a sibling whose name starts like the removed folder
        File(old, "a.txt").writeText("Galileo asked for the title of philosopher in Florence.")
        File(old, "red.png").writeText("red")
        File(keep, "b.txt").writeText("Sourdough bread needs a starter and a long proof.")
        File(nested, "c.txt").writeText("Kepler wrote about the orbits of the planets.")
        val rOld = store.addRoot(old.absolutePath, "Facebook"); store.addRoot(keep.absolutePath, "second_brain"); store.addRoot(nested.absolutePath, "Facebook2")
        val b = brain(store)
        b.indexBlocking()
        assertEquals(4, store.stats().files)
        assertEquals(2, b.removeRoot(rOld.id), "removing a folder drops its files")
        assertEquals(2, store.stats().files)
        assertTrue(b.search("Galileo title philosopher Florence").none { it.file.location.startsWith(old.absolutePath + "/") })
        assertEquals(listOf("b.txt", "c.txt"), store.knownStates().keys.map { File(it).name }.sorted(), "other folders, also one with a similar name, stay")
    }

    @Test fun memoryStore() = check(MemoryIndexStore())
    @Test fun sqliteStore() { val db = File.createTempFile("lsb", ".db"); db.delete(); check(SqlIndexStore(JdbcSqlDb(db))) }

    @Test fun entriesLeftByOlderVersionsAreDropped() {
        // An index from before 0.2.0: the folder row was deleted but its files stayed.
        val top = Files.createTempDirectory("lsb-rm2").toFile()
        val old = File(top, "DCIM").apply { mkdirs() }; val keep = File(top, "Download").apply { mkdirs() }
        File(old, "x.txt").writeText("Rose garden notes."); File(keep, "y.txt").writeText("Invoice for the heater.")
        val store = MemoryIndexStore()
        val r = store.addRoot(old.absolutePath, "DCIM"); store.addRoot(keep.absolutePath, "Download")
        val b = brain(store); b.indexBlocking()
        store.removeRoot(r.id)  // what 0.1.x did
        assertEquals(2, store.stats().files)
        assertEquals(1, b.pruneOutsideRoots())
        assertEquals(1, store.stats().files)
    }

    @Test fun requestsAboutTheFilesThemselvesAskForATopic() {
        for (t in listOf("describe each file in the folder", "describe every file", "list all files in this folder"))
            assertTrue(QueryParser.parse(t).needsTopic, t)
        assertTrue(QueryParser.parse("photo of rose. describe it").subject.startsWith("rose"))
        assertEquals("rose", QueryParser.parse("describe rose image").subject)
    }
}
