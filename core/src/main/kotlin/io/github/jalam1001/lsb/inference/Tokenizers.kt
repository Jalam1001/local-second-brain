package io.github.jalam1001.lsb.inference

import java.text.Normalizer

/** BERT uncased WordPiece tokenizer (used by all-MiniLM-L6-v2). */
class WordPieceTokenizer(vocabLines: List<String>, private val maxLen: Int = 256) {
    private val vocab: Map<String, Int> = HashMap<String, Int>(vocabLines.size * 2).apply {
        vocabLines.forEachIndexed { i, t -> if (t.isNotEmpty()) put(t, i) }
    }
    private val cls = vocab.getValue("[CLS]")
    private val sep = vocab.getValue("[SEP]")
    private val unk = vocab.getValue("[UNK]")
    val padId = vocab["[PAD]"] ?: 0

    fun encode(text: String): IntArray {
        val ids = ArrayList<Int>()
        ids += cls
        loop@ for (word in basicTokenize(text)) {
            for (piece in wordPiece(word)) {
                if (ids.size >= maxLen - 1) break@loop
                ids += piece
            }
        }
        ids += sep
        return ids.toIntArray()
    }

    private fun isPunct(c: Char): Boolean {
        val cp = c.code
        if (cp in 33..47 || cp in 58..64 || cp in 91..96 || cp in 123..126) return true
        val t = Character.getType(c)
        return t == Character.CONNECTOR_PUNCTUATION.toInt() || t == Character.DASH_PUNCTUATION.toInt() ||
            t == Character.START_PUNCTUATION.toInt() || t == Character.END_PUNCTUATION.toInt() ||
            t == Character.INITIAL_QUOTE_PUNCTUATION.toInt() || t == Character.FINAL_QUOTE_PUNCTUATION.toInt() ||
            t == Character.OTHER_PUNCTUATION.toInt()
    }

    private fun isCjk(cp: Int) = cp in 0x4E00..0x9FFF || cp in 0x3400..0x4DBF || cp in 0x20000..0x2A6DF ||
        cp in 0x2A700..0x2B73F || cp in 0x2B740..0x2B81F || cp in 0x2B820..0x2CEAF || cp in 0xF900..0xFAFF || cp in 0x2F800..0x2FA1F

    fun basicTokenize(text: String): List<String> {
        val sb = StringBuilder()
        for (ch in text) {
            val cp = ch.code
            if (cp == 0 || cp == 0xFFFD || (Character.isISOControl(ch) && ch != '\t' && ch != '\n' && ch != '\r')) continue
            if (ch.isWhitespace()) sb.append(' ')
            else if (isCjk(cp)) sb.append(' ').append(ch).append(' ')
            else sb.append(ch)
        }
        val lowered = Normalizer.normalize(sb.toString().lowercase(), Normalizer.Form.NFD)
            .filter { Character.getType(it) != Character.NON_SPACING_MARK.toInt() }
        val out = ArrayList<String>()
        for (tok in lowered.split(' ')) {
            if (tok.isEmpty()) continue
            val cur = StringBuilder()
            for (c in tok) {
                if (isPunct(c)) {
                    if (cur.isNotEmpty()) { out += cur.toString(); cur.clear() }
                    out += c.toString()
                } else cur.append(c)
            }
            if (cur.isNotEmpty()) out += cur.toString()
        }
        return out
    }

    private fun wordPiece(word: String): List<Int> {
        if (word.length > 100) return listOf(unk)
        val out = ArrayList<Int>()
        var start = 0
        while (start < word.length) {
            var end = word.length
            var found = -1
            while (start < end) {
                val sub = (if (start > 0) "##" else "") + word.substring(start, end)
                val id = vocab[sub]
                if (id != null) { found = id; break }
                end--
            }
            if (found < 0) return listOf(unk)
            out += found
            start = end
        }
        return out
    }
}

