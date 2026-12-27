package io.github.jalam1001.lsb.cloud

import io.github.jalam1001.lsb.rag.Generation
import io.github.jalam1001.lsb.rag.GenerationStats
import io.github.jalam1001.lsb.rag.LanguageModel
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.IOException
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.URL

/**
 * Cloud answer models (v0.3.3): NVIDIA's API catalog (build.nvidia.com) and OpenRouter. Both take
 * OpenAI-style chat requests (POST <base>/chat/completions with "Authorization: Bearer <key>") and list
 * their models at GET <base>/models, so one client serves both.
 *
 * Optional and off until the person turns it on: answers on the phone stay the default, a cloud answer is
 * marked as one, and when the cloud cannot be reached the answer is written on the phone instead.
 * The key is given to this code only for the request; it is never logged, stored or put in an error.
 */
object CloudProviders {
    data class Provider(
        val id: String,
        val name: String,
        /** The OpenAI-style API root, without a trailing slash. */
        val base: String,
        /** Where the person creates a key (shown, not opened by the app). */
        val keyPlace: String,
        /** The site's home page, which the app can open in the browser. */
        val site: String,
        /** What the free use is, as the provider or its users describe it. */
        val freeNote: String,
        /** The model chosen first once the list is read (the person can pick another). */
        val suggested: String,
        /** Free models worth looking for, by the names the provider's site shows; null when the app's list says enough. */
        val hint: String? = null,
    )

    val NVIDIA = Provider("nvidia", "NVIDIA", "https://integrate.api.nvidia.com/v1",
        "build.nvidia.com: sign in, open a model and press Get API Key (the key starts with nvapi-)",
        "https://build.nvidia.com",
        "Models in NVIDIA's catalog are free with a key, about 40 requests a minute, meant for trying and development.",
        suggested = "minimaxai/minimax-m3.1-flash",
        // Chat models in NVIDIA's model list on Dec 24 2026 (read by the cloud-probe workflow), named after their ids.
        hint = "Free models to look for on build.nvidia.com: Kimi K3.1 Pro, MiniMax M3.1 Flash, GLM 5.3 Flash, Qwen4 35B and Nemotron 3 Ultra.")
    val OPENROUTER = Provider("openrouter", "OpenRouter", "https://openrouter.ai/api/v1",
        "openrouter.ai: sign in, open Keys and press Create Key (the key starts with sk-or-)",
        "https://openrouter.ai",
        "Models marked Free cost nothing: 20 requests a minute and 50 a day (1,000 a day once 10 credits were bought).",
        suggested = "z-ai/glm-5.3:free")

    val all = listOf(NVIDIA, OPENROUTER)
    fun byId(id: String?) = all.firstOrNull { it.id == id }
}

/** One model a provider offers. Prices are US dollars per million tokens; null when the list gives none. */
data class CloudModel(
    val id: String,
    val name: String,
    val contextTokens: Int?,
    val free: Boolean,
    val promptPrice: Double? = null,
    val completionPrice: Double? = null,
    val pictures: Boolean = false,
) {
    fun priceText(): String = when {
        free -> "Free"
        promptPrice != null && completionPrice != null -> "\$" + fmt(promptPrice) + " in, \$" + fmt(completionPrice) + " out per million tokens"
        else -> "Price not listed"
    }
    private fun fmt(d: Double) = if (d >= 10) "%.0f".format(java.util.Locale.US, d) else "%.2f".format(java.util.Locale.US, d)
}

/** A cloud request that did not give an answer. [kind] is network, key, limit, credits, model or server. */
class CloudException(val kind: String, override val message: String, val httpCode: Int = 0) : IOException(message)

