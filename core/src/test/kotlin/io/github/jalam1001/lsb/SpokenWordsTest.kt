package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.database.MemoryIndexStore
import io.github.jalam1001.lsb.database.PendingVector
import io.github.jalam1001.lsb.database.SqlIndexStore
import io.github.jalam1001.lsb.indexing.SpokenWords
import io.github.jalam1001.lsb.indexing.SpokenWordsIndexer
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.DiscoveredFile
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.model.SourceType
import io.github.jalam1001.lsb.model.Spaces
import io.github.jalam1001.lsb.rag.Rag
import io.github.jalam1001.lsb.retrieval.QueryParser
import io.github.jalam1001.lsb.retrieval.RetrievalConfig
import io.github.jalam1001.lsb.retrieval.Retriever
import io.github.jalam1001.lsb.voice.Resample16k
import io.github.jalam1001.lsb.voice.VoiceCatalog
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue

/** v0.5.0: TinyASR English at the mic and Spoken words in search (the tester's drawings of Dec 30). */
class SpokenWordsTest {
    private fun store(): MemoryIndexStore = MemoryIndexStore()

    private fun addRecording(s: io.github.jalam1001.lsb.database.IndexStore, name: String, cat: Category): Long {
        val id = s.upsertPending(DiscoveredFile("/sdcard/Music/$name", name, 1000, 1, "local"), cat, name.substringAfterLast('.'))
        s.storeResult(id, IndexStatus.INDEXED, null, emptyMap(), listOf(Chunk(ordinal = 0, sourceType = SourceType.METADATA, locator = null, text = "file $name")), emptyList())
        return id
    }

    @Test fun locatorsAndPassages() {
        assertEquals("said at 0:03", SpokenWords.locator(3.7))
        assertEquals("said at 12:41", SpokenWords.locator(761.0))
        assertEquals("said at 1:02:07", SpokenWords.locator(3727.0))
        assertEquals(761.0, SpokenWords.seconds("said at 12:41"))
        assertEquals(3727.0, SpokenWords.seconds("said at 1:02:07"))
        assertNull(SpokenWords.seconds("page 3"))
        assertNull(SpokenWords.seconds(null))
        // Pieces become passages of at most 30 s, each starting where its first piece starts.
        val pieces = (0 until 10).map { SpokenWords.Piece("Sentence number $it.", it * 8.0, it * 8.0 + 6) }
        val ps = SpokenWords.passages(pieces)
        assertTrue(ps.size in 3..4, "$ps")
        assertEquals(0.0, ps[0].first)
        assertTrue(ps.all { it.second.length <= SpokenWords.MAX_CHARS })
        assertEquals(pieces.joinToString(" ") { it.text }, ps.joinToString(" ") { it.second })
        // TinyASR's JSON, one array per line.
        val parsed = SpokenWords.parsePieces("""[{"text":"Hello there.","start":0.5,"end":1.2}]""" + "\n" + """[{"text":"Bye.","start":2,"end":2.4}]""")
        assertEquals(listOf("Hello there.", "Bye."), parsed.map { it.text })
        assertEquals(2.0, parsed[1].start)
    }

