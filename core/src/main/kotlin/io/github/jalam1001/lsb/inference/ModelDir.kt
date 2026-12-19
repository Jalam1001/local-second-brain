package io.github.jalam1001.lsb.inference

import io.github.jalam1001.lsb.engine.ModelStatus
import java.io.File

/**
 * Loads the encoders from a directory laid out as in [ModelCatalog]
 * (minilm/..., clip/...). Encoders are created on first use and kept.
 */
open class ModelDir(val dir: File, private val threads: Int = 4) : ModelStatus {
    private var text: TextEncoder? = null
    private var visual: VisualEncoder? = null
    private var textError: String? = null
    private var visualError: String? = null
    private var ocr: PpOcr? = null
    private var ocrError: String? = null

    /** The folder that holds every file of [model] (laid out as in the catalog), or null when some are missing. */
    open fun baseFor(model: String): File? = dir.takeIf { d -> ModelCatalog.files.filter { it.model == model }.all { File(d, it.path).isFile } }

    fun filesPresent(model: String) = baseFor(model) != null

    override fun textReady() = filesPresent("text")
    override fun visualReady() = filesPresent("visual")
    fun ocrReady() = filesPresent("ocr")

    /** PP-OCRv5 for text in pictures and scanned pages; null when its files are not installed (older installs: download the models again). */
    @Synchronized fun textReader(): TextReader? {
        ocr?.let { return it }
        if (!ocrReady()) return null
        return try { PpOcr(File(baseFor("ocr")!!, "ocr"), threads).also { ocr = it; ocrError = null } }
        catch (e: Throwable) { ocrError = e.toString(); null }
    }

    @Synchronized fun textEncoder(): TextEncoder? {
        text?.let { return it }
        if (!textReady()) return null
        return try { MiniLmEncoder(File(baseFor("text")!!, "minilm"), threads).also { text = it; textError = null } }
        catch (e: Throwable) { textError = e.toString(); null }
    }

    @Synchronized fun visualEncoder(): VisualEncoder? {
        visual?.let { return it }
        if (!visualReady()) return null
        return try { ClipEncoder(File(baseFor("visual")!!, "clip"), threads).also { visual = it; visualError = null } }
        catch (e: Throwable) { visualError = e.toString(); null }
    }

    /** Closes loaded sessions, e.g. after new model files were installed. */
    @Synchronized fun unload() {
        text?.close(); visual?.close(); ocr?.close(); text = null; visual = null; ocr = null
    }

    override fun describe(): Map<String, Any?> = mapOf(
        "directory" to dir.absolutePath,
        "text_model" to mapOf("name" to "all-MiniLM-L6-v2 (int8 ONNX)", "dimensions" to 384, "installed" to textReady(), "loaded" to (text != null), "error" to textError),
        "visual_model" to mapOf("name" to "CLIP ViT-B/32 (int8 ONNX)", "dimensions" to 512, "installed" to visualReady(), "loaded" to (visual != null), "error" to visualError),
        "ocr_model" to mapOf("name" to "PP-OCRv5 mobile (detection and recognition, ONNX)", "installed" to ocrReady(), "loaded" to (ocr != null), "error" to ocrError),
        "files" to ModelCatalog.files.map { f ->
            val file = File(baseFor(f.model) ?: dir, f.path)
            mapOf("path" to f.path, "location" to file.absolutePath, "present" to file.isFile, "bytes" to (if (file.isFile) file.length() else 0L), "expected_bytes" to f.bytes, "license" to f.license)
        },
    )
}
