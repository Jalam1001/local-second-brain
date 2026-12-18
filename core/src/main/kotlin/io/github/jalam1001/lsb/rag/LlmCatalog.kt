package io.github.jalam1001.lsb.rag

/**
 * Local language models the app can install for writing answers (PRD section 10;
 * docs/model-selection.md explains the choice). Each file is pinned to a
 * repository commit and a SHA-256 checksum (models/llm-pins.json, made by
 * tools/pin_llm.py), downloaded once over HTTPS or imported from a folder, and
 * then runs offline with llama.cpp.
 */
object LlmCatalog {
    data class LlmModel(
        val id: String,
        val displayName: String,
        val repo: String,
        val revision: String,
        val file: String,
        val sha256: String,
        val bytes: Long,
        val license: String,
        val note: String,
    ) {
        val url get() = "https://huggingface.co/$repo/resolve/$revision/$file"
    }

    val models: List<LlmModel> = listOf(
        LlmModel(
            id = "qwen2.5-1.5b-instruct-q4_k_m", displayName = "Qwen2.5 1.5B Instruct (recommended)",
            repo = "Qwen/Qwen2.5-1.5B-Instruct-GGUF", revision = "91cad51170dc346986eccefdc2dd33a9da36ead9", file = "qwen2.5-1.5b-instruct-q4_k_m.gguf",
            sha256 = "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e", bytes = 1117320736L, license = "Apache-2.0",
            note = "Best answers. Needs about 1.5 GB of free memory while it writes.",
        ),
        LlmModel(
            id = "qwen2.5-0.5b-instruct-q4_k_m", displayName = "Qwen2.5 0.5B Instruct (small)",
            repo = "Qwen/Qwen2.5-0.5B-Instruct-GGUF", revision = "9217f5db79a29953eb74d5343926648285ec7e67", file = "qwen2.5-0.5b-instruct-q4_k_m.gguf",
            sha256 = "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db", bytes = 491400032L, license = "Apache-2.0",
            note = "About three times faster and smaller, but its answers are less reliable.",
        ),
    )

    val default: LlmModel get() = models.first()
    fun byId(id: String?): LlmModel? = models.firstOrNull { it.id == id }
}
