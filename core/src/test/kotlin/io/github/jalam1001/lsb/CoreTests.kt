package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.classification.Classifier
import io.github.jalam1001.lsb.database.Keywords
import io.github.jalam1001.lsb.database.MemoryIndexStore
import io.github.jalam1001.lsb.discovery.Differ
import io.github.jalam1001.lsb.discovery.KnownState
import io.github.jalam1001.lsb.discovery.LocalFileSource
import io.github.jalam1001.lsb.extraction.Chunker
import io.github.jalam1001.lsb.extraction.Limits
import io.github.jalam1001.lsb.extraction.text.Subtitles
import io.github.jalam1001.lsb.extraction.text.TextExtractor
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.DiscoveredFile
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.model.SourceType
import io.github.jalam1001.lsb.retrieval.QueryParser
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.file.Files
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.test.assertFalse

class ClassifierTest {
    @Test fun byExtension() {
        assertEquals(Category.DOCUMENT, Classifier.classify("a.PDF").category)
        assertEquals("jpg", Classifier.classify("x.jpeg").format)
        assertEquals(Category.IMAGE, Classifier.classify("x.heic").category)
        assertEquals(Category.AUDIO, Classifier.classify("x.flac").category)
        assertEquals(Category.VIDEO, Classifier.classify("x.mkv").category)
        assertEquals(Category.APK, Classifier.classify("x.apk").category)
        assertEquals(Category.OTHER, Classifier.classify("x.xyz").category)
    }
    @Test fun byMagicBytesWhenExtensionMissing() {
        assertEquals("pdf", Classifier.classify("noext", "%PDF-1.7".toByteArray()).format)
        assertEquals("png", Classifier.classify("noext", byteArrayOf(0x89.toByte(), 0x50, 0x4E, 0x47, 0, 0)).format)
        assertEquals(Category.OTHER, Classifier.classify("noext", "hello".toByteArray()).category)
    }
}

class DiscoveryTest {
    @Test fun walkAndDiff() {
        val dir = Files.createTempDirectory("lsb").toFile()
        File(dir, "a.txt").writeText("alpha")
        File(dir, "sub").mkdirs(); File(dir, "sub/b.md").writeText("# beta")
        File(dir, ".hidden.txt").writeText("x")
        File(dir, ".thumbnails").mkdirs(); File(dir, ".thumbnails/t.jpg").writeText("x")
        // A transcript next to its recording belongs to the recording; a lone .srt is an ordinary document.
        File(dir, "sub/talk.mp3").writeText("x"); File(dir, "sub/talk.srt").writeText("x"); File(dir, "sub/lone.srt").writeText("x")
        val src = LocalFileSource(dir)
        val found = ArrayList<DiscoveredFile>()
        src.walk({ false }) { found += it }
        assertEquals(listOf("a.txt", "b.md", "lone.srt", "talk.mp3"), found.map { it.name })
        found.removeAll { it.name == "lone.srt" || it.name == "talk.mp3" }
        val a = found[0]; val b = found[1]
        val known = mapOf(
            a.location to KnownState(a.size, a.modifiedMillis, false),
            b.location to KnownState(b.size + 1, b.modifiedMillis, false),
            "${dir.absolutePath}/gone.txt" to KnownState(1, 1, false),
            "/elsewhere/x.txt" to KnownState(1, 1, false),
        )
        val d = Differ.diff(found, known) { src.owns(it) }
        assertEquals(listOf(a.location), d.unchanged.map { it.location })
        assertEquals(listOf(b.location), d.modified.map { it.location })
        assertEquals(listOf("${dir.absolutePath}/gone.txt"), d.removed)
        assertTrue(d.added.isEmpty())
    }
}

class TextExtractionTest {
    private fun rec(f: File, format: String) = FileRecord(1, f.absolutePath, f.name, "t", Category.DOCUMENT, format, f.length(), f.lastModified(), IndexStatus.PENDING)

    @Test fun html() {
        val f = File.createTempFile("lsbx", ".html"); f.writeText("<html><head><title>Shannon</title><script>evil()</script></head><body><p>Entropy measures information.</p></body></html>")
        val ex = TextExtractor(null).extract(rec(f, "html"), LocalAccess, Limits())
        assertEquals("Shannon", ex.metadata["title"])
        assertTrue(ex.chunks.any { it.sourceType == SourceType.EXTRACTED && "Entropy measures information." in it.text })
        assertFalse(ex.chunks.any { "evil" in it.text })
    }

