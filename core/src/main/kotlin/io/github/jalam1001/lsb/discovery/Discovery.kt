package io.github.jalam1001.lsb.discovery

import io.github.jalam1001.lsb.model.DiscoveredFile
import java.io.File
import java.io.InputStream

/**
 * A place files can be discovered in. Local storage is the only source in
 * v0.1; an SMB share (v0.2) implements the same interface, so the index and
 * retrieval code do not change. Sources are read-only by contract: there is
 * no method that writes.
 */
interface StorageSource {
    val id: String
    val label: String
    /** Walks the source, calling [visit] for every regular file. Must stop when [cancelled] returns true. */
    fun walk(cancelled: () -> Boolean, visit: (DiscoveredFile) -> Unit)
    /** Opens a file read-only. */
    fun open(location: String): InputStream
    /** Whether [location] belongs to this source. */
    fun owns(location: String): Boolean
}

/** Options shared by sources. */
data class WalkOptions(
    val skipHidden: Boolean = true,
    /** Directory names that are never entered (app caches, thumbnails, trash). */
    val skipDirs: Set<String> = setOf(".thumbnails", ".trash", ".Trash", "Android", "LOST.DIR", ".cache", "cache", "LocalSecondBrain"),
    val maxDepth: Int = 32,
    /** Skip transcript/subtitle files of a recording or video; they are indexed as part of that media file. */
    val skipSidecars: Boolean = true,
)

/** A directory tree on a locally mounted file system (internal storage, SD card). */
class LocalFileSource(
    val root: File,
    override val id: String = "local:" + root.absolutePath,
    override val label: String = root.absolutePath,
    private val options: WalkOptions = WalkOptions(),
) : StorageSource {

    override fun walk(cancelled: () -> Boolean, visit: (DiscoveredFile) -> Unit) {
        val canonicalRoot = runCatching { root.canonicalFile }.getOrDefault(root)
        fun recurse(dir: File, depth: Int) {
            if (cancelled() || depth > options.maxDepth) return
            val children = dir.listFiles() ?: return
            children.sortBy { it.name }
            val names = if (options.skipSidecars) children.filter { it.isFile }.map { it.name } else emptyList()
            // A changed transcript must make its recording look changed, so fold the sidecar's time into the media file's.
            val sidecarTime = HashMap<String, Long>()
            if (options.skipSidecars) for (c in children) if (c.isFile && io.github.jalam1001.lsb.classification.Classifier.isSidecar(c.name, names)) {
                val stem = c.name.substringBeforeLast('.')
                sidecarTime[stem] = maxOf(sidecarTime[stem] ?: 0L, c.lastModified())
            }
            for (f in children) {
                if (cancelled()) return
                if (options.skipHidden && f.name.startsWith(".")) continue
                // Do not follow symbolic links out of the authorised tree.
                val canonical = runCatching { f.canonicalFile }.getOrNull() ?: continue
                if (!canonical.path.startsWith(canonicalRoot.path)) continue
                if (f.isDirectory) {
                    if (f.name in options.skipDirs) continue
                    recurse(f, depth + 1)
                } else if (f.isFile) {
                    if (options.skipSidecars && io.github.jalam1001.lsb.classification.Classifier.isSidecar(f.name, names)) continue
                    val modified = maxOf(f.lastModified(), sidecarTime[f.name.substringBeforeLast('.')] ?: 0L)
                    visit(DiscoveredFile(f.absolutePath, f.name, f.length(), modified, id))
                }
            }
        }
        if (root.isDirectory) recurse(root, 0)
    }

    override fun open(location: String): InputStream = File(location).inputStream()

    override fun owns(location: String): Boolean {
        val p = root.absolutePath.trimEnd('/')
        return location == p || location.startsWith("$p/")
    }
}

/** Result of comparing a fresh scan with what the index already holds. */
data class ScanDiff(
    val added: List<DiscoveredFile>,
    val modified: List<DiscoveredFile>,
    val unchanged: List<DiscoveredFile>,
    /** Locations present in the index but no longer on storage. */
    val removed: List<String>,
)

/** Previously indexed state of a location: size and modification time. */
data class KnownState(val size: Long, val modifiedMillis: Long, val needsWork: Boolean)

object Differ {
    /**
     * Incremental scanning (PRD section 6): a file is unchanged when its size
     * and modification time match the index and it was fully processed.
     */
    fun diff(scanned: List<DiscoveredFile>, known: Map<String, KnownState>, scope: (String) -> Boolean = { true }): ScanDiff {
        val added = ArrayList<DiscoveredFile>()
        val modified = ArrayList<DiscoveredFile>()
        val unchanged = ArrayList<DiscoveredFile>()
        val seen = HashSet<String>(scanned.size * 2)
        for (f in scanned) {
            seen += f.location
            val k = known[f.location]
            when {
                k == null -> added += f
                k.size != f.size || k.modifiedMillis != f.modifiedMillis -> modified += f
                k.needsWork -> modified += f
                else -> unchanged += f
            }
        }
        val removed = known.keys.filter { it !in seen && scope(it) }
        return ScanDiff(added, modified, unchanged, removed)
    }
}
