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
    lateinit var brain: SecondBrain; private set

    override fun onCreate() {
        super.onCreate()
        settings = Settings(this)
        models = ModelManager(File(filesDir, "models"))
        llm = LlmManager(this, File(filesDir, "llm"))
        val store = SqlIndexStore(AndroidSqlDb(this))
        val extractors = listOf(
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
        val retriever = Retriever(store, { models.textEncoder() }, { models.visualEncoder() })
        brain = SecondBrain(store, indexer, retriever, models, languageModel = { llm.model() })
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
        if (level >= TRIM_MEMORY_BACKGROUND) llm.unload()
    }

    companion object {
        fun of(context: Context) = context.applicationContext as LsbApp
    }
}
