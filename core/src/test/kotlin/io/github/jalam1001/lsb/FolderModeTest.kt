package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.database.MemoryIndexStore
import io.github.jalam1001.lsb.engine.AnswerMode
import io.github.jalam1001.lsb.engine.FolderMode
import io.github.jalam1001.lsb.engine.ModelStatus
import io.github.jalam1001.lsb.engine.SecondBrain
import io.github.jalam1001.lsb.extraction.image.ImageExtractor
import io.github.jalam1001.lsb.extraction.text.TextExtractor
import io.github.jalam1001.lsb.indexing.Indexer
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.retrieval.RetrievalConfig
import io.github.jalam1001.lsb.retrieval.Retriever
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Phone test of v0.2.0: "describe each file in the folder" should go through the folder, not search for the words. */
class FolderModeTest {
    @Test fun recognisesRequestsAboutEveryFile() {
        assertEquals(FolderMode.Request(null, emptySet()), FolderMode.parse("describe each file in the folder"))
        assertEquals("second_brain", FolderMode.parse("describe each file in second_brain")?.folderName)
        assertEquals("pdf", FolderMode.parse("describe every file in the pdf folder")?.folderName)
        assertEquals(setOf(Category.IMAGE), FolderMode.parse("describe all pictures in the image folder")?.categories)
        assertNotNull(FolderMode.parse("what is in the folder second_brain"))
        // Questions about a topic stay searches.
        assertNull(FolderMode.parse("find all pictures of roses"))
        assertNull(FolderMode.parse("what do I have about Galileo"))
        assertNull(FolderMode.parse("photo of rose. describe it"))
        assertNull(FolderMode.parse("give a one line description of each picture of a cat"))

        // Phone test of the v0.2.0 release: this was searched for "line description" and answered with one file.
        val his = FolderMode.parse("do a one line description of each file in the folders . images too")
        assertEquals(FolderMode.Request(null, emptySet(), allFolders = true), his)
        assertEquals(true, FolderMode.parse("all files in each format")?.let { it.categories.isEmpty() })
        assertEquals(true, FolderMode.parse("describe every file in all my folders")?.allFolders)
        assertEquals(false, FolderMode.parse("write a short summary of each file in second_brain")?.allFolders)
        assertEquals("second_brain", FolderMode.parse("write a short summary of each file in second_brain")?.folderName)
    }

    private fun brain(): Pair<SecondBrain, File> {
        val top = Files.createTempDirectory("lsb-folder").toFile()
        val sb = File(top, "second_brain").apply { mkdirs() }
        val pdf = File(sb, "pdf").apply { mkdirs() }; val img = File(sb, "image").apply { mkdirs() }
        File(pdf, "tales.txt").writeText("Tales of mathematicians and physicists. Galileo asked for the title of philosopher in Florence.")
        File(img, "red.png").writeText("red"); File(img, "blue.png").writeText("blue")
        val other = File(top, "Other").apply { mkdirs() }; File(other, "x.txt").writeText("Bread recipe.")
        val store = MemoryIndexStore(); store.addRoot(sb.absolutePath, "second_brain"); store.addRoot(other.absolutePath, "Other")
        val te = HashTextEncoder(); val ve = ColourVisualEncoder()
        val indexer = Indexer(store, listOf(TextExtractor(null), ImageExtractor(ColourImages)), { te }, { ve }, LocalAccess)
        val retriever = Retriever(store, { te }, { ve }, RetrievalConfig(textLow = 0.2f, textHigh = 0.6f, visualLow = 0.7f, visualHigh = 0.9f, visualLowPlain = 0.8f, visualHighPlain = 0.95f))
        val b = SecondBrain(store, indexer, retriever, object : ModelStatus {
            override fun textReady() = true; override fun visualReady() = true; override fun describe() = emptyMap<String, Any?>()
        })
        b.indexBlocking()
        return b to sb
    }

    @Test fun listsEveryFileOfTheNamedFolder() {
        val (b, sb) = brain()
        val r = b.query("describe each file in second_brain", mode = AnswerMode.LLM)
        assertEquals("folder", r.answerKind)
        assertEquals(sb.absolutePath, r.folder)
        assertEquals(listOf("blue.png", "red.png", "tales.txt"), r.hits.map { it.file.name })
        assertTrue(r.answer.contains("3 files"), r.answer)
        assertTrue(r.answer.contains("pdf/tales.txt: ") && r.answer.contains("Galileo"), r.answer)
        assertEquals(2, r.undescribed.size, "pictures without a description are listed to describe")
        assertFalse(r.hits.any { it.file.name == "x.txt" }, "files of other folders stay out")

        val sub = b.query("describe every file in the pdf folder")
        assertEquals(listOf("tales.txt"), sub.hits.map { it.file.name })
        val pics = b.query("describe all pictures in second_brain")
        assertEquals(listOf("blue.png", "red.png"), pics.hits.map { it.file.name })
    }

    @Test fun asksWhichFolderWhenSeveralAreListed() {
        val (b, _) = brain()
        val r = b.query("describe each file in the folder")
        assertEquals("folder", r.answerKind); assertFalse(r.found)
        assertTrue(r.answer.startsWith("Which folder do you mean?"), r.answer)
        val none = b.query("describe each file in holidays")
        assertTrue(none.answer.contains("couldn't find a folder called \"holidays\""), none.answer)
    }

    @Test fun listsEveryFileOfEveryFolderWhenAskedForTheFolders() {
        val (b, sb) = brain()
        val r = b.query("do a one line description of each file in the folders . images too", mode = AnswerMode.LLM)
        assertEquals("folder", r.answerKind)
        assertEquals(listOf("blue.png", "red.png", "tales.txt", "x.txt"), r.hits.map { it.file.name })
        assertTrue(r.answer.startsWith("Your 2 folders have 4 files"), r.answer)
        assertTrue(r.answer.contains("second_brain (${sb.absolutePath}):") && r.answer.contains("4. x.txt: "), r.answer)
    }
}
