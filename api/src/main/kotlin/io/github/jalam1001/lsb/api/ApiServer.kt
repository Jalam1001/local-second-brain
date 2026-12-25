package io.github.jalam1001.lsb.api

import fi.iki.elonen.NanoHTTPD
import io.github.jalam1001.lsb.engine.SecondBrain
import io.github.jalam1001.lsb.model.Category
import org.json.JSONArray
import org.json.JSONException
import org.json.JSONObject
import java.io.File

/**
 * Local REST API (PRD section 12). Binds to 127.0.0.1 only. Requests whose
 * Host header is not a loopback name are refused, which blocks web pages from
 * reaching the API through DNS rebinding. An optional bearer token can be
 * required. The API uses the same [SecondBrain] engine as the app.
 */
class ApiServer(
    private val brain: SecondBrain,
    private val port: Int = 8080,
    private val token: () -> String? = { null },
    private val appVersion: String = "dev",
    /** Platform-specific routes (model management). Return null when the route is not handled. */
    private val extra: (method: String, path: String, body: JSONObject?) -> ApiResponse? = { _, _, _ -> null },
    /** Locations new roots may be added under (storage the app is allowed to read). */
    private val allowedRootPrefixes: () -> List<String> = { listOf("/") },
    /** Rows for the browser page (the answer model and such) that only the app knows. */
    private val pageFacts: () -> List<Pair<String, String>> = { emptyList() },
) : NanoHTTPD("127.0.0.1", port) {

    class ApiResponse(val status: Int, val body: Any)

    class ApiError(val status: Int, val code: String, override val message: String) : Exception(message)

    override fun serve(session: IHTTPSession): Response {
        return try {
            checkHost(session)
            // A browser opening the address gets a readable page (v0.3.3); programs get JSON as before.
            if (session.method == Method.GET && session.uri.trimEnd('/').isEmpty() && (session.headers["accept"] ?: "").contains("text/html")) return page(session)
            checkToken(session)
            val method = session.method.name
            val path = session.uri.trimEnd('/').ifEmpty { "/" }
            val body = readBody(session)
            val r = route(method, path, body, session.parms)
            json(r.status, r.body)
        } catch (e: ApiError) {
            error(e.status, e.code, e.message)
        } catch (e: JSONException) {
            error(400, "bad_json", "request body is not valid JSON: ${e.message}")
        } catch (e: Exception) {
            error(500, "internal_error", e.toString())
        }
    }

    private fun page(s: IHTTPSession): Response {
        val t = token()
        val allowed = t == null || (s.headers["authorization"] ?: "") == "Bearer $t"
        val facts = mutableListOf("Version" to appVersion, "Address" to "http://127.0.0.1:$port",
            "Access token" to if (t == null) "Not needed" else "Needed for every address")
        if (allowed) {
            runCatching { facts += "Files indexed" to String.format(java.util.Locale.US, "%,d", brain.stats().files) }
            runCatching { facts += pageFacts() }
        }
        return newFixedLengthResponse(Response.Status.OK, "text/html; charset=utf-8", ApiDocs.page(facts))
    }

    private fun checkHost(s: IHTTPSession) {
        val host = (s.headers["host"] ?: "").substringBefore(':').lowercase()
        if (host.isNotEmpty() && host !in setOf("127.0.0.1", "localhost", "[::1]", "::1"))
            throw ApiError(403, "forbidden_host", "only loopback host names are accepted")
    }

    private fun checkToken(s: IHTTPSession) {
        val t = token() ?: return
        val auth = s.headers["authorization"] ?: ""
        if (auth != "Bearer $t") throw ApiError(401, "unauthorized", "missing or wrong bearer token (see the app's API settings)")
    }

    private fun readBody(s: IHTTPSession): JSONObject? {
        if (s.method != Method.POST && s.method != Method.PUT) return null
        val len = s.headers["content-length"]?.toIntOrNull() ?: 0
        if (len <= 0) return null
        if (len > 1_000_000) throw ApiError(413, "too_large", "request body larger than 1 MB")
        val buf = ByteArray(len)
        var read = 0
        while (read < len) {
            val n = s.inputStream.read(buf, read, len - read)
            if (n < 0) break
            read += n
        }
        val text = String(buf, 0, read, Charsets.UTF_8).trim()
        if (text.isEmpty()) return null
        return JSONObject(text)
    }

    private fun categories(body: JSONObject?, params: Map<String, String>): Set<Category>? {
        val raw = ArrayList<String>()
        body?.optString("category")?.takeIf { it.isNotBlank() }?.let { raw += it }
        body?.optJSONArray("categories")?.let { a -> for (i in 0 until a.length()) raw += a.getString(i) }
        params["category"]?.let { raw += it.split(',') }
        if (raw.isEmpty()) return null
        return raw.map { Category.parse(it) ?: throw ApiError(400, "bad_category", "unknown category '$it' (use document, image, audio, video, apk, other)") }.toSet()
    }

    private fun requireQuery(body: JSONObject?, params: Map<String, String>): String {
        val q = body?.optString("query")?.takeIf { it.isNotBlank() } ?: params["q"] ?: params["query"]
        if (q.isNullOrBlank()) throw ApiError(400, "missing_query", "provide a non-empty \"query\" string")
        if (q.length > 2000) throw ApiError(400, "query_too_long", "query longer than 2000 characters")
        return q
    }

    fun route(method: String, path: String, body: JSONObject?, params: Map<String, String> = emptyMap()): ApiResponse {
        extra(method, path, body)?.let { return it }
        fun ok(b: Any) = ApiResponse(200, b)
        return when {
            path == "/" && method == "GET" -> ok(JSONObject()
                .put("service", "Local Second Brain")
                .put("version", appVersion)
                .put("page", "Open http://127.0.0.1:$port in a browser for these addresses explained.")
                .put("endpoints", JSONArray(ApiDocs.lines())))
            path == "/status" && method == "GET" -> ok(JSONObject()
                .put("service", "Local Second Brain")
                .put("version", appVersion)
                .put("status", "ok")
                .put("uptime_ms", System.currentTimeMillis() - brain.startedAtMillis)
                .put("models", Json.any(brain.models.describe()))
                .put("semantic_text_ready", brain.models.textReady())
                .put("semantic_visual_ready", brain.models.visualReady())
                .put("indexing", Json.progress(brain.progress()))
                .put("files_indexed", brain.stats().files))
            path == "/stats" && method == "GET" -> ok(Json.stats(brain.stats()))
            path == "/categories" && method == "GET" -> {
                val s = brain.stats()
                ok(JSONObject().put("categories", JSONArray(Category.entries.map { c ->
                    JSONObject().put("category", c.label).put("files", s.byCategory[c] ?: 0)
                })))
            }
            path == "/roots" && method == "GET" -> ok(JSONObject().put("roots", JSONArray(brain.roots().map { Json.root(it) })))
            path == "/roots" && method == "POST" -> {
                val p = body?.optString("path")?.takeIf { it.isNotBlank() } ?: throw ApiError(400, "missing_path", "provide \"path\" of a folder")
                val f = File(p)
                val canonical = runCatching { f.canonicalPath }.getOrDefault(p)
                if (allowedRootPrefixes().none { canonical == it.trimEnd('/') || canonical.startsWith(it.trimEnd('/') + "/") })
                    throw ApiError(403, "path_not_allowed", "folder is outside the storage this app may read")
                if (!f.isDirectory) throw ApiError(404, "not_a_folder", "no readable folder at $p")
                val r = brain.store.addRoot(canonical, body.optString("label").ifBlank { f.name })
                ApiResponse(201, Json.root(r))
            }
            path.startsWith("/roots/") && method == "DELETE" -> {
                val id = path.removePrefix("/roots/").toLongOrNull() ?: throw ApiError(400, "bad_id", "root id must be a number")
                if (brain.roots().none { it.id == id }) throw ApiError(404, "not_found", "no root with id $id")
                val dropped = brain.removeRoot(id)
                ok(JSONObject().put("removed", id).put("files_dropped", dropped))
            }
            path == "/index" && method == "POST" -> {
                if (brain.roots().isEmpty()) throw ApiError(409, "no_roots", "add a folder first (POST /roots)")
                if (!brain.models.textReady() || !brain.models.visualReady())
                    throw ApiError(409, "models_missing", "install the models first (POST /models/download or POST /models/import)")
                val ids = body?.optJSONArray("roots")?.let { a -> (0 until a.length()).map { a.getLong(it) }.toSet() }
                if (!brain.startIndexing(ids)) throw ApiError(409, "already_running", "an indexing run is already in progress")
                ApiResponse(202, JSONObject().put("started", true).put("progress", Json.progress(brain.progress())))
            }
            path == "/index/progress" && method == "GET" -> ok(Json.progress(brain.progress()))
            path == "/index/cancel" && method == "POST" -> { brain.cancelIndexing(); ok(JSONObject().put("cancelling", brain.progress().running)) }
            path == "/search" && method == "POST" -> {
                val q = requireQuery(body, params)
                val limit = (body?.optInt("limit", 20) ?: 20).coerceIn(1, 100)
                val t0 = System.currentTimeMillis()
                val hits = brain.search(q, categories(body, params), limit)
                ok(JSONObject().put("query", q).put("took_ms", System.currentTimeMillis() - t0)
                    .put("count", hits.size).put("results", JSONArray(hits.map { Json.hit(it) })))
            }
            path == "/query" && method == "POST" -> {
                val q = requireQuery(body, params)
                val limit = (body?.optInt("limit", 20) ?: 20).coerceIn(1, 100)
                val modeRaw = body?.optString("answer")?.ifBlank { null } ?: params["answer"]
                val mode = if (modeRaw == null) io.github.jalam1001.lsb.engine.AnswerMode.AUTO
                    else io.github.jalam1001.lsb.engine.AnswerMode.parse(modeRaw) ?: throw ApiError(400, "bad_answer_mode", "answer must be auto, llm or summary")
                val r = brain.query(q, body?.optString("conversation")?.ifBlank { null } ?: "default", categories(body, params), limit, mode,
                    describePictures = if (body?.optBoolean("describe") == true) 3 else 0)
                val answer = JSONObject().put("text", r.answer).put("kind", r.answerKind)
                val rag = r.rag
                if (rag != null) {
                    answer.put("model", rag.modelId).put("model_text", rag.text)
                        .put("citations", JSONArray(rag.cited.map { n -> r.hits[n - 1].let { h ->
                            JSONObject().put("source", n).put("file_id", h.file.id).put("name", h.file.name).put("location", h.file.location) } }))
                        .put("citations_added_by_app", JSONArray(rag.addedCitations))
                    if (body?.optBoolean("include_prompt") == true) answer.put("prompt", JSONObject().put("system", io.github.jalam1001.lsb.rag.Rag.SYSTEM).put("user", rag.promptUser))
                    answer
                        .put("invalid_citations", JSONArray(rag.invalidCitations))
                        .put("says_not_found", rag.saysNotFound)
                        .put("stopped_by_limit", rag.stoppedByLimit)
                        .put("generation", JSONObject().put("prompt_tokens", rag.stats.promptTokens).put("output_tokens", rag.stats.outputTokens)
                            .put("prefill_ms", rag.stats.prefillMillis).put("generate_ms", rag.stats.generateMillis)
                            .put("prefill_tokens_per_s", Json.round(rag.stats.prefillTokensPerSecond.toFloat()))
                            .put("output_tokens_per_s", Json.round(rag.stats.outputTokensPerSecond.toFloat())))
                        .put("cloud", rag.modelId.startsWith("cloud:"))
                        .put("note", (if (rag.modelId.startsWith("cloud:")) "Written by a cloud model on the provider's servers (the question and the numbered results below were sent there)"
                            else "Written on this device by the local language model") + " from the numbered results below; [n] refers to result n. File locations come from the index, not from the model.")
                    rag.note?.let { answer.put("fallback_note", it) }
                } else if (r.answerKind == "folder") {
                    answer.put("folder", r.folder ?: JSONObject.NULL).put("undescribed_pictures", r.undescribed.size)
                        .put("note", "Every indexed file of the folder, described from what the index holds (picture descriptions, text read in pictures, document text).")
                } else {
                    answer.put("note", "Summary assembled by the system from the results below; only the evidence is file content.")
                }
                r.llmNote?.let { answer.put("llm_note", it) }
                ok(JSONObject()
                    .put("query", r.query)
                    .put("interpreted", JSONObject().put("subject", r.parsed.subject).put("visual_phrase", r.parsed.visualPhrase)
                        .put("categories", JSONArray(r.parsed.categories.map { it.label })).put("refers_to_previous", r.parsed.refersToPrevious)
                        .put("visual_intent", r.parsed.visualIntent))
                    .put("answer", answer)
                    .put("summary", r.summary)
                    .put("found", r.found)
                    .put("about_previous_results", r.aboutPrevious)
                    .put("took_ms", r.tookMillis)
                    .put("retrieval_ms", r.retrievalMillis)
                    .put("count", r.hits.size)
                    .put("results", JSONArray(r.hits.mapIndexed { i, h -> Json.hit(h).put("source", i + 1) })))
            }
            path == "/files" && method == "GET" -> {
                val cat = params["category"]?.let { Category.parse(it) ?: throw ApiError(400, "bad_category", "unknown category '$it'") }
                val status = params["status"]?.let { s -> io.github.jalam1001.lsb.model.IndexStatus.entries.firstOrNull { it.label == s } ?: throw ApiError(400, "bad_status", "unknown status '$s'") }
                val limit = params["limit"]?.toIntOrNull()?.coerceIn(1, 1000) ?: 100
                val offset = params["offset"]?.toIntOrNull()?.coerceAtLeast(0) ?: 0
                val files = brain.store.files(cat, status, limit, offset)
                ok(JSONObject().put("count", files.size).put("files", JSONArray(files.map { Json.file(it) })))
            }
            path.startsWith("/sources/") && method == "GET" -> {
                val id = path.removePrefix("/sources/").toLongOrNull() ?: throw ApiError(400, "bad_id", "source id must be a number")
                val f = brain.file(id) ?: throw ApiError(404, "not_found", "no indexed file with id $id")
                val exists = File(f.location).exists()
                ok(JSONObject().put("file", Json.file(f)).put("exists_on_storage", exists)
                    .put("chunks", JSONArray(brain.store.chunksOf(id).map { Json.chunk(it) })))
            }
            // Raw per-file similarities before thresholds, for calibration and diagnosis (read-only).
            path == "/debug/scores" && method == "POST" -> {
                val q = io.github.jalam1001.lsb.retrieval.QueryParser.parse(requireQuery(body, params))
                val sc = brain.retriever.scores(q)
                val out = JSONArray()
                for (fid in (sc.text.keys + sc.visual.keys + sc.keyword.keys)) {
                    val f = brain.store.file(fid) ?: continue
                    out.put(JSONObject().put("location", f.location).put("category", f.category.label)
                        .put("text", sc.text[fid]?.second?.toDouble()).put("visual", sc.visual[fid]?.second?.toDouble())
                        .put("keyword", sc.keyword[fid]?.second?.toDouble()))
                }
                ok(JSONObject().put("subject", q.subject).put("visual_phrase", q.visualPhrase)
                    .put("categories", JSONArray(q.categories.map { it.label })).put("visual_intent", q.visualIntent).put("files", out))
            }
            path in setOf("/status", "/stats", "/categories", "/roots", "/index", "/index/progress", "/index/cancel", "/search", "/query", "/files") ->
                throw ApiError(405, "method_not_allowed", "$method is not allowed on $path")
            else -> throw ApiError(404, "not_found", "no endpoint $method $path")
        }
    }

    private fun json(status: Int, body: Any): Response {
        val text = when (body) { is JSONObject -> body.toString(2); is JSONArray -> body.toString(2); else -> body.toString() }
        val st = object : Response.IStatus {
            override fun getDescription() = "$status " + (reasons[status] ?: "Status")
            override fun getRequestStatus() = status
        }
        return newFixedLengthResponse(st, "application/json; charset=utf-8", text + "\n")
    }

    private val reasons = mapOf(200 to "OK", 201 to "Created", 202 to "Accepted", 400 to "Bad Request", 401 to "Unauthorized",
        403 to "Forbidden", 404 to "Not Found", 405 to "Method Not Allowed", 409 to "Conflict", 413 to "Payload Too Large",
        500 to "Internal Server Error", 503 to "Service Unavailable")

    private fun error(status: Int, code: String, message: String) =
        json(status, JSONObject().put("error", JSONObject().put("code", code).put("message", message).put("status", status)))
}
