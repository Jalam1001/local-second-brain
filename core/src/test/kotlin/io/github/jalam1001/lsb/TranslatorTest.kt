package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.rag.Generation
import io.github.jalam1001.lsb.rag.GenerationStats
import io.github.jalam1001.lsb.rag.LanguageModel
import io.github.jalam1001.lsb.translate.Translator
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

class TranslatorTest {
    @Test fun theElevenLanguages() {
        assertEquals(listOf("en", "es", "zh", "hi", "ar", "fr", "pt", "ru", "ja", "de", "ko"), Translator.languages.map { it.code })
        assertEquals(listOf("ar"), Translator.languages.filter { it.rtl }.map { it.code })
    }

    @Test fun detectsEachLanguage() {
        val samples = mapOf(
            "en" to "The meeting is on Friday at three in the afternoon, and you are invited.",
            "es" to "La reunión es el viernes a las tres de la tarde y estás invitado.",
            "zh" to "会议在星期五下午三点举行，欢迎你参加。",
            "hi" to "बैठक शुक्रवार को दोपहर तीन बजे है और आप आमंत्रित हैं।",
            "ar" to "الاجتماع يوم الجمعة في الساعة الثالثة بعد الظهر وأنت مدعو.",
            "fr" to "La réunion est vendredi à trois heures de l'après-midi et vous êtes invité.",
            "pt" to "A reunião é na sexta-feira às três da tarde e você está convidado.",
            "ru" to "Встреча состоится в пятницу в три часа дня, и вы приглашены.",
            "ja" to "会議は金曜日の午後三時にあります。ぜひご参加ください。",
            "de" to "Das Treffen ist am Freitag um drei Uhr nachmittags und Sie sind eingeladen.",
            "ko" to "회의는 금요일 오후 세 시에 있으며 당신을 초대합니다.",
        )
        for ((code, text) in samples) assertEquals(code, Translator.detect(text)?.code, text)
        assertNull(Translator.detect("42"))
    }

    @Test fun promptsFollowEachModelsPage() {
        val en = Translator.byCode("en")!!; val zh = Translator.byCode("zh")!!; val de = Translator.byCode("de")!!
        assertEquals(Translator.Kind.HY_MT, Translator.kindOf("hf:tencent/Hy-MT2-1.8B-GGUF/Hy-MT2-1.8B-Q4_K_M.gguf"))
        assertEquals(Translator.Kind.TRANSLATE_GEMMA, Translator.kindOf("translategemma-4b-q4_k_m"))
        assertEquals(Translator.Kind.GENERAL, Translator.kindOf("qwen3.5-4b-q4_k_m"))
        val (sys, user) = Translator.prompt(Translator.Kind.HY_MT, en, zh, "Hello")
        assertEquals("", sys)
        assertEquals("将以下文本翻译为中文，注意只需要输出翻译后的结果，不要额外解释：\n\nHello", user)
        assertTrue(Translator.prompt(Translator.Kind.HY_MT, en, de, "Hello").second.startsWith("Translate the following text into German."))
        assertTrue(Translator.prompt(Translator.Kind.TRANSLATE_GEMMA, en, de, "Hello").second.endsWith("into German:\n\n\nHello"))
    }

    @Test fun longTextGoesInPieces() {
        val words: (String) -> Int = { s -> s.split(Regex("\\s+")).count { it.isNotEmpty() } }
        val para = (1..30).joinToString(" ") { "Sentence number $it is here." }
        val pieces = Translator.pieces("$para\n\nShort paragraph.", 40, words)
        assertTrue(pieces.size > 3)
        assertTrue(pieces.all { words(it) <= 40 }, pieces.toString())
        assertEquals("Short paragraph.", pieces.last())
        assertEquals(words(para) + 2, pieces.sumOf { words(it) })
    }

    @Test fun cleansWhatModelsWriteAround() {
        assertEquals("Hola", Translator.clean("<think>\n\n</think>\n\nTranslation: \"Hola\""))
        assertEquals("Bonjour le monde", Translator.clean("Here is the translation: Bonjour le monde"))
    }

    @Test fun translatesWithAModel() {
        val seen = ArrayList<Pair<String, String>>()
        val model = object : LanguageModel {
            override val id = "hy-mt2-1.8b"; override val contextTokens = 4096
            override fun countTokens(text: String) = text.length / 4
            override fun generate(system: String, user: String, maxTokens: Int, onText: ((String) -> Boolean)?): Generation {
                seen += system to user; onText?.invoke("Hola")
                return Generation("Hola", GenerationStats(10, 2, 5, 20), false)
            }
        }
        val r = Translator.translate(model, Translator.kindOf(model.id), "Hello, how are you today?", null, Translator.byCode("es")!!)
        assertEquals("Hola", r.text); assertEquals("en", r.from.code); assertTrue(r.detected)
        assertEquals("", seen.single().first)
        // Same language: nothing to translate.
        val same = Translator.translate(model, Translator.Kind.GENERAL, "Hello there my friend", Translator.byCode("en"), Translator.byCode("en")!!)
        assertEquals("Hello there my friend", same.text); assertEquals(1, seen.size)
    }
}

/** The app writes exactly the prompts that the comparison measured (tools/translate-probe/results/raw). */
class TranslatorPromptParityTest {
    @Test fun samePromptsAsTheComparison() {
        for ((file, kind) in listOf("hy-mt2-1.8b" to Translator.Kind.HY_MT, "translategemma-4b" to Translator.Kind.TRANSLATE_GEMMA, "qwen3.5-4b" to Translator.Kind.GENERAL)) {
            val o = org.json.JSONObject(java.io.File("../tools/translate-probe/results/raw/items-$file.json").readText())
            val items = o.getJSONArray("items")
            for (i in 0 until items.length()) {
                val it = items.getJSONObject(i)
                val (system, user) = Translator.prompt(kind, Translator.byCode(it.getString("src"))!!, Translator.byCode(it.getString("tgt"))!!, it.getString("source"))
                assertEquals(it.getString("prompt"), user, "$file item $i")
                assertEquals(o.getString("system"), system, "$file system")
            }
        }
    }
}
