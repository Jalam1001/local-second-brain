package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.database.MemoryIndexStore
import io.github.jalam1001.lsb.engine.ModelStatus
import io.github.jalam1001.lsb.engine.SecondBrain
import io.github.jalam1001.lsb.extraction.Rgb
import io.github.jalam1001.lsb.extraction.image.ImageExtractor
import io.github.jalam1001.lsb.extraction.text.TextExtractor
import io.github.jalam1001.lsb.indexing.Indexer
import io.github.jalam1001.lsb.inference.Description
import io.github.jalam1001.lsb.inference.PictureDescriber
import io.github.jalam1001.lsb.rag.Generation
import io.github.jalam1001.lsb.rag.GenerationStats
import io.github.jalam1001.lsb.rag.LanguageModel
import io.github.jalam1001.lsb.rag.ModelBench
import io.github.jalam1001.lsb.retrieval.RetrievalConfig
import io.github.jalam1001.lsb.retrieval.Retriever
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ModelBenchTest {
    private class Model(override val id: String, private val reply: String) : LanguageModel {
        override val contextTokens = 4096
        override fun countTokens(text: String) = text.length / 4 + 1
        override fun generate(system: String, user: String, maxTokens: Int, onText: ((String) -> Boolean)?) =
            Generation(reply, GenerationStats(countTokens(user), 10, 50, 500), false)
    }

    @Test fun everyModelGetsTheSameQuestionsAndPictures() {
        val dir = Files.createTempDirectory("lsb-bench").toFile()
        File(dir, "invoice.txt").writeText("Invoice 2024-117 for the greenhouse heater repair: 245.80 USD due 15 March 2024.")
        File(dir, "bread.txt").writeText("Sourdough bread needs a starter and a long proof.")
        val store = MemoryIndexStore(); store.addRoot(dir.absolutePath, "t")
        val te = HashTextEncoder(); val ve = ColourVisualEncoder()
        val indexer = Indexer(store, listOf(TextExtractor(null), ImageExtractor(ColourImages)), { te }, { ve }, LocalAccess)
        val retriever = Retriever(store, { te }, { ve }, RetrievalConfig(textLow = 0.2f, textHigh = 0.6f, visualLow = 0.7f, visualHigh = 0.9f, visualLowPlain = 0.8f, visualHighPlain = 0.95f))
        val brain = SecondBrain(store, indexer, retriever, object : ModelStatus {
            override fun textReady() = true; override fun visualReady() = true; override fun describe() = emptyMap<String, Any?>()
        })
        brain.indexBlocking()
        var current: LanguageModel? = null
        brain.languageModel = { current }
        val good = Model("good", "You owe 245.80 USD for the heater by 15 March 2024 [1].")
        val quiet = Model("quiet", "It is in your files.")
        val seeing = object : PictureDescriber {
            override val id = "good"
            override fun describe(img: Rgb) = Description("A red square.", 40, 64, 4)
        }
        val used = ArrayList<String>()
        val rows = ModelBench(brain).run(
            models = listOf("good", "quiet", "missing"),
            questions = listOf("Find documents about the greenhouse heater repair invoice"),
            pictures = listOf(ModelBench.Picture(1, "red.png") { Rgb(8, 8, IntArray(64) { 0xffff0000.toInt() }) }),
            use = { id -> used += id; current = when (id) { "good" -> good; "quiet" -> quiet; else -> null }; ModelBench.Loaded(current, if (id == "good") seeing else null) },
            memoryMb = { 1234 },
        )
        assertEquals(listOf("good", "quiet", "missing"), used)
        val byModel = rows.groupBy { it.model }
        assertEquals(listOf("load", "answer", "describe"), byModel["good"]!!.map { it.kind })
        assertEquals(listOf("load", "answer"), byModel["quiet"]!!.map { it.kind }, "a model without a picture reader describes nothing")
        assertEquals(listOf("load"), byModel["missing"]!!.map { it.kind })
        val g = byModel["good"]!![1]
        assertTrue(g.ok && g.citesFirstResult && !g.citedByApp, g.toString())
        assertEquals(1234, g.peakMemoryMb)
        val q = byModel["quiet"]!![1]
        assertTrue(q.ok && !q.citesFirstResult, q.toString())
        val s = ModelBench.summary(rows).associateBy { it["model"] }
        assertEquals(1, s["good"]!!["cites_first_result"]); assertEquals(1, s["good"]!!["descriptions"])
        assertEquals(false, s["missing"]!!["loaded"])
    }
}
