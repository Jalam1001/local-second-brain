package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.voice.VoiceCatalog
import io.github.jalam1001.lsb.voice.VoiceText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class VoiceTest {
    @Test fun speechTextDropsFormatting() {
        val t = VoiceText.forSpeech("## Summary\n\n- **Rent** is due [1].\n- See https://example.com/x for `code`.\n\n1. First")
        assertEquals("Summary\nRent is due.\nSee a link for code.\n1. First", t)
    }

    @Test fun everyVoiceFileIsPinned() {
        for (m in VoiceCatalog.models) {
            assertTrue(m.files.isNotEmpty(), m.id)
            for (f in m.files) {
                assertTrue(f.sha256.matches(Regex("[0-9a-f]{64}")), "${m.id}/${f.file}")
                assertTrue(f.bytes > 0, "${m.id}/${f.file}")
                assertTrue(f.url.startsWith("https://"), "${m.id}/${f.file}")
            }
        }
        // Whatever is downloaded together stays under the tester's 4 GB limit.
        assertTrue(VoiceCatalog.models.sumOf { it.bytes } < 4_000_000_000L)
    }

    @Test fun routeFallsBackToAndroidAndCoversChinese() {
        val all = VoiceCatalog.models.map { it.id }.toSet()
        val st = VoiceCatalog.voices.first { it.engine == "supertonic" }.id
        val ko = VoiceCatalog.voices.first { it.engine == "kokoro" }.id
        assertEquals(listOf(st, ko, VoiceCatalog.ANDROID), VoiceCatalog.route(st, "en", all).filter { it == st || it == ko || it == VoiceCatalog.ANDROID }.take(3))
        assertEquals(ko, VoiceCatalog.route(st, "zh", all).first())
        assertEquals(listOf(VoiceCatalog.ANDROID), VoiceCatalog.route(st, "zh", setOf(st)))
        assertEquals(listOf(VoiceCatalog.ANDROID), VoiceCatalog.route(VoiceCatalog.ANDROID, "en", emptySet()))
    }
}
