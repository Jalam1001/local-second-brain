package io.github.jalam1001.lsb.engine

import io.github.jalam1001.lsb.database.IndexStore
import io.github.jalam1001.lsb.extraction.image.ImageExtractor
import io.github.jalam1001.lsb.indexing.Indexer
import io.github.jalam1001.lsb.model.Category
import io.github.jalam1001.lsb.model.Chunk
import io.github.jalam1001.lsb.model.FileRecord
import io.github.jalam1001.lsb.model.IndexStatus
import io.github.jalam1001.lsb.model.SourceType
import io.github.jalam1001.lsb.retrieval.Evidence
import io.github.jalam1001.lsb.retrieval.Hit
import io.github.jalam1001.lsb.retrieval.QueryParser

/**
 * Folder mode (phone test of v0.2.0, "describe each file in the folder"): a request about every
 * file in a folder lists that folder's indexed files and describes each one from what the index
 * already holds (the picture's description or the text read in it, the start of a document's
 * text), instead of searching for the request's words.
 */
object FolderMode {
    /** [allFolders]: the request is about every listed folder ("each file in the folders", "all my folders"). */
    data class Request(val folderName: String?, val categories: Set<Category>, val allFolders: Boolean = false)

    private val every = Regex("\\b(?:each|every|all)\\s+(?:of\\s+(?:the|my)\\s+)?(?:the\\s+)?(files?|pictures?|images?|photos?|screenshots?|documents?|docs?|pdfs?)\\b")
    private val aboutFolder = Regex("\\b(?:list|describe|summari[sz]e|show|what(?:'s|\\s+is)?\\s+in|whats\\s+in|go\\s+through)\\b.*\\b(?:folder|directory)\\b")
    private val named = listOf(
        Regex("\\bin\\s+(?:the\\s+|my\\s+)?([\\p{L}\\p{N}._\\- ]{1,40}?)\\s+(?:folder|directory)\\b"),
        Regex("\\b(?:folder|directory)\\s+(?:called\\s+|named\\s+)?[\"']?([\\p{L}\\p{N}._\\-]{1,40})"),
        Regex("\\bin\\s+[\"']?([\\p{L}\\p{N}._\\-]{2,40})[\"']?\\s*[.?!]*\\s*$"),
    )
    private val pluralFolders = Regex("\\b(?:folders|directories)\\b|\\b(?:all|every|each)\\s+(?:of\\s+)?(?:my\\s+|the\\s+)?(?:folder|directory)\\b")

    /**
     * Words that say how to list or describe, not what to look for (phone test of v0.2.0: "do a one
     * line description of each file in the folders . images too" was taken as a search for "line
     * description" and answered with one file).
     */
    private val howWords = Regex("\\b(?:do|make|write|give|provide|create|one|single|short|brief|quick|line|lines|sentence|sentences|word|words|" +
        "description|descriptions|describe|summary|summaries|summari[sz]e|overview|caption|captions|too|also|as|well|both|plus|including|include|" +
        "format|formats|type|types|kind|kinds|category|categories|everything|every|each|all|everyone)\\b")

    private val notNames = setOf("the", "this", "that", "my", "a", "it", "there", "here", "folder", "directory", "files", "file", "it's", "one")

    /** The folder request in [text], or null when the text asks about a topic. */
    fun parse(text: String): Request? {
        val lower = text.lowercase().trim()
        val noun = every.find(lower)
        if (noun == null && !aboutFolder.containsMatchIn(lower)) return null
        val all = pluralFolders.containsMatchIn(lower)
        val name = if (all) null else named.firstNotNullOfOrNull { r -> r.find(lower)?.groupValues?.get(1)?.trim()?.takeIf { it.isNotEmpty() && it !in notNames } }
        // Only when nothing but the request and the folder is left: "find all pictures of roses" asks about roses.
        val rest = (if (name != null) lower.replace(name, " ") else lower).replace(Regex("\\b(?:what'?s|what|is|are|inside|through|go|summary|everything)\\b"), " ")
            .replace(howWords, " ").replace(Regex("[^\\p{L}\\p{N}'\\s]+"), " ")
        if (!QueryParser.parse(rest).needsTopic) return null
        val cats = when (noun?.groupValues?.get(1)?.trimEnd('s')) {
            "picture", "image", "photo", "screenshot" -> setOf(Category.IMAGE)
            "document", "doc", "pdf" -> setOf(Category.DOCUMENT)
            else -> emptySet()
        }
        return Request(name, cats, all)
    }

    private fun norm(s: String) = s.lowercase().replace(Regex("[_\\-\\s.]+"), "")

    sealed class Resolved {
        data class Folder(val path: String) : Resolved()
        data class Ask(val text: String) : Resolved()
        data class All(val paths: List<String>) : Resolved()
    }

    /** Finds the folder the request means among the listed folders and their subfolders. */
    fun resolve(store: IndexStore, req: Request, files: List<FileRecord>): Resolved {
        val roots = store.roots().map { it.location.trimEnd('/') }
        if (roots.isEmpty()) return Resolved.Ask("No folders are listed yet. Add a folder on the Folders tab and index it first.")
        val listed = roots.joinToString(", ") { it.substringAfterLast('/') }
        val name = req.folderName
        if (req.allFolders) return Resolved.All(roots)
        if (name == null) {
            return if (roots.size == 1) Resolved.Folder(roots[0])
            else Resolved.Ask("Which folder do you mean? You index $listed. Ask for example \"describe each file in ${roots[0].substringAfterLast('/')}\".")
        }
        val dirs = (roots + files.mapNotNull { it.location.substringBeforeLast('/', "").ifEmpty { null } }).distinct()
            .filter { d -> roots.any { r -> d == r || d.startsWith("$r/") } }
        val n = norm(name)
        val exact = dirs.filter { norm(it.substringAfterLast('/')) == n }
        val loose = if (exact.isEmpty()) dirs.filter { norm(it.substringAfterLast('/')).contains(n) || (n.length >= 3 && n.contains(norm(it.substringAfterLast('/')))) } else exact
        val pick = loose.minByOrNull { it.length }
            ?: return Resolved.Ask("I couldn't find a folder called \"$name\" among the folders you index ($listed).")
        return Resolved.Folder(pick)
    }

