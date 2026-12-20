package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.hf.HuggingFace
import io.github.jalam1001.lsb.hf.LlamaArchitectures
import io.github.jalam1001.lsb.hf.Quant
import io.github.jalam1001.lsb.rag.LlmCatalog
import java.io.File
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** Parsing answers recorded from the live Hugging Face API (tools/hf-probe, tools/translate-probe/facts). */
class HuggingFaceTest {
    private fun probe(name: String) = File("../tools/hf-probe/$name").readText()
    private fun facts(name: String) = File("../tools/translate-probe/facts/$name").readText()

    @Test fun readsTheSearchAnswer() {
        val hits = HuggingFace.parseSearch(facts("search-Hy-MT2.json"))
        assertTrue(hits.size >= 5)
        val small = hits.first { it.id == "tencent/Hy-MT2-1.8B-GGUF" }
        assertEquals("hunyuan-dense", small.architecture)
        assertEquals(true, small.runnable)
        assertTrue(small.downloads > 0)
        // A speech model (seen in the top-downloads answer) is not one this llama.cpp runs.
        val top = HuggingFace.parseSearch(probe("top-gguf-expand.json"))
        assertEquals(false, top.first { it.architecture == "audiocpp" }.runnable)
    }

    @Test fun readsTheFileListWithChecksums() {
        val files = HuggingFace.files(HuggingFace.parseTree(probe("tree-qwen3.5-4b.json")))
        val q4 = files.choices.first { it.file.path == "Qwen3.5-4B-Q4_K_M.gguf" }
        assertEquals(2740937888L, q4.file.bytes)
        assertEquals("00fe7986ff5f6b463e62455821146049db6f9313603938a70800d1fb69ef11a4", q4.file.sha256)
        // The same file and checksum as the built-in Qwen3.5 4B.
        assertEquals(LlmCatalog.byId("qwen3.5-4b-q4_k_m")!!.sha256, q4.file.sha256)
        assertEquals("mmproj-F16.gguf", q4.projector?.path)
        assertTrue(files.choices.none { it.file.path.startsWith("mmproj") })
        assertEquals(files.choices.sortedBy { it.file.bytes }, files.choices)
        assertEquals("Q4_K_M", q4.quant?.name)
    }

    @Test fun textOnlyRepositoryHasNoPictureReading() {
        val files = HuggingFace.files(HuggingFace.parseTree(facts("tree-tencent_Hy-MT2-1.8B-GGUF.json")))
        assertEquals(listOf("Hy-MT2-1.8B-Q4_K_M.gguf", "Hy-MT2-1.8B-Q6_K.gguf", "Hy-MT2-1.8B-Q8_0.gguf"), files.choices.map { it.file.path })
        assertNull(files.choices.first().projector)
    }

    @Test fun gatedRepositoryIsRefused() {
        val info = HuggingFace.parseInfo(facts("info-google_translategemma-4b-it.json"))
        assertTrue(info.gated)
        val choice = HuggingFace.Choice(HuggingFace.RepoFile("x-Q4_K_M.gguf", 10, "a".repeat(64)), Quant.of("x-Q4_K_M.gguf"), null)
        assertFailsWith<IllegalArgumentException> { HuggingFace.toModel(info, choice) }
    }

    @Test fun libraryEntryRoundTripsAndPinsTheCommit() {
        val info = HuggingFace.parseInfo(probe("info-qwen3.5-4b.json").let { org.json.JSONObject(it).put("sha", "e87f176479d0855a907a41277aca2f8ee7a09523").toString() })
        assertTrue(info.thinks)
        val choice = HuggingFace.files(HuggingFace.parseTree(probe("tree-qwen3.5-4b.json"))).choices.first { it.file.path == "Qwen3.5-4B-Q4_K_M.gguf" }
        val m = HuggingFace.toModel(info, choice)
        assertEquals("https://huggingface.co/unsloth/Qwen3.5-4B-GGUF/resolve/e87f176479d0855a907a41277aca2f8ee7a09523/Qwen3.5-4B-Q4_K_M.gguf", m.main.url)
        assertTrue(m.vision)
        assertEquals(LlmCatalog.HF_FAMILY, m.family)
        assertTrue(m.main.localName != m.projector!!.localName)
        val back = HuggingFace.loadList(HuggingFace.saveList(listOf(m)))
        assertEquals(listOf(m), back)
        // A tampered entry (another file name) is dropped instead of trusted.
        val bad = HuggingFace.saveList(listOf(m)).replace(m.main.localName, "../../evil.gguf")
        assertEquals(emptyList(), HuggingFace.loadList(bad))
    }

    @Test fun repositoryNames() {
        assertEquals("tencent/Hy-MT2-1.8B-GGUF", HuggingFace.repoFrom(" https://huggingface.co/tencent/Hy-MT2-1.8B-GGUF/tree/main "))
        assertEquals("unsloth/Qwen3.5-4B-GGUF", HuggingFace.repoFrom("unsloth/Qwen3.5-4B-GGUF"))
        assertNull(HuggingFace.repoFrom("qwen"))
        assertNull(HuggingFace.repoFrom("a/../b"))
        assertTrue(HuggingFace.searchUrl("qwen 4b").contains("search=qwen+4b&filter=gguf"))
    }

    @Test fun quantizationInPlainWords() {
        assertEquals("Q4_K_M", Quant.of("Qwen3.5-4B-Q4_K_M.gguf")!!.name)
        assertTrue(Quant.of("Qwen3.5-4B-Q4_K_M.gguf")!!.plain.contains("usual choice on phones"))
        assertEquals("UD-Q4_K_XL", Quant.of("Qwen3.5-4B-UD-Q4_K_XL.gguf")!!.name)
        assertTrue(Quant.of("Qwen3.5-4B-UD-Q4_K_XL.gguf")!!.plain.contains("Unsloth Dynamic"))
        assertEquals(16.0, Quant.of("Qwen3.5-4B-BF16.gguf")!!.bits)
        assertEquals("IQ4_XS", Quant.of("translategemma-4b-it.IQ4_XS.gguf")!!.name)
        assertEquals("Q8_0", Quant.of("Hy-MT2-1.8B-Q8_0.gguf")!!.name)
        assertNull(Quant.of("model.gguf"))
    }

    @Test fun architecturesOfTheBuiltInModelsAreKnown() {
        for (a in listOf("qwen35", "gemma3", "gemma4", "hunyuan-dense", "llama", "qwen2")) assertTrue(LlamaArchitectures.supports(a), a)
        assertNotNull(LlamaArchitectures.names.size.takeIf { it > 150 })
    }
}
