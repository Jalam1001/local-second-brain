package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.database.MemoryIndexStore
import io.github.jalam1001.lsb.database.SqlIndexStore
import io.github.jalam1001.lsb.engine.ModelStatus
import io.github.jalam1001.lsb.engine.SecondBrain
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.extraction.image.ImageExtractor
import io.github.jalam1001.lsb.extraction.text.PdfPageRenderer
import io.github.jalam1001.lsb.extraction.text.PdfTextReader
import io.github.jalam1001.lsb.extraction.text.TextExtractor
import io.github.jalam1001.lsb.indexing.Indexer
import io.github.jalam1001.lsb.inference.Description
import io.github.jalam1001.lsb.inference.OcrLine
import io.github.jalam1001.lsb.inference.OcrResult
import io.github.jalam1001.lsb.inference.PictureDescriber
import io.github.jalam1001.lsb.inference.TextReader
import io.github.jalam1001.lsb.model.SourceType
import io.github.jalam1001.lsb.retrieval.RetrievalConfig
import io.github.jalam1001.lsb.retrieval.Retriever
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

/**
 * Text read from pictures and scanned PDF pages, and picture descriptions, with fake
 * models: what the indexer stores, how search finds it, and what results carry.
 */
class PictureTextTest {
    /** "Reads" a red picture as a receipt and finds nothing in other pictures. */
    private val reader = object : TextReader {
        var calls = 0
        override fun read(img: Rgb, maxSide: Int): OcrResult {
            calls++
            val red = img.argb.isNotEmpty() && img.argb[0] == 0xffff0000.toInt()
            val gray = img.argb.isNotEmpty() && img.argb[0] == 0xff808080.toInt()
            return when {
                red -> OcrResult(listOf(OcrLine("Harbor Plumbing receipt", 0.98f, 0, 0, 10, 2), OcrLine("Total 128.50", 0.97f, 0, 3, 10, 5)))
                gray -> OcrResult(listOf(OcrLine("Lease agreement for the greenhouse plot", 0.95f, 0, 0, 10, 2)))
                else -> OcrResult(emptyList())
            }
        }
        override fun close() {}
    }

    /** Describes a blue picture as a lake; fails on green ones. */
    private class FakeDescriber : PictureDescriber {
        var calls = 0
        override val id = "fake-vision"
        override fun describe(img: Rgb): Description? {
            calls++
            return when (img.argb.firstOrNull()) {
                0xff0000ff.toInt() -> Description("<think>\n\n</think>A photo of a calm mountain lake at sunrise with a small wooden boat.", 1234, 200, 20)
                0xff00ff00.toInt() -> null
                else -> Description("A plain red picture.", 10, 200, 5)
            }
        }
    }

    /** A two-page PDF whose second page has no text layer; the renderer draws it gray. */
    private object TwoPagePdf : PdfTextReader {
        override fun read(bytes: ByteArray, maxChars: Int) = listOf("Invoice for seed trays and potting soil, paid in cash.", "  ") to "Garden papers"
    }
    private object GrayPages : PdfPageRenderer {
        override fun render(location: String, page: Int, longSide: Int) = Rgb(4, 4, IntArray(16) { 0xff808080.toInt() })
    }

    private fun setup(store: io.github.jalam1001.lsb.database.IndexStore, describer: PictureDescriber?): Pair<SecondBrain, File> {
        val dir = Files.createTempDirectory("lsb").toFile()
        File(dir, "receipt.jpg").writeText("red")
        File(dir, "lake.jpg").writeText("blue")
        File(dir, "leaf.jpg").writeText("green")
        File(dir, "garden.pdf").writeBytes("%PDF-1.4 fake".toByteArray())
        store.addRoot(dir.absolutePath, "t")
        val te = HashTextEncoder(); val ve = ColourVisualEncoder()
        val indexer = Indexer(store, listOf(TextExtractor(TwoPagePdf, GrayPages) { reader }, ImageExtractor(ColourImages) { reader }),
            { te }, { ve }, LocalAccess, describer = { describer }, decodePicture = { ColourImages.decode(it, 448) })
        val retriever = Retriever(store, { te }, { ve }, RetrievalConfig(textLow = 0.2f, textHigh = 0.6f, visualLow = 0.7f, visualHigh = 0.9f, visualLowPlain = 0.8f, visualHighPlain = 0.95f))
        return SecondBrain(store, indexer, retriever, object : ModelStatus {
            override fun textReady() = true; override fun visualReady() = true; override fun describe() = emptyMap<String, Any?>()
        }) to dir
    }

    @Test fun memory() = check(MemoryIndexStore())

    @Test fun sqlite() {
        val db = File.createTempFile("lsb", ".db"); db.delete()
        check(SqlIndexStore(JdbcSqlDb(db)))
    }

