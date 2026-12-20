package io.github.jalam1001.lsb.hf

/**
 * A model file's quantization (how many bits each weight is stored in), read from the file name,
 * with a plain-words explanation for people who have not met the term.
 */
data class Quant(val name: String, val bits: Double, val plain: String) {
    companion object {
        private val pattern = Regex(
            "(?i)(?<![A-Za-z0-9])(UD-)?(IQ[1-4]_(?:XXS|XS|S|M|NL)|Q[2-8]_K(?:_(?:XL|S|M|L))?|Q[4-8]_[01]|Q8_K_XL|TQ[12]_0|MXFP4|BF16|F16|F32)(?![A-Za-z0-9])"
        )

        fun of(fileName: String): Quant? {
            val m = pattern.findAll(fileName.substringAfterLast('/')).lastOrNull() ?: return null
            val dynamic = m.groupValues[1].isNotEmpty()
            val q = m.groupValues[2].uppercase()
            val bits = when {
                q == "F32" -> 32.0
                q == "F16" || q == "BF16" -> 16.0
                q.startsWith("Q8") -> 8.5
                q.startsWith("Q6") -> 6.6
                q.startsWith("Q5") -> 5.5
                q.startsWith("Q4") || q.startsWith("IQ4") || q == "MXFP4" -> 4.6
                q.startsWith("Q3") || q.startsWith("IQ3") -> 3.6
                q.startsWith("Q2") || q.startsWith("IQ2") -> 2.8
                q.startsWith("IQ1") || q.startsWith("TQ") -> 1.8
                else -> 0.0
            }
            val size = when {
                q.endsWith("_XS") || q.endsWith("_XXS") || q.endsWith("_S") -> " The S or XS ending means a slightly smaller, slightly less accurate mix."
                q.endsWith("_M") -> " The M ending means the medium mix most people use."
                q.endsWith("_L") || q.endsWith("_XL") -> " The L or XL ending means a slightly larger, slightly more accurate mix."
                else -> ""
            }
            val what = when {
                bits >= 32 -> "32 bits per weight: the full original, far too large and slow for a phone."
                bits >= 16 -> "16 bits per weight: the original model, about four times the size of a 4-bit file and too slow for a phone."
                bits >= 8 -> "About 8 bits per weight: almost exactly the original, about twice the size of a 4-bit file and slower."
                bits >= 6 -> "About 6.5 bits per weight: very close to the original, larger and slower than 4-bit."
                bits >= 5 -> "About 5.5 bits per weight: a little more accurate than 4-bit, a little larger and slower."
                bits >= 4 -> "About 4.5 bits per weight: the usual choice on phones, close to the original at about a quarter of its size."
                bits >= 3 -> "About 3.5 bits per weight: smaller and faster, but noticeably less accurate than 4-bit."
                bits >= 2 -> "About 2.5 bits per weight: very small, and clearly less accurate; only when nothing larger fits."
                else -> "Under 2 bits per weight: experimental, and often much less accurate."
            }
            val extra = buildString {
                if (dynamic) append(" UD means Unsloth Dynamic: it keeps the most important layers at more bits, for better accuracy at the same size.")
                if (q == "Q4_0") append(" Q4_0 is a simple 4-bit form that phone processors run quickly.")
                if (q.startsWith("IQ")) append(" IQ forms squeeze more accuracy into the size but can run a little slower on phones.")
            }
            return Quant((if (dynamic) "UD-" else "") + q, bits, "$q: $what$size$extra")
        }
    }
}
