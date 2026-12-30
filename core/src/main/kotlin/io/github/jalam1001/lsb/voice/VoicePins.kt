package io.github.jalam1001.lsb.voice

import io.github.jalam1001.lsb.voice.VoiceCatalog.VoiceFile
import io.github.jalam1001.lsb.voice.VoiceCatalog.VoiceModel

/**
 * Pinned voice model files, written from tools/voice-probe/results (pins.json and hf-mirrors.json): each file's
 * size and SHA-256 were checked against the sherpa-onnx GitHub release archive of the same model. Do not edit by hand (TinyASR, added in v0.5.0, was pinned from its GitHub commit by hand and checked the same way).
 */
object VoicePins {
    private const val TINYLID_UNPACKED = 4443098L
    val models: List<VoiceModel> = listOf(
        VoiceModel("supertonic-3", "Supertonic 3", "speak", "supertonic", listOf("en", "es", "hi", "ar", "fr", "pt", "ru", "ja", "de", "ko"), "OpenRAIL-M (Supertone)", "Fastest. Ten languages; its Hindi is weaker than the rest.", listOf(
            VoiceFile("csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11", "cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4", "duration_predictor.int8.onnx", 3700147L, "c3eb91414d5ff8a7a239b7fe9e34e7e2bf8a8140d8375ffb14718b1c639325db"),
            VoiceFile("csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11", "cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4", "text_encoder.int8.onnx", 36416150L, "c7befd5ea8c3119769e8a6c1486c4edc6a3bc8365c67621c881bbb774b9902ff"),
            VoiceFile("csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11", "cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4", "vector_estimator.int8.onnx", 78400833L, "20cd86fa5c6effedfda0e7cffe5b0569ca401c440a0c3a1d72bf39286c0db3fd"),
            VoiceFile("csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11", "cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4", "vocoder.int8.onnx", 25991073L, "e923d60f53f95eb1ce235f1dc33ec56d9c057823c96fa6f8acf98f32b0da6152"),
            VoiceFile("csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11", "cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4", "tts.json", 8253L, "42078d3aef1cd43ab43021f3c54f47d2d75ceb4e75f627f118890128b06a0d09"),
            VoiceFile("csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11", "cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4", "unicode_indexer.bin", 262144L, "8402ca48e5189a8950138580b0fff64db6f072f24ac07cd54ba8b2fbb9883b30"),
            VoiceFile("csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11", "cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4", "voice.bin", 517168L, "67d5209b0ee8ce6c74105ffbe12fe6a7628aea3b4ba2fcb308a4a67938a93ce8"),
            VoiceFile("csukuangfj2/sherpa-onnx-supertonic-3-tts-int8-2026-05-11", "cca5a0e6c96e1d2c720986bf7e75fcc81dee3ae4", "LICENSE", 1070L, "0dfe0d0ba84416fe3879d9a34f4909d8d0137c78d1e95834177b0414ac096fa2"),
        )),
        VoiceModel("kokoro", "Kokoro", "speak", "kokoro", listOf("en", "zh"), "Apache-2.0 (hexgrad)", "English and Chinese. May skip words it does not know.", listOf(
            VoiceFile("csukuangfj/kokoro-int8-multi-lang-v1_1", "1355334be009ccce397060ee639a874137a128fa", "model.int8.onnx", 114203914L, "05d793700b0b507f760c183c0e39bdd6a97b43d32fdc7bf7b54a5179f1b11222"),
            VoiceFile("csukuangfj/kokoro-int8-multi-lang-v1_1", "1355334be009ccce397060ee639a874137a128fa", "voices.bin", 53790720L, "e64a5a581d8c2a350d848f51c3121657cd83aa07ed6109172177345874a7244c"),
            VoiceFile("csukuangfj/kokoro-int8-multi-lang-v1_1", "1355334be009ccce397060ee639a874137a128fa", "tokens.txt", 1111L, "931ab2df2400cd65d580a22402024c2347ced8ae9ea300e545144b1aacc48e14"),
            VoiceFile("csukuangfj/kokoro-int8-multi-lang-v1_1", "1355334be009ccce397060ee639a874137a128fa", "lexicon-us-en.txt", 5956885L, "7daaab53a181be9885b853a8582bf1838186317e5dadacbcef9c426d6fa0da14"),
            VoiceFile("csukuangfj/kokoro-int8-multi-lang-v1_1", "1355334be009ccce397060ee639a874137a128fa", "lexicon-zh.txt", 2120131L, "fea060803db3e59193987f1a3436f56917bda09f3b3595b6588e46ae60cebf93"),
            VoiceFile("csukuangfj/kokoro-int8-multi-lang-v1_1", "1355334be009ccce397060ee639a874137a128fa", "date-zh.fst", 59154L, "eb8aa079ae3cb81d8f4404992f39d61a0cb990947512b5b8d1e54d1f6980e718"),
            VoiceFile("csukuangfj/kokoro-int8-multi-lang-v1_1", "1355334be009ccce397060ee639a874137a128fa", "number-zh.fst", 64482L, "743f402181fcfebf76cc2f0546b71fa26476e626fbe4e460fb7b4c3a7a8bd5bd"),
            VoiceFile("csukuangfj/kokoro-int8-multi-lang-v1_1", "1355334be009ccce397060ee639a874137a128fa", "phone-zh.fst", 88630L, "1ac2b6fa56b1442320c4de7db08353bab8963a2b57f365eebcdd3a2d3562f8d7"),
            VoiceFile("csukuangfj/kokoro-int8-multi-lang-v1_1", "1355334be009ccce397060ee639a874137a128fa", "LICENSE", 11358L, "cfc7749b96f63bd31c3c42b5c471bf756814053e847c10f3eb003417bc523d30"),
        )),
        VoiceModel("pocket-tts", "Pocket TTS", "speak", "pocket", listOf("en"), "CC-BY-4.0 (Kyutai)", "English only. Natural, close to a recorded voice.", listOf(
            VoiceFile("csukuangfj2/sherpa-onnx-pocket-tts-int8-2026-01-26", "4145e1e8ec6c81dc73a28641c6ab031ab57ea5b3", "lm_flow.int8.onnx", 9962530L, "8d627d235c44a597da908e1085ebe241cbbe358964c502c5a5063d18851a5529"),
            VoiceFile("csukuangfj2/sherpa-onnx-pocket-tts-int8-2026-01-26", "4145e1e8ec6c81dc73a28641c6ab031ab57ea5b3", "lm_main.int8.onnx", 76341079L, "bfc0c7e7e3d72864fa3bb2ee499f62f21ddc1474b885f5f3ca570f8be73e787e"),
            VoiceFile("csukuangfj2/sherpa-onnx-pocket-tts-int8-2026-01-26", "4145e1e8ec6c81dc73a28641c6ab031ab57ea5b3", "encoder.onnx", 72713165L, "e8f2f6d301ffb96e398b138a7dc6d3038622d236044636b73d920bab85890260"),
            VoiceFile("csukuangfj2/sherpa-onnx-pocket-tts-int8-2026-01-26", "4145e1e8ec6c81dc73a28641c6ab031ab57ea5b3", "decoder.int8.onnx", 22693618L, "12b0857402d31aead94df19d6783b4350d1f740e811f3a3202c70ad89ae11eea"),
            VoiceFile("csukuangfj2/sherpa-onnx-pocket-tts-int8-2026-01-26", "4145e1e8ec6c81dc73a28641c6ab031ab57ea5b3", "text_conditioner.onnx", 16388343L, "0b84e837d7bfaf2c896627b03e3f080320309f37f4fc7df7698c644f7ba5e6b1"),
            VoiceFile("csukuangfj2/sherpa-onnx-pocket-tts-int8-2026-01-26", "4145e1e8ec6c81dc73a28641c6ab031ab57ea5b3", "vocab.json", 69478L, "6fb646346cf931016f70c4921aab0900ce7a304b893cb02135c74e294abfea01"),
            VoiceFile("csukuangfj2/sherpa-onnx-pocket-tts-int8-2026-01-26", "4145e1e8ec6c81dc73a28641c6ab031ab57ea5b3", "token_scores.json", 123616L, "5be2f278caf9b9800741f0fd82bff677f4943ec764c356f907213434b622d958"),
            VoiceFile("csukuangfj2/sherpa-onnx-pocket-tts-int8-2026-01-26", "4145e1e8ec6c81dc73a28641c6ab031ab57ea5b3", "test_wavs/bria.wav", 2152986L, "4ff24b228cd0e44e9174689ce5c4aa8c00a570554aed39044cb76d9640e6896d"),
            VoiceFile("csukuangfj2/sherpa-onnx-pocket-tts-int8-2026-01-26", "4145e1e8ec6c81dc73a28641c6ab031ab57ea5b3", "LICENSE", 18655L, "fe7b4ce83b8381cc5b216bbb4af73c570688d1b819c73bbaed8ca401f4677cd6"),
        )),
        VoiceModel("whisper-small", "Whisper small", "listen", "whisper", listOf("en", "es", "zh", "hi", "ar", "fr", "pt", "ru", "ja", "de", "ko"), "MIT (OpenAI)", "Writes down what you say. Weaker in Hindi.", listOf(
            VoiceFile("csukuangfj/sherpa-onnx-whisper-small", "8f3c18b358db4d1f2fc1eae49d75cd20989e4309", "small-encoder.int8.onnx", 112442483L, "4cbe7b22fa9026b843b60a68640c747de05bafb1a11b57edc0e66c232d9f33a9"),
            VoiceFile("csukuangfj/sherpa-onnx-whisper-small", "8f3c18b358db4d1f2fc1eae49d75cd20989e4309", "small-decoder.int8.onnx", 262226114L, "acad50b5c782696e91b55914cc5ab4f756f1532f76e22aa6fc615f39fb69a8ee"),
            VoiceFile("csukuangfj/sherpa-onnx-whisper-small", "8f3c18b358db4d1f2fc1eae49d75cd20989e4309", "small-tokens.txt", 816730L, "b34b360dbb493e781e479794586d661700670d65564001f23024971d1f2fa126"),
        )),
        // TinyASR English (v0.5.0): Telegram's model for English (with Russian and Ukrainian, which the app does not use),
        // Silero VAD and the language check, from the GitHub repository at the commit the app's library is built from
        // (Apache-2.0; checked on Dec 30, tools/asr-probe/results).
        VoiceModel("tinyasr-en", "TinyASR English", "listen", "tinyasr", listOf("en"), "Apache-2.0 (Telegram)", "Telegram's speech-to-text, Apache 2.0. About 10 times faster than Whisper small and a little less exact: on our test recordings, 5 words in 100 wrong against Whisper's 3.", listOf(
            VoiceFile("dkaraush/tinyasr", "c2e03f26442ab2e4b9e14c3919a85eede2f86d84", "en-ru-uk.tzf.gz", 33400935L, "5215d4e6c90b9c119f1267862d83833ba5b6ea9c28c5df4ebefe4265e26f2f53",
                "https://raw.githubusercontent.com/dkaraush/tinyasr/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/en-ru-uk.tzf.gz", 38257705L),
            VoiceFile("dkaraush/tinyasr", "c2e03f26442ab2e4b9e14c3919a85eede2f86d84", "silero_vad.onnx.gz", 1936861L, "4f4fd094f7d05a852d037c5c190c91fd2c0b87047f4f788da63ad7322e7fbc13",
                "https://raw.githubusercontent.com/dkaraush/tinyasr/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/silero_vad.onnx.gz", 2204103L),
            VoiceFile("dkaraush/tinyasr", "c2e03f26442ab2e4b9e14c3919a85eede2f86d84", "tinylid.bin.gz", 3878012L, "3c5a84e8ef21c8245f07a9fe1f3ea2c0bf1366b2a2db7ecc26668d491ecf8e79",
                "https://raw.githubusercontent.com/dkaraush/tinyasr/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/tinylid.bin.gz", TINYLID_UNPACKED),
        )),
    )
}
