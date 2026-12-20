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
        /** Models that think before answering by default (Qwen3.5, LFM3, MiniCPM5): the app asks for an answer without thinking, and drops any thinking that is still written. */
        val noThink: Boolean = false,
        /** Total device memory from which the app suggests this model; 0 means any device. */
        val minDeviceRamBytes: Long = 0,
        /** Who makes it, for grouping in the model list: Qwen, Liquid AI, OpenBMB or Google. */
        val family: String = "Qwen",
        /** Size of the language part in billions of parameters, used to order models from faster to more accurate. */
        val paramsBillions: Double = 0.0,
        /** For a model added from Hugging Face: the repository's downloads when it was added. */
        val downloads: Long = 0,
        /** The model's own chat template asks for a thinking step; the app drops what it thinks. */
        val thinks: Boolean = false,
    ) {
        /** A model made only for translation: offered in the translator, not as the answer model. */
        val translationOnly: Boolean get() = family == TRANSLATION_FAMILY
        val fromHuggingFace: Boolean get() = family == HF_FAMILY
        val files: List<LlmFile> get() = listOfNotNull(main, projector)
        val bytes: Long get() = files.sumOf { it.bytes }
        val vision: Boolean get() = projector != null
        // Single-file view kept for callers that show the main file.
        val file: String get() = main.localName
        val sha256: String get() = main.sha256
        val url: String get() = main.url
    }

    private const val GIB = 1L shl 30

    /** Family of models added from Hugging Face in the app. */
    const val HF_FAMILY = "From Hugging Face"

    /** Models made only for translation (v0.3.0 translator; compared in tools/translate-probe). */
    const val TRANSLATION_FAMILY = "Translation"

    /** Popular models from other makers, pinned and probed like the rest of the library. */
    const val POPULAR_FAMILY = "Popular on Hugging Face"

    /** Models added from Hugging Face in the app; the app sets this from its saved list. */
    @Volatile var added: List<LlmModel> = emptyList()

    /** Every model the app knows: the built-in library, then those added from Hugging Face. */
    val models: List<LlmModel> get() = builtIn + added

    val builtIn: List<LlmModel> = listOf(
        LlmModel(
            id = "qwen3.5-4b-q4_k_m", displayName = "Qwen3.5 4B with picture reading (for 12 GB phones)",
            main = LlmFile("unsloth/Qwen3.5-4B-GGUF", "e87f176479d0855a907a41277aca2f8ee7a09523", "Qwen3.5-4B-Q4_K_M.gguf",
                "00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4", 2740937888L),
            projector = LlmFile("unsloth/Qwen3.5-4B-GGUF", "e87f176479d0855a907a41277aca2f8ee7a09523", "mmproj-F16.gguf",
                "cd88edcf8d031894960bb0c9c5b9b7e1fea6ebee02b9f7ce925a00d12891f864", 672423616L, localName = "Qwen3.5-4B-mmproj-F16.gguf"),
            license = "Apache-2.0", noThink = true, minDeviceRamBytes = 10 * GIB,
            paramsBillions = 4.0, note = "Describes your photos while indexing and writes the best answers. 3.4 GB download; needs about 4 GB of free memory and is slow.",
        ),
        LlmModel(
            id = "qwen2.5-1.5b-instruct-q4_k_m", displayName = "Qwen2.5 1.5B Instruct (lighter, for 8 GB devices)",
            main = LlmFile("Qwen/Qwen2.5-1.5B-Instruct-GGUF", "91cad51170dc346986eccefdc2dd33a9da36ead9", "qwen2.5-1.5b-instruct-q4_k_m.gguf",
                "6a1a2eb6d15622bf3c96857206351ba97e1af16c30d7a74ee38970e434e9407e", 1117320736L),
            license = "Apache-2.0",
            paramsBillions = 1.5, note = "Good answers from text, about three times faster than Qwen3.5 4B. Cannot describe pictures. Needs about 1.5 GB of free memory.",
        ),
        LlmModel(
            id = "qwen2.5-0.5b-instruct-q4_k_m", displayName = "Qwen2.5 0.5B Instruct (small)",
            main = LlmFile("Qwen/Qwen2.5-0.5B-Instruct-GGUF", "9217f5db79a29953eb74d5343926648285ec7e67", "qwen2.5-0.5b-instruct-q4_k_m.gguf",
                "74a4da8c9fdbcd15bd1f6d01d621410d31c6fc00986f5eb687824e7b93d7a9db", 491400032L),
            license = "Apache-2.0",
            paramsBillions = 0.5, note = "Fastest and smallest, but its answers are less reliable. Cannot describe pictures.",
        ),
        LlmModel(
            id = "lfm3-vl-2b-q4_k_m", displayName = "LFM3-VL 2B with picture reading (Liquid AI)", family = "Liquid AI",
            main = LlmFile("LiquidAI/LFM3-VL-2B-GGUF", "1add221a5ea6c047fcf1eaaf2d247939d7cf8849", "LFM3-VL-2B-Q4_K_M.gguf",
                "56dac2e192ff0d9ab8507f4f1aeb4aed0463449bbbefaac79497f041c95f21eb", 1099627808L),
            projector = LlmFile("LiquidAI/LFM3-VL-2B-GGUF", "1add221a5ea6c047fcf1eaaf2d247939d7cf8849", "mmproj-LFM3-VL-2B-BF16.gguf",
                "8e75a88afc0e6a3bcd637becbe720447ea0794934b7b417a1f42d5cfe0d9c288", 378996032L),
            license = "LFM Open License v1.0", noThink = true,
            paramsBillions = 2.0, note = "Liquid AI's newest small model that reads pictures. 1.5 GB download, about 2.5 GB of memory. In our test it described photos and invoices well and answered with sources.",
        ),
        LlmModel(
            id = "lfm3-1.7b-q4_k_m", displayName = "LFM3 1.7B (Liquid AI, text only)", family = "Liquid AI",
            main = LlmFile("LiquidAI/LFM3-1.7B-GGUF", "cd0c74c575b5c416f3011b5b4c298077f26ca8c2", "LFM3-1.7B-Q4_K_M.gguf",
                "3793e1e6e2266919d6e015287221b41100175a98eddaba92e111aed3b05c93c4", 1099627808L),
            license = "LFM Open License v1.0", noThink = true,
            paramsBillions = 1.7, note = "Liquid AI's small text model. 1.1 GB download, about 2 GB of memory. It reasons briefly before answering, so it is slower than its size suggests. Cannot describe pictures.",
        ),
        LlmModel(
            id = "minicpm-v-4.6-q4_k_m", displayName = "MiniCPM-V 4.6 with picture reading (OpenBMB)", family = "OpenBMB",
            main = LlmFile("openbmb/MiniCPM-V-4.6-gguf", "ac0c3e0252360919973176bf63a2dbffdc67d6bd", "MiniCPM-V-4_6-Q4_K_M.gguf",
                "6b0c74962c44bc6bf4b655b9b02c13eda9d5a0491543ae976d1ac18e4b7892e2", 529101504L, localName = "MiniCPM-V-4.6-Q4_K_M.gguf"),
            projector = LlmFile("openbmb/MiniCPM-V-4.6-gguf", "ac0c3e0252360919973176bf63a2dbffdc67d6bd", "mmproj-model-f16.gguf",
                "ca931d861d0801d9003e50697cd764721a334107c0e0415a51168ee1938462de", 1108746944L, localName = "MiniCPM-V-4.6-mmproj-F16.gguf"),
            license = "Apache-2.0",
            paramsBillions = 0.8, note = "OpenBMB's small picture model (0.8B language part). 1.6 GB download, about 2 GB of memory. Clear descriptions in our test; answers tend to be wordy.",
        ),
        LlmModel(
            id = "minicpm5-2b-q4_k_m", displayName = "MiniCPM5 2B (OpenBMB, text only)", family = "OpenBMB",
            main = LlmFile("openbmb/MiniCPM5-2B-GGUF", "8ad02b786ab81e33d465e1c80562640c55ab2877", "MiniCPM5-2B-Q4_K_M.gguf",
                "ec2d5801640099e97d8d7e8003ad4d81f336e757811f03a26173dddf386602fd", 1561318368L),
            license = "Apache-2.0", noThink = true,
            paramsBillions = 2.0, note = "OpenBMB's newest small text model. 1.6 GB download, about 2.5 GB of memory. Short, correct answers with sources in our test. Cannot describe pictures.",
        ),
        LlmModel(
            id = "gemma-4-e2b-q4_k_m", displayName = "Gemma 4 E2B with picture reading (Google)", family = "Google",
            main = LlmFile("unsloth/gemma-4-E2B-it-GGUF", "0314792d7f1f7e229411f620751375812bb9faf2", "gemma-4-E2B-it-Q4_K_M.gguf",
                "740185b21d22ceb83a11c3aa62ad5842ef32c70f6096d756bbee85a1e4ec34b8", 3106738272L),
            projector = LlmFile("unsloth/gemma-4-E2B-it-GGUF", "0314792d7f1f7e229411f620751375812bb9faf2", "mmproj-F16.gguf",
                "140be8d7849741f88c50757d529b84373ee8e27052cc2236855b537f4a8215fa", 985654080L, localName = "gemma-4-E2B-mmproj-F16.gguf"),
            license = "Gemma Terms of Use", minDeviceRamBytes = 10 * GIB,
            paramsBillions = 2.0, note = "Google's phone-first model that reads pictures. 4.1 GB download, needs about 5.5 GB of memory. Detailed descriptions and good answers in our test.",
        ),
        // Popular on Hugging Face (v0.3.0): the most downloaded GGUF of each maker's small model, Dec 20; each loaded and answered
        // with the app's llama.cpp in tools/vlm-probe (results/latest.json) before it was listed.
        LlmModel(
            id = "llama-3.2-3b-q4_k_m", displayName = "Llama 3.2 3B Instruct (Meta)", family = POPULAR_FAMILY,
            main = LlmFile("bartowski/Llama-3.2-3B-Instruct-GGUF", "5ab33fa94d1d04e903623ae72c95d1696f09f9e8", "Llama-3.2-3B-Instruct-Q4_K_M.gguf",
                "6c1a2b41161032677be168d354123594c0e6e67d2b9227c84f296ad037c728ff", 2019377696L),
            license = "Llama 3.2 Community License", paramsBillions = 3.2,
            note = "Meta's small model, widely used. 2.0 GB download, about 3.8 GB of memory in our check. Clear answers with sources. Cannot describe pictures.",
        ),
        LlmModel(
            id = "phi-4-mini-q4_k_m", displayName = "Phi-4-mini Instruct (Microsoft)", family = POPULAR_FAMILY,
            main = LlmFile("unsloth/Phi-4-mini-instruct-GGUF", "78eb92a46fc37e6b524df991ed9aca9bc6aa7b80", "Phi-4-mini-instruct-Q4_K_M.gguf",
                "88c00229914083cd112853aab84ed51b87bdf6b9ce42f532d8c85c7c63b1730a", 2491874272L),
            license = "MIT", paramsBillions = 3.8,
            note = "Microsoft's small model, good at reasoning. 2.5 GB download, about 4.2 GB of memory in our check. Short, correct answers. Cannot describe pictures.",
        ),
        LlmModel(
            id = "smollm3-3b-q4_k_m", displayName = "SmolLM3 3B (Hugging Face)", family = POPULAR_FAMILY,
            main = LlmFile("ggml-org/SmolLM3-3B-GGUF", "4965cb60b150737b68a0408c36aeefb65078f894", "SmolLM3-Q4_K_M.gguf",
                "8334b850b7bd46238c16b0c550df2138f0889bf433809008cc17a8b05761863e", 1915305312L),
            license = "Apache-2.0", paramsBillions = 3.0,
            note = "Hugging Face's own fully open small model. 1.9 GB download, about 3.5 GB of memory in our check. Cannot describe pictures.",
        ),
        LlmModel(
            id = "granite-4.2-3b-q4_k_m", displayName = "Granite 4.2 3B (IBM)", family = POPULAR_FAMILY,
            main = LlmFile("ibm-granite/granite-4.2-3b-GGUF", "c40945d71cd90f249a56985e8155551a9188dc30", "granite-4.2-3b-Q4_K_M.gguf",
                "e0406663965846ae22a403456eb826ccce5f450840491f71952f18a7cb78e7d5", 2244011552L),
            license = "Apache-2.0", paramsBillions = 3.0,
            note = "IBM's small business-focused model. 2.2 GB download, about 4.0 GB of memory in our check. Cannot describe pictures.",
        ),
        LlmModel(
            id = "ministral-3-3b-q4_k_m", displayName = "Ministral 3 3B with picture reading (Mistral AI)", family = POPULAR_FAMILY,
            main = LlmFile("unsloth/Ministral-3-3B-Instruct-2512-GGUF", "7564922f37fa5bbb62b87f09a55c12f1f91d7a6a", "Ministral-3-3B-Instruct-2512-Q4_K_M.gguf",
                "fd46fc371ff0509bfa8657ac956b7de8534d7d9baaa4947975c0648c3aa397f4", 2146497824L),
            projector = LlmFile("unsloth/Ministral-3-3B-Instruct-2512-GGUF", "7564922f37fa5bbb62b87f09a55c12f1f91d7a6a", "mmproj-F16.gguf",
                "5ddb0f568242657aa527c6dadafd5d0fd55438d68d7b40830dc502b8d7231b88", 840296608L, localName = "Ministral-3-3B-mmproj-F16.gguf"),
            license = "Apache-2.0", paramsBillions = 3.0, minDeviceRamBytes = 10 * GIB,
            note = "Mistral AI's small model that reads pictures. 3.0 GB download, about 4.9 GB of memory in our check. It read an invoice photo word for word.",
        ),
        // Translation models (v0.3.0), compared with Qwen on the 11 chosen languages in tools/translate-probe/results.
        LlmModel(
            id = "hy-mt2-1.8b-q4_k_m", displayName = "Hy-MT2 1.8B translator (Tencent, the translator's default)", family = TRANSLATION_FAMILY,
            main = LlmFile("tencent/Hy-MT2-1.8B-GGUF", "6c541cd9ceb0f6ae60efb2c29fb597a498203db1", "Hy-MT2-1.8B-Q4_K_M.gguf",
                "dc5f44fcf1fa496ee7ad725982c0c8c553a4de00259b53af84c4b89fb0c06699", 1133080448L),
            license = "Apache-2.0", paramsBillions = 1.8,
            note = "Made only for translation, 33 languages including all 11 of the translator. 1.1 GB download, about 2.1 GB of memory in our test. Best from English in our comparison and twice as fast as Qwen3.5 4B.",
        ),
        LlmModel(
            id = "translategemma-4b-q4_k_m", displayName = "TranslateGemma 4B translator (Google)", family = TRANSLATION_FAMILY,
            main = LlmFile("mradermacher/translategemma-4b-it-GGUF", "d37868f759d2f817a43d28dd80cf9f982ffa62fd", "translategemma-4b-it.Q4_K_M.gguf",
                "81200d03e843d2ec1ece6eeafe7d13cb6e5211e1fcd336ade55790b683a08330", 2489909760L),
            license = "Gemma Terms of Use", paramsBillions = 4.0,
            note = "Google's translation model, 55 languages. 2.5 GB download, about 5.4 GB of memory in our test. Slowest of the translators we compared.",
        ),
    )

    /** The translator's default, chosen by the tester on Dec 20 after the comparison in tools/translate-probe/results. */
    const val DEFAULT_TRANSLATOR = "hy-mt2-1.8b-q4_k_m"

    /** The answer model used when none was chosen: the 1.5B model, which runs on every supported device. */
    val default: LlmModel get() = builtIn[1]

    /** The model suggested for a device with [totalRamBytes] of memory. */
    fun recommendedFor(totalRamBytes: Long): LlmModel =
        builtIn.firstOrNull { it.family == "Qwen" && it.minDeviceRamBytes > 0 && totalRamBytes >= it.minDeviceRamBytes } ?: default

    /** Families in the order the model list shows them. */
    val families: List<String> get() = models.map { it.family }.distinct()

    fun byId(id: String?): LlmModel? = models.firstOrNull { it.id == id }

    /**
     * The answer without the model's thinking. Some models (LFM3) still think after an empty
     * think block and close it with </think>; only what follows the last one is the answer.
     */
    fun withoutThinking(text: String): String {
        val end = text.lastIndexOf("</think>")
        val rest = if (end >= 0) text.substring(end + "</think>".length) else text
        return rest.replace(Regex("(?s)<think>.*"), "").trim()
    }
}