    private fun check(store: io.github.jalam1001.lsb.database.IndexStore) {
        val d = FakeDescriber()
        val (b, _) = setup(store, d)
        b.indexBlocking()
        val p = b.progress()
        assertEquals(4, p.indexed, "indexed: $p")
        assertEquals(3, p.toDescribe); assertEquals(2, p.described); assertEquals(1, p.describeFailed)

        // Text in a picture: its own passage, found by words.
        val receipt = b.search("harbor plumbing receipt").first()
        assertEquals("receipt.jpg", receipt.file.name)
        val ocr = store.chunksOf(receipt.file.id).single { it.locator == ImageExtractor.TEXT_IN_PICTURE }
        assertEquals(SourceType.EXTRACTED, ocr.sourceType)
        assertTrue("128.50" in ocr.text)

        // A scanned page: read by OCR, labelled as such; the page with a text layer is left as it is.
        val lease = b.search("lease agreement greenhouse plot").first()
        assertEquals("garden.pdf", lease.file.name)
        val chunks = store.chunksOf(lease.file.id)
        assertTrue(chunks.any { it.locator == "page 2 (read from the page image)" && "Lease" in it.text }, chunks.joinToString { "${it.locator}: ${it.text}" })
        assertTrue(chunks.any { it.locator == "page 1" && "seed trays" in it.text })
        assertEquals("1", lease.file.metadata["pages_read_by_ocr"])

        // A description: generated, cleaned of the thinking marker, searchable by words.
        val lake = b.search("mountain lake with a boat").first()
        assertEquals("lake.jpg", lake.file.name)
        val desc = store.chunksOf(lake.file.id).single { it.locator == Indexer.DESCRIPTION }
        assertEquals(SourceType.GENERATED, desc.sourceType)
        assertEquals("A photo of a calm mountain lake at sunrise with a small wooden boat.", desc.text)

        // A picture found by its look still carries its description for the result card and the answer model.
        val blue = b.search("show me pictures of something blue")
        assertEquals("lake.jpg", blue.first().file.name)
        assertTrue(blue.first().evidence.any { it.chunk.locator == Indexer.DESCRIPTION }, blue.first().evidence.toString())

        // Nothing changed: no picture is described twice; the failed one is tried again.
        val before = d.calls
        b.indexBlocking()
        assertEquals(1, d.calls - before)
        assertEquals(0, b.progress().added)

        // Only the date changed: the picture is read again but keeps its description, so it is not described again.
        val lakeFile = File(lake.file.location)
        lakeFile.setLastModified(lakeFile.lastModified() + 60_000)
        val before2 = d.calls
        b.indexBlocking()
        assertEquals(1, b.progress().modified)
        assertEquals(1, d.calls - before2, "only the picture that never got a description is tried")
        assertTrue(store.chunksOf(lake.file.id).any { it.locator == Indexer.DESCRIPTION && "mountain lake" in it.text })
        assertEquals("lake.jpg", b.search("mountain lake with a boat").first().file.name)

        // The picture itself changed: its description is written again.
        lakeFile.writeText("blue ")
        val before3 = d.calls
        b.indexBlocking()
        assertEquals(2, d.calls - before3)
    }

    @Test fun withoutModelsNothingChanges() {
        val store = MemoryIndexStore()
        val dir = Files.createTempDirectory("lsb").toFile()
        File(dir, "receipt.jpg").writeText("red")
        store.addRoot(dir.absolutePath, "t")
        val te = HashTextEncoder(); val ve = ColourVisualEncoder()
        val indexer = Indexer(store, listOf(ImageExtractor(ColourImages)), { te }, { ve }, LocalAccess)
        indexer.run(store.roots().map { r -> io.github.jalam1001.lsb.discovery.LocalFileSource(File(r.location), id = "local:${r.location}", label = r.label) })
        val f = store.files(io.github.jalam1001.lsb.model.Category.IMAGE, io.github.jalam1001.lsb.model.IndexStatus.INDEXED, 10).single()
        assertTrue(store.chunksOf(f.id).none { it.locator == ImageExtractor.TEXT_IN_PICTURE || it.locator == Indexer.DESCRIPTION })
        assertEquals(0, indexer.progress.toDescribe)

        // The text reader is installed later: the unchanged picture is read once, and only once.
        val later = Indexer(store, listOf(ImageExtractor(ColourImages) { reader }), { te }, { ve }, LocalAccess,
            needsRedo = { r -> r.metadata[ImageExtractor.TEXT_READ] == null })
        val sources = store.roots().map { r -> io.github.jalam1001.lsb.discovery.LocalFileSource(File(r.location), id = "local:${r.location}", label = r.label) }
        later.run(sources)
        assertEquals(1, later.progress.processed)
        assertTrue(store.chunksOf(f.id).any { it.locator == ImageExtractor.TEXT_IN_PICTURE && "128.50" in it.text })
        later.run(sources)
        assertEquals(0, later.progress.processed)
    }
}