/** CLIP byte-level BPE tokenizer (openai/clip-vit-base-patch32). */
class ClipTokenizer(vocabJson: String, merges: List<String>, private val maxLen: Int = 77) {
    private val encoder: Map<String, Int> = parseVocab(vocabJson)
    private val bpeRanks: Map<Pair<String, String>, Int> = HashMap<Pair<String, String>, Int>().apply {
        var rank = 0
        for (line in merges) {
            if (line.startsWith("#version") || line.isBlank()) continue
            val parts = line.split(' ')
            if (parts.size == 2) put(parts[0] to parts[1], rank++)
        }
    }
    private val byteEncoder: Map<Int, Char> = bytesToUnicode()
    private val cache = HashMap<String, List<String>>()
    val bos = encoder.getValue("<|startoftext|>")
    val eos = encoder.getValue("<|endoftext|>")
    private val pattern = Regex("<\\|startoftext\\|>|<\\|endoftext\\|>|'s|'t|'re|'ve|'m|'ll|'d|[\\p{L}]+|[\\p{N}]|[^\\s\\p{L}\\p{N}]+", RegexOption.IGNORE_CASE)

    fun encode(text: String): IntArray {
        val cleaned = text.replace(Regex("\\s+"), " ").trim().lowercase()
        val ids = ArrayList<Int>()
        ids += bos
        loop@ for (m in pattern.findAll(cleaned)) {
            val token = m.value.toByteArray(Charsets.UTF_8).joinToString("") { byteEncoder.getValue(it.toInt() and 0xff).toString() }
            for (piece in bpe(token)) {
                if (ids.size >= maxLen - 1) break@loop
                ids += encoder[piece] ?: continue
            }
        }
        ids += eos
        return ids.toIntArray()
    }

    private fun bpe(token: String): List<String> {
        cache[token]?.let { return it }
        var word: MutableList<String> = token.map { it.toString() }.toMutableList()
        if (word.isEmpty()) return emptyList()
        word[word.size - 1] = word.last() + "</w>"
        while (word.size > 1) {
            var best: Pair<String, String>? = null
            var bestRank = Int.MAX_VALUE
            for (i in 0 until word.size - 1) {
                val r = bpeRanks[word[i] to word[i + 1]] ?: continue
                if (r < bestRank) { bestRank = r; best = word[i] to word[i + 1] }
            }
            if (best == null) break
            val merged = ArrayList<String>(word.size)
            var i = 0
            while (i < word.size) {
                if (i < word.size - 1 && word[i] == best.first && word[i + 1] == best.second) {
                    merged += best.first + best.second; i += 2
                } else { merged += word[i]; i++ }
            }
            word = merged
        }
        cache[token] = word
        return word
    }

    companion object {
        fun bytesToUnicode(): Map<Int, Char> {
            val bs = ArrayList<Int>()
            bs += ('!'.code..'~'.code); bs += (0xA1..0xAC); bs += (0xAE..0xFF)
            val cs = ArrayList(bs)
            var n = 0
            for (b in 0..255) if (b !in bs) { bs += b; cs += 256 + n; n++ }
            return bs.indices.associate { bs[it] to cs[it].toChar() }
        }

        /** Minimal parser for a flat {"token": id, ...} JSON object. */
        fun parseVocab(json: String): Map<String, Int> {
            val map = HashMap<String, Int>(60000)
            var i = json.indexOf('{') + 1
            val n = json.length
            while (i < n) {
                while (i < n && json[i] != '"' && json[i] != '}') i++
                if (i >= n || json[i] == '}') break
                i++
                val key = StringBuilder()
                while (i < n && json[i] != '"') {
                    if (json[i] == '\\') {
                        i++
                        when (json[i]) {
                            'u' -> { key.append(json.substring(i + 1, i + 5).toInt(16).toChar()); i += 4 }
                            'n' -> key.append('\n'); 't' -> key.append('\t'); 'r' -> key.append('\r')
                            'b' -> key.append('\b'); 'f' -> key.append('\u000c')
                            else -> key.append(json[i])
                        }
                    } else key.append(json[i])
                    i++
                }
                i++
                while (i < n && json[i] != ':') i++
                i++
                while (i < n && json[i].isWhitespace()) i++
                val start = i
                while (i < n && (json[i].isDigit() || json[i] == '-')) i++
                map[key.toString()] = json.substring(start, i).toInt()
            }
            return map
        }
    }
}