object CloudApi {
    /** Words in NVIDIA model ids that mark models which do not chat (embeddings, rerankers, safety and reward models, parsers). */
    private val NOT_CHAT = listOf("embed", "rerank", "retriever", "reward", "guard", "safety", "parse", "nv-clip", "-clip", "kosmos",
        "deplot", "streampetr", "bge-", "nemoretriever", "nvclip", "riva", "audio2face", "starcoder",
        "detector", "ocdrnet", "grounding", "usdcode", "usdsearch", "usdvalidate", "content-safety", "topic-control", "jailbreak", "pii")

    /** The models in a provider's GET /models answer. OpenRouter marks prices; every NVIDIA catalog model is free with a key. */
    fun parseModels(provider: CloudProviders.Provider, body: String): List<CloudModel> {
        val data = JSONObject(body).optJSONArray("data") ?: JSONArray()
        val out = ArrayList<CloudModel>()
        for (i in 0 until data.length()) {
            val m = data.optJSONObject(i) ?: continue
            val id = m.optString("id").takeIf { it.isNotBlank() } ?: continue
            if (provider.id == CloudProviders.NVIDIA.id) {
                if (NOT_CHAT.any { id.lowercase().contains(it) }) continue
                out += CloudModel(id, id.substringAfter('/'), null, free = true)
            } else {
                val arch = m.optJSONObject("architecture")
                val outMods = arch?.optJSONArray("output_modalities")
                // Answers are text: models that also make sound or pictures (music, image makers) are left out.
                if (outMods != null && (0 until outMods.length()).any { outMods.optString(it) != "text" }) continue
                val inMods = arch?.optJSONArray("input_modalities")
                val pictures = inMods != null && (0 until inMods.length()).any { inMods.optString(it) == "image" }
                val pricing = m.optJSONObject("pricing")
                val prompt = pricing?.optString("prompt")?.toDoubleOrNull()
                val completion = pricing?.optString("completion")?.toDoubleOrNull()
                // A price per request (some models with no token price have one) makes a model paid.
                val perRequest = pricing?.optString("request")?.toDoubleOrNull() ?: 0.0
                val free = prompt == 0.0 && completion == 0.0 && perRequest == 0.0
                val ctx = m.optInt("context_length", 0).takeIf { it > 0 }
                out += CloudModel(id, m.optString("name").ifBlank { id }, ctx, free,
                    prompt?.let { it * 1e6 }, completion?.let { it * 1e6 }, pictures)
            }
        }
        return out.sortedWith(compareBy<CloudModel>({ !it.free }, { it.name.lowercase() }))
    }

    /** The JSON body of a chat request with a system and a user message. */
    fun chatRequest(model: String, system: String, user: String, maxTokens: Int, stream: Boolean): String {
        val messages = JSONArray()
        if (system.isNotBlank()) messages.put(JSONObject().put("role", "system").put("content", system))
        messages.put(JSONObject().put("role", "user").put("content", user))
        return JSONObject().put("model", model).put("messages", messages).put("max_tokens", maxTokens)
            .put("temperature", 0.2).put("stream", stream).toString()
    }

    /** One piece of a streamed answer: [text] to add (may be empty), [done] at the end, [finish] the reason it stopped. */
    data class Piece(val text: String, val done: Boolean, val finish: String? = null, val outputTokens: Int? = null, val promptTokens: Int? = null)

    /** Reads one line of a server-sent-event stream ("data: {...}"); null for lines that carry nothing (comments, blank lines). */
    fun parseStreamLine(line: String): Piece? {
        val t = line.trim()
        if (!t.startsWith("data:")) return null
        val payload = t.removePrefix("data:").trim()
        if (payload == "[DONE]") return Piece("", done = true)
        val o = runCatching { JSONObject(payload) }.getOrNull() ?: return null
        o.optJSONObject("error")?.let { throw CloudException("server", it.optString("message").ifBlank { "the server ended the answer with an error" }) }
        val usage = o.optJSONObject("usage")
        val c = o.optJSONArray("choices")?.optJSONObject(0)
        // Reasoning ("reasoning" or "reasoning_content") is the model's thinking, not the answer: it is not shown.
        val text = c?.optJSONObject("delta")?.let { d -> if (d.isNull("content")) "" else d.optString("content") } ?: ""
        val finish = c?.optString("finish_reason")?.takeIf { it.isNotBlank() && it != "null" }
        return Piece(text, done = false, finish = finish, outputTokens = usage?.optInt("completion_tokens"), promptTokens = usage?.optInt("prompt_tokens"))
    }

