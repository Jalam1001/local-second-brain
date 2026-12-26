package io.github.jalam1001.lsb

import com.sun.net.httpserver.HttpServer
import io.github.jalam1001.lsb.cloud.CloudApi
import io.github.jalam1001.lsb.cloud.CloudClient
import io.github.jalam1001.lsb.cloud.CloudException
import io.github.jalam1001.lsb.cloud.CloudLanguageModel
import io.github.jalam1001.lsb.cloud.CloudModel
import io.github.jalam1001.lsb.cloud.CloudOrLocalModel
import io.github.jalam1001.lsb.cloud.CloudProviders
import io.github.jalam1001.lsb.rag.Generation
import io.github.jalam1001.lsb.rag.GenerationStats
import io.github.jalam1001.lsb.rag.LanguageModel
import java.io.File
import java.net.InetSocketAddress
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** The cloud connection (v0.3.3) against the providers' recorded model lists and a local stand-in server. */
class CloudTest {
    private val key = "test-key-not-real"

    /** The model lists recorded by the cloud-probe workflow on Dec 24 2026 (no key used). */
    private fun probe(name: String): String? = File("../tools/cloud-probe/$name").takeIf { it.isFile }?.readText()?.trim()
        ?.let { it.substringBeforeLast('\n') }  // the last line is the HTTP status curl added

    @Test fun nvidiaListKeepsChatModelsOnly() {
        val body = probe("nvidia-models.raw") ?: return
        val ms = CloudApi.parseModels(CloudProviders.NVIDIA, body)
        val ids = ms.map { it.id }.toSet()
        // The two the tester named, and other chat models.
        assertTrue("moonshotai/kimi-k3.1-pro" in ids && "minimaxai/minimax-m3.1-flash" in ids && "z-ai/glm-5.3-flash" in ids, ids.toString())
        // Embedding, safety, translation, detector and code-completion models do not answer questions.
        listOf("nvidia/embed-qa-4", "nvidia/nvclip", "nvidia/llama-3.1-nemotron-safety-guard-8b-v3", "nvidia/riva-translate-4b-instruct-v2",
            "nvidia/ai-synthetic-video-detector", "fastino/gliner2-pii", "bigcode/starcoder2-15b", "snowflake/arctic-embed-l")
            .forEach { assertFalse(it in ids, it) }
        assertTrue(ms.all { it.free })
    }

    @Test fun openRouterFreeMeansNoPriceAtAll() {
        val body = probe("openrouter-models.raw") ?: return
        val ms = CloudApi.parseModels(CloudProviders.OPENROUTER, body)
        val free = ms.filter { it.free }.map { it.id }
        assertTrue("z-ai/glm-5.3:free" in free && "nvidia/nemotron-3-ultra-550b-a55b:free" in free, free.toString())
        // Music models have no token price but a price per request, and answer with sound: left out.
        assertTrue(ms.none { it.id.startsWith("google/lyria") })
        // Free models come first, then paid ones with their price.
        assertTrue(ms.takeWhile { it.free }.size == free.size)
        val paid = ms.first { !it.free }
        assertTrue(paid.priceText().startsWith("$"), paid.priceText())
        assertTrue(ms.first { it.id == "google/gemma-4-31b-it:free" }.pictures)
    }

    @Test fun streamLinesAndErrors() {
        assertEquals("Hel", CloudApi.parseStreamLine("data: {\"choices\":[{\"delta\":{\"content\":\"Hel\"}}]}")!!.text)
        // Thinking comes as reasoning and is not part of the answer.
        assertEquals("", CloudApi.parseStreamLine("data: {\"choices\":[{\"delta\":{\"content\":null,\"reasoning\":\"hmm\"}}]}")!!.text)
        assertTrue(CloudApi.parseStreamLine("data: [DONE]")!!.done)
        assertNull(CloudApi.parseStreamLine(": OPENROUTER PROCESSING"))
        assertEquals("length", CloudApi.parseStreamLine("data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}]}")!!.finish)
        // The error shapes the probe recorded: OpenRouter's {"error":{"message"}} and NVIDIA's {"detail"}.
        val e1 = CloudApi.error(401, "{\"error\":{\"message\":\"No cookie auth credentials found\",\"code\":401}}")
        assertEquals("key", e1.kind); assertTrue(e1.message.contains("No cookie auth"))
        val e2 = CloudApi.error(410, probe("nvidia-nokey.raw") ?: "{\"detail\":\"gone\"}")
        assertEquals("server", e2.kind); assertTrue(e2.message.contains("410"))
        assertEquals("limit", CloudApi.error(429, null).kind)
    }

