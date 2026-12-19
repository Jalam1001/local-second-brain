package io.github.jalam1001.lsb.inference

import java.io.File
import java.security.MessageDigest

/**
 * Where model files live. Files in app-private storage ([internal]) are lost when the
 * app is uninstalled, so when the app may write to shared storage ([shared] returns a
 * folder) new files go there and survive a reinstall.
 *
 * Other apps with storage access can change files in shared storage, so a shared file
 * counts only after its SHA-256 matched the pinned value; the match is remembered in
 * [record] (app-private) together with the file's size and time, and checked again
 * after a reinstall or when the file changes. Files in app-private storage were checked
 * when they were installed and count as they are.
 */
class ModelCache(private val internal: File, private val shared: () -> File?, private val record: Record) {
    interface Record { fun get(key: String): String?; fun put(key: String, value: String?) }

    class MemoryRecord : Record {
        private val m = HashMap<String, String>()
        override fun get(key: String) = m[key]
        override fun put(key: String, value: String?) { if (value == null) m.remove(key) else m[key] = value }
    }

    data class Pinned(val path: String, val bytes: Long, val sha256: String)

    fun sharedDir(): File? = shared()

    /** The folder new files are written to. */
    fun targetDir(): File = shared() ?: internal

    fun target(p: Pinned) = File(targetDir(), p.path)

    private fun sized(f: File, p: Pinned) = f.isFile && f.length() == p.bytes
    private fun stamp(f: File, p: Pinned) = "${f.length()}:${f.lastModified()}:${p.sha256}"

    fun isChecked(f: File, p: Pinned) = record.get(f.absolutePath) == stamp(f, p)
    fun markChecked(f: File, p: Pinned) = record.put(f.absolutePath, stamp(f, p))

    /** The usable copy of [p]: a checked shared file, else an app-private one; null when there is none yet. */
    fun locate(p: Pinned): File? {
        shared()?.let { d -> val f = File(d, p.path); if (sized(f, p) && isChecked(f, p)) return f }
        return File(internal, p.path).takeIf { sized(it, p) }
    }

    /** A shared file of the right size that has not been checked yet, e.g. after a reinstall. */
    fun unchecked(p: Pinned): File? {
        val d = shared() ?: return null
        return File(d, p.path).takeIf { sized(it, p) && !isChecked(it, p) }
    }

    /** An app-private copy that should move to shared storage. */
    fun toMove(p: Pinned): File? {
        val d = shared() ?: return null
        if (locate(p)?.let { it.parentFile?.canonicalPath?.startsWith(d.canonicalPath) } == true) return null
        return File(internal, p.path).takeIf { sized(it, p) }
    }

    /** Checks a found file; a damaged one is deleted. Returns whether it matched. */
    fun check(f: File, p: Pinned, progress: (Long) -> Unit = {}, cancelled: () -> Boolean = { false }): Boolean {
        val ok = sha256(f, progress, cancelled) == p.sha256
        if (ok) markChecked(f, p) else { record.put(f.absolutePath, null); f.delete() }
        return ok
    }

    /** Copies the app-private copy to shared storage, checks it there and then deletes the app-private one. */
    fun move(p: Pinned, progress: (Long) -> Unit = {}, cancelled: () -> Boolean = { false }): Boolean {
        val src = toMove(p) ?: return false
        val dest = File(shared() ?: return false, p.path)
        dest.parentFile?.mkdirs()
        val tmp = File(dest.path + ".part")
        src.inputStream().use { ins ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(1 shl 20); var n: Int; var done = 0L
                while (ins.read(buf).also { n = it } >= 0) {
                    if (cancelled()) throw InterruptedException("cancelled")
                    out.write(buf, 0, n); done += n; progress(done)
                }
            }
        }
        if (sha256(tmp, {}, cancelled) != p.sha256) { tmp.delete(); return false }
        dest.delete()
        if (!tmp.renameTo(dest)) { tmp.delete(); return false }
        markChecked(dest, p)
        src.delete()
        return true
    }

    /** Deletes every copy of [p], finished or partial. Returns whether a finished one was deleted. */
    fun remove(p: Pinned): Boolean {
        var removed = false
        for (d in listOfNotNull(shared(), internal)) {
            File(d, p.path + ".part").delete()
            val f = File(d, p.path)
            record.put(f.absolutePath, null)
            if (f.delete()) removed = true
        }
        return removed
    }

    companion object {
        fun sha256(file: File, progress: (Long) -> Unit = {}, cancelled: () -> Boolean = { false }): String {
            val md = MessageDigest.getInstance("SHA-256")
            file.inputStream().use { s ->
                val buf = ByteArray(1 shl 20); var n: Int; var done = 0L
                while (s.read(buf).also { n = it } >= 0) {
                    if (cancelled()) throw InterruptedException("cancelled")
                    md.update(buf, 0, n); done += n; progress(done)
                }
            }
            return md.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
