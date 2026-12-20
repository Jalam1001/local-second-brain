package io.github.jalam1001.lsb.app

import android.os.Debug
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.rag.LlmCatalog
import io.github.jalam1001.lsb.rag.ModelBench
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import kotlin.concurrent.thread

/**
 * Runs [ModelBench] over the installed answer models and keeps every run as a JSON file
 * in LocalSecondBrain/bench (shared storage, so the study survives a reinstall), or in
 * app storage without All files access. Ratings the person gives are written into the
 * same file.
 */
class BenchRunner(private val app: LsbApp) {
    data class State(val running: Boolean = false, val step: String? = null, val done: Int = 0, val total: Int = 0,
                     val error: String? = null, val lastReport: String? = null)

    @Volatile var state = State(); private set
    @Volatile private var cancel = false

    fun dir(): File = (app.sharedModels("search")?.parentFile?.parentFile?.let { File(it, "bench") } ?: File(app.filesDir, "bench")).also { it.mkdirs() }

    fun cancel() { cancel = true }

    @Synchronized fun start(models: List<String>, questions: List<String>, pictures: Int, translate: Boolean = false): Boolean {
        if (state.running || app.llm.state.running) return false
        val chosen = models.filter { id -> LlmCatalog.byId(id)?.let { app.llm.isInstalled(it) } == true }
        val qs = questions.map { it.trim() }.filter { it.isNotEmpty() }.ifEmpty { ModelBench.DEFAULT_QUESTIONS }
        if (chosen.isEmpty()) return false
        cancel = false
        val trs = if (translate) ModelBench.DEFAULT_TRANSLATIONS else emptyList()
        val total = chosen.size * (1 + trs.size) + chosen.count { !LlmCatalog.byId(it)!!.translationOnly } * qs.size + chosen.count { LlmCatalog.byId(it)!!.vision } * pictures
        state = State(running = true, step = "starting", total = total)
        thread(name = "lsb-bench", isDaemon = true) {
            val before = app.llm.selectedId
            val describeBefore = app.llm.describePictures
            val started = System.currentTimeMillis()
            try {
                app.llm.describePictures = true
                val pics = pickPictures(qs, pictures)
                val rows = ModelBench(app.brain).run(
                    models = chosen, questions = qs, pictures = pics,
                    use = { id ->
                        val m = LlmCatalog.byId(id)!!
                        if (m.translationOnly) ModelBench.Loaded(app.llm.loadModel(m), null) else {
                            app.llm.selectedId = id
                            val lm = app.llm.model()
                            ModelBench.Loaded(lm, if (m.vision) app.llm.describer() else null)
                        }
                    },
                    translations = trs,
                    memoryMb = { Debug.getPss() / 1024 },
                    progress = { s -> state = state.copy(step = s, done = state.done + 1) },
                    cancelled = { cancel },
                )
                val file = save(started, chosen, qs, pics.map { it.name }, rows)
                state = state.copy(running = false, step = if (cancel) "cancelled" else "done", done = total, lastReport = file.nameWithoutExtension)
            } catch (e: Throwable) {
                state = state.copy(running = false, step = "failed", error = e.message ?: e.toString())
            } finally {
                app.llm.describePictures = describeBefore
                runCatching { app.llm.selectedId = before }
                app.llm.unload()
            }
        }
        return true
    }

    /** Pictures to describe: those the questions find first, then any indexed pictures. */
    private fun pickPictures(questions: List<String>, n: Int): List<ModelBench.Picture> {
        if (n <= 0) return emptyList()
        val found = questions.flatMap { q -> runCatching { app.brain.search(q, setOf(Category.IMAGE), 5) }.getOrDefault(emptyList()).map { it.file } }
        val any = app.brain.store.files(Category.IMAGE, IndexStatus.INDEXED, limit = 50)
        return (found + any).distinctBy { it.id }.take(n).map { f -> ModelBench.Picture(f.id, f.name) { AndroidImagePlatform.decode(f.location, 448) } }
    }

    private fun save(started: Long, models: List<String>, questions: List<String>, pictures: List<String>, rows: List<ModelBench.Row>): File {
        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).apply { timeZone = TimeZone.getTimeZone("UTC") }.format(Date(started))
        val o = JSONObject()
            .put("id", "bench-$stamp")
            .put("started_at_ms", started).put("finished_at_ms", System.currentTimeMillis())
            .put("app_version", BuildConfig.VERSION_NAME)
            .put("device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
            .put("device_ram_bytes", app.llm.deviceRamBytes)
            .put("threads", LlamaModel.defaultThreads())
            .put("max_image_tokens", app.llm.maxImageTokens)
            .put("models", JSONArray(models)).put("questions", JSONArray(questions)).put("pictures", JSONArray(pictures))
            .put("rows", JSONArray(rows.map { io.github.jalam1001.lsb.api.Json.any(it.toMap()) }))
            .put("summary", io.github.jalam1001.lsb.api.Json.any(ModelBench.summary(rows)))
        return File(dir(), "bench-$stamp.json").also { it.writeText(o.toString(2)) }
    }

    /** Runs kept on this phone, newest first. */
    fun list(): List<File> = dir().listFiles { f -> f.name.startsWith("bench-") && f.name.endsWith(".json") }?.sortedByDescending { it.name } ?: emptyList()

    fun read(id: String): JSONObject? = list().firstOrNull { it.nameWithoutExtension == id }?.let { runCatching { JSONObject(it.readText()) }.getOrNull() }

    /** Stores the person's verdict on one row (1 good, 0 so-so, -1 wrong, null to clear) and refreshes the summary. */
    @Synchronized fun rate(id: String, row: Int, rating: Int?): JSONObject? {
        val f = list().firstOrNull { it.nameWithoutExtension == id } ?: return null
        val o = JSONObject(f.readText())
        val rows = o.getJSONArray("rows")
        if (row !in 0 until rows.length()) return null
        rows.getJSONObject(row).put("rating", rating ?: JSONObject.NULL)
        val all = (0 until rows.length()).map { rows.getJSONObject(it) }
        val summary = o.getJSONArray("summary")
        for (i in 0 until summary.length()) {
            val s = summary.getJSONObject(i)
            val rs = all.filter { it.getString("model") == s.getString("model") && !it.isNull("rating") }.map { it.getInt("rating") }
            s.put("rated", rs.size).put("rating_score", if (rs.isEmpty()) JSONObject.NULL else rs.sum())
        }
        f.writeText(o.toString(2))
        return o
    }

    fun describe(): Map<String, Any?> = mapOf(
        "running" to state.running, "step" to state.step, "done" to state.done, "total" to state.total, "error" to state.error,
        "last_report" to state.lastReport, "kept_in" to dir().absolutePath,
        "reports" to list().map { it.nameWithoutExtension },
        "default_questions" to ModelBench.DEFAULT_QUESTIONS,
        "installed_models" to app.llm.installed().map { it.id },
    )
}
