package io.github.jalam1001.lsb

import com.sun.net.httpserver.HttpServer
import io.github.jalam1001.lsb.advice.ContextSize
import io.github.jalam1001.lsb.advice.PhoneAdvisor
import io.github.jalam1001.lsb.cloud.CloudClient
import io.github.jalam1001.lsb.cloud.CloudException
import io.github.jalam1001.lsb.cloud.CloudLanguageModel
import io.github.jalam1001.lsb.cloud.CloudModel
import io.github.jalam1001.lsb.cloud.CloudProviders
import io.github.jalam1001.lsb.rag.LlmCatalog
import io.github.jalam1001.lsb.rag.Rag
import java.net.InetSocketAddress
import java.util.Collections
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** v0.4.1: Context size for the phone's model and Longest answer for cloud models (the tester's drawings of Dec 26). */
class SettingsV041Test {
    private val gib = 1L shl 30

    @Test fun contextSizeMemoryFollowsTheMeasurements() {
        val lfm = LlmCatalog.byId("lfm3-vl-2b-q4_k_m")!!
        val llama = LlmCatalog.byId("llama-3.2-3b-q4_k_m")!!
        // At the default the memory is what the Models page has always said, so nothing changes for 4,096.
        assertEquals(PhoneAdvisor.memoryNeed(lfm.bytes), ContextSize.memoryNeed(lfm, ContextSize.DEFAULT))
        // Each size adds the cache the server measured: LFM3-VL 2B about 0.65 GB more at 32,768, Llama 3.2 3B about 3.3 GB.
        val lfmMore = ContextSize.memoryNeed(lfm, 32768) - ContextSize.memoryNeed(lfm, 4096)
        val llamaMore = ContextSize.memoryNeed(llama, 32768) - ContextSize.memoryNeed(llama, 4096)
        assertTrue(lfmMore in 600_000_000L..700_000_000L, "$lfmMore")
        // Between sizes it follows the server's steps: Qwen2.5 0.5B took no more at 8,192 than at 4,096.
        val q05 = LlmCatalog.byId("qwen2.5-0.5b-instruct-q4_k_m")!!
        assertEquals(ContextSize.memoryNeed(q05, 4096), ContextSize.memoryNeed(q05, 8192))
        assertTrue(llamaMore in 3_200_000_000L..3_400_000_000L, "$llamaMore")
        // Larger sizes never take less, and every measured answer model has its own figure.
        ContextSize.CHOICES.zipWithNext().forEach { (a, b) -> assertTrue(ContextSize.memoryNeed(llama, b) > ContextSize.memoryNeed(llama, a)) }
        LlmCatalog.builtIn.filter { !it.translationOnly }.forEach { m -> assertTrue(ContextSize.bytesPerToken(m) in 1_000L..200_000L, m.id) }
        // A model added from Hugging Face counts as costly as the most costly measured one, on the safe side.
        val hf = lfm.copy(id = "hf:some/model")
        assertEquals(LlmCatalog.builtIn.filter { !it.translationOnly }.maxOf { ContextSize.bytesPerToken(it) }, ContextSize.bytesPerToken(hf))
    }

    @Test fun contextSizeFitsAndWontFitNow() {
        val lfm = LlmCatalog.byId("lfm3-vl-2b-q4_k_m")!!
        val llama = LlmCatalog.byId("llama-3.2-3b-q4_k_m")!!
        // On a 12 GB phone LFM3-VL 2B fits at every size in the list.
        ContextSize.CHOICES.forEach { assertEquals(PhoneAdvisor.Fit.FITS, ContextSize.fit(lfm, it, 12 * gib), "$it") }
        // The drawing's case: Llama 3.2 3B at 24,576 (about 5.2 GB here, its cache adding about 2.35 GB); with about 4.9 GB free it does not fit now.
        val need = ContextSize.memoryNeed(llama, 24576)
        assertTrue(need in 5_000_000_000L..5_400_000_000L, "$need")
        assertFalse(ContextSize.fitsNow(llama, 24576, 4_900_000_000L, 0))
        assertTrue(ContextSize.fitsNow(llama, 4096, 4_900_000_000L, 0))
        // The model in memory gives its memory back when it loads again at the new size.
        assertTrue(ContextSize.fitsNow(llama, 24576, 4_900_000_000L, ContextSize.memoryNeed(llama, 4096)))
        assertEquals(ContextSize.MIN, ContextSize.clamp(100)); assertEquals(ContextSize.MAX, ContextSize.clamp(100_000))
    }

