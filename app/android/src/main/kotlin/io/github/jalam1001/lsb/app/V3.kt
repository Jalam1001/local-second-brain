package io.github.jalam1001.lsb.app

import io.github.jalam1001.lsb.advice.PhoneAdvisor
import io.github.jalam1001.lsb.api.ApiServer
import io.github.jalam1001.lsb.hf.HuggingFace
import io.github.jalam1001.lsb.rag.LlmCatalog
import io.github.jalam1001.lsb.translate.Translator
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/** Reads Hugging Face's public API over HTTPS. Only called when the user searches or adds a model. */
object HfClient {
    fun get(url: String, maxBytes: Int = 8 shl 20): String {
        require(url.startsWith(HuggingFace.API + "/"))
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 20_000; c.readTimeout = 30_000
        c.setRequestProperty("User-Agent", "LocalSecondBrain/${BuildConfig.VERSION_NAME}")
        c.setRequestProperty("Accept", "application/json")
        try {
            val code = c.responseCode
            if (code != 200) throw IllegalStateException(if (code == 401 || code == 403) "Hugging Face needs a sign-in for this repository" else "Hugging Face answered HTTP $code")
            val b = c.inputStream.use { it.readNBytes(maxBytes + 1) }
            if (b.size > maxBytes) throw IllegalStateException("answer from Hugging Face is too large")
            return String(b, Charsets.UTF_8)
        } finally { c.disconnect() }
    }

    fun search(words: String) = HuggingFace.parseSearch(get(HuggingFace.searchUrl(words)))
    fun info(repo: String) = HuggingFace.parseInfo(get(HuggingFace.infoUrl(repo)))
    fun files(info: HuggingFace.RepoInfo) = HuggingFace.files(HuggingFace.parseTree(get(HuggingFace.treeUrl(info.id, info.sha))))
}

/** The phone as the advisor sees it. */
fun phoneOf(app: LsbApp): PhoneAdvisor.Phone {
    val dir = app.sharedModels("answer") ?: app.filesDir
    val free = runCatching { android.os.StatFs(dir.absolutePath).availableBytes }.getOrDefault(0L)
    val chip = runCatching { android.os.Build.SOC_MODEL }.getOrNull()?.takeIf { it.isNotBlank() && it != android.os.Build.UNKNOWN }
        ?: android.os.Build.HARDWARE
    return PhoneAdvisor.Phone(app.llm.deviceRamBytes, free, chip, Runtime.getRuntime().availableProcessors(), android.os.Build.MANUFACTURER, android.os.Build.MODEL)
}

fun adviceJson(a: PhoneAdvisor.Advice): JSONObject {
    fun pick(p: PhoneAdvisor.Pick?) = p?.let { JSONObject().put("model", it.model.id).put("name", it.model.displayName).put("fit", it.fit.name.lowercase()).put("why", it.why).put("bytes", it.model.bytes) } ?: JSONObject.NULL
    return JSONObject().put("summary", a.summary).put("sizes", a.sizes).put("quantization", a.quantization)
        .put("best", pick(a.best)).put("faster", pick(a.faster)).put("more_accurate", pick(a.moreAccurate))
        .put("storage_note", a.storageNote ?: JSONObject.NULL).put("measured", a.measured ?: JSONObject.NULL)
}

private fun fileJson(c: HuggingFace.Choice, ram: Long) = JSONObject().put("file", c.file.path).put("bytes", c.file.bytes)
    .put("sha256", c.file.sha256 ?: JSONObject.NULL).put("quant", c.quant?.name ?: JSONObject.NULL).put("quant_plain", c.quant?.plain ?: JSONObject.NULL)
    .put("projector", c.projector?.path ?: JSONObject.NULL).put("projector_bytes", c.projector?.bytes ?: 0)
    .put("fit", PhoneAdvisor.fit(c.file.bytes + (c.projector?.bytes ?: 0), ram).name.lowercase())

