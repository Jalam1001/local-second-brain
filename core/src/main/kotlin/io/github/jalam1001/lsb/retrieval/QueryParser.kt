package io.github.jalam1001.lsb.retrieval

import io.github.jalam1001.lsb.model.Category

/** A natural-language request broken into what to look for and where. */
data class ParsedQuery(
    val original: String,
    /** The topic with command words, filler and category nouns removed ("electronic circuit boards"). */
    val subject: String,
    /** A phrase for the visual model that keeps the kind of picture ("screenshots containing programming code"). */
    val visualPhrase: String,
    /** Categories the request names; empty means all. */
    val categories: Set<Category>,
    /** "Show me the original location of this information": refers to the previous results. */
    val refersToPrevious: Boolean,
    /** The request is about how something looks (names a kind of picture or asks for images or video). */
    val visualIntent: Boolean = false,
    /** Only words like "good" or "some" are left: there is nothing to compare with the files' content. */
    val needsTopic: Boolean = false,
    /** Names a kind of picture whose words matter ("screenshots", "posters", "scans"): text read in pictures counts. */
    val textInPictures: Boolean = false,
)

/**
 * Turns ordinary requests into a retrieval plan without a language model:
 * strips command templates, detects category words and keeps the topic.
 */
object QueryParser {
    private val leading = listOf(
        "^(?:please\\s+)?(?:can|could|would)\\s+you\\s+",
        "^(?:please\\s+)?(?:find|show|locate|search\\s+for|search|look\\s+for|look\\s+up|get|list|give|retrieve|fetch|display|pull\\s+up|bring\\s+up|open)(?:\\s+me)?\\b",
        "^what\\s+(?:information|info|files|stuff|data|documents|things|do\\s+i\\s+know)?\\s*(?:do|did|have)?\\s*i\\s+(?:have|got|saved|kept)\\s*",
        "^(?:do|did)\\s+i\\s+have\\s+",
        "^tell\\s+me\\s+(?:about|what\\s+i\\s+have\\s+(?:about|on))\\s*",
        "^where\\s+(?:is|are)\\s+",
    ).map { Regex(it, RegexOption.IGNORE_CASE) }

    private val filler = setOf(
        "all", "every", "everything", "anything", "something", "any", "some", "my", "mine", "the", "a", "an", "i", "have", "that", "which",
        "files", "file", "stuff", "items", "things", "me", "please", "there", "is", "are", "saved", "stored", "kept", "got",
        "about", "on", "regarding", "related", "relating", "to", "discussing", "discuss", "discusses", "concerning", "containing",
        "contain", "contains", "showing", "show", "shows", "mentioning", "mention", "mentions", "with", "of", "featuring", "depicting",
        "including", "include", "includes", "involving", "for", "in", "and", "or", "from", "do", "you", "can", "find",
        // Requests about the files themselves rather than a topic (phone test of v0.2.0: "describe each file in the folder").
        "describe", "each", "list", "give", "tell", "explain", "summarize", "summarise", "folder", "folders", "it", "them", "this", "these",
    )

    /** Words that judge or count rather than describe; they carry no topic to search for. */
    private val vague = setOf("good", "nice", "best", "great", "cool", "interesting", "random", "favorite", "favourite", "favorites",
        "favourites", "few", "several", "recent", "latest", "new", "old", "any", "some", "one", "ones", "stuff")

    private val categoryWords: Map<String, Category> = buildMap {
        listOf("photo", "photos", "photograph", "photographs", "picture", "pictures", "pic", "pics", "image", "images", "screenshot",
            "screenshots", "poster", "posters", "drawing", "drawings", "illustration", "illustrations").forEach { put(it, Category.IMAGE) }
        listOf("video", "videos", "movie", "movies", "clip", "clips", "footage", "film", "films").forEach { put(it, Category.VIDEO) }
        listOf("audio", "song", "songs", "music", "recording", "recordings", "podcast", "podcasts", "track", "tracks", "lecture-audio").forEach { put(it, Category.AUDIO) }
        listOf("apk", "apks", "app", "apps").forEach { put(it, Category.APK) }
        listOf("document", "documents", "doc", "docs", "pdf", "pdfs", "paper", "papers", "note", "notes", "article", "articles",
            "report", "reports", "spreadsheet", "spreadsheets", "text", "texts").forEach { put(it, Category.DOCUMENT) }
    }

