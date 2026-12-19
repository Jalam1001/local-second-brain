package io.github.jalam1001.lsb.rag

/**
 * Local language models the app can install for writing answers (PRD section 10;
 * docs/model-selection.md explains the choice). Each file is pinned to a
 * repository commit and a SHA-256 checksum (models/llm-pins.json, made by
 * tools/pin_llm.py), downloaded once over HTTPS or imported from a folder, and
 * then runs offline with llama.cpp.
 *
 * A model with an image part (a projector file) can also describe pictures
 * while indexing; the others only read text.
 */
object LlmCatalog {
    /** One pinned file. [localName] is the name it is saved under in app storage. */
    data class LlmFile(val repo: String, val revision: String, val file: String, val sha256: String, val bytes: Long, val localName: String = file) {
        val url get() = "https://huggingface.co/$repo/resolve/$revision/$file"
    }

    data class LlmModel(
        val id: String,
        val displayName: String,
        val main: LlmFile,
        val license: String,
        val note: String,
        /** The image part (mmproj) for describing pictures; null for text-only models. */
        val projector: LlmFile? = null,
        /** Qwen3.5 thinks before answering by default; the app turns that off for short, fast answers. */
        val noThink: Boolean = false,
        /** Total device memory from which the app suggests this model; 0 means any device. */
        val minDeviceRamBytes: Long = 0,
    ) {
        val files: List<LlmFile> get() = listOfNotNull(main, projector)
        val bytes: Long get() = files.sumOf { it.bytes }
        val vision: Boolean get() = projector != null
        // Single-file view kept for callers that show the main file.
        val file: String get() = main.localName
        val sha256: String get() = main.sha256
        val url: String get() = main.url
    }

    private const val GIB = 1L shl 30

    val models: List<LlmModel> = listOf(
        LlmModel(
            id = "qwen3.5-4b-q4_k_m", displayName = "Qwen3.5 4B with picture reading (for 12 GB phones)",
            main = LlmFile("unsloth/Qwen3.5-4B-GGUF", "e87f176479d0855a907a41277aca2f8ee7a09523", "Qwen3.5-4B-Q4_K_M.gguf",
                "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4", 2740937888L),
            projector = LlmFile("unsloth/Qwen3.5-4B-GGUF", "e87f176479d0855a907a41277aca2f8ee7a09523", "mmproj-F16.gguf",
                "cd88edcf8d031894960bb0c9c5b9b7e1fea6ebee02b9f7ce925a00d12891f864", 672423616L, localName = "Qwen3.5-4B-mmproj-F16.gguf"),
            license = "Apache-2.0", noThink = true, minDeviceRamBytes = 10 * GIB,
            note = "Describes your photos while indexing and writes the best answers. 3.4 GB download; needs about 4 GB of free memory and is slow.",
        ),
        LlmModel(
            id = "qwen2.5-1.5b-instruct-q4_k_m", displayName = "Qwen2.5 1.5B Instruct (lighter, for 8 GB devices)",
            main = LlmFile("Qwen/Qwen2.5-1.5B-Instruct-GGUF", "91cad51170dc346986eccefdc2dd33a9da36ead9", "qwen2.5-1.5b-instruct-q4_k_m.gguf",
                "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e", 1117320736L),
            license = "Apache-2.0",
            note = "Good answers from text, about three times faster than Qwen3.5 4B. Cannot describe pictures. Needs about 1.5 GB of free memory.",
        ),
        LlmModel(
            id = "qwen2.5-0.5b-instruct-q4_k_m", displayName = "Qwen2.5 0.5B Instruct (small)",
            main = LlmFile("Qwen/Qwen2.5-0.5B-Instruct-GGUF", "9217f5db79a29953eb74d5343926648285ec7e67", "qwen2.5-0.5b-instruct-q4_k_m.gguf",
                "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db", 491400032L),
            license = "Apache-2.0",
            note = "Fastest and smallest, but its answers are less reliable. Cannot describe pictures.",
        ),
    )

    /** The answer model used when none was chosen: the 1.5B model, which runs on every supported device. */
    val default: LlmModel get() = models[1]

    /** The model suggested for a device with [totalRamBytes] of memory. */
    fun recommendedFor(totalRamBytes: Long): LlmModel =
        models.firstOrNull { it.minDeviceRamBytes > 0 && totalRamBytes >= it.minDeviceRamBytes } ?: default

    fun byId(id: String?): LlmModel? = models.firstOrNull { it.id == id }
}
