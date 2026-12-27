package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.database.MemoryIndexStore
import io.github.jalam1001.lsb.engine.ModelStatus
import io.github.jalam1001.lsb.engine.SecondBrain
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.extraction.image.ImageExtractor
import io.github.jalam1001.lsb.extraction.text.TextExtractor
import io.github.jalam1001.lsb.indexing.Indexer
import io.github.jalam1001.lsb.inference.Description
import io.github.jalam1001.lsb.inference.OcrLine
import io.github.jalam1001.lsb.inference.OcrResult
import io.github.jalam1001.lsb.inference.PictureDescriber
import io.github.jalam1001.lsb.inference.TextReader
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.retrieval.QueryParser
import io.github.jalam1001.lsb.retrieval.RetrievalConfig
import io.github.jalam1001.lsb.retrieval.Retriever
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/**
 * Phone test of v0.2.0: "rose" found rose photos and also pages, screenshots and documents with the
 * word rose in them. A request for pictures ("photos of a rose", or the Pictures filter) matches
 * pictures by what they show: their look and the description, not words read in them or their name.
 */
class LooksTest {
    private val ROSE = 0xffff0000.toInt(); private val PAGE = 0xfffe0000.toInt(); private val NOTES = 0xff00ff00.toInt(); private val SKY = 0xff0000ff.toInt()
    /** A greeting card with the name Rose written on it: a few words only, and red-ish, so the picture model is pulled to it (v0.4.0). */
    private val CARD = 0xfff01400.toInt()
    /** A test picture with printed words: a lone tree at sunset under "On-Device AI Test" (the tester's S26, Dec 26). */
    private val AITEST = 0xff0000fe.toInt()

    /** Pictures by name of what they show; the page about a rose is red-ish too, so it looks like the rose to the picture model. */
    private val platform = object : io.github.jalam1001.lsb.extraction.image.ImagePlatform {
        private fun c(l: String) = when (File(l).readText().trim()) { "rose" -> ROSE; "page" -> PAGE; "notes" -> NOTES; "sky" -> SKY; "card" -> CARD; "aitest" -> AITEST; else -> null }
        override fun metadata(location: String) = if (c(location) != null) mapOf("width" to "8", "height" to "8") else emptyMap()
        override fun decode(location: String, minShortSide: Int) = c(location)?.let { v -> Rgb(8, 8, IntArray(64) { v }) }
    }
    private val reader = object : TextReader {
        override fun read(img: Rgb, maxSide: Int): OcrResult = when (img.argb.firstOrNull()) {
            PAGE -> OcrResult(listOf(OcrLine("The Rose Garden, a short poem about a rose by the river", 0.97f, 0, 0, 10, 2)))
            NOTES -> OcrResult(listOf(OcrLine("Weekly notes for the spring market and the price list", 0.97f, 0, 0, 10, 2)))
            CARD -> OcrResult(listOf(OcrLine("Happy birthday Rose", 0.97f, 0, 0, 10, 2)))
            AITEST -> OcrResult(listOf(OcrLine("On-Device AI Test", 0.97f, 0, 0, 10, 2), OcrLine("Image to Text (OCR) Text to Summary Image to Description", 0.97f, 0, 2, 10, 2),
                OcrLine("Sample Image. This is a test for on-device AI.", 0.97f, 0, 4, 10, 2)))
            else -> OcrResult(emptyList())
        }
        override fun close() {}
    }
    /** How the card is described: the emulator's picture model said what it looks like, not that it is a card. */
    private var cardDescription = "A birthday card with the name Rose written on it."
    private val describer = object : PictureDescriber {
        override val id = "fake-vision"
        override fun describe(img: Rgb): Description? = when (img.argb.firstOrNull()) {
            ROSE -> Description("A photo of a single red rose in a glass vase.", 10, 200, 10)
            PAGE -> Description("A page of printed text titled The Rose Garden.", 10, 200, 10)
            NOTES -> Description("A printed page of notes with a small drawing of a rose.", 10, 200, 10)
            CARD -> Description(cardDescription, 10, 200, 10)
            AITEST -> Description("A lone tree on a grassy hill at sunset, with mountains behind it.", 10, 200, 10)
            else -> Description("A clear blue sky over an empty field.", 10, 200, 10)
        }
    }

    private fun brain(): SecondBrain {
        val store = MemoryIndexStore()
        val dir = Files.createTempDirectory("lsb").toFile()
        File(dir, "IMG_0001.jpg").writeText("rose")     // a photo of a rose
        File(dir, "IMG_0002.jpg").writeText("page")     // a photo of a page about a rose
        File(dir, "IMG_0003.jpg").writeText("notes")    // a photo of market notes; its description mentions a rose
        File(dir, "rose_card.jpg").writeText("sky")     // named rose, shows the sky
        File(dir, "IMG_0004.jpg").writeText("card")     // a birthday card saying "Happy birthday Rose" (v0.4.0, the rose fix)
        File(dir, "pruning.txt").writeText("Notes on pruning rose bushes in early spring.")
        File(dir, "IMG_0005.png").writeText("aitest")   // the tester's test picture with printed words
        store.addRoot(dir.absolutePath, "t")
        val te = HashTextEncoder(); val ve = ColourVisualEncoder()
        val indexer = Indexer(store, listOf(TextExtractor(null), ImageExtractor(platform) { reader }), { te }, { ve }, LocalAccess,
            describer = { describer }, decodePicture = { platform.decode(it, 448) })
        // The look counts for picture requests that name a colour; plain requests never match by look here.
        val retriever = Retriever(store, { te }, { ve }, RetrievalConfig(textLow = 0.2f, textHigh = 0.6f, generatedLow = 0.2f,
            visualLow = 0.7f, visualHigh = 0.9f, visualLowPlain = 5f, visualHighPlain = 6f, minScore = 0.01f))
        return SecondBrain(store, indexer, retriever, object : ModelStatus {
            override fun textReady() = true; override fun visualReady() = true; override fun describe() = emptyMap<String, Any?>()
        }).also { it.indexBlocking() }
    }