    /** The answer text of a reply that was not streamed. */
    fun parseReply(body: String): String {
        val c = JSONObject(body).optJSONArray("choices")?.optJSONObject(0) ?: throw CloudException("server", "the reply held no answer")
        val m = c.optJSONObject("message")
        return if (m == null || m.isNull("content")) "" else m.optString("content")
    }

    /** A plain sentence for an HTTP error, read from the provider's own message where it gives one (never the key). */
    fun error(code: Int, body: String?): CloudException {
        val said = body?.let { b ->
            runCatching {
                val o = JSONObject(b)
                o.optJSONObject("error")?.optString("message")?.takeIf { it.isNotBlank() }
                    ?: o.optString("detail").takeIf { it.isNotBlank() } ?: o.optString("message").takeIf { it.isNotBlank() }
                    ?: o.optString("title").takeIf { it.isNotBlank() }
            }.getOrNull()
        }?.take(200)
        val tail = said?.let { " ($it)" } ?: ""
        return when (code) {
            401, 403 -> CloudException("key", "the key was not accepted$tail", code)
            402 -> CloudException("credits", "the account has no credits left for this model$tail", code)
            404 -> CloudException("model", "the model was not found$tail", code)
            408 -> CloudException("network", "the request took too long$tail", code)
            429 -> CloudException("limit", "too many requests for now, the free limit was reached$tail", code)
            in 500..599 -> CloudException("server", "the provider's server had a problem$tail", code)
            else -> CloudException("server", "the request failed with HTTP $code$tail", code)
        }
    }
}

