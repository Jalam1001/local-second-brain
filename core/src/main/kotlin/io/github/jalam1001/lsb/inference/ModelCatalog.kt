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
    const val MINILM_REV = "751bff37182d3f1213fa05d7196b954e230abad9"
    const val CLIP_REPO = "Xenova/clip-vit-base-patch32"
    const val CLIP_REV = "6b7c523703ae26e39be4b03774966f8571c7f523"

    private fun hf(repo: String, rev: String, file: String) = "https://huggingface.co/$repo/resolve/$rev/$file"

    val files: List<ModelFile> = listOf(
        ModelFile("text", "minilm/model.onnx", hf(MINILM_REPO, MINILM_REV, "onnx/model_quantized.onnx"), "afdb6f1a0e45b715d0bb9b11772f032c399babd23bfc31fed1c170afc848bdb1", 22972370L, "Apache-2.0"),
        ModelFile("text", "minilm/vocab.txt", hf(MINILM_REPO, MINILM_REV, "vocab.txt"), "07eced375cec144d27c900241f3e339478dec958f92fddbc551f295c992038a3", 231508L, "Apache-2.0"),
        ModelFile("visual", "clip/text_model.onnx", hf(CLIP_REPO, CLIP_REV, "onnx/text_model_quantized.onnx"), "73baab855d406190da9faa498cfedf65f15cf309f4cc7385b7b032e6d08e5c3a", 64504507L, "MIT"),
        ModelFile("visual", "clip/vision_model.onnx", hf(CLIP_REPO, CLIP_REV, "onnx/vision_model_quantized.onnx"), "583fd1110a514667812fee7d684952aaf82a99b959760c8d7dca7e0ab9839299", 89117001L, "MIT"),
        ModelFile("visual", "clip/vocab.json", hf(CLIP_REPO, CLIP_REV, "vocab.json"), "5047b556ce86ccaf6aa22b3ffccfc52d391ea4accdab9c2f2407da5b742d4363", 862328L, "MIT"),
        ModelFile("visual", "clip/merges.txt", hf(CLIP_REPO, CLIP_REV, "merges.txt"), "9fd691f7c8039210e0fced15865466c65820d09b63988b0174bfe25de299051a", 524619L, "MIT"),
    )

    val totalBytes: Long get() = files.sumOf { it.bytes }
}