/** REST routes for chat, the translator, Hugging Face and the phone advice (v0.3.0). */
fun v3Routes(app: LsbApp, method: String, path: String, body: JSONObject?): ApiServer.ApiResponse? = when {
    path == "/advice" && method == "GET" -> ApiServer.ApiResponse(200, adviceJson(PhoneAdvisor.advise(phoneOf(app))).put("phone", JSONObject()
        .put("ram_bytes", phoneOf(app).ramBytes).put("free_storage_bytes", phoneOf(app).freeStorageBytes).put("chip", phoneOf(app).chip).put("cores", phoneOf(app).cores)))
    path == "/hf/search" && method == "POST" -> {
        val q = body?.optString("q")?.takeIf { it.isNotBlank() } ?: throw ApiServer.ApiError(400, "missing_q", "give {\"q\": \"search words\"}")
        val hits = HfClient.search(q)
        ApiServer.ApiResponse(200, JSONObject().put("hits", JSONArray(hits.map { h ->
            JSONObject().put("repo", h.id).put("downloads", h.downloads).put("likes", h.likes).put("architecture", h.architecture ?: JSONObject.NULL)
                .put("runnable", h.runnable ?: JSONObject.NULL).put("gated", h.gated).put("license", h.license ?: JSONObject.NULL).put("params", h.params ?: JSONObject.NULL)
        })))
    }
    path == "/hf/files" && method == "POST" -> {
        val repo = HuggingFace.repoFrom(body?.optString("repo").orEmpty()) ?: throw ApiServer.ApiError(400, "bad_repo", "give {\"repo\": \"owner/name\"}")
        val info = HfClient.info(repo); val files = HfClient.files(info)
        ApiServer.ApiResponse(200, JSONObject().put("repo", info.id).put("revision", info.sha).put("architecture", info.architecture ?: JSONObject.NULL)
            .put("runnable", info.architecture?.let { io.github.jalam1001.lsb.hf.LlamaArchitectures.supports(it) } ?: JSONObject.NULL)
            .put("gated", info.gated).put("license", info.license ?: JSONObject.NULL)
            .put("files", JSONArray(files.choices.map { fileJson(it, app.llm.deviceRamBytes) })).put("split", JSONArray(files.split)))
    }
    path == "/hf/add" && method == "POST" -> {
        val repo = HuggingFace.repoFrom(body?.optString("repo").orEmpty()) ?: throw ApiServer.ApiError(400, "bad_repo", "give {\"repo\": \"owner/name\", \"file\": \"name.gguf\"}")
        val info = HfClient.info(repo); val files = HfClient.files(info)
        val c = files.choices.firstOrNull { it.file.path == body!!.optString("file") } ?: throw ApiServer.ApiError(404, "no_file", "no such GGUF file in $repo")
        val m = try { HuggingFace.toModel(info, c, body!!.optBoolean("pictures", true)) } catch (e: IllegalArgumentException) { throw ApiServer.ApiError(400, "not_addable", e.message ?: "cannot add") }
        if (info.architecture != null && !io.github.jalam1001.lsb.hf.LlamaArchitectures.supports(info.architecture!!))
            throw ApiServer.ApiError(400, "not_runnable", "${info.architecture} models do not run with this app's llama.cpp")
        // A file that is a built-in model's own file downloads as that model (v0.3.3), so the answer names the model downloaded.
        val target = app.llm.builtInFor(m) ?: m
        if (app.llm.addFromHuggingFace(m)) ApiServer.ApiResponse(202, JSONObject().put("started", true).put("model", target.id).put("bytes", target.bytes))
        else throw ApiServer.ApiError(409, "already_running", "a language model installation is already running")
    }
    path == "/chat" && method == "POST" -> {
        val msg = body?.optString("message")?.takeIf { it.isNotBlank() } ?: throw ApiServer.ApiError(400, "missing_message", "give {\"message\": ...}")
        if (body.optBoolean("new", false)) app.chat.reset()
        val att = attachmentFrom(app, body)
        val m = app.chat.send(msg, att, body.optInt("max_tokens", 512))
        ApiServer.ApiResponse(200, JSONObject().put("reply", m.reply).put("model", m.model ?: JSONObject.NULL).put("attachment", m.attachment ?: JSONObject.NULL)
            .put("tokens_per_s", m.tokensPerSecond).put("ms", m.millis).put("note", m.note ?: JSONObject.NULL).put("turns", app.chat.messages.size)
            .put("kind", m.kind).put("about_read_text", att == null && app.chat.messages.dropLast(1).lastOrNull()?.kind == "text")
            .put("cloud", m.cloud).put("fallback_note", m.fallbackNote ?: JSONObject.NULL).put("prompt_tokens", m.promptTokens))
    }
    // Retry (v0.3.1): the last answer written again, or the text read again; it takes the old message's place.
    path == "/chat/retry" && method == "POST" -> {
        val before = app.chat.messages.lastOrNull()
        val m = app.chat.retryLast(body?.optInt("max_tokens", 512) ?: 512)
        ApiServer.ApiResponse(200, JSONObject().put("reply", m.reply).put("kind", m.kind).put("note", m.note ?: JSONObject.NULL)
            .put("question", m.user).put("same_question", before?.user == m.user).put("attachment", m.attachment ?: JSONObject.NULL)
            .put("ms", m.millis).put("turns", app.chat.messages.size))
    }
    // Translate a chat answer in place (v0.3.3): the answer stays, the translation is kept under it.
    path == "/chat/translate" && method == "POST" -> {
        val to = io.github.jalam1001.lsb.translate.Translator.byCode(body?.optString("to")) ?: throw ApiServer.ApiError(400, "unknown_language",
            "give {\"to\": one of " + io.github.jalam1001.lsb.translate.Translator.languages.joinToString { it.code } + "}")
        val i = body?.optInt("index", app.chat.messages.lastIndex) ?: app.chat.messages.lastIndex
        val (t, err) = app.chat.translateReply(i, to)
        if (t == null) throw ApiServer.ApiError(409, "not_translated", err ?: "not translated")
        ApiServer.ApiResponse(200, JSONObject().put("index", i).put("to", t.to.code).put("text", t.text).put("model", t.model).put("ms", t.millis)
            .put("answer_kept", app.chat.messages.getOrNull(i)?.reply?.isNotBlank() == true).put("turns", app.chat.messages.size))
    }
    path == "/chat/reset" && method == "POST" -> { app.chat.reset(); ApiServer.ApiResponse(200, JSONObject().put("reset", true)) }
    // OCR in the chat (v0.3.1): the text of a picture (PP-OCRv5) or a document (its text, scanned pages by OCR) as a chat message.
    path == "/chat/read" && method == "POST" -> {
        if (body?.optBoolean("new", false) == true) app.chat.reset()
        val att = attachmentFrom(app, body) ?: throw ApiServer.ApiError(400, "missing_path", "give {\"path\": a picture or document in shared storage}")
        // From 0.5.1, "reader": "tables" reads it with DT-OCR-1.0 (Tables and formulas) instead of PP-OCRv5 ("words", the default).
        val tables = body?.optString("reader", "words") == "tables"
        if (tables && !app.tables.ready()) throw ApiServer.ApiError(409, "not_ready", "Tables and formulas (DT-OCR-1.0) is not on this phone; POST /tables-formulas/pick {\"choice\": \"dtocr\"} first")
        val m = if (tables) app.chat.readTablesIntoChat(att) else app.chat.readIntoChat(att)
        val (nt, nf) = io.github.jalam1001.lsb.inference.TablesFormulas.counts(m.reply)
        ApiServer.ApiResponse(200, JSONObject().put("text", m.reply).put("tables", nt).put("formulas", nf).put("stopped_before_end", m.fallbackNote != null).put("reader", m.model ?: JSONObject.NULL).put("attachment", m.attachment ?: JSONObject.NULL)
            .put("by_ocr", att.picture).put("lines", m.reply.lines().count { it.isNotBlank() }).put("ms", m.millis).put("note", m.note ?: JSONObject.NULL)
            .put("kind", m.kind).put("turns", app.chat.messages.size))
    }
    // Voice in and out (v0.3.2).
    path == "/voice" && method == "GET" -> ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.voice.describe()) as JSONObject)
    path == "/voice/download" && method == "POST" -> {
        val m = io.github.jalam1001.lsb.voice.VoiceCatalog.byId(body?.optString("id").orEmpty()) ?: throw ApiServer.ApiError(400, "unknown_voice", "give {\"id\": a voice model}")
        if (app.voice.startDownload(m)) ApiServer.ApiResponse(202, JSONObject().put("started", true).put("id", m.id).put("bytes", m.bytes))
        else throw ApiServer.ApiError(409, "already_running", "a voice download is already running")
    }
    path == "/voice/remove" && method == "POST" -> {
        val m = io.github.jalam1001.lsb.voice.VoiceCatalog.byId(body?.optString("id").orEmpty()) ?: throw ApiServer.ApiError(400, "unknown_voice", "give {\"id\": a voice model}")
        ApiServer.ApiResponse(200, JSONObject().put("removed", app.voice.remove(m)).put("installed", app.voice.isInstalled(m)))
    }
    path == "/voice/select" && method == "POST" -> {
        val id = body?.optString("id").orEmpty()
        val vm = io.github.jalam1001.lsb.voice.VoiceCatalog.byId(id)
        // A listener (v0.5.0): Whisper small or TinyASR English becomes the mic's.
        if (vm?.kind == "listen") {
            if (!app.voice.isInstalled(vm)) throw ApiServer.ApiError(400, "not_available", "$id is not downloaded")
            app.voice.listenerId = id
            ApiServer.ApiResponse(200, JSONObject().put("listener", app.voice.listenerId).put("selected", app.voice.selectedId))
        } else {
            val ok = id == io.github.jalam1001.lsb.voice.VoiceCatalog.ANDROID || vm?.let { it.kind == "speak" && app.voice.isInstalled(it) } == true
            if (!ok) throw ApiServer.ApiError(400, "not_available", "$id is not a downloaded voice")
            app.voice.selectedId = id
            ApiServer.ApiResponse(200, JSONObject().put("selected", app.voice.selectedId))
        }
    }
    path == "/voice/speak" && method == "POST" -> {
        val text = body?.optString("text")?.takeIf { it.isNotBlank() } ?: throw ApiServer.ApiError(400, "missing_text", "give {\"text\": ...}")
        val out = if (body.optBoolean("save", true)) File(app.cacheDir, "voice-test/" + (body.optString("voice").ifBlank { "chosen" }) + "-" + System.currentTimeMillis() + ".wav") else null
        val s = try { app.voice.speak(io.github.jalam1001.lsb.voice.VoiceText.forSpeech(text), body.optString("voice").ifBlank { null }, body.optString("lang").ifBlank { null },
            play = body.optBoolean("play", false), saveTo = out) } catch (e: IllegalStateException) { throw ApiServer.ApiError(409, "not_spoken", e.message ?: "not spoken") }
        ApiServer.ApiResponse(200, JSONObject().put("voice", s.voice).put("lang", s.lang).put("ms", s.millis).put("first_audio_ms", s.firstAudioMillis)
            .put("audio_s", s.audioSeconds).put("rtf", s.rtf).put("fell_back_from", s.fellBackFrom ?: JSONObject.NULL).put("reason", s.reason ?: JSONObject.NULL)
            .put("file", s.file ?: JSONObject.NULL))
    }
    path == "/voice/listen" && method == "POST" -> {
        val p = body?.optString("path")?.takeIf { it.isNotBlank() } ?: throw ApiServer.ApiError(400, "missing_path", "give {\"path\": a WAV file}")
        val f = File(p)
        val allowed = f.isFile && (app.storageRoots().any { p.startsWith("$it/") } || f.canonicalPath.startsWith(app.cacheDir.canonicalPath + "/"))
        if (!allowed) throw ApiServer.ApiError(400, "bad_path", "WAV file not found in shared storage or the app's voice tests")
        val (samples, rate) = Wav.read(f)
        val listener = body.optString("listener").takeIf { it.isNotBlank() }?.also { id ->
            if (io.github.jalam1001.lsb.voice.VoiceCatalog.byId(id)?.kind != "listen") throw ApiServer.ApiError(400, "unknown_listener", "$id is not a listener")
        }
        val h = try { app.voice.listen(samples, rate, body.optString("lang"), listener) } catch (e: IllegalStateException) { throw ApiServer.ApiError(409, "not_heard", e.message ?: "not heard") }
        ApiServer.ApiResponse(200, JSONObject().put("text", h.text).put("ms", h.millis).put("audio_s", h.audioSeconds).put("lang", h.lang ?: JSONObject.NULL).put("by", h.by))
    }
    // Spoken words in search (v0.5.0).
    // Tables and formulas (v0.5.1): DT-OCR-1.0 as a second reader in Chat, beside PP-OCRv5.
    path == "/tables-formulas" && method == "GET" -> ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.tables.describe()) as JSONObject)
    path == "/tables-formulas/pick" && method == "POST" -> {
        val c = body?.optString("choice").orEmpty()
        if (c != io.github.jalam1001.lsb.inference.TablesFormulas.OFF && c != io.github.jalam1001.lsb.inference.TablesFormulas.DTOCR)
            throw ApiServer.ApiError(400, "unknown_choice", "give {\"choice\": \"off\" or \"dtocr\"}; off deletes DT-OCR's files")
        app.tables.pick(c)
        ApiServer.ApiResponse(if (app.tables.install.running) 202 else 200, io.github.jalam1001.lsb.api.Json.any(app.tables.describe()) as JSONObject)
    }
    path == "/tables-formulas/cancel" && method == "POST" -> { app.tables.cancelDownload(); ApiServer.ApiResponse(200, JSONObject().put("cancelling", app.tables.install.running)) }
    path == "/tables-formulas/stop" && method == "POST" -> { app.tables.stop(); ApiServer.ApiResponse(200, JSONObject().put("stopping", app.tables.reading)) }
    path == "/spoken-words" && method == "GET" -> ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.spoken.describe()) as JSONObject)
    path == "/spoken-words/pick" && method == "POST" -> {
        val c = body?.optString("choice").orEmpty()
        if (c != SpokenWordsManager.OFF && c != SpokenWordsManager.TINYASR) throw ApiServer.ApiError(400, "bad_choice", "give {\"choice\": \"off\" or \"tinyasr\"}")
        app.spoken.pick(c)
        ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.spoken.describe()) as JSONObject)
    }
    path == "/spoken-words/stop" && method == "POST" -> { app.spoken.stop(); ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.spoken.describe()) as JSONObject) }
    path == "/spoken-words/continue" && method == "POST" -> { app.spoken.continuePass(); ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.spoken.describe()) as JSONObject) }
    path == "/spoken-words/remove" && method == "POST" -> {
        val removed = app.spoken.remove()
        ApiServer.ApiResponse(200, (io.github.jalam1001.lsb.api.Json.any(app.spoken.describe()) as JSONObject).put("removed", removed))
    }
    path == "/translate" && method == "POST" -> {
        val to = Translator.byCode(body?.optString("to")) ?: throw ApiServer.ApiError(400, "bad_to", "give {\"to\": one of " + Translator.languages.joinToString { it.code } + "}")
        val from = body!!.optString("from").takeIf { it.isNotBlank() && it != "auto" }?.let { Translator.byCode(it) ?: throw ApiServer.ApiError(400, "bad_from", "unknown language $it") }
        val modelId = body.optString("model").takeIf { it.isNotBlank() }?.also { if (LlmCatalog.byId(it) == null) throw ApiServer.ApiError(400, "unknown_model", it) }
        val (r, problem) = app.chat.translate(body.optString("text"), attachmentFrom(app, body), from, to, modelId)
        if (r == null) throw ApiServer.ApiError(409, "not_translated", problem ?: "not translated")
        ApiServer.ApiResponse(200, JSONObject().put("translation", r.text).put("from", r.from.code).put("detected", r.detected).put("to", r.to.code)
            .put("rtl", r.to.rtl).put("model", modelId ?: app.llm.translatorId).put("pieces", r.pieces).put("output_tokens", r.outputTokens)
            .put("tokens_per_s", if (r.generateMillis > 0) r.outputTokens * 1000.0 / r.generateMillis else 0.0).put("ms", r.millis))
    }
    path == "/translate/model" && method == "POST" -> {
        val id = body?.optString("model").orEmpty()
        if (LlmCatalog.byId(id) == null) throw ApiServer.ApiError(400, "unknown_model", id)
        app.llm.translatorId = id
        ApiServer.ApiResponse(200, JSONObject().put("translator", app.llm.translatorId))
    }
    // Cloud answer models (v0.3.3). Keys are entered in Setup only: no route takes, returns or shows a key.
    path == "/cloud" && method == "GET" -> ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.cloud.describe()) as JSONObject)
    path == "/cloud/settings" && method == "POST" -> {
        body?.optString("provider")?.takeIf { it.isNotBlank() }?.let {
            if (io.github.jalam1001.lsb.cloud.CloudProviders.byId(it) == null) throw ApiServer.ApiError(400, "unknown_provider", "provider is nvidia or openrouter")
            app.cloud.providerId = it
        }
        body?.optString("model")?.takeIf { it.isNotBlank() }?.let { app.cloud.selectModel(app.cloud.provider, it) }
        if (body?.has("answer_tokens") == true) {
            val n = body.optInt("answer_tokens", -1)
            if (n !in io.github.jalam1001.lsb.cloud.CloudLanguageModel.MIN_ANSWER_TOKENS..io.github.jalam1001.lsb.cloud.CloudLanguageModel.MAX_ANSWER_TOKENS)
                throw ApiServer.ApiError(400, "bad_answer_tokens", "answer_tokens is from 1000 to 32000")
            app.cloud.answerTokens = n
        }
        if (body?.has("enabled") == true) {
            val on = body.getBoolean("enabled")
            if (on && (!app.cloud.hasKey(app.cloud.provider) || app.cloud.modelId(app.cloud.provider) == null))
                throw ApiServer.ApiError(409, "not_ready", "save a ${app.cloud.provider.name} key in Setup, Cloud models, and choose a model first")
            app.cloud.enabled = on
        }
        ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.cloud.describe()) as JSONObject)
    }
    path == "/cloud/models" && method == "POST" -> {
        val p = cloudProvider(app, body)
        val ms = try { app.cloud.refreshModels(p) } catch (e: io.github.jalam1001.lsb.cloud.CloudException) { throw ApiServer.ApiError(502, "cloud_" + e.kind, e.message) }
        ApiServer.ApiResponse(200, JSONObject().put("provider", p.id).put("chosen", app.cloud.modelId(p) ?: JSONObject.NULL).put("models", JSONArray(ms.map { m ->
            JSONObject().put("id", m.id).put("name", m.name).put("free", m.free).put("price", m.priceText()).put("context_tokens", m.contextTokens ?: JSONObject.NULL).put("pictures", m.pictures)
        })))
    }
    path == "/cloud/check" && method == "POST" -> {
        val p = cloudProvider(app, body)
        val (ok, text) = app.cloud.check(p)
        ApiServer.ApiResponse(200, JSONObject().put("ok", ok).put("message", text))
    }
    // For the verification run: points a provider at a stand-in server on this device. Its saved key is removed each time.
    path == "/cloud/test-address" && method == "POST" -> {
        val p = cloudProvider(app, body)
        val base = body?.optString("base")?.takeIf { it.isNotBlank() && it != "null" }
        try { app.cloud.setTestAddress(p, base) } catch (e: IllegalArgumentException) { throw ApiServer.ApiError(400, "bad_address", e.message ?: "bad address") }
        ApiServer.ApiResponse(200, JSONObject().put("provider", p.id).put("test_address", base != null).put("key_saved", app.cloud.hasKey(p)))
    }
    else -> null
}

private fun cloudProvider(app: LsbApp, body: JSONObject?) = body?.optString("provider")?.takeIf { it.isNotBlank() }
    ?.let { io.github.jalam1001.lsb.cloud.CloudProviders.byId(it) ?: throw ApiServer.ApiError(400, "unknown_provider", "provider is nvidia or openrouter") } ?: app.cloud.provider

private fun attachmentFrom(app: LsbApp, body: JSONObject?): ChatEngine.Attachment? {
    val p = body?.optString("path")?.takeIf { it.isNotBlank() } ?: return null
    if (app.storageRoots().none { p.startsWith("$it/") } || !File(p).isFile) throw ApiServer.ApiError(400, "bad_path", "file not found in shared storage")
    return app.chat.attachment(File(p))
}