    @Test fun docx() {
        val bos = ByteArrayOutputStream()
        ZipOutputStream(bos).use { z ->
            z.putNextEntry(ZipEntry("word/document.xml"))
            z.write("""<w:document><w:body><w:p><w:r><w:t>Insulin resistance</w:t></w:r><w:r><w:t xml:space="preserve"> and HbA1c &amp; glucose</w:t></w:r></w:p><w:p><w:r><w:t>Second paragraph</w:t></w:r></w:p></w:body></w:document>""".toByteArray())
            z.closeEntry()
            z.putNextEntry(ZipEntry("docProps/core.xml")); z.write("<cp:coreProperties><dc:title>Diabetes study</dc:title></cp:coreProperties>".toByteArray()); z.closeEntry()
        }
        val f = File.createTempFile("lsbx", ".docx"); f.writeBytes(bos.toByteArray())
        val ex = TextExtractor(null).extract(rec(f, "docx"), LocalAccess, Limits())
        assertEquals("Diabetes study", ex.metadata["title"])
        assertTrue(ex.chunks.any { "Insulin resistance and HbA1c & glucose" in it.text })
    }

    @Test fun csvAndJson() {
        assertTrue("sensor: s1; humidity: 40;" in TextExtractor.csvToText("sensor,humidity\ns1,40\n", ','))
        val j = TextExtractor.jsonToText("""{"books":[{"title":"A Mathematical Theory of Communication","author":"Claude Shannon"}],"n":2}""")
        assertTrue("books title: A Mathematical Theory of Communication" in j, j)
        assertTrue("n: 2" in j, j)
    }

    @Test fun corruptDocxFailsCleanly() {
        val f = File.createTempFile("lsbx", ".docx"); f.writeBytes(ByteArray(100) { it.toByte() })
        val r = runCatching { TextExtractor(null).extract(rec(f, "docx"), LocalAccess, Limits()) }
        assertTrue(r.isFailure)
    }

    @Test fun subtitles() {
        val cues = Subtitles.parse("1\n00:00:01,000 --> 00:00:03,000\nHello <i>world</i>\n\n2\n00:01:02,500 --> 00:01:04,000\nSecond\n")
        assertEquals(2, cues.size)
        assertEquals(62_500, cues[1].startMs)
        assertEquals("Hello world", cues[0].text)
        assertEquals("00:01:02", Subtitles.stamp(cues[1].startMs))
        val lrc = Subtitles.parse("[00:12.00]Line one\n[01:00.50]Line two")
        assertEquals(60_500, lrc[1].startMs)
    }

    @Test fun chunkerOverlapsAndLabels() {
        val words = (1..400).joinToString(" ") { "w$it" }
        val cs = Chunker.chunk(listOf(Chunker.Section("page 2", words)), Limits(chunkWords = 150, chunkOverlapWords = 30))
        assertEquals(4, cs.size)
        assertEquals("page 2, passage 1", cs[0].locator)
        assertTrue(cs[1].text.startsWith("w121 "))
    }
}

class QueryParserTest {
    @Test fun representativeQueries() {
        QueryParser.parse("Find everything I have about neural networks").let {
            assertEquals("neural networks", it.subject); assertTrue(it.categories.isEmpty()); assertTrue(!it.visualIntent)
        }
        assertTrue(QueryParser.parse("Find screenshots containing programming code").visualIntent)
        QueryParser.parse("Show me a bar chart image").let { assertEquals("bar chart", it.subject); assertEquals("image of bar chart", it.visualPhrase) }
        assertTrue(QueryParser.parse("Find videos showing electronic circuit boards").visualIntent)
        assertTrue(!QueryParser.parse("What do I have about quantum chromodynamics?").visualIntent)
        QueryParser.parse("Show me all photographs of electronic equipment").let {
            assertEquals("electronic equipment", it.subject); assertEquals(setOf(Category.IMAGE), it.categories)
            assertEquals("photographs of electronic equipment", it.visualPhrase)
        }
        QueryParser.parse("Find my documents about diabetes research").let {
            assertEquals("diabetes research", it.subject); assertEquals(setOf(Category.DOCUMENT), it.categories)
        }
        QueryParser.parse("Locate videos discussing artificial intelligence").let {
            assertEquals("artificial intelligence", it.subject); assertEquals(setOf(Category.VIDEO), it.categories)
        }
        QueryParser.parse("Find all APK files related to scientific calculators").let {
            assertEquals("scientific calculators", it.subject); assertEquals(setOf(Category.APK), it.categories)
        }
        QueryParser.parse("What information do I have about Carl Jung?").let { assertEquals("carl jung", it.subject) }
        QueryParser.parse("Find documents discussing information theory").let { assertEquals("information theory", it.subject) }
        QueryParser.parse("Find screenshots containing programming code").let {
            assertEquals("programming code", it.subject); assertEquals("screenshots containing programming code", it.visualPhrase)
        }
        assertTrue(QueryParser.parse("Show me the original location of this information").refersToPrevious)
        assertFalse(QueryParser.parse("Find images containing mathematical equations").refersToPrevious)
    }
}

