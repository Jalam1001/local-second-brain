package io.github.jalam1001.lsb.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import android.util.Log
import io.github.jalam1001.lsb.api.ApiServer
import org.json.JSONObject
import java.io.File
import kotlin.concurrent.thread

/**
 * Keeps the engine alive while the app is in the background: hosts the
 * loopback REST API and runs indexing with a progress notification.
 */
class BrainService : Service() {
    private var api: ApiServer? = null
    private var monitor: Thread? = null
    private var wake: PowerManager.WakeLock? = null
    @Volatile private var stopping = false

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Second Brain service", NotificationManager.IMPORTANCE_LOW))
        startForeground(NOTE_ID, note("Ready"), ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC)
        startApi()
        monitor = thread(name = "lsb-monitor", isDaemon = true) { watch() }
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_INDEX -> LsbApp.of(this).let { app ->
                if (app.models.textReady() && app.models.visualReady()) app.brain.startIndexing()
            }
            ACTION_RESTART_API -> { api?.stop(); api = null; startApi() }
            ACTION_STOP -> { stopping = true; stopSelf() }
        }
        return START_STICKY
    }

    private fun startApi() {
        val app = LsbApp.of(this)
        if (!app.settings.apiEnabled) return
        try {
            api = ApiServer(
                brain = app.brain,
                port = app.settings.apiPort,
                token = { app.settings.apiToken.ifBlank { null } },
                appVersion = BuildConfig.VERSION_NAME,
                extra = { method, path, body -> modelRoutes(app, method, path, body) },
                allowedRootPrefixes = { app.storageRoots() },
                pageFacts = {
                    val m = io.github.jalam1001.lsb.rag.LlmCatalog.byId(app.llm.selectedId)
                    listOf("Answer model" to (if (app.cloud.active()) "Cloud: ${app.cloud.provider.name}" else m?.displayName?.substringBefore(" (") ?: "None yet"))
                },
            ).also { it.start(5_000, true) }
            Log.i(TAG, "REST API listening on 127.0.0.1:${app.settings.apiPort}")
        } catch (e: Exception) {
            Log.e(TAG, "REST API failed to start", e)
            apiError = e.message
        }
    }

    private fun modelRoutes(app: LsbApp, method: String, path: String, body: JSONObject?): ApiServer.ApiResponse? = when {
        path == "/device" && method == "GET" -> ApiServer.ApiResponse(200, JSONObject()
            .put("all_files_access", android.os.Environment.isExternalStorageManager())
            .put("storage_roots", org.json.JSONArray(app.storageRoots()))
            .put("android_sdk", android.os.Build.VERSION.SDK_INT)
            .put("device", android.os.Build.MANUFACTURER + " " + android.os.Build.MODEL)
            .put("abis", org.json.JSONArray(android.os.Build.SUPPORTED_ABIS.toList()))
            .put("app_version", BuildConfig.VERSION_NAME)
            .put("ui", JSONObject().put("status_bar_top_px", UiInfo.statusBarTopPx).put("nav_bar_bottom_px", UiInfo.navBarBottomPx)
                .put("font_scale_system", UiInfo.fontScaleSystem.toDouble()).put("font_scale_used", UiInfo.fontScaleUsed.toDouble()))
            .put("max_heap_mb", Runtime.getRuntime().maxMemory() / 1_048_576)
            .put("heap_used_mb", (Runtime.getRuntime().totalMemory() - Runtime.getRuntime().freeMemory()) / 1_048_576))
        path == "/models" && method == "GET" -> ApiServer.ApiResponse(200, (io.github.jalam1001.lsb.api.Json.any(app.models.describe()) as JSONObject)
            .put("language_model", io.github.jalam1001.lsb.api.Json.any(app.llm.describe())))
        path == "/picture-search" && method == "GET" -> ApiServer.ApiResponse(200, (io.github.jalam1001.lsb.api.Json.any(app.pictures.describe()) as JSONObject)
            .put("last_search", JSONObject().put("picture_model", app.brain.retriever.lastPictureModel).put("storage", app.brain.retriever.lastStorage)))
        path == "/picture-search" && method == "POST" -> {
            val id = body?.optString("model")?.takeIf { it == "clip" || it == "wemm" }
                ?: throw ApiServer.ApiError(400, "bad_model", "give {\"model\": \"clip\"} or {\"model\": \"wemm\"}")
            app.pictures.pick(id)
            ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.pictures.describe()))
        }
        path == "/picture-search/stop" && method == "POST" -> { app.pictures.stopPass(); ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.pictures.describe())) }
        path == "/picture-search/continue" && method == "POST" -> { app.pictures.continuePass(); ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.pictures.describe())) }
        path == "/picture-search/cancel" && method == "POST" -> { app.pictures.cancelDownload(); ApiServer.ApiResponse(200, JSONObject().put("cancelling", app.pictures.install.running)) }
        path == "/picture-search/remove" && method == "POST" -> ApiServer.ApiResponse(200, JSONObject().put("removed", app.pictures.remove()))
        path == "/search-storage" && method == "POST" -> {
            val c = body?.optString("storage")?.takeIf { it == PictureSearchManager.STANDARD || it == PictureSearchManager.SQLITE_VECTOR }
                ?: throw ApiServer.ApiError(400, "bad_storage", "give {\"storage\": \"standard\"} or {\"storage\": \"sqlite-vector\"}")
            app.pictures.pickStorage(c)
            ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.pictures.describe()))
        }
        path == "/llm" && method == "GET" -> ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.llm.describe()))
        path == "/llm/download" && method == "POST" -> {
            val m = llmModel(body)
            if (app.llm.startDownload(m)) ApiServer.ApiResponse(202, JSONObject().put("started", true).put("model", m.id).put("bytes", m.bytes))
            else throw ApiServer.ApiError(409, "already_running", "a language model installation is already running")
        }
        path == "/llm/import" && method == "POST" -> {
            val m = llmModel(body)
            val p = body?.optString("path")?.takeIf { it.isNotBlank() }
                ?: throw ApiServer.ApiError(400, "missing_path", "give the .gguf file or the folder that holds it as {\"path\": ...}")
            if (app.storageRoots().none { p == it || p.startsWith("$it/") } || !File(p).exists())
                throw ApiServer.ApiError(400, "bad_path", "file or folder not found in shared storage")
            if (app.llm.startImport(m, File(p))) ApiServer.ApiResponse(202, JSONObject().put("started", true).put("model", m.id))
            else throw ApiServer.ApiError(409, "already_running", "a language model installation is already running")
        }
        path == "/llm/select" && method == "POST" -> {
            val m = llmModel(body)
            app.llm.selectedId = m.id
            if (body?.has("enabled") == true) app.llm.enabled = body.getBoolean("enabled")
            ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.llm.describe()))
        }
        path == "/llm/settings" && method == "POST" -> {
            if (body?.has("describe_pictures") == true) app.llm.describePictures = body.getBoolean("describe_pictures")
            if (body?.has("max_image_tokens") == true) app.llm.maxImageTokens = body.getInt("max_image_tokens")
            if (body?.has("context_tokens") == true) {
                val n = body.optInt("context_tokens", -1)
                val cs = io.github.jalam1001.lsb.advice.ContextSize
                if (n !in cs.MIN..cs.MAX) throw ApiServer.ApiError(400, "bad_context_tokens", "context_tokens is from ${cs.MIN} to ${cs.MAX}")
                val m = io.github.jalam1001.lsb.rag.LlmCatalog.byId(app.llm.selectedId)?.takeIf { app.llm.isInstalled(it) && !it.translationOnly }
                if (m != null && !cs.fitsNow(m, n, app.llm.freeBytes(), app.llm.heldBytes()))
                    throw ApiServer.ApiError(409, "context_too_large", "${m.displayName.substringBefore(" (")} needs about ${String.format(java.util.Locale.US, "%.1f", cs.memoryNeed(m, n) / 1e9)} GB at $n tokens; about ${String.format(java.util.Locale.US, "%.1f", app.llm.freeBytes() / 1e9)} GB is free now")
                app.llm.contextTokens = n
            }
            // For the verification run only: assume this much free memory (kept in memory, never saved); null or 0 goes back to the phone's.
            if (body?.has("test_free_bytes") == true) app.llm.testFreeBytes = body.optLong("test_free_bytes", 0L).takeIf { it > 0 }
            ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.llm.describe()))
        }
        path == "/llm/unload" && method == "POST" -> { app.llm.unload(); ApiServer.ApiResponse(200, JSONObject().put("unloaded", true)) }
        path == "/llm/remove" && method == "POST" -> {
            val m = llmModel(body)
            if (app.llm.state.running) throw ApiServer.ApiError(409, "already_running", "a language model installation is running")
            ApiServer.ApiResponse(200, JSONObject().put("removed", app.llm.remove(m)).put("model", m.id))
        }
        path == "/llm/leftovers/remove" && method == "POST" -> {
            if (app.llm.state.running) throw ApiServer.ApiError(409, "already_running", "a language model installation is running")
            ApiServer.ApiResponse(200, JSONObject().put("freed_bytes", app.llm.removeLeftovers()).put("left", app.llm.leftovers().size))
        }
        path == "/llm/cancel" && method == "POST" -> { app.llm.cancelInstall(); ApiServer.ApiResponse(200, JSONObject().put("cancelling", app.llm.state.running)) }
        path == "/bench" && method == "GET" -> ApiServer.ApiResponse(200, io.github.jalam1001.lsb.api.Json.any(app.bench.describe()))
        path.startsWith("/bench/report/") && method == "GET" ->
            app.bench.read(path.removePrefix("/bench/report/"))?.let { ApiServer.ApiResponse(200, it) }
                ?: throw ApiServer.ApiError(404, "no_report", "no bench run with that id")
        path == "/bench/run" && method == "POST" -> {
            val models = body?.optJSONArray("models")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: app.llm.installed().map { it.id }
            val questions = body?.optJSONArray("questions")?.let { a -> (0 until a.length()).map { a.getString(it) } } ?: emptyList()
            val pictures = body?.optInt("pictures", 2) ?: 2
            if (app.bench.start(models, questions, pictures, body?.optBoolean("translate", false) == true)) ApiServer.ApiResponse(202, JSONObject().put("started", true).put("models", org.json.JSONArray(models)))
            else throw ApiServer.ApiError(409, "not_started", "a bench run or a model installation is running, or none of the models is installed")
        }
        path == "/bench/rate" && method == "POST" -> {
            val id = body?.optString("report")?.takeIf { it.isNotBlank() } ?: throw ApiServer.ApiError(400, "missing_report", "give {\"report\": id, \"row\": n, \"rating\": 1|0|-1|null}")
            val rating = if (body.isNull("rating")) null else body.getInt("rating").coerceIn(-1, 1)
            app.bench.rate(id, body.optInt("row", -1), rating)?.let { ApiServer.ApiResponse(200, it) }
                ?: throw ApiServer.ApiError(404, "no_row", "no such report or row")
        }
        path == "/bench/cancel" && method == "POST" -> { app.bench.cancel(); ApiServer.ApiResponse(200, JSONObject().put("cancelling", app.bench.state.running)) }
        path == "/models/adopt" && method == "POST" -> {
            val search = app.models.adopt(); val answer = app.llm.adopt()
            ApiServer.ApiResponse(200, JSONObject().put("search_models", search).put("answer_models", answer))
        }
        path == "/models/download" && method == "POST" ->
            if (app.models.startDownload()) ApiServer.ApiResponse(202, JSONObject().put("started", true))
            else throw ApiServer.ApiError(409, "already_running", "a model installation is already running")
        path == "/models/import" && method == "POST" -> {
            val folder = body?.optString("path")?.takeIf { it.isNotBlank() }
                ?: throw ApiServer.ApiError(400, "missing_path", "give the folder that holds minilm/ and clip/ as {\"path\": ...}")
            val f = File(folder)
            if (app.storageRoots().none { folder == it || folder.startsWith("$it/") } || !f.isDirectory)
                throw ApiServer.ApiError(400, "bad_path", "folder not found in shared storage")
            if (app.models.startImport(f)) ApiServer.ApiResponse(202, JSONObject().put("started", true))
            else throw ApiServer.ApiError(409, "already_running", "a model installation is already running")
        }
        else -> v3Routes(app, method, path, body)
    }

    private fun llmModel(body: JSONObject?): io.github.jalam1001.lsb.rag.LlmCatalog.LlmModel {
        val id = body?.optString("model")?.takeIf { it.isNotBlank() } ?: return io.github.jalam1001.lsb.rag.LlmCatalog.default
        return io.github.jalam1001.lsb.rag.LlmCatalog.byId(id) ?: throw ApiServer.ApiError(400, "unknown_model",
            "unknown model '$id' (use " + io.github.jalam1001.lsb.rag.LlmCatalog.models.joinToString(" or ") { it.id } + ")")
    }

    /** Updates the notification and holds a wake lock while indexing runs. */
    private fun watch() {
        val nm = getSystemService(NotificationManager::class.java)
        var last = ""
        while (!stopping) {
            val app = LsbApp.of(this)
            val p = app.brain.progress()
            runCatching { app.pictures.tick() }
            runCatching { app.spoken.tick() }
            val wp = app.pictures.pass.progress
            val wd = app.pictures.install
            val sp = app.spoken.pass.progress
            val text = when {
                p.running && p.phase == "describing" -> "Describing pictures: ${p.described + p.describeFailed} of ${p.toDescribe}"
                p.running -> "Indexing: ${p.processed} of ${p.toProcess} files" + (p.current?.let { " - " + it.substringAfterLast('/') } ?: "")
                app.models.state.running -> "Installing models: ${app.models.state.bytesDone / 1_000_000} of ${app.models.state.bytesTotal / 1_000_000} MB"
                app.llm.state.running -> "Installing the answer model: ${app.llm.state.bytesDone / 1_000_000} of ${app.llm.state.bytesTotal / 1_000_000} MB"
                wd.running -> "Downloading WeMM for picture search: ${wd.bytesDone / 1_000_000} of ${wd.bytesTotal / 1_000_000} MB"
                wp.running && wp.totals.isNotEmpty() -> (wp.kind ?: io.github.jalam1001.lsb.indexing.MediaKind.PICTURE).let { k ->
                    "Indexing ${k.name.lowercase().let { if (it == "audio") it else it + "s" }} with WeMM: ${wp.indexed[k] ?: 0} of ${wp.totals[k] ?: 0}" }
                wp.running -> "Indexing pictures with WeMM: ${wp.alreadyIndexed + wp.done} of ${wp.alreadyIndexed + wp.total}"
                sp.running -> "Writing down spoken words: ${minOf(sp.done + 1, sp.total)} of ${sp.total}"
                else -> "Ready" + if (api != null) " - API on 127.0.0.1:${app.settings.apiPort}" else ""
            }
            if (p.running || app.models.state.running || app.llm.state.running || wd.running || wp.running || sp.running) acquire() else release()
            if (text != last) { nm.notify(NOTE_ID, note(text)); last = text }
            try { Thread.sleep(1000) } catch (_: InterruptedException) { break }
        }
    }

    private fun acquire() {
        if (wake?.isHeld == true) return
        wake = getSystemService(PowerManager::class.java).newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "lsb:index").also { it.acquire(6 * 3600_000L) }
    }

    private fun release() { wake?.let { if (it.isHeld) it.release() }; wake = null }

    private fun note(text: String): Notification {
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), PendingIntent.FLAG_IMMUTABLE)
        return Notification.Builder(this, CHANNEL)
            .setSmallIcon(android.R.drawable.ic_menu_search)
            .setContentTitle("Second Brain")
            .setContentText(text)
            .setContentIntent(open)
            .setOngoing(true)
            .build()
    }

    override fun onDestroy() {
        stopping = true
        monitor?.interrupt()
        api?.stop()
        release()
        super.onDestroy()
    }

    companion object {
        const val TAG = "LSB"
        const val CHANNEL = "brain"
        const val NOTE_ID = 1
        const val ACTION_INDEX = "io.github.jalam1001.lsb.INDEX"
        const val ACTION_RESTART_API = "io.github.jalam1001.lsb.RESTART_API"
        const val ACTION_STOP = "io.github.jalam1001.lsb.STOP"
        @Volatile var apiError: String? = null

        fun start(context: Context, action: String? = null) {
            context.startForegroundService(Intent(context, BrainService::class.java).setAction(action))
        }
    }
}
