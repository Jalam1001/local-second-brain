package io.github.jalam1001.lsb.voice

/** Text as it should be read aloud: the answer's light formatting and citation marks taken out. */
object VoiceText {
    fun forSpeech(text: String): String = text.lines().joinToString("\n") { line ->
        line.replace(Regex("^\\s{0,3}#{1,6}\\s+"), "")          // headings
            .replace(Regex("^\\s*[-*•]\\s+"), "")                 // bullets
            .replace(Regex("```[a-zA-Z]*"), "")                   // code fences
            .replace(Regex("\\*\\*|__|`"), "")                     // bold, code
            .replace(Regex("(?<![\\w*])\\*(?!\\s)|(?<!\\s)\\*(?![\\w*])"), "") // italics
            .replace(Regex("\\[(\\d+(,\\s*\\d+)*)]"), "")          // citations like [1] or [1, 2]
            .replace(Regex("https?://\\S+"), "a link")
            .replace(Regex("[ \\t]{2,}"), " ")
            .replace(Regex("\\s+([.,;:!?])"), "$1")
            .trimEnd()
    }.replace(Regex("\\n{2,}"), "\n").trim()
}
