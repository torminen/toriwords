package com.toriwords.core

/**
 * Capture text rules (capture-and-enrichment.md). Lengths and cuts count code points; highlight offsets and lengths are
 * UTF-16 code units of the stored sentence.
 */
object Capture {
    const val MAX_CHARACTERS = 5000
    const val SENTENCE_WORD_THRESHOLD = 6
    const val MAX_SENTENCE = 500

    enum class Kind { TERM, SENTENCE }

    /** Result of steps 1–3. `isSaveable` is false when the text has no Latin letter: the capture is rejected. */
    data class Cleaned(
        val text: String,
        val kind: Kind,
        val isSaveable: Boolean,
        /** Code-point offsets in `text` where a line break started a new line (sentence boundaries). */
        internal val lineStarts: List<Int> = emptyList(),
    )

    /** A word chip: code-point range `[start, end)` in the cleaned text. */
    data class Chip(val start: Int, val end: Int)

    data class Extraction(val entryText: String, val sentence: String, val highlight: Highlight)

    private val terminals = setOf('.'.code, '!'.code, '?'.code, '…'.code)
    private val closers = setOf('"'.code, '\''.code, 0x201D, 0x2019, 0x00BB, ')'.code, ']'.code)

    /** "Space" for speaker labels: whitespace plus the Zs space separators. */
    private fun isSpeakerSpace(c: Int) = TextKey.isWhitespace(c) || TextKey.isSpaceSeparator(c)

    fun clean(text: String): Cleaned {
        val s = stripAnnotations(stripTags(TextKey.codePoints(text)))
        val out = ArrayList<Int>()
        val starts = ArrayList<Int>()
        for (line in lines(s)) {
            val cleaned = collapse(stripSpeaker(line))
            if (cleaned.isEmpty()) continue
            if (out.isNotEmpty()) {
                starts.add(out.size + 1)
                out.add(' '.code)
            }
            out.addAll(cleaned)
        }
        val result = collapse(out.take(MAX_CHARACTERS))
        val words = if (result.isEmpty()) 0 else result.count { it == ' '.code } + 1
        val kind = if (words > SENTENCE_WORD_THRESHOLD || endsSentence(result)) Kind.SENTENCE else Kind.TERM
        return Cleaned(TextKey.string(result), kind, result.any(::isLatinLetter), starts.filter { it < result.size })
    }

    /** Word chips: space tokens of the cleaned text with edge punctuation (P*) stripped; empty ones dropped. */
    fun chips(cleaned: String): List<Chip> = chips(TextKey.codePoints(cleaned))

    /** The chips' texts, for display. */
    fun chipTexts(cleaned: String): List<String> {
        val s = TextKey.codePoints(cleaned)
        return chips(s).map { TextKey.string(s.subList(it.start, it.end)) }
    }

    private fun chips(s: List<Int>): List<Chip> {
        val out = ArrayList<Chip>()
        var pos = 0
        for (len in tokenLengths(s)) {
            var a = pos
            var b = pos + len
            while (a < b && TextKey.isPunctuation(s[a])) a++
            while (b > a && TextKey.isPunctuation(s[b - 1])) b--
            if (a < b) out.add(Chip(a, b))
            pos += len + 1
        }
        return out
    }

    /** Lengths of the ' '-separated tokens, empty ones included. */
    private fun tokenLengths(s: List<Int>): List<Int> {
        val out = ArrayList<Int>()
        var n = 0
        for (c in s) {
            if (c == ' '.code) {
                out.add(n)
                n = 0
            } else {
                n++
            }
        }
        out.add(n)
        return out
    }

    /** Entry text, its sentence (cut to ≤ 500 code points) and the highlight, for chips `first..last` of the cleaned text. */
    fun extract(cleaned: Cleaned, firstChip: Int, lastChip: Int): Extraction {
        val s = TextKey.codePoints(cleaned.text)
        val cs = chips(s)
        val spanStart = cs[firstChip].start
        val spanEnd = cs[lastChip].end
        val starts = cleaned.lineStarts.toMutableSet()
        for (i in s.indices) if (s[i] == ' '.code && endsSentence(s.subList(0, i))) starts.add(i + 1)
        val sentStart = (starts.filter { it <= spanStart } + 0).max()
        val sentEnd = starts.filter { it >= spanEnd }.minOrNull() ?: s.size
        var sentence = s.subList(sentStart, sentEnd).toMutableList()
        while (sentence.isNotEmpty() && TextKey.isWhitespace(sentence.last())) sentence.removeAt(sentence.size - 1)
        var hl = (spanStart - sentStart) to (spanEnd - sentStart)
        if (sentence.size > MAX_SENTENCE) {
            val (cut, shifted) = cut(sentence, hl)
            sentence = cut.toMutableList()
            hl = shifted
        }
        return Extraction(
            TextKey.string(s.subList(spanStart, spanEnd)),
            TextKey.string(sentence),
            Highlight(utf16(sentence.subList(0, hl.first)), utf16(sentence.subList(hl.first, hl.second))),
        )
    }

    /**
     * Cuts to ≤ 500 code points around the span at word boundaries, marking cut sides with '…': grows one word left,
     * then one right, while the result still fits.
     */
    private fun cut(s: List<Int>, hl: Pair<Int, Int>): Pair<List<Int>, Pair<Int, Int>> {
        val words = ArrayList<Pair<Int, Int>>()
        var pos = 0
        for (len in tokenLengths(s)) {
            words.add(pos to pos + len)
            pos += len + 1
        }
        val first = words.indexOfFirst { it.second > hl.first }
        val last = words.indexOfLast { it.first < hl.second }
        fun render(a: Int, b: Int): Pair<List<Int>, Int> {
            val prefix = if (a == 0) emptyList() else listOf('…'.code)
            val suffix = if (b == words.size - 1) emptyList() else listOf('…'.code)
            return (prefix + s.subList(words[a].first, words[b].second) + suffix) to (prefix.size - words[a].first)
        }
        var a = first
        var b = last
        var grew = true
        while (grew) {
            grew = false
            if (a > 0 && render(a - 1, b).first.size <= MAX_SENTENCE) {
                a--
                grew = true
            }
            if (b < words.size - 1 && render(a, b + 1).first.size <= MAX_SENTENCE) {
                b++
                grew = true
            }
        }
        val (out, shift) = render(a, b)
        return out to ((hl.first + shift) to (hl.second + shift))
    }

    /**
     * Highlight for a typed sentence: the first slice at word boundaries (smallest start, then smallest end) whose match
     * key equals [capturedText]'s (the text the user typed or picked before Save as / Phrases), else the Entry's;
     * null if none.
     */
    fun typedHighlight(sentence: String, entryText: String, capturedText: String? = null): Highlight? =
        capturedText?.let { firstOccurrence(sentence, it) } ?: firstOccurrence(sentence, entryText)

    private fun firstOccurrence(sentence: String, text: String): Highlight? {
        val key = TextKey.matchKey(text)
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

    private fun isLetterOrNumber(c: Int): Boolean = Character.isLetter(c) ||
        when (Character.getType(c).toByte()) {
            Character.DECIMAL_DIGIT_NUMBER, Character.LETTER_NUMBER, Character.OTHER_NUMBER -> true
            else -> false
        }
}

/** A highlighted range of a sentence in UTF-16 code units. */
data class Highlight(val offset: Int, val length: Int)
