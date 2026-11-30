package com.toriwords.core

/**
 * Capture text rules (capture-and-enrichment.md). Lengths and cuts count code points; highlight offsets and lengths are
 * UTF-16 code units of the stored sentence.
 */
object Capture {
    const val MAX_CHARACTERS = 5000
    const val SENTENCE_WORD_THRESHOLD = 6

    enum class Kind { TERM, SENTENCE }

    /** Result of steps 1–3. `isSaveable` is false when the text has no Latin letter: the capture is rejected. */
    data class Cleaned(val text: String, val kind: Kind, val isSaveable: Boolean)

    private val terminals = setOf('.'.code, '!'.code, '?'.code, '…'.code)
    private val closers = setOf('"'.code, '\''.code, 0x201D, 0x2019, 0x00BB, ')'.code, ']'.code)

    /** "Space" for speaker labels: whitespace plus the Zs space separators. */
    private fun isSpeakerSpace(c: Int) = TextKey.isWhitespace(c) || TextKey.isSpaceSeparator(c)

    fun clean(text: String): Cleaned {
        val s = stripAnnotations(stripTags(TextKey.codePoints(text)))
        val out = ArrayList<Int>()
        for (line in lines(s)) {
            val cleaned = collapse(stripSpeaker(line))
            if (cleaned.isEmpty()) continue
            if (out.isNotEmpty()) out.add(' '.code)
            out.addAll(cleaned)
        }
        val result = collapse(out.take(MAX_CHARACTERS))
        val words = if (result.isEmpty()) 0 else result.count { it == ' '.code } + 1
        val kind = if (words > SENTENCE_WORD_THRESHOLD || endsSentence(result)) Kind.SENTENCE else Kind.TERM
        return Cleaned(TextKey.string(result), kind, result.any(::isLatinLetter))
    }

    /**
     * Highlight for a typed sentence: the first slice at word boundaries (smallest start, then smallest end) whose match
     * key equals the Entry's; null if none.
     */
    fun typedHighlight(sentence: String, entryText: String): Highlight? {
        val key = TextKey.matchKey(entryText)
        if (key.isEmpty()) return null
        val s = TextKey.codePoints(sentence)
        for (a in s.indices) {
            if (!isLetterOrNumber(s[a]) || (a > 0 && isLetterOrNumber(s[a - 1]))) continue
            for (b in a + 1..s.size) {
                if (!isLetterOrNumber(s[b - 1]) || (b < s.size && isLetterOrNumber(s[b]))) continue
                if (TextKey.matchKey(TextKey.string(s.subList(a, b))) == key) {
                    return Highlight(utf16(s.subList(0, a)), utf16(s.subList(a, b)))
                }
            }
        }
        return null
    }

    private fun utf16(s: List<Int>): Int = s.sumOf { Character.charCount(it) }

    private fun collapse(s: List<Int>): List<Int> = TextKey.collapse(s)

    private fun stripTags(s: List<Int>): List<Int> {
        val out = ArrayList<Int>()
        var i = 0
        while (i < s.size) {
            if (s[i] == '<'.code) {
                val j = (i + 1 until s.size).firstOrNull { s[it] == '<'.code || s[it] == '>'.code }
                if (j != null && s[j] == '>'.code) {
                    i = j + 1
                    continue
                }
            }
            out.add(s[i])
            i++
        }
        return out
    }

    /** Removes `[..]` and `(..)` whose content is one or more letters or U+0020; removed spans are not rescanned. */
    private fun stripAnnotations(s: List<Int>): List<Int> {
        val out = ArrayList<Int>()
        var i = 0
        while (i < s.size) {
            val close = when (s[i]) {
                '['.code -> ']'.code
                '('.code -> ')'.code
                else -> null
            }
            if (close != null) {
                var j = i + 1
                while (j < s.size && (s[j] == ' '.code || Character.isLetter(s[j]))) j++
                if (j > i + 1 && j < s.size && s[j] == close) {
                    i = j + 1
                    continue
                }
            }
            out.add(s[i])
            i++
        }
        return out
    }

    /** Lines split at CRLF, CR or LF. */
    private fun lines(s: List<Int>): List<List<Int>> {
        val result = ArrayList<List<Int>>()
        var start = 0
        var i = 0
        while (i < s.size) {
            if (s[i] == '\r'.code || s[i] == '\n'.code) {
                result.add(s.subList(start, i))
                i += if (s[i] == '\r'.code && i + 1 < s.size && s[i + 1] == '\n'.code) 2 else 1
                start = i
            } else {
                i++
            }
        }
        result.add(s.subList(start, s.size))
        return result
    }

    /**
     * Leading speaker label: up to 3 words (runs without space or ':') separated by spaces/tabs, then ':' followed by a
     * space or the line end; trailing spaces/tabs go too.
     */
    private fun stripSpeaker(line: List<Int>): List<Int> {
        fun isBlank(c: Int) = c == ' '.code || c == '\t'.code
        var i = 0
        while (i < line.size && isBlank(line[i])) i++
        for (word in 1..3) {
            val start = i
            while (i < line.size && line[i] != ':'.code && !isSpeakerSpace(line[i])) i++
            if (i == start || i == line.size) return line
            if (line[i] == ':'.code) {
                if (!(i + 1 == line.size || isSpeakerSpace(line[i + 1]))) return line
                i++
                while (i < line.size && isBlank(line[i])) i++
                return line.subList(i, line.size)
            }
            if (!isBlank(line[i]) || word == 3) return line
            while (i < line.size && isBlank(line[i])) i++
        }
        return line
    }

    /** True if `s` ends with a terminal followed by optional closers. */
    private fun endsSentence(s: List<Int>): Boolean {
        var i = s.size
        while (i > 0 && s[i - 1] in closers) i--
        return i > 0 && s[i - 1] in terminals
    }

    fun isLatinLetter(c: Int): Boolean = when (c) {
        in 0x41..0x5A, in 0x61..0x7A, in 0x1E00..0x1EFF -> true
        0xD7, 0xF7 -> false
        in 0xC0..0x24F -> true
        else -> false
    }

    private fun isLetterOrNumber(c: Int): Boolean = Character.isLetter(c) || when (Character.getType(c).toByte()) {
        Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
        else -> false
    }
}

/** A highlighted range of a sentence in UTF-16 code units. */
data class Highlight(val offset: Int, val length: Int)
