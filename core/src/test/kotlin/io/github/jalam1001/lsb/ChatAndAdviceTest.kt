package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.advice.PhoneAdvisor
import io.github.jalam1001.lsb.chat.Chat
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ChatAndAdviceTest {
    private val GIB = 1L shl 30
    private val words: (String) -> Int = { s -> s.split(Regex("\\s+")).count { it.isNotEmpty() } }

    @Test fun twelveGigabytePhoneGetsQwen4bWithFasterPictureModel() {
        val a = PhoneAdvisor.advise(PhoneAdvisor.Phone(12 * GIB - 600_000_000L, 60_000_000_000L, "SM8250", 8))
        assertEquals("qwen3.5-4b-q4_k_m", a.best?.model?.id)
        assertEquals(PhoneAdvisor.Fit.FITS, a.best?.fit)
        assertTrue(a.faster!!.model.vision && a.faster!!.model.paramsBillions < 4.0, a.faster.toString())
        assertTrue(a.summary.contains("12 GB") && a.summary.contains("Snapdragon 865"), a.summary)
        assertNotNull(a.measured)
    }

    @Test fun eightGigabyteTabletDoesNotGetThe4b() {
        val a = PhoneAdvisor.advise(PhoneAdvisor.Phone(8 * GIB - 500_000_000L, 20_000_000_000L, "MT6789", 8))
        assertTrue(a.best!!.model.bytes < 2_500_000_000L, a.best.toString())
        assertEquals(PhoneAdvisor.Fit.TOO_LARGE, PhoneAdvisor.fit(3_413_361_504L, 8 * GIB - 500_000_000L))
        assertTrue(a.summary.contains("8 GB") && a.summary.contains("Helio G99"), a.summary)
        assertNull(a.measured)
    }

    @Test fun littleStorageLeavesOutLargeFiles() {
        val a = PhoneAdvisor.advise(PhoneAdvisor.Phone(12 * GIB, 1_500_000_000L, null, 8))
        assertTrue(a.best!!.model.bytes + 300_000_000L <= 1_500_000_000L, a.best.toString())
        assertNotNull(a.storageNote)
    }

    @Test fun chatKeepsTheClosestPassagesAndTheFirst() {
        val doc = Chat.Document("manual.pdf", 40, (1..40).map { Chat.Passage(if (it == 23) "The heater filter must be cleaned every 30 days." else "Page $it is about other things like gardens and paint.", "page $it") })
        val p = Chat.prompt("How often should the heater filter be cleaned?", emptyList(), doc, words, contextTokens = 250, answerTokens = 30)
        assertTrue(0 in p.passages && 22 in p.passages, p.passages.toString())
        assertTrue(p.passages.size < 40)
        assertTrue(p.user.contains("(page 23) The heater filter") && p.user.contains("manual.pdf (40 pages)"))
        assertTrue(p.user.trimEnd().endsWith("Question: How often should the heater filter be cleaned?"))
    }

    @Test fun chatKeepsRecentTurnsThatFit() {
        val history = (1..20).map { Chat.Turn("question $it " + "word ".repeat(10), "answer $it") }
        val p = Chat.prompt("and the next one?", history, null, words, contextTokens = 300, answerTokens = 40)
        assertTrue(p.turnsKept in 1 until 20)
        assertTrue(p.user.contains("question 20") && !p.user.contains("question 1 "))
        val none = Chat.prompt("hello", emptyList(), null, words, 4096, 256)
        assertEquals("hello", none.user)
    }
}
