package io.github.jalam1001.lsb.api

/**
 * Every address of the REST API with a plain line on what it does (v0.3.3). GET / lists them as JSON for programs and as a
 * readable page for a browser (the tester's drawing of Dec 25). ApiDocsTest fails when an address in the code is missing here.
 */
object ApiDocs {
    data class Endpoint(val method: String, val path: String, val group: String, val what: String, val example: String? = null, val internal: Boolean = false)

    private const val B = "http://127.0.0.1:8080"
    private fun post(path: String, body: String) = "curl -s -X POST $B$path -d '$body'"
    private fun get(path: String) = "curl -s $B$path"

    val groups = listOf("Status", "Ask your files", "Chat", "Translate", "Folders", "Models", "Voice", "Cloud", "Compare")

    val endpoints = listOf(
        Endpoint("GET", "/", "Status", "This list: a page in a browser, JSON for programs."),
        Endpoint("GET", "/status", "Status", "Is it running, its version and the models it has.", get("/status")),
        Endpoint("GET", "/stats", "Status", "How many files and passages are indexed."),
        Endpoint("GET", "/categories", "Status", "Indexed files by kind: documents, pictures and the rest."),
        Endpoint("GET", "/device", "Status", "The phone: Android version, storage it may read, file access."),
        Endpoint("GET", "/advice", "Status", "Which answer models suit this phone's memory."),
        Endpoint("POST", "/query", "Ask your files", "Ask a question; the answer names the files it came from.", post("/query", """{"query":"when is the lease due"}""")),
        Endpoint("POST", "/search", "Ask your files", "Find files by meaning, without an answer.", post("/search", """{"query":"rose photos"}""")),
        Endpoint("GET", "/files", "Ask your files", "The indexed files, page by page."),
        Endpoint("GET", "/sources/{id}", "Ask your files", "One indexed file and its passages."),
        Endpoint("POST", "/chat", "Chat", "Send a message; add \"path\" to ask about a picture or PDF.", post("/chat", """{"message":"hello"}""")),
        Endpoint("POST", "/chat/translate", "Chat", "Translate the last answer, which stays.", post("/chat/translate", """{"to":"es"}""")),
        Endpoint("POST", "/chat/read", "Chat", "Read the text in a picture or PDF (OCR) into the chat."),
        Endpoint("POST", "/chat/retry", "Chat", "Write the last answer again."),
        Endpoint("POST", "/chat/reset", "Chat", "Start a new chat."),
        Endpoint("POST", "/translate", "Translate", "Translate text between the 11 languages.", post("/translate", """{"text":"Good morning","to":"fr"}""")),
        Endpoint("POST", "/translate/model", "Translate", "Choose the translation model."),
        Endpoint("GET", "/roots", "Folders", "The folders search can see."),
        Endpoint("POST", "/roots", "Folders", "Add a folder for search to see.", post("/roots", """{"path":"/storage/emulated/0/Documents"}""")),
        Endpoint("DELETE", "/roots/{id}", "Folders", "Stop searching a folder; its files leave the index."),
        Endpoint("POST", "/index", "Folders", "Read new and changed files into the index."),
        Endpoint("GET", "/index/progress", "Folders", "How far indexing has got."),
        Endpoint("POST", "/index/cancel", "Folders", "Stop indexing."),
        Endpoint("GET", "/models", "Models", "The search models (text, pictures, OCR) and their files."),
        Endpoint("POST", "/models/download", "Models", "Download the search models."),
        Endpoint("POST", "/models/import", "Models", "Use search model files already on the phone."),
        Endpoint("POST", "/models/adopt", "Models", "Take over search model files a reinstall left behind."),
        Endpoint("GET", "/llm", "Models", "The answer models: on the phone, in use, downloading.", get("/llm")),
        Endpoint("POST", "/llm/download", "Models", "Download an answer model.", post("/llm/download", """{"model":"lfm3-vl-2b-q4_k_m"}""")),
        Endpoint("POST", "/llm/select", "Models", "Choose the model in use."),
        Endpoint("POST", "/llm/import", "Models", "Use a GGUF model file already on the phone."),
        Endpoint("POST", "/llm/remove", "Models", "Remove an answer model from the phone."),
        Endpoint("POST", "/llm/leftovers/remove", "Models", "Remove files no model uses."),
        Endpoint("POST", "/llm/settings", "Models", "Turn written answers and picture descriptions on or off."),
        Endpoint("POST", "/llm/unload", "Models", "Free the memory the model in use holds."),
        Endpoint("POST", "/llm/cancel", "Models", "Stop a model download."),
        Endpoint("GET", "/picture-search", "Models", "Picture search model (CLIP or WeMM) and search storage: chosen, in use, indexing.", get("/picture-search")),
        Endpoint("POST", "/picture-search", "Models", "Choose the picture search model; WeMM downloads and indexes the first time.", post("/picture-search", """{"model":"clip"}""")),
        Endpoint("POST", "/picture-search/stop", "Models", "Stop indexing pictures with WeMM (it can continue later)."),
        Endpoint("POST", "/picture-search/continue", "Models", "Continue indexing pictures with WeMM."),
        Endpoint("POST", "/picture-search/cancel", "Models", "Stop the WeMM download."),
        Endpoint("POST", "/picture-search/remove", "Models", "Remove WeMM and its picture index; CLIP stays."),
        Endpoint("GET", "/spoken-words", "Models", "Spoken words in search (TinyASR English): chosen, writing down, what was written down.", get("/spoken-words")),
        Endpoint("POST", "/spoken-words/pick", "Models", "Turn spoken words on (tinyasr) or off; the first time downloads TinyASR English.", post("/spoken-words/pick", """{"choice":"tinyasr"}""")),
        Endpoint("POST", "/spoken-words/stop", "Models", "Stop writing down recordings (it can continue later)."),
        Endpoint("POST", "/spoken-words/continue", "Models", "Continue writing down recordings."),
        Endpoint("POST", "/spoken-words/remove", "Models", "Remove TinyASR English and the words written down."),
        Endpoint("GET", "/tables-formulas", "Models", "Tables and formulas (DT-OCR-1.0): chosen, on the phone, download, reading.", get("/tables-formulas")),
        Endpoint("POST", "/tables-formulas/pick", "Models", "Pick DT-OCR-1.0 (downloads it) or off (deletes it).", post("/tables-formulas/pick", """{"choice":"dtocr"}""")),
        Endpoint("POST", "/tables-formulas/cancel", "Models", "Stop the DT-OCR-1.0 download."),
        Endpoint("POST", "/tables-formulas/stop", "Chat", "Stop reading tables and formulas; what was read so far is kept."),
        Endpoint("POST", "/search-storage", "Models", "Choose the search storage: standard or sqlite-vector.", post("/search-storage", """{"storage":"standard"}""")),
        Endpoint("POST", "/hf/search", "Models", "Search Hugging Face for models this app can run.", post("/hf/search", """{"q":"qwen"}""")),
        Endpoint("POST", "/hf/files", "Models", "The model files in one Hugging Face repository."),
        Endpoint("POST", "/hf/add", "Models", "Download a model file from Hugging Face."),
        Endpoint("GET", "/voice", "Voice", "The voices and listeners (Whisper small, TinyASR English): on the phone, in use."),
        Endpoint("POST", "/voice/speak", "Voice", "Read text aloud.", post("/voice/speak", """{"text":"Hello"}""")),
        Endpoint("POST", "/voice/listen", "Voice", "Write down what a recording says, with the mic's listener or the one given."),
        Endpoint("POST", "/voice/download", "Voice", "Download a voice or Whisper."),
        Endpoint("POST", "/voice/select", "Voice", "Choose the voice that reads, or the mic's listener."),
        Endpoint("POST", "/voice/remove", "Voice", "Remove a voice from the phone."),
        Endpoint("GET", "/cloud", "Cloud", "Cloud answers: on or off, provider and model; never the key."),
        Endpoint("POST", "/cloud/settings", "Cloud", "Turn cloud answers on or off and choose the provider and model."),
        Endpoint("POST", "/cloud/models", "Cloud", "Read the provider's model list again."),
        Endpoint("POST", "/cloud/check", "Cloud", "Send a two-word question to check the saved key."),
        Endpoint("GET", "/bench", "Compare", "Test runs on this phone and how far they got."),
        Endpoint("POST", "/bench/run", "Compare", "Run a test of the models on this phone."),
        Endpoint("POST", "/bench/rate", "Compare", "Mark an answer in a test run right or wrong."),
        Endpoint("POST", "/bench/cancel", "Compare", "Stop a test run."),
        Endpoint("GET", "/bench/report/{id}", "Compare", "One test run's report."),
        Endpoint("POST", "/debug/scores", "Status", "Raw search scores, for diagnosis.", internal = true),
        Endpoint("POST", "/cloud/test-address", "Cloud", "Points the cloud at a stand-in server, for the app's own tests.", internal = true),
    )

