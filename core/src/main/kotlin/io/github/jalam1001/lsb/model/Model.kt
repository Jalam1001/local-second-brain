package io.github.jalam1001.lsb.model

/** The five information categories of PRD section 5, plus OTHER for anything else. */
enum class Category(val label: String) {
    DOCUMENT("document"),
    IMAGE("image"),
    AUDIO("audio"),
    VIDEO("video"),
    APK("apk"),
    OTHER("other");

    companion object {
        fun parse(s: String?): Category? =
            if (s == null) null else entries.firstOrNull { it.label.equals(s.trim(), true) || it.name.equals(s.trim(), true) }
    }
}

/** Where a piece of indexed text came from (PRD section 7 and 9). */
enum class SourceType(val label: String) {
    /** Text read directly out of the file's content (document text, subtitles, transcripts). */
    EXTRACTED("extracted_content"),
    /** Facts read from the file's metadata (tags, EXIF, package manifest, size, dates). */
    METADATA("file_metadata"),
    /** Text written by the system about the file, e.g. a description assembled from metadata or produced by a model. */
    GENERATED("generated_description"),
    /** No text: a semantic embedding of the file's visual content. */
    VISUAL("visual_embedding");

    companion object {
        fun parse(s: String) = entries.first { it.label == s || it.name == s }
    }
}

/** Indexing state of a discovered file (PRD section 7: awaiting processing / could not be processed). */
enum class IndexStatus(val label: String) {
    PENDING("pending"),
    INDEXED("indexed"),
    FAILED("failed"),
    UNSUPPORTED("unsupported");

    companion object {
        fun parse(s: String) = entries.first { it.label == s || it.name == s }
    }
}

/** A file found by a storage source during a scan. */
data class DiscoveredFile(
    /** Stable location: an absolute path for local storage, or a URI (smb://, content://) for other sources. */
    val location: String,
    val name: String,
    val size: Long,
    val modifiedMillis: Long,
    val sourceId: String,
)

/** A file as stored in the index. */
data class FileRecord(
    val id: Long,
    val location: String,
    val name: String,
    val sourceId: String,
    val category: Category,
    val format: String,
    val size: Long,
    val modifiedMillis: Long,
    val status: IndexStatus,
    val error: String? = null,
    val indexedAtMillis: Long? = null,
    /** Flat key/value metadata (title, duration, package name, ...). */
    val metadata: Map<String, String> = emptyMap(),
)

/**
 * One searchable unit belonging to a file: a passage of text, a metadata
 * summary, a subtitle cue, or a visual embedding of an image or video frame.
 */
data class Chunk(
    val id: Long = 0,
    val fileId: Long = 0,
    val ordinal: Int,
    val sourceType: SourceType,
    /** Human-readable position inside the file: "page 3", "00:01:12", "frame at 00:00:05", "chars 0-1200". */
    val locator: String?,
    /** Text of the chunk; empty for pure visual chunks. */
    val text: String,
)

/** Names of the vector spaces the index keeps. */
object Spaces {
    /** Sentence embedding of text chunks (all-MiniLM-L6-v2, 384 dims). */
    const val TEXT = "text"
    /** CLIP image embedding of images and video frames (ViT-B/32, 512 dims). */
    const val VISUAL = "visual"
    /**
     * WeMM-Embedding-Omni 0.9B picture embedding (1024 dims), the optional picture-search model of v0.4.0.
     * It is kept beside the CLIP one, on the same picture passage, so either can be used and switching back costs nothing.
     */
    const val VISUAL_WEMM = "visual_wemm"
}

/** A vector belonging to a chunk. */
class Embedding(val chunkId: Long, val space: String, val vector: FloatArray)