    @Test fun picturesMatchByWhatTheyShow() {
        val b = brain()
        fun names(text: String, cats: Set<Category>? = null) = b.search(text, cats).map { it.file.name }

        // A plain topic still finds every file that mentions it.
        val plain = names("rose")
        assertTrue("IMG_0001.jpg" in plain && "IMG_0002.jpg" in plain && "pruning.txt" in plain, plain.toString())

        // Asked for photos: only the photo that shows a rose, also when the page about a rose looks alike.
        assertEquals(listOf("IMG_0001.jpg"), names("photos of a red rose"))
        assertEquals(listOf("IMG_0001.jpg"), names("show me a picture of a rose"))
        // The Pictures filter does the same for a plain topic.
        assertEquals(listOf("IMG_0001.jpg"), names("rose", setOf(Category.IMAGE)))

        // Screenshots and scans are about their words, so text read in them still counts.
        val shots = names("screenshots about rose")
        assertTrue("IMG_0002.jpg" in shots, shots.toString())
    }

    /**
     * v0.4.0, the rose word-match fix (the tester's phone test: picture searches still showed word matches for rose).
     * A picture with a few words read in it, among them the word asked for, no longer comes up for how things look because
     * of that word: its description quotes the word and the picture model reads it too. It still shows when its look alone
     * beats every picture without the word, and a plain search still finds it by its words.
     */
    @Test fun aFewWordsInAPictureDoNotMakeItARose() {
        val b = brain()
        fun names(text: String, cats: Set<Category>? = null) = b.search(text, cats).map { it.file.name }
        assertEquals(listOf("IMG_0001.jpg"), names("photos of a red rose"))
        assertEquals(listOf("IMG_0001.jpg"), names("rose", setOf(Category.IMAGE)))
        assertEquals(listOf("IMG_0001.jpg"), names("picture of a rose"))
        assertTrue("IMG_0004.jpg" in names("rose"), "a plain search still finds the card by its words")
        assertTrue("IMG_0004.jpg" in names("birthday card", setOf(Category.IMAGE)), "the card is found for what it is")
    }

    /**
     * The emulator's runs of v0.4.0: the card's description named its colour and not that it is a card or a birthday.
     * The few words read in it are part of what it shows ("Happy birthday" makes it a birthday card), unless they name
     * the very thing asked for ("rose").
     */
    @Test fun aFewWordsWithADescriptionOfTheLookOnly() {
        cardDescription = "White words on a plain red background."
        val b = brain()
        fun names(text: String, cats: Set<Category>? = null) = b.search(text, cats).map { it.file.name }
        assertEquals(listOf("IMG_0001.jpg"), names("photos of a red rose"))
        assertEquals(listOf("IMG_0001.jpg"), names("photo of a red rose"))
        assertEquals(listOf("IMG_0001.jpg"), names("rose", setOf(Category.IMAGE)))
        assertTrue("IMG_0004.jpg" in names("rose"), "a plain search still finds the card by its words")
        assertTrue("IMG_0004.jpg" in names("birthday card", setOf(Category.IMAGE)), "the card is found for what it is")
    }

    /**
     * The tester's S26, Dec 26: "on-device AI test" with the Pictures filter found nothing, though his picture says
     * "On-Device AI Test" (the rose fix left out pictures whose words name what was asked for). Asking for a picture by the
     * words printed on it, in their order, is asking for that picture. One word still is not: "rose" leaves out the page.
     */
    @Test fun aPictureIsFoundByTheWordsPrintedOnIt() {
        val b = brain()
        fun names(text: String, cats: Set<Category>? = null) = b.search(text, cats).map { it.file.name }
        assertEquals("IMG_0005.png", names("on-device AI test", setOf(Category.IMAGE)).firstOrNull())
        assertEquals("IMG_0002.jpg", names("the rose garden", setOf(Category.IMAGE)).firstOrNull())
        assertEquals(listOf("IMG_0001.jpg"), names("rose", setOf(Category.IMAGE)))
        assertEquals(listOf("IMG_0001.jpg"), names("photos of a red rose"))
    }

    @Test fun parser() {
        assertFalse(QueryParser.parse("photos of a rose").textInPictures)
        assertTrue(QueryParser.parse("screenshots of the rose poem").textInPictures)
        assertTrue(QueryParser.parse("a scanned receipt from the florist").textInPictures)
    }
}