    /** Category nouns that describe a kind of picture and are kept in the visual phrase. */
    private val visualNouns = setOf("photo", "photos", "photograph", "photographs", "picture", "pictures", "image", "images",
        "screenshot", "screenshots", "poster", "posters", "drawing", "drawings", "illustration", "illustrations", "video", "videos",
        "footage", "clip", "clips", "movie", "movies", "film", "films")

    /** Kinds of picture that are mostly text, so a request for them is answered by the text read from them too. */
    private val textPictureWords = setOf("screenshot", "screenshots", "poster", "posters", "scan", "scans", "scanned", "slide", "slides",
        "receipt", "receipts", "sign", "signs", "meme", "memes")

    private val previousRef = Regex("\\b(original\\s+location|where\\s+(?:is|are|was|were|did)|location\\s+of|file\\s+path|which\\s+folder|stored)\\b.*\\b(this|that|these|those|it|them|the\\s+results?)\\b|^where\\s+(?:is|are)\\s+(?:it|this|that|they|these|those)\\b", RegexOption.IGNORE_CASE)

    private val trailingWhere = Regex(",?\\s+(?:and\\s+)?(?:where|which\\s+folders?)\\s+(?:is|are|was|were|do\\s+i\\s+keep|did\\s+i\\s+(?:put|save))?\\s*(?:it|they|them|these|those|this|that|the\\s+files?)?(?:\\s+(?:stored|kept|located|saved|placed))?\\s*$", RegexOption.IGNORE_CASE)

    fun parse(query: String): ParsedQuery {
        val original = query.trim()
        var rest = original.trimEnd('?', '.', '!', ' ').replace(Regex("\\s+"), " ")
        // "What do I have about X, and where is it?" asks about X and its location, not about earlier results.
        val withWhere = trailingWhere.replace(rest, "").trim()
        val refersToPrevious = if (withWhere != rest && withWhere.split(' ').size >= 2) { rest = withWhere; false } else previousRef.containsMatchIn(rest)
        var changed = true
        while (changed) {
            changed = false
            for (r in leading) {
                val n = r.replace(rest, "").trim()
                if (n != rest && n.isNotEmpty()) { rest = n; changed = true }
            }
        }
        val words = rest.split(' ').filter { it.isNotBlank() }
        val lower = words.map { it.lowercase().trim(',', ';', ':', '"', '\'', '(', ')') }
        val categories = LinkedHashSet<Category>()
        lower.forEachIndexed { i, w ->
            categoryWords[w]?.let { cat ->
                // "app"/"apps" only count as APK when not part of "app store" style phrases; "android applications" also counts.
                categories += cat
            }
            if ((w == "application" || w == "applications") && lower.getOrNull(i - 1) == "android") categories += Category.APK
        }
        val subjectWords = lower.filterIndexed { i, w ->
            w.isNotEmpty() && w !in filler && w !in categoryWords &&
                !(w == "android" && lower.getOrNull(i + 1)?.startsWith("application") == true) &&
                !((w == "application" || w == "applications") && lower.getOrNull(i - 1) == "android")
        }
        val needsTopic = !refersToPrevious && subjectWords.all { it in vague }
        val subject = subjectWords.joinToString(" ").ifBlank { lower.filter { it !in filler }.joinToString(" ") }.ifBlank { rest }
        val firstVisual = lower.indexOfFirst { it in visualNouns }
        val afterNoun = if (firstVisual >= 0) lower.drop(firstVisual + 1).filter { it !in filler && it !in setOf("my", "all", "every", "the") } else emptyList()
        val visualPhrase = when {
            firstVisual < 0 -> "a photo of $subject"
            // "a bar chart image": the picture word comes last, so describe it as "image of bar chart".
            afterNoun.isEmpty() -> "${lower[firstVisual]} of $subject"
            else -> lower.drop(firstVisual).filter { it !in setOf("my", "all", "every", "the") }.joinToString(" ")
        }
        val visualIntent = firstVisual >= 0 || Category.IMAGE in categories || Category.VIDEO in categories
        return ParsedQuery(original, subject, visualPhrase, categories, refersToPrevious, visualIntent, needsTopic,
            textInPictures = lower.any { it in textPictureWords })
    }
}
