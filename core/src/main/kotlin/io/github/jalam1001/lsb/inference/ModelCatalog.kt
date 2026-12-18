package io.github.jalam1001.lsb.inference

/**
 * The models v0.1 uses, pinned to exact files and SHA-256 checksums
 * (docs/model-selection.md explains the choice). Files are downloaded once
 * during setup, or imported from a folder; afterwards everything runs offline.
 */
object ModelCatalog {
    data class ModelFile(
        val model: String,
        /** Path inside the app's model directory. */
        val path: String,
        val url: String,
        val sha256: String,
        val bytes: Long,
        val license: String,
    )

    // Hugging Face repositories pinned to a commit so the files can never change under us.
    const val MINILM_REPO = "Xenova/all-MiniLM-L6-v2"
    const val MINILM_REV = "PLACEHOLDER_MINILM_REV"
    const val CLIP_REPO = "Xenova/clip-vit-base-patch32"
    const val CLIP_REV = "PLACEHOLDER_CLIP_REV"

    private fun hf(repo: String, rev: String, file: String) = "https://huggingface.co/$repo/resolve/$rev/$file"

    val files: List<ModelFile> = listOf(
        ModelFile("text", "minilm/model.onnx", hf(MINILM_REPO, MINILM_REV, "onnx/model_quantized.onnx"), "PLACEHOLDER_SHA_MINILM_MODEL", 0, "Apache-2.0"),
        ModelFile("text", "minilm/vocab.txt", hf(MINILM_REPO, MINILM_REV, "vocab.txt"), "PLACEHOLDER_SHA_MINILM_VOCAB", 0, "Apache-2.0"),
        ModelFile("visual", "clip/text_model.onnx", hf(CLIP_REPO, CLIP_REV, "onnx/text_model_quantized.onnx"), "PLACEHOLDER_SHA_CLIP_TEXT", 0, "MIT"),
        ModelFile("visual", "clip/vision_model.onnx", hf(CLIP_REPO, CLIP_REV, "onnx/vision_model_quantized.onnx"), "PLACEHOLDER_SHA_CLIP_VISION", 0, "MIT"),
        ModelFile("visual", "clip/vocab.json", hf(CLIP_REPO, CLIP_REV, "vocab.json"), "PLACEHOLDER_SHA_CLIP_VOCAB", 0, "MIT"),
        ModelFile("visual", "clip/merges.txt", hf(CLIP_REPO, CLIP_REV, "merges.txt"), "PLACEHOLDER_SHA_CLIP_MERGES", 0, "MIT"),
    )

    val totalBytes: Long get() = files.sumOf { it.bytes }
}