    @Test fun askPromptFitsTheContextAndIsUnchangedAtTheDefault() {
        // Version integrity: at 4,096 Ask builds the same prompt as in v0.4.0.
        assertEquals(Rag.Limits(), Rag.Limits.forContext(4096))
        // At the smallest size the prompt and the answer still fit in the context.
        val small = Rag.Limits.forContext(ContextSize.MIN)
        assertTrue(small.maxPromptTokens + small.maxAnswerTokens <= ContextSize.MIN, "$small")
        // A larger context leaves more room, never less.
        assertTrue(Rag.Limits.forContext(16384).maxPromptTokens > Rag.Limits().maxPromptTokens)
    }

    /** A stand-in server that records each request's max_tokens; [limit] makes it refuse more than that, as some models do. */
    private fun server(limit: Int? = null): Triple<HttpServer, String, MutableList<Int>> {
        val seen = Collections.synchronizedList(ArrayList<Int>())
        val s = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        s.createContext("/v1/chat/completions") { ex ->
            val max = org.json.JSONObject(ex.requestBody.readBytes().toString(Charsets.UTF_8)).optInt("max_tokens")
            seen += max
            val (code, type, body) = if (limit != null && max > limit)
                Triple(400, "application/json", "{\"error\":{\"message\":\"max_tokens must be at most $limit\"}}")
            else Triple(200, "text/event-stream", "data: {\"choices\":[{\"delta\":{\"content\":\"Fine.\"}}]}\n\ndata: {\"choices\":[{\"delta\":{},\"finish_reason\":\"stop\"}]}\n\ndata: [DONE]\n\n")
            ex.responseHeaders.add("Content-Type", type)
            val b = body.toByteArray(); ex.sendResponseHeaders(code, b.size.toLong()); ex.responseBody.use { it.write(b) }
        }
        s.start()
        return Triple(s, "http://127.0.0.1:${s.address.port}/v1", seen)
    }

    @Test fun longestAnswerIsSentAndAModelThatAllowsFewerStillAnswers() {
        val (s, base, seen) = server()
        try {
            val model = { ctx: Int?, answer: Int -> CloudLanguageModel(CloudProviders.NVIDIA, CloudModel("m", "m", ctx, true), CloudClient(base, { "k" }), answerTokens = answer) }
            // The default stays 4,096, as in v0.4.0; the setting is what is sent; a caller that asks for more gets more.
            assertEquals(4096, CloudLanguageModel.ANSWER_TOKENS)
            assertEquals("Fine.", model(null, 4096).generate("", "q", 512).text)
            assertEquals("Fine.", model(null, 16384).generate("", "q", 512).text)
            assertEquals("Fine.", model(null, 2048).generate("", "q", 3000).text)
            assertEquals(listOf(4096, 16384, 3000), seen.toList())
            // Within the model's own context when its list gives one.
            seen.clear(); model(8192, 16384).generate("", "q", 512)
            assertTrue(seen.single() < 8192, seen.toString())
        } finally { s.stop(0) }
        // A model that refuses more than 8,000: asked again within the default, it answers.
        val (s2, base2, seen2) = server(limit = 8000)
        try {
            val m = CloudLanguageModel(CloudProviders.NVIDIA, CloudModel("m", "m", null, true), CloudClient(base2, { "k" }), answerTokens = 16384)
            assertEquals("Fine.", m.generate("", "q", 512).text)
            assertEquals(listOf(16384, 4096), seen2.toList())
            // Within the default there is nothing smaller to try: the refusal stands.
            seen2.clear()
            val (s3, base3, _) = server(limit = 1000)
            try {
                val e = assertFailsWith<CloudException> { CloudLanguageModel(CloudProviders.NVIDIA, CloudModel("m", "m", null, true), CloudClient(base3, { "k" })).generate("", "q", 512) }
                assertEquals(400, e.httpCode)
            } finally { s3.stop(0) }
        } finally { s2.stop(0) }
    }
}