    /** A stand-in for an OpenAI-style server: streams "The answer is 4." when the right key is sent. */
    private fun server(status: Int = 200, stream: Boolean = true): Pair<HttpServer, String> {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/v1/chat/completions") { ex ->
            val auth = ex.requestHeaders.getFirst("Authorization")
            val req = ex.requestBody.readBytes().toString(Charsets.UTF_8)
            val (code, type, body) = when {
                auth != "Bearer $key" -> Triple(401, "application/json", "{\"error\":{\"message\":\"bad key\"}}")
                status != 200 -> Triple(status, "application/json", "{\"error\":{\"message\":\"rate limited\"}}")
                !req.contains("\"stream\":true") -> Triple(400, "application/json", "{}")
                stream -> Triple(200, "text/event-stream", listOf("The ", "answer ", "is 4.").joinToString("") { "data: {\"choices\":[{\"delta\":{\"content\":\"$it\"}}]}\n\n" } +
                    "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":12,\"completion_tokens\":5}}\n\ndata: [DONE]\n\n")
                else -> Triple(200, "application/json", "{\"choices\":[{\"message\":{\"content\":\"Plain 4.\"}}]}")
            }
            ex.responseHeaders.add("Content-Type", type)
            val b = body.toByteArray(); ex.sendResponseHeaders(code, b.size.toLong()); ex.responseBody.use { it.write(b) }
        }
        s.createContext("/v1/models") { ex ->
            val b = "{\"data\":[{\"id\":\"mock/free:free\",\"name\":\"Mock free\",\"context_length\":8192,\"pricing\":{\"prompt\":\"0\",\"completion\":\"0\"},\"architecture\":{\"output_modalities\":[\"text\"]}}]}".toByteArray()
            ex.responseHeaders.add("Content-Type", "application/json"); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
        }
        s.start()
        return s to "http://127.0.0.1:${s.address.port}/v1"
    }

    private fun localModel(): LanguageModel = object : LanguageModel {
        override val id = "qwen2.5-1.5b-instruct-q4_k_m"
        override val contextTokens = 4096
        override fun countTokens(text: String) = text.length / 4
        override fun generate(system: String, user: String, maxTokens: Int, onText: ((String) -> Boolean)?) =
            Generation("Local 4.", GenerationStats(1, 2, 3, 4), false)
    }

    @Test fun streamsWithTheKeyAndMarksTheAnswerAsCloud() {
        val (s, base) = server()
        try {
            val seen = ArrayList<String>()
            val lm = CloudLanguageModel(CloudProviders.OPENROUTER, CloudModel("mock/free:free", "Mock", 8192, true), CloudClient(base, { key }))
            val g = lm.generate("sys", "What is 2+2?", 64) { seen += it; true }
            assertEquals("The answer is 4.", g.text)
            assertEquals(listOf("The ", "The answer ", "The answer is 4."), seen)
            assertEquals(5, g.stats.outputTokens)
            assertEquals("cloud:openrouter:mock/free:free", lm.id)
            assertEquals("OpenRouter · free", CloudLanguageModel.label(lm.id))
            assertEquals(listOf("mock/free:free"), CloudClient(base, { key }).models(CloudProviders.OPENROUTER).map { it.id })
            // Stop after the first piece.
            assertEquals("The ", lm.generate("", "q", 64) { false }.text)
        } finally { s.stop(0) }
    }

    @Test fun wrongKeyAndLimitsFallBackToThePhone() {
        val (s, base) = server(status = 429)
        try {
            val cloud = CloudLanguageModel(CloudProviders.NVIDIA, CloudModel("m", "m", null, true), CloudClient(base, { key }))
            val e = assertFailsWith<CloudException> { cloud.generate("", "q", 8) }
            assertEquals("limit", e.kind)
            assertFalse(e.message.contains(key))
            val failures = ArrayList<String>()
            val g = CloudOrLocalModel(cloud, { localModel() }, { true }) { failures += it.kind }.generate("", "q", 8)
            assertEquals("Local 4.", g.text)
            assertEquals("qwen2.5-1.5b-instruct-q4_k_m", g.modelId)
            assertTrue(g.note!!.startsWith("NVIDIA could not answer (too many requests"), g.note)
            assertEquals(listOf("limit"), failures)
            val bad = CloudLanguageModel(CloudProviders.NVIDIA, CloudModel("m", "m", null, true), CloudClient(base, { "wrong" }))
            assertEquals("key", assertFailsWith<CloudException> { bad.generate("", "q", 8) }.kind)
        } finally { s.stop(0) }
    }

    @Test fun offlineGoesStraightToThePhoneAndNoServerIsNetwork() {
        val cloud = CloudLanguageModel(CloudProviders.NVIDIA, CloudModel("m", "m", null, true), CloudClient("http://127.0.0.1:9/v1", { key }, 2000, 2000))
        val g = CloudOrLocalModel(cloud, { localModel() }, { false }).generate("", "q", 8)
        assertTrue(g.note!!.contains("no internet connection"))
        assertEquals("network", assertFailsWith<CloudException> { cloud.generate("", "q", 8) }.kind)
        // With no phone model either, the person is told both.
        val e = assertFailsWith<CloudException> { CloudOrLocalModel(cloud, { null }, { true }).generate("", "q", 8) }
        assertTrue(e.message.contains("no answer model is installed"))
    }

    @Test fun plainJsonReplyIsReadToo() {
        val (s, base) = server(stream = false)
        try {
            assertEquals("Plain 4.", CloudLanguageModel(CloudProviders.NVIDIA, CloudModel("m", "m", null, true), CloudClient(base, { key })).generate("", "q", 8).text)
        } finally { s.stop(0) }
    }

    /**
     * A thinking model, as on the tester's phone (Dec 26, Chat: an empty answer shown with "129.4 tokens/s, 4 s"): its
     * thinking comes as reasoning and counts against max_tokens. With 512 tokens it spends them all thinking and writes
     * no answer; with room to think it writes one. [never] makes it think only, whatever the room.
     */
    private fun thinker(never: Boolean = false, inContent: Boolean = false): Pair<HttpServer, String> {
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/v1/chat/completions") { ex ->
            val req = org.json.JSONObject(ex.requestBody.readBytes().toString(Charsets.UTF_8))
            val max = req.optInt("max_tokens")
            val thinking = 1500
            val think = if (inContent) "data: {\"choices\":[{\"delta\":{\"content\":\"<think>Let me work this out\"}}]}\n\n"
                else "data: {\"choices\":[{\"delta\":{\"content\":null,\"reasoning\":\"Let me work this out\"}}]}\n\n"
            val body = if (never || max <= thinking)
                think + "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"length\"}],\"usage\":{\"prompt_tokens\":40,\"completion_tokens\":$max}}\n\ndata: [DONE]\n\n"
            else think + "data: {\"choices\":[{\"delta\":{\"content\":\"Agent swarms split a task among many agents.\"}}]}\n\n" +
                "data: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}],\"usage\":{\"prompt_tokens\":40,\"completion_tokens\":${thinking + 9}}}\n\ndata: [DONE]\n\n"
            ex.responseHeaders.add("Content-Type", "text/event-stream")
            val b = body.toByteArray(); ex.sendResponseHeaders(200, b.size.toLong()); ex.responseBody.use { it.write(b) }
        }
        s.start()
        return s to "http://127.0.0.1:${s.address.port}/v1"
    }

    @Test fun aThinkingModelHasRoomToAnswerAndNeverLeavesAnEmptyAnswer() {
        val cloudOf = { base: String -> CloudLanguageModel(CloudProviders.NVIDIA, CloudModel("t", "t", null, true), CloudClient(base, { key })) }
        // Chat asks for 512 tokens: the cloud model is given room to think as well, so it writes its answer.
        val (s1, b1) = thinker()
        try { assertEquals("Agent swarms split a task among many agents.", cloudOf(b1).generate("", "Tell me about agent swarms", 512).text) } finally { s1.stop(0) }
        // A model that only thinks: no empty answer; the phone writes it and says why.
        for (inContent in listOf(false, true)) {
            val (s2, b2) = thinker(never = true, inContent = inContent)
            try {
                val e = assertFailsWith<CloudException> { cloudOf(b2).generate("", "q", 512) }
                assertEquals("empty", e.kind)
                val g = CloudOrLocalModel(cloudOf(b2), { localModel() }, { true }).generate("", "q", 512)
                assertEquals("Local 4.", g.text)
                assertTrue(g.note!!.startsWith("NVIDIA could not answer (the model wrote only its thinking"), g.note)
            } finally { s2.stop(0) }
        }
    }
}