/** Talks to one provider. [key] is asked for at each request, so it is held in memory only while a request is made. */
class CloudClient(
    val base: String,
    private val key: () -> String?,
    private val connectTimeoutMs: Int = 15_000,
    private val readTimeoutMs: Int = 120_000,
) {
    private fun open(path: String, method: String): HttpURLConnection {
        val c = try { URL(base.trimEnd('/') + path).openConnection() as HttpURLConnection }
                catch (e: Exception) { throw CloudException("network", "the address could not be opened") }
        c.requestMethod = method
        c.connectTimeout = connectTimeoutMs
        c.readTimeout = readTimeoutMs
        c.setRequestProperty("Accept", if (method == "POST") "text/event-stream, application/json" else "application/json")
        c.setRequestProperty("User-Agent", "LocalSecondBrain")
        // Shown by OpenRouter in its own pages about the request; no personal detail.
        c.setRequestProperty("X-Title", "Local Second Brain")
        key()?.takeIf { it.isNotBlank() }?.let { c.setRequestProperty("Authorization", "Bearer $it") }
        return c
    }

    private fun readAll(s: java.io.InputStream?): String? = s?.use { it.readBytes().toString(Charsets.UTF_8) }

    private fun <T> call(block: () -> T): T = try { block() } catch (e: CloudException) { throw e }
        catch (e: java.net.SocketTimeoutException) { throw CloudException("network", "the provider did not answer in time") }
        catch (e: java.net.UnknownHostException) { throw CloudException("network", "the provider could not be reached (no internet?)") }
        catch (e: java.net.ConnectException) { throw CloudException("network", "the provider could not be reached") }
        catch (e: javax.net.ssl.SSLException) { throw CloudException("network", "the secure connection failed") }
        catch (e: IOException) { throw CloudException("network", "the connection failed: ${e.javaClass.simpleName}") }

    /** The provider's model list. */
    fun models(provider: CloudProviders.Provider): List<CloudModel> = call {
        val c = open("/models", "GET")
        try {
            val code = c.responseCode
            if (code !in 200..299) throw CloudApi.error(code, readAll(c.errorStream))
            CloudApi.parseModels(provider, readAll(c.inputStream) ?: "{}")
        } finally { c.disconnect() }
    }

    data class Reply(val text: String, val outputTokens: Int, val promptTokens: Int, val millis: Long, val firstTextMillis: Long, val stoppedByLimit: Boolean)

    /**
     * Writes an answer, streamed: [onText] gets the text written so far and may return false to stop.
     * A server that does not stream (plain JSON reply) is read too.
     */
    fun chat(model: String, system: String, user: String, maxTokens: Int, onText: ((String) -> Boolean)? = null): Reply = call {
        val t0 = System.currentTimeMillis()
        val c = open("/chat/completions", "POST")
        c.doOutput = true
        c.setRequestProperty("Content-Type", "application/json")
        try {
            c.outputStream.use { it.write(CloudApi.chatRequest(model, system, user, maxTokens, stream = true).toByteArray()) }
            val code = c.responseCode
            if (code !in 200..299) throw CloudApi.error(code, readAll(c.errorStream))
            val type = c.contentType ?: ""
            if (!type.contains("event-stream")) {
                val text = CloudApi.parseReply(readAll(c.inputStream) ?: "{}")
                onText?.invoke(text)
                val now = System.currentTimeMillis()
                return@call Reply(text, 0, 0, now - t0, now - t0, false)
            }
            val sb = StringBuilder()
            var first = 0L; var out = 0; var prompt = 0; var finish: String? = null
            BufferedReader(InputStreamReader(c.inputStream, Charsets.UTF_8)).use { r ->
                while (true) {
                    val line = r.readLine() ?: break
                    val p = CloudApi.parseStreamLine(line) ?: continue
                    if (p.done) break
                    p.outputTokens?.takeIf { it > 0 }?.let { out = it }
                    p.promptTokens?.takeIf { it > 0 }?.let { prompt = it }
                    p.finish?.let { finish = it }
                    if (p.text.isNotEmpty()) {
                        if (first == 0L) first = System.currentTimeMillis() - t0
                        sb.append(p.text)
                        if (onText?.invoke(sb.toString()) == false) break
                    }
                }
            }
            Reply(sb.toString(), out, prompt, System.currentTimeMillis() - t0, first, finish == "length")
        } finally { c.disconnect() }
    }
}

/**
 * A cloud model as the app's [LanguageModel]. Prompts are kept to the phone model's size (4,096 tokens, counted
 * on the safe side), so the same prompt can go to the phone model when the cloud cannot answer.
 */