    @Test fun thePassWritesDownLeavesOutAndGoesOnAfterStop() {
        val s = store()
        val memo = addRecording(s, "rec_0005.wav", Category.AUDIO)
        val spanish = addRecording(s, "nota.m4a", Category.AUDIO)
        val video = addRecording(s, "VID_1.mp4", Category.VIDEO)
        val silent = addRecording(s, "VID_2.mp4", Category.VIDEO)
        addRecording(s, "photo.jpg", Category.IMAGE)
        val words = mapOf(
            memo to SpokenWords.Result.Words(listOf(SpokenWords.Piece("Remember to buy groceries and call the plumber on Tuesday.", 0.4, 4.0)), 6.0),
            spanish to SpokenWords.Result.LeftOut(SpokenWords.OTHER_LANGUAGE + " es", 90.0),
            video to SpokenWords.Result.Words((0 until 4).map { SpokenWords.Piece("The seminar on artificial intelligence part $it.", 700.0 + it * 20, 718.0 + it * 20) }, 800.0),
            silent to SpokenWords.Result.Words(emptyList(), 30.0),
        )
        var seen = 0
        var stopAfter = 2
        lateinit var pass: SpokenWordsIndexer
        pass = SpokenWordsIndexer(s, { HashTextEncoder() }, {
            SpokenWords.Transcriber { f, _, progress ->
                seen++; progress(1.0)
                if (seen == stopAfter) pass.cancel()
                words.getValue(f.id)
            }
        })
        assertEquals(4, pass.todo().size)
        val first = pass.run()
        assertTrue(first.cancelled)
        // The second file finished before Stop was seen, so it is kept; the pass goes on with the rest.
        assertEquals(2, pass.todo().size)
        stopAfter = -1
        val p = pass.run()
        assertTrue(!p.cancelled && p.error == null, "$p")
        assertEquals(0, pass.todo().size)
        val sum = pass.summary()
        assertEquals(1, sum.audioFiles); assertEquals(1, sum.videos); assertEquals(1, sum.otherLanguage); assertEquals(1, sum.noSpeech)
        // Passages carry the minute and a text vector, so search finds them by meaning and by words.
        val memoChunks = s.chunksOf(memo).filter { SpokenWords.isSpoken(it) }
        assertEquals(listOf("said at 0:00"), memoChunks.map { it.locator })
        assertTrue(s.chunkIdsWithVector(Spaces.TEXT).containsAll(memoChunks.map { it.id }))
        assertEquals("said at 11:40", s.chunksOf(video).first { SpokenWords.isSpoken(it) }.locator)
        assertTrue(s.chunksOf(spanish).any { it.locator == "spoken words: other language es" })
        // A file indexed again (it changed) loses its passages and is written down again.
        s.storeResult(memo, IndexStatus.INDEXED, null, emptyMap(), listOf(Chunk(ordinal = 0, sourceType = SourceType.METADATA, locator = null, text = "file rec_0005.wav")), emptyList())
        assertEquals(listOf(memo), pass.todo().map { it.id })
        // Remove deletes every passage and mark, and leaves the rest of the index.
        pass.clear()
        assertTrue(s.chunksOf(video).none { SpokenWords.isOurs(it) })
        assertEquals("file VID_1.mp4", s.chunksOf(video).single().text)
        assertEquals(4, pass.todo().size)
    }

    @Test fun searchFindsSpokenWordsAndLeavesThemOutWhileOff() {
        val s = store()
        val memo = addRecording(s, "rec_0005.wav", Category.AUDIO)
        val te = HashTextEncoder()
        val text = "Remember to buy groceries and call the plumber on Tuesday."
        s.appendChunks(memo, listOf(Chunk(ordinal = 1, sourceType = SourceType.EXTRACTED, locator = SpokenWords.locator(3.0), text = text)),
            listOf(PendingVector(1, Spaces.TEXT, te.encode(listOf(text))[0])))
        var on = true
        val cfg = RetrievalConfig(textLow = 0.2f, textHigh = 0.6f, visualLow = 0.7f, visualHigh = 0.9f, visualLowPlain = 0.8f, visualHighPlain = 0.95f)
        val r = Retriever(s, { te }, { null }, cfg, usable = { if (on) { _ -> true } else { c -> !SpokenWords.isSpoken(c) } })
        val q = QueryParser.parse("when is the plumber coming")
        val hits = r.search(q)
        assertEquals("rec_0005.wav", hits.firstOrNull()?.file?.name)
        assertEquals("said at 0:03", hits.first().evidence.first().chunk.locator)
        on = false
        assertTrue(r.search(q).none { h -> h.evidence.any { SpokenWords.isSpoken(it.chunk) } })
        // The answer model reads where in the recording it was said.
        on = true
        val prompt = Rag.prompt(q, r.search(q), { it.length / 4 }).user
        assertTrue("said in the recording at 0:03" in prompt, prompt)
    }

    @Test fun sqlStoreDeletesSpokenChunksOnly() {
        val s = SqlIndexStore(JdbcSqlDb(kotlin.io.path.createTempFile("spoken", ".db").toFile()))
        val id = addRecording(s, "a.wav", Category.AUDIO)
        s.appendChunks(id, listOf(
            Chunk(ordinal = 1, sourceType = SourceType.EXTRACTED, locator = "said at 0:01", text = "hello plumber"),
            Chunk(ordinal = 2, sourceType = SourceType.METADATA, locator = "spoken words: no speech", text = ""),
            Chunk(ordinal = 3, sourceType = SourceType.EXTRACTED, locator = "said_at_x", text = "kept: underscore is not a wildcard")), emptyList())
        assertEquals(2, s.deleteChunksWithLocator(listOf(SpokenWords.PREFIX, SpokenWords.LEFT_OUT)))
        assertEquals(listOf(null, "said_at_x"), s.chunksOf(id).map { it.locator })
        assertTrue(s.keywordSearch(listOf("plumber"), 10).isEmpty())
    }

