package io.github.jalam1001.lsb.app

import android.app.Application
import android.content.Context
import android.os.Environment
import io.github.jalam1001.lsb.database.SqlIndexStore
import io.github.jalam1001.lsb.engine.SecondBrain
import io.github.jalam1001.lsb.extraction.LocalFileAccess
import io.github.jalam1001.lsb.extraction.apk.ApkExtractor
import io.github.jalam1001.lsb.extraction.audio.AudioExtractor
import io.github.jalam1001.lsb.extraction.image.ImageExtractor
import io.github.jalam1001.lsb.extraction.text.TextExtractor
import io.github.jalam1001.lsb.extraction.video.VideoExtractor
import io.github.jalam1001.lsb.indexing.Indexer
import io.github.jalam1001.lsb.inference.ModelCache
import io.github.jalam1001.lsb.retrieval.Retriever
import java.io.File

/** Settings kept in app-private SharedPreferences. */
class Settings(context: Context) {
    private val p = context.getSharedPreferences("settings", Context.MODE_PRIVATE)
    var apiEnabled: Boolean
        get() = p.getBoolean("api_enabled", true)
        set(v) { p.edit().putBoolean("api_enabled", v).apply() }
    var apiToken: String
        get() = p.getString("api_token", "") ?: ""
        set(v) { p.edit().putString("api_token", v.trim()).apply() }
    var apiPort: Int
        get() = p.getInt("api_port", 8080)
        set(v) { p.edit().putInt("api_port", v).apply() }
}

class LsbApp : Application() {
    lateinit var settings: Settings; private set
    lateinit var models: ModelManager; private set
    lateinit var llm: LlmManager; private set
    /** Voice in and out (v0.3.2). */
    lateinit var voice: VoiceManager; private set
    /** Cloud answer models, off unless turned on (v0.3.3). */
    lateinit var cloud: CloudManager; private set
    lateinit var brain: SecondBrain; private set
    /** Picture search model and search storage choices (v0.4.0). */
    lateinit var pictures: PictureSearchManager; private set
    /** Spoken words in search, written down with TinyASR English (v0.5.0). */
    lateinit var spoken: SpokenWordsManager; private set
    /** Tables and formulas in Chat, read with DT-OCR-1.0 (v0.5.1). */
    lateinit var tables: TablesFormulasManager; private set
    /** The test bench that compares answer models on this device. */
    val bench by lazy { BenchRunner(this) }
    /** Chat mode and the translator. */
    val chat by lazy { ChatEngine(this) { extractors } }
    private lateinit var extractors: List<io.github.jalam1001.lsb.extraction.Extractor>

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        val checked = getSharedPreferences("model_checks", MODE_PRIVATE)
        val record = object : ModelCache.Record {
            override fun get(key: String) = checked.getString(key, null)
            override fun put(key: String, value: String?) { checked.edit().apply { if (value == null) remove(key) else putString(key, value) }.apply() }
        }
        models = ModelManager(File(filesDir, "models"), ModelCache(File(filesDir, "models"), { sharedModels("search") }, record))
        llm = LlmManager(this, ModelCache(File(filesDir, "llm"), { sharedModels("answer") }, record))
        llm.loadAdded()
        // Ask falls back to the phone's answer model only when answers on the phone are switched on.
        cloud = CloudManager(this) { llm.model() }
        voice = VoiceManager(this, ModelCache(File(filesDir, "voice"), { sharedModels("voice") }, record))
        val store = SqlIndexStore(AndroidSqlDb(this))
        extractors = listOf(
            TextExtractor(PdfBoxReader(this), AndroidPdfPageRenderer) { models.textReader() },
            ImageExtractor(AndroidImagePlatform) { models.textReader() },
            AudioExtractor(AndroidMediaPlatform),
            VideoExtractor(AndroidMediaPlatform),
            ApkExtractor(AndroidApkPlatform(packageManager)),
        )
        val indexer = Indexer(store, extractors, { models.textEncoder() }, { models.visualEncoder() }, LocalFileAccess,
            describer = { llm.describer() }, decodePicture = { AndroidImagePlatform.decode(it, 448) },
            // Pictures and PDFs indexed before the text reader was installed are read once more.
            needsRedo = { f -> models.ocrReady() && f.metadata[ImageExtractor.TEXT_READ] == null &&
                (f.category == io.github.jalam1001.lsb.model.Category.IMAGE || f.format == "pdf") })
        pictures = PictureSearchManager(this, ModelCache(File(filesDir, "picture"), { sharedModels("picture") }, record), store) { brain.progress().running }
        spoken = SpokenWordsManager(this, store, voice, { models.textEncoder() }, { brain.progress().running })
        // DT-OCR reads one page at a time in Chat; the answer model and WeMM give their memory back first.
        tables = TablesFormulasManager(this, ModelCache(File(filesDir, "tables"), { sharedModels("tables") }, record)) { llm.unload(); pictures.unload() }
        val retriever = Retriever(store, { models.textEncoder() }, { models.visualEncoder() },
            pictureModel = { pictures.retrievalModel() }, vectorSearch = { pictures.vectorSearch() }, usable = { spoken.usable() })
        brain = SecondBrain(store, indexer, retriever, models, languageModel = { cloud.answerModel() ?: llm.model() })
        adoptModels()
        // Entries of folders removed before 0.2.0 stayed in the index; drop them once at start-up.
        kotlin.concurrent.thread(name = "lsb-prune", isDaemon = true) { runCatching { brain.pruneOutsideRoots() } }
    }

    /**
     * Folder in shared storage for model files, which survives an uninstall:
     * LocalSecondBrain/models/<kind> on the primary volume. Null without All files access,
     * and then models stay in app-private storage.
     */
    fun sharedModels(kind: String): File? {
        if (!Environment.isExternalStorageManager()) return null
        val root = File(Environment.getExternalStorageDirectory(), "LocalSecondBrain/models")
        val dir = File(root, kind)
        // Two threads can ask at once (a download and the screen): mkdirs() is false for the one that lost the race,
        // although the folder is there, which sent one model file to app storage and split the OCR model (V04, Dec 22).
        if (!dir.mkdirs() && !dir.isDirectory) return null
        File(root.parentFile, ".nomedia").let { if (!it.exists()) runCatching { it.createNewFile() } }
        return dir.takeIf { it.canWrite() }
    }

    /** Takes up models kept from an earlier install and moves app-private ones to shared storage; downloads nothing. */
    fun adoptModels() {
        llm.loadAdded()
        models.adopt()
        llm.adopt()
    }

    /** Shared storage the app may index: the primary volume and any mounted SD cards or USB drives. */
    fun storageRoots(): List<String> {
        val out = linkedSetOf(Environment.getExternalStorageDirectory().absolutePath)
        File("/storage").listFiles()?.filter { it.isDirectory && it.name != "self" && it.name != "emulated" && it.canRead() }
            ?.forEach { out += it.absolutePath }
        return out.toList()
    }

    override fun onTrimMemory(level: Int) {
        super.onTrimMemory(level)
        // Give the language model's memory back when Android asks for it; it loads again on the next answer.
        if (level >= TRIM_MEMORY_BACKGROUND) { llm.unload(); pictures.unload() }
    }

    companion object {
        fun of(context: Context) = context.applicationContext as LsbApp
    }
}