class DescriptionTextTest {
    @Test fun absencesAreNotSearched() {
        val d = "This is a photo of a single red rose centered against a black background, with no people or animals visible. There are no people or animals in the picture."
        assertEquals("This is a photo of a single red rose centered against a black background.",
            io.github.jalam1001.lsb.inference.PictureDescriber.forSearch(d))
        val e = "This photo shows a brown tabby cat on a stone ledge. No people are visible."
        assertEquals("This photo shows a brown tabby cat on a stone ledge.", io.github.jalam1001.lsb.inference.PictureDescriber.forSearch(e))
        assertEquals("There are no people.", io.github.jalam1001.lsb.inference.PictureDescriber.forSearch("There are no people."))
    }
}

class CutoffTest {
    private object TwoColours : io.github.jalam1001.lsb.extraction.image.ImagePlatform {
        private fun c(l: String) = when (File(l).readText().trim()) { "red" -> 0xffff0000.toInt(); "orange" -> 0xffff8000.toInt(); else -> null }
        override fun metadata(location: String) = if (c(location) != null) mapOf("width" to "8", "height" to "8") else emptyMap()
        override fun decode(location: String, minShortSide: Int) = c(location)?.let { v -> Rgb(8, 8, IntArray(64) { v }) }
    }

    @Test fun weakMatchesBelowTheCutoffAreNotShown() {
        val store = MemoryIndexStore()
        val dir = Files.createTempDirectory("lsb").toFile()
        File(dir, "rose.jpg").writeText("red"); File(dir, "trumpet.jpg").writeText("orange")
        store.addRoot(dir.absolutePath, "t")
        val te = HashTextEncoder(); val ve = ColourVisualEncoder()
        val indexer = Indexer(store, listOf(ImageExtractor(TwoColours)), { te }, { ve }, LocalAccess)
        indexer.run(store.roots().map { r -> io.github.jalam1001.lsb.discovery.LocalFileSource(File(r.location), id = "local:${r.location}", label = r.label) })
        // Orange scores about 0.12 against "red" with these bounds: shown as a weak match without a cutoff, hidden with it.
        val base = RetrievalConfig(visualLow = 0.88f, visualHigh = 1.0f, visualLowPlain = 0.88f, visualHighPlain = 1.0f, visualMargin = 0.3f)
        val q = io.github.jalam1001.lsb.retrieval.QueryParser.parse("pictures of something red")
        val without = Retriever(store, { te }, { ve }, base.copy(minScore = 0f, minScoreBest = 0f)).search(q)
        assertEquals(listOf("rose.jpg", "trumpet.jpg"), without.map { it.file.name })
        val with = Retriever(store, { te }, { ve }, base).search(q)
        assertEquals(listOf("rose.jpg"), with.map { it.file.name })
        // The best result stays even when it is weak, so a lone loose match is still shown.
        val strict = Retriever(store, { te }, { ve }, base.copy(minScore = 2f)).search(q)
        assertEquals(listOf("rose.jpg"), strict.map { it.file.name })
    }
}

class DescribeNowTest {
    @Test fun aResultCanBeDescribedOnDemand() {
        val store = MemoryIndexStore()
        val dir = Files.createTempDirectory("lsb").toFile()
        File(dir, "lake.jpg").writeText("blue")
        store.addRoot(dir.absolutePath, "t")
        var calls = 0
        var ready = false
        val d = object : PictureDescriber {
            override val id = "fake"
            override fun describe(img: Rgb): Description { calls++; return Description("A photo of a mountain lake with a wooden boat.", 5, 10, 10) }
        }
        val te = HashTextEncoder(); val ve = ColourVisualEncoder()
        val indexer = Indexer(store, listOf(ImageExtractor(ColourImages)), { te }, { ve }, LocalAccess,
            describer = { if (ready) d else null }, decodePicture = { ColourImages.decode(it, 448) })
        indexer.run(store.roots().map { r -> io.github.jalam1001.lsb.discovery.LocalFileSource(File(r.location), id = "local:${r.location}", label = r.label) })
        val f = store.files(limit = 10).single()
        assertEquals(null, indexer.describeFile(f.id), "no picture model yet")
        ready = true
        assertEquals("A photo of a mountain lake with a wooden boat.", indexer.describeFile(f.id))
        assertEquals("A photo of a mountain lake with a wooden boat.", indexer.describeFile(f.id))
        assertEquals(1, calls, "described once, then read from the index")
        assertTrue(store.chunksOf(f.id).any { it.locator == Indexer.DESCRIPTION })
    }
}