class KeywordTest {
    @Test fun stems() { assertEquals(listOf("neural", "network"), Keywords.queryTerms("neural networks")) }
}

class ModelCatalogTest {
    /** The app's pinned model list must match models/pins.json written by the pinning workflow. */
    @Test fun matchesPins() {
        val pins = java.io.File("../models/pins.json").readText()
        for (f in io.github.jalam1001.lsb.inference.ModelCatalog.files) {
            assertTrue(f.sha256 in pins && f.url in pins && "\"bytes\": ${f.bytes}" in pins, f.path)
        }
    }
}

class NameAndFrameTest {
    @Test
    fun apkNameWordsSpellOutShortForms() {
        val w = io.github.jalam1001.lsb.extraction.apk.ApkExtractor.nameWords("ArityCalc", "org.woheller69.arity")
        assertTrue(w.contains("arity") && w.contains("calc") && w.contains("calculator"), w)
    }

    @Test
    fun gifFramesAreCounted() {
        // 2-frame 1x1 GIF, global colour table of 2 entries.
        val header = "GIF89a".toByteArray() + byteArrayOf(1, 0, 1, 0, 0x80.toByte(), 0, 0) + ByteArray(6)
        val gce = byteArrayOf(0x21, 0xF9.toByte(), 4, 0, 10, 0, 0, 0)
        val frame = byteArrayOf(0x2C, 0, 0, 0, 0, 1, 0, 1, 0, 0, 2, 2, 0x4C, 0x01, 0)
        val gif = header + gce + frame + gce + frame + byteArrayOf(0x3B)
        assertEquals(2, io.github.jalam1001.lsb.extraction.image.ImageExtractor.gifFrames(gif))
        kotlin.test.assertNull(io.github.jalam1001.lsb.extraction.image.ImageExtractor.gifFrames("notagif".toByteArray()))
    }
}

class ApkNameTextTest {
    @Test
    fun screenNamesAreSpelledOut() {
        val i = io.github.jalam1001.lsb.extraction.apk.ApkInfo("Arity", "org.woheller69.arity", "1.0", 1, 21, 34, emptyList(),
            listOf("org.woheller69.arity.Calculator", "org.woheller69.arity.ShowGraph"), emptyList(), emptyList(), emptyList())
        val t = io.github.jalam1001.lsb.extraction.apk.ApkExtractor.nameText(i)
        assertTrue(t.startsWith("Android app Arity") && t.contains("calculator") && t.contains("Screens: Calculator, Show Graph."), t)
    }
}

class TrailingWhereTest {
    @Test
    fun andWhereIsItKeepsTheTopic() {
        val a = io.github.jalam1001.lsb.retrieval.QueryParser.parse("Which calculator apps do I have, and where are they?")
        assertEquals("calculator", a.subject); assertFalse(a.refersToPrevious)
        val b = io.github.jalam1001.lsb.retrieval.QueryParser.parse("What do I have about neural networks, and where is it?")
        assertEquals("neural networks", b.subject); assertFalse(b.refersToPrevious)
        assertTrue(io.github.jalam1001.lsb.retrieval.QueryParser.parse("Where are these stored?").refersToPrevious)
        assertTrue(io.github.jalam1001.lsb.retrieval.QueryParser.parse("Show me the original location of this information").refersToPrevious)
    }
}

class VagueQueryTest {
    @Test
    fun judgingWordsAloneAskForATopic() {
        val p = io.github.jalam1001.lsb.retrieval.QueryParser
        assertTrue(p.parse("find a good image").needsTopic)
        assertTrue(p.parse("show me some photos").needsTopic)
        assertFalse(p.parse("find a good pizza photo").needsTopic)
        assertFalse(p.parse("photos of New York").needsTopic)
        assertFalse(p.parse("Show me the original location of this information").needsTopic)
        val a = io.github.jalam1001.lsb.retrieval.Answer.compose(p.parse("find a good image"), emptyList(), indexEmpty = false, modelsMissing = false)
        assertFalse(a.found); assertTrue(a.text.startsWith("Tell me what"))
    }
}
