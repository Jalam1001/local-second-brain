package io.github.jalam1001.lsb.inference

import io.github.jalam1001.lsb.advice.PhoneAdvisor
import io.github.jalam1001.lsb.model.Spaces
import io.github.jalam1001.lsb.retrieval.VisualBounds

/**
 * The picture-search models (v0.4.0). CLIP ViT-B/32 is built in and stays the default; WeMM-Embedding-Omni 0.9B
 * is an optional download the person picks on the Models page. Both indexes are kept, so switching costs nothing.
 */
object PictureModels {
    const val CLIP = "clip"
    const val WEMM = "wemm"

    const val WEMM_NAME = "WeMM-Embedding-Omni 0.9B"
    const val WEMM_REPO = "tencent/WeMM-Embedding-Omni-0.9B-GGUF"
    /** The repository commit the files were checked at (Dec 26, 2026; files dated Dec 14). */
    const val WEMM_REV = "2dad52f2b1d0f64e177fddc65dd1067a11582fed"
    const val WEMM_DIM = 1024
    /** Picture tokens per picture: step 2 measured 32.5 s a picture on the emulator at 256 and 139 s at 1024, for one question less right. */
    const val WEMM_IMAGE_TOKENS = 256
    const val WEMM_MIN_IMAGE_TOKENS = 64
    /**
     * Peak memory of WeMM while indexing: 1.6 to 1.8 GB for pictures (the emulator, step 2), about 2.4 GB with videos and
     * sound (GitHub's server, Dec 26: a 16-frame video 2.4 GB, 60 s of sound 2.1 to 2.3 GB).
     */
    const val WEMM_MEMORY_BYTES = 2_400_000_000L
    /** The tester's limits for audio and video (Dec 26, his words "Use these limits"): the first 60 s of sound, 16 frames a video. */
    const val WEMM_SOUND_SECONDS = 60.0
    const val WEMM_VIDEO_FRAMES = 16

    private fun hf(path: String) = "https://huggingface.co/$WEMM_REPO/resolve/$WEMM_REV/$path"

    val wemmFiles = listOf(
        ModelCatalog.ModelFile("wemm", "wemm/language-Q4_K_M.gguf", hf("language-Q4_K_M.gguf"),
            "fd9e4d29948abc739c7ed04c0aa5fc4c30ca44d6a619108852f133e44819699b", 1_147_750_752L, "Apache-2.0"),
        ModelCatalog.ModelFile("wemm", "wemm/mmproj.gguf", hf("mmproj.gguf"),
            "849e9e10dc96d2a71e71efcc0a54fc63d6926e9a11dde028e6dff126b5eda925", 204_986_688L, "Apache-2.0"),
        // The sound part, for audio and the sound of videos (v0.4.0, the tester's "add audio video", Dec 26).
        ModelCatalog.ModelFile("wemm", "wemm/audio.gguf", hf("audio.gguf"),
            AUDIO_SHA256, 216_005_024L, "Apache-2.0"),
    )
    val wemmBytes: Long get() = wemmFiles.sumOf { it.bytes }

    /**
     * Where WeMM's similarities sit (text request to picture, both normalized), set from its raw scores on the
     * test pictures (tools/embed-probe/results/wemm-check.json): below [VisualBounds.low] a picture does not count,
     * at [VisualBounds.high] it certainly does. The plain bounds are for requests that name only a topic.
     */
    val wemmBounds = VisualBounds(low = WEMM_LOW, high = WEMM_HIGH, lowPlain = WEMM_LOW_PLAIN, highPlain = WEMM_HIGH_PLAIN, margin = WEMM_MARGIN)

    /** Whether WeMM fits next to the rest of the app while it indexes, by the same rule as the answer models. */
    fun wemmFit(ramBytes: Long): PhoneAdvisor.Fit {
        val b = PhoneAdvisor.budget(ramBytes)
        return when { WEMM_MEMORY_BYTES <= b * 0.8 -> PhoneAdvisor.Fit.FITS; WEMM_MEMORY_BYTES <= b -> PhoneAdvisor.Fit.TIGHT; else -> PhoneAdvisor.Fit.TOO_LARGE }
    }

    fun spaceOf(id: String) = if (id == WEMM) Spaces.VISUAL_WEMM else Spaces.VISUAL

    /** The prompt WeMM embeds a request in (as step 2 measured it through llama-server). */
    fun wemmText(text: String) = "<|im_start|>user\n$text<|im_end|>"
    fun wemmPicture(marker: String) = "<|im_start|>user\n$marker<|im_end|>"
}

// Bounds from WeMM's raw scores on the test pictures through the app's own code (wemm-check run 51873550595, Dec 26):
// the right picture of every picture question scored 0.36 or more ("pictures of food" was lowest), requests that match no
// test picture scored 0.33 at most ("what do I have about taxes"). A margin of 0.045, as CLIP's, showed 36 of the 39 right
// pictures. Topic-only requests need a clearer match, as with CLIP.
// audio.gguf at the pinned commit, checked on GitHub's server (av-probe run 51942834791, Dec 26).
internal const val AUDIO_SHA256 = "7fc0a6d5a8c1b11d533663dfa969526e0d77e8635e8245930310eb73124f54ab"
internal const val WEMM_LOW = 0.33f
internal const val WEMM_HIGH = 0.40f
internal const val WEMM_LOW_PLAIN = 0.40f
internal const val WEMM_HIGH_PLAIN = 0.48f
internal const val WEMM_MARGIN = 0.045f