class CloudLanguageModel(
    val provider: CloudProviders.Provider,
    val model: CloudModel,
    private val client: CloudClient,
    override val contextTokens: Int = 4096,
    /** Longest answer (v0.4.1): the most tokens the model may write for one answer, its thinking included. */
    val answerTokens: Int = ANSWER_TOKENS,
) : LanguageModel {
    override val id: String = "cloud:${provider.id}:${model.id}"
    /** About three characters a token: more tokens than most tokenizers count, so a prompt sized with it fits. */
    override fun countTokens(text: String): Int = (text.length + 2) / 3
    override fun generate(system: String, user: String, maxTokens: Int, onText: ((String) -> Boolean)?): Generation {
        // Thinking models count their thinking against max_tokens: with the phone's 512 they could spend it all thinking
        // and write no answer (the tester's phone, Dec 26: an empty Chat answer at 129 tokens/s). They get room to think.
        val r = try { client.chat(model.id, system, user, answerLimit(system, user, maxTokens), onText) }
        catch (e: CloudException) {
            // A model that allows fewer tokens than the Longest answer refuses the request before it writes anything:
            // ask once more within the default, which every listed model took in the checks.
            if (e.httpCode !in setOf(400, 422) || !mentionsTokenLimit(e.message) || answerLimit(system, user, maxTokens) <= ANSWER_TOKENS) throw e
            client.chat(model.id, system, user, maxOf(maxTokens, ANSWER_TOKENS), onText)
        }
        // An answer that is only thinking is no answer: the phone model writes it instead, and the note says why.
        if (io.github.jalam1001.lsb.rag.LlmCatalog.withoutThinking(r.text).isBlank())
            throw CloudException("empty", if (r.stoppedByLimit) "the model wrote only its thinking and ran out of room before the answer" else "the model wrote only its thinking, no answer")
        val outTokens = if (r.outputTokens > 0) r.outputTokens else countTokens(r.text)
        val gen = (r.millis - r.firstTextMillis).coerceAtLeast(1)
        return Generation(r.text, GenerationStats(if (r.promptTokens > 0) r.promptTokens else countTokens(system + user), outTokens, r.firstTextMillis, gen), r.stoppedByLimit)
    }

    /** The max_tokens sent: the Longest answer (or more when the caller asks for more), within the model's own context when the list gives it. */
    fun answerLimit(system: String, user: String, maxTokens: Int): Int {
        val want = maxOf(maxTokens, answerTokens)
        val ctx = model.contextTokens ?: return want
        return want.coerceAtMost((ctx - countTokens(system + user) - 64).coerceAtLeast(maxTokens))
    }

    companion object {
        const val MIN_ANSWER_TOKENS = 1000
        const val MAX_ANSWER_TOKENS = 32000
        val ANSWER_CHOICES = listOf(2048, 4096, 8192, 16384)
        fun mentionsTokenLimit(m: String?) = m != null && Regex("max[_ ]?(completion[_ ])?tokens|maximum (context|number of tokens)|too (many|large)", RegexOption.IGNORE_CASE).containsMatchIn(m)
        /** The default longest cloud answer, thinking included: room for a thinking model (Kimi K3 on the tester's phone) to think and then answer. */
        const val ANSWER_TOKENS = 4096
        fun isCloud(id: String?) = id?.startsWith("cloud:") == true
        /** "NVIDIA · deepseek-v3.2" for "cloud:nvidia:deepseek-ai/deepseek-v3.2". */
        fun label(id: String): String {
            val p = CloudProviders.byId(id.removePrefix("cloud:").substringBefore(':'))
            val m = id.removePrefix("cloud:").substringAfter(':')
            return (p?.name ?: "Cloud") + " · " + m.substringAfter('/').removeSuffix(":free")
        }
    }
}

/**
 * Asks the cloud model first and the phone model when the cloud cannot answer (no internet, the key refused,
 * the free limit reached, a server error). The [Generation] says which model wrote the answer and why the
 * phone wrote it. Nothing is retried in the cloud after a failure, so a stopped answer is not sent twice.
 */
class CloudOrLocalModel(
    val cloud: CloudLanguageModel,
    private val local: () -> LanguageModel?,
    private val online: () -> Boolean,
    private val onCloudFailure: (CloudException) -> Unit = {},
) : LanguageModel {
    override val id: String get() = cloud.id
    override val contextTokens: Int get() = cloud.contextTokens
    override fun countTokens(text: String) = cloud.countTokens(text)
    override fun generate(system: String, user: String, maxTokens: Int, onText: ((String) -> Boolean)?): Generation {
        val why = if (!online()) "there is no internet connection" else try {
            return cloud.generate(system, user, maxTokens, onText)
        } catch (e: CloudException) { onCloudFailure(e); e.message }
        val lm = local() ?: throw CloudException("network", "${cloud.provider.name} could not answer: $why; and no answer model is installed on this phone")
        val g = lm.generate(system, user, maxTokens, onText)
        return g.copy(modelId = lm.id, note = "${cloud.provider.name} could not answer ($why), so this answer was written on this phone")
    }
}