    /** What the index knows about a file, in a sentence or two. */
    fun describe(file: FileRecord, chunks: List<Chunk>): Pair<String, Chunk?> {
        val desc = chunks.firstOrNull { it.locator == Indexer.DESCRIPTION && it.text.isNotBlank() }
        val read = chunks.firstOrNull { it.locator == ImageExtractor.TEXT_IN_PICTURE && it.text.isNotBlank() }
        val body = chunks.firstOrNull { it.sourceType == SourceType.EXTRACTED && it.text.isNotBlank() && it.locator != ImageExtractor.TEXT_IN_PICTURE }
        fun cut(s: String, n: Int) = s.replace(Regex("\\s+"), " ").trim().let { if (it.length > n) it.take(n).substringBeforeLast(' ') + "..." else it }
        return when {
            file.status == IndexStatus.FAILED -> "Could not be read${file.error?.let { ": $it" } ?: ""}." to null
            file.status != IndexStatus.INDEXED -> "Not indexed yet." to null
            desc != null -> (cut(desc.text, 220) + (read?.let { " Text in it: \"${cut(it.text, 80)}\"" } ?: "")) to desc
            read != null -> "Text in the picture: \"${cut(read.text, 200)}\"" to read
            body != null -> {
                val pages = file.metadata["pages"]?.let { " ($it pages)" } ?: ""
                (file.metadata["title"]?.takeIf { it.isNotBlank() }?.let { "Title \"${cut(it, 80)}\"$pages. " } ?: if (pages.isNotEmpty()) "${pages.trim()}. " else "") +
                    "Starts: \"${cut(body.text, 200)}\"" to body
            }
            file.category == Category.IMAGE -> "A picture with no description yet." to chunks.firstOrNull()
            else -> (chunks.firstOrNull { it.text.isNotBlank() }?.let { cut(it.text, 200) } ?: "No text found in it.") to chunks.firstOrNull()
        }
    }

    data class Listing(val folder: String, val files: List<FileRecord>, val lines: List<String>, val hits: List<Hit>, val undescribed: List<FileRecord>)

    fun list(store: IndexStore, req: Request, folder: String, all: List<FileRecord>): Listing {
        val inside = all.filter { it.location.startsWith("$folder/") && (req.categories.isEmpty() || it.category in req.categories) }
            .sortedBy { it.location.lowercase() }
        val lines = ArrayList<String>(); val hits = ArrayList<Hit>(); val undescribed = ArrayList<FileRecord>()
        for (f in inside) {
            val chunks = store.chunksOf(f.id)
            val (text, chunk) = describe(f, chunks)
            val rel = f.location.removePrefix("$folder/")
            lines += "$rel: $text"
            val ev = chunk ?: Chunk(0, f.id, 0, SourceType.METADATA, "file", text)
            hits += Hit(f, 1f, listOf(Evidence(ev, "folder", 1f)))
            if (f.category == Category.IMAGE && f.status == IndexStatus.INDEXED && chunks.none { it.locator == Indexer.DESCRIPTION }) undescribed += f
        }
        return Listing(folder, inside, lines, hits, undescribed)
    }

    /** Every listed folder: one listing each, in the order they are listed. */
    fun listAll(store: IndexStore, req: Request, folders: List<String>, all: List<FileRecord>) = folders.map { list(store, req, it, all) }

    fun summaryAll(ls: List<Listing>): String {
        val files = ls.flatMap { it.files }
        if (files.isEmpty()) return "Your folders have no indexed files of that kind yet."
        val counts = files.groupingBy { it.category }.eachCount().entries.sortedByDescending { it.value }
            .joinToString(", ") { (c, n) -> "$n ${if (n == 1) c.label else c.label + "s"}" }
        val head = "Your ${ls.size} ${if (ls.size == 1) "folder has" else "folders have"} ${files.size} ${if (files.size == 1) "file" else "files"}: $counts."
        var n = 0
        val body = ls.filter { it.files.isNotEmpty() }.joinToString("\n\n") { l ->
            "${l.folder.substringAfterLast('/')} (${l.folder}):\n" + l.lines.joinToString("\n") { s -> "${++n}. $s" }
        }
        val und = ls.sumOf { it.undescribed.size }
        val tail = if (und > 0) "\n\n$und ${if (und == 1) "picture has" else "pictures have"} no description yet." else ""
        return head + "\n\n" + body + tail
    }

    fun summary(l: Listing): String {
        val name = l.folder.substringAfterLast('/')
        if (l.files.isEmpty()) return "The folder $name (${l.folder}) has no indexed files of that kind yet."
        val counts = l.files.groupingBy { it.category }.eachCount().entries.sortedByDescending { it.value }
            .joinToString(", ") { (c, n) -> "$n ${if (n == 1) c.label else c.label + "s"}" }
        val head = "The folder $name (${l.folder}) has ${l.files.size} ${if (l.files.size == 1) "file" else "files"}: $counts."
        val tail = if (l.undescribed.isNotEmpty()) "\n\n${l.undescribed.size} ${if (l.undescribed.size == 1) "picture has" else "pictures have"} no description yet." else ""
        return head + "\n\n" + l.lines.mapIndexed { i, s -> "${i + 1}. $s" }.joinToString("\n") + tail
    }
}