    /** The plain-text list GET / gives programs. */
    fun lines() = endpoints.filter { !it.internal }.map { "${it.method} ${it.path}" }

    private fun esc(s: String) = s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;").replace("\"", "&quot;")

    /**
     * The page a browser gets. [facts] are label and value rows (version, token, files, model); with a token set and not
     * sent, only what does not need the token is shown.
     */
    fun page(facts: List<Pair<String, String>>): String {
        val sb = StringBuilder()
        sb.append("""<!DOCTYPE html><html lang="en"><head><meta charset="utf-8"><meta name="viewport" content="width=device-width, initial-scale=1">
<title>Local Second Brain</title><style>
:root{--p:#4F46E5;--bg:#F6F7FB;--on:#161827;--var:#4A4E66;--muted:#6B7088;--line:#DCDFEA;--card:#FFFFFF}
*{box-sizing:border-box}body{margin:0;background:var(--bg);color:var(--on);font:15px/1.45 system-ui,Roboto,sans-serif}
main{max-width:720px;margin:0 auto;padding:16px}
.hero{display:flex;gap:12px;align-items:center;margin:4px 0 12px}.logo{width:44px;height:44px;border-radius:12px;background:linear-gradient(135deg,#6D28D9,#4F46E5);flex:none}
h1{font-size:20px;font-weight:500;margin:0}.ok{display:inline-block;font-size:13px;color:#065F46;background:#D1FAE5;border-radius:12px;padding:3px 10px;margin-top:3px}
.facts{background:var(--card);border-radius:14px;padding:4px 14px;margin-bottom:14px}.fact{display:flex;justify-content:space-between;gap:12px;padding:9px 0}
.fact+.fact{border-top:1px solid var(--line)}.fact span:first-child{color:var(--muted)}.fact span:last-child{text-align:right}
p{color:var(--var);font-size:14px;margin:0 2px 10px}.ex{margin:0 2px 14px;padding:0;list-style:none}.ex li{font-size:14px;color:var(--var);margin:4px 0}
.toc{display:flex;flex-wrap:wrap;gap:6px;margin:4px 0 6px}.toc a{font-size:13px;border:1px solid #79747E;border-radius:8px;padding:4px 9px;color:var(--var);text-decoration:none}
h2{font-size:15px;font-weight:500;color:var(--p);margin:18px 2px 8px}
.ep{background:var(--card);border-radius:14px;padding:11px 14px;margin-bottom:8px}.h{display:flex;gap:8px;align-items:center;flex-wrap:wrap}
.m{font:500 12px ui-monospace,monospace;border-radius:6px;padding:2px 6px}.GET{background:#DBEAFE;color:#1E40AF}.POST{background:#DCFCE7;color:#166534}.DELETE{background:#FEE2E2;color:#991B1B}
.path{font:15px ui-monospace,monospace}.d{font-size:14px;color:var(--var);margin-top:4px}
pre{margin:8px 0 0;background:#1E1B4B;color:#E0E7FF;border-radius:8px;padding:8px 64px 8px 10px;font:12px/1.4 ui-monospace,monospace;white-space:pre-wrap;word-break:break-all;position:relative}
button{position:absolute;right:6px;top:6px;font:12px system-ui,sans-serif;background:#312E81;color:#fff;border:0;border-radius:6px;padding:4px 8px}
</style></head><body><main>
<div class="hero"><div class="logo"></div><div><h1>Local Second Brain is running</h1><span class="ok">&#9679; On this phone only</span></div></div>
<div class="facts">""")
        facts.forEach { (k, v) -> sb.append("<div class=\"fact\"><span>${esc(k)}</span><span>${esc(v)}</span></div>") }
        sb.append("""</div>
<p>Programs on this phone (Termux, Tasker, scripts) can use these addresses to search your files and ask questions, with no internet. Answers come back as JSON. When you set an access token in Setup, send it as <b>Authorization: Bearer &lt;token&gt;</b>.</p>
<ul class="ex"><li>Ask from Termux: <code>curl -s -X POST $B/query -d '{"query":"where is my passport scan"}'</code></li>
<li>Find pictures from a script: <code>/search</code> with <code>{"query":"beach sunset","category":"image"}</code></li>
<li>Translate in Tasker: an HTTP Request to <code>/translate</code> with <code>{"text":"...","to":"es"}</code></li></ul>
<div class="toc">""")
        groups.forEach { g -> sb.append("<a href=\"#${g.lowercase().replace(' ', '-')}\">${esc(g)}</a>") }
        sb.append("</div>")
        groups.forEach { g ->
            sb.append("<h2 id=\"${g.lowercase().replace(' ', '-')}\">${esc(g)}</h2>")
            endpoints.filter { it.group == g && !it.internal }.forEach { e ->
                sb.append("<div class=\"ep\"><div class=\"h\"><span class=\"m ${e.method}\">${e.method}</span><span class=\"path\">${esc(e.path)}</span></div><div class=\"d\">${esc(e.what)}</div>")
                e.example?.let { sb.append("<pre>${esc(it)}<button onclick=\"navigator.clipboard&&navigator.clipboard.writeText(this.parentNode.firstChild.textContent);this.textContent='Copied'\">Copy</button></pre>") }
                sb.append("</div>")
            }
        }
        sb.append("</main></body></html>")
        return sb.toString()
    }
}