    @Test fun resamplingTo16kKeepsTheSound() {
        for (rate in listOf(44100, 48000, 22050, 8000, 16000)) {
            val secs = 2.0
            val tone = FloatArray((rate * secs).toInt()) { sin(2 * PI * 440 * it / rate).toFloat() * 0.5f }
            // Fed in uneven blocks, as a decoder gives them.
            val rs = Resample16k(rate)
            val out = ArrayList<Float>()
            var i = 0; var k = 0
            while (i < tone.size) { val n = minOf(tone.size - i, 1000 + (k++ % 7) * 333); rs.push(tone.copyOfRange(i, i + n)).forEach { out += it }; i += n }
            rs.finish().forEach { out += it }
            // The same as all at once.
            val whole = Resample16k.all(tone, rate)
            assertEquals(whole.size, out.size, "$rate")
            assertTrue(whole.indices.all { abs(whole[it] - out[it]) < 1e-4f }, "$rate: blocks differ from all at once")
            assertTrue(abs(out.size - 32000) <= 4, "$rate: ${out.size}")
            // The tone comes out at the same pitch: count rising zero crossings (440 a second).
            val crossings = (1 until out.size).count { out[it - 1] < 0 && out[it] >= 0 }
            assertTrue(abs(crossings - 880) <= 3, "$rate: $crossings")
            assertTrue(out.drop(200).dropLast(200).maxOrNull()!! in 0.45f..0.53f, "$rate: ${out.maxOrNull()}")
        }
        // Above 8 kHz is cut: a 10 kHz tone at 44.1 kHz comes out almost silent instead of folding back into speech as 6 kHz.
        val high = FloatArray(44100) { sin(2 * PI * 10000 * it / 44100).toFloat() * 0.5f }
        val o = Resample16k.all(high, 44100).drop(200).dropLast(200)
        assertTrue(o.maxOf { abs(it) } < 0.05f, "${o.maxOf { abs(it) }}")
    }

    @Test fun theMicUsesTinyAsrForEnglishAndWhisperForTheRest() {
        val both = setOf(VoiceCatalog.WHISPER, VoiceCatalog.TINYASR)
        assertEquals(VoiceCatalog.TINYASR, VoiceCatalog.listenRoute(VoiceCatalog.TINYASR, "en", null, both))
        assertEquals(VoiceCatalog.TINYASR, VoiceCatalog.listenRoute(VoiceCatalog.TINYASR, "", "en", both))
        assertEquals(VoiceCatalog.TINYASR, VoiceCatalog.listenRoute(VoiceCatalog.TINYASR, "", null, both))
        assertEquals(VoiceCatalog.WHISPER, VoiceCatalog.listenRoute(VoiceCatalog.TINYASR, "es", null, both))
        assertEquals(VoiceCatalog.WHISPER, VoiceCatalog.listenRoute(VoiceCatalog.TINYASR, "", "hi", both))
        // Without Whisper on the phone, TinyASR still writes (English is all it hears).
        assertEquals(VoiceCatalog.TINYASR, VoiceCatalog.listenRoute(VoiceCatalog.TINYASR, "es", null, setOf(VoiceCatalog.TINYASR)))
        // Whisper picked: Whisper, as before v0.5.0.
        assertEquals(VoiceCatalog.WHISPER, VoiceCatalog.listenRoute(VoiceCatalog.WHISPER, "en", null, both))
        assertEquals(VoiceCatalog.TINYASR, VoiceCatalog.listenRoute(VoiceCatalog.WHISPER, "en", null, setOf(VoiceCatalog.TINYASR)))
        assertNull(VoiceCatalog.listenRoute(VoiceCatalog.WHISPER, "en", null, emptySet()))
        // TinyASR's three files come from its GitHub commit, packed, with their unpacked sizes.
        val t = VoiceCatalog.tinyasr
        assertEquals(listOf(VoiceCatalog.WHISPER, VoiceCatalog.TINYASR), VoiceCatalog.listeners.map { it.id })
        assertEquals(39_215_808L, t.bytes)
        assertTrue(t.files.all { it.packed && it.url.startsWith("https://raw.githubusercontent.com/dkaraush/tinyasr/c2e03f26442ab2e4b9e14c3919a85eede2f86d84/models/") && (it.unpackedBytes ?: 0) > it.bytes })
        assertEquals(listOf("en-ru-uk.tzf", "silero_vad.onnx", "tinylid.bin"), t.files.map { it.unpackedName })
    }
}
