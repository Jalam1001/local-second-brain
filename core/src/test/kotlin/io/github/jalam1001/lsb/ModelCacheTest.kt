package io.github.jalam1001.lsb

import io.github.jalam1001.lsb.inference.ModelCache
import java.io.File
import java.nio.file.Files
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue

class ModelCacheTest {
    private val data = "pretend model weights ".repeat(5000).toByteArray()
    private val pin = ModelCache.Pinned("answer/model.gguf", data.size.toLong(), sha(data))
    private fun sha(b: ByteArray) = java.security.MessageDigest.getInstance("SHA-256").digest(b).joinToString("") { "%02x".format(it) }

    private class Dirs { val root: File = Files.createTempDirectory("lsb-cache").toFile(); val internal = File(root, "private"); val shared = File(root, "shared") }

    private fun put(dir: File, bytes: ByteArray = data): File = File(dir, pin.path).also { it.parentFile.mkdirs(); it.writeBytes(bytes) }

    @Test fun downloadsGoToSharedStorageWhenAllowed() {
        val d = Dirs()
        var allowed = false
        val cache = ModelCache(d.internal, { d.shared.takeIf { allowed } }, ModelCache.MemoryRecord())
        assertEquals(File(d.internal, pin.path), cache.target(pin))
        allowed = true
        assertEquals(File(d.shared, pin.path), cache.target(pin))
    }

    @Test fun keptFileIsFoundAfterReinstallAndCheckedOnce() {
        val d = Dirs()
        val before = ModelCache.MemoryRecord()
        val cache = ModelCache(d.internal, { d.shared }, before)
        val f = put(d.shared); cache.markChecked(f, pin)
        assertEquals(f, cache.locate(pin))
        // Reinstall: app-private storage and the record of checks are gone, the shared file stays.
        val after = ModelCache(d.internal, { d.shared }, ModelCache.MemoryRecord())
        assertNull(after.locate(pin), "an unchecked shared file is not used")
        assertEquals(f, after.unchecked(pin))
        assertTrue(after.check(f, pin))
        assertEquals(f, after.locate(pin))
        assertNull(after.unchecked(pin))
    }

    @Test fun damagedOrChangedFileIsNotUsed() {
        val d = Dirs()
        val cache = ModelCache(d.internal, { d.shared }, ModelCache.MemoryRecord())
        val bad = data.copyOf().also { it[100] = 'X'.code.toByte() }
        val f = put(d.shared, bad)
        assertFalse(cache.check(f, pin))
        assertFalse(f.exists(), "a damaged file is deleted")
        // A checked file that another app replaced later counts as unchecked again.
        val g = put(d.shared); cache.markChecked(g, pin)
        g.writeBytes(bad); g.setLastModified(g.lastModified() + 5000)
        assertNull(cache.locate(pin))
        assertEquals(g, cache.unchecked(pin))
    }

    @Test fun privateCopyMovesToSharedStorage() {
        val d = Dirs()
        var allowed = false
        val cache = ModelCache(d.internal, { d.shared.takeIf { allowed } }, ModelCache.MemoryRecord())
        val old = put(d.internal)
        assertEquals(old, cache.locate(pin))
        assertNull(cache.toMove(pin), "nothing moves without All files access")
        allowed = true
        assertEquals(old, cache.toMove(pin))
        assertTrue(cache.move(pin))
        assertFalse(old.exists())
        assertEquals(File(d.shared, pin.path), cache.locate(pin))
        assertNull(cache.toMove(pin))
    }

    @Test fun removeDeletesEveryCopy() {
        val d = Dirs()
        val cache = ModelCache(d.internal, { d.shared }, ModelCache.MemoryRecord())
        put(d.internal); val s = put(d.shared); cache.markChecked(s, pin)
        File(d.shared, pin.path + ".part").writeBytes(byteArrayOf(1, 2))
        assertTrue(cache.remove(pin))
        assertNull(cache.locate(pin)); assertNull(cache.unchecked(pin))
        assertFalse(File(d.shared, pin.path + ".part").exists())
    }
}
