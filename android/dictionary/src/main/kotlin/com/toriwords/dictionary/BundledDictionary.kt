package com.toriwords.dictionary

import androidx.sqlite.SQLITE_DATA_INTEGER
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.SQLiteStatement
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.driver.bundled.SQLITE_OPEN_READONLY
import androidx.sqlite.driver.bundled.SQLITE_OPEN_URI
import com.toriwords.core.Capture
import com.toriwords.core.TextKey
import java.io.File

/**
 * Read-only access to `dictionary.sqlite` (capture-and-enrichment.md §Dictionary): autocomplete, lookup, forms, reverse
 * RU → EN, related words, `meta`. All text orders are SQL `BINARY` on UTF-8; row IDs are runtime-only, never stored.
 * One connection, serialised; calls block, so run them off the main thread.
 */
class BundledDictionary private constructor(private val conn: SQLiteConnection) : AutoCloseable {
    /** `meta.dictionary_version`, e.g. `2026.11.2` (`…-sample` for the sample). */
    val version: String = meta()["dictionary_version"] ?: run {
        conn.close()
        error("dictionary has no dictionary_version")
    }

    override fun close() = synchronized(this) { conn.close() }

    fun meta(): Map<String, String> = query("SELECT key, value FROM meta").associate { it.str("key")!! to it.str("value")!! }

    // Autocomplete

    /**
     * Prefix range on `headword.key` (`key` = match key of the input), phrases included, in dictionary order
     * (`freq_rank` NULL last, `key`, `id`). `excluding` skips keys already listed from the user's vocabulary.
     */
    fun autocomplete(key: String, excluding: Set<String> = emptySet(), limit: Int = 8): List<Completion> {
        if (key.isEmpty() || limit <= 0) return emptyList()
        val skip = if (excluding.isEmpty()) "" else "AND h.key NOT IN ${ph(excluding.size)}"
        return query(
            """
            SELECT $SUMMARY FROM headword h WHERE h.key >= ? AND h.key < ? || x'FFFF' $skip
            ORDER BY h.freq_rank IS NULL, h.freq_rank, h.key, h.id LIMIT ?
            """,
            listOf(key, key) + excluding.sorted() + limit,
        ).map(::completion)
    }

    // Lookup

    /** Exact `headword.key = key` hits (several parts of speech possible) with senses and RU variants. */
    fun headwords(key: String): List<Headword> = synchronized(this) {
        query(
            "SELECT id, text, key, pos, freq_rank, ipa, is_phrase FROM headword WHERE key = ? ORDER BY freq_rank IS NULL, freq_rank, key, id",
            listOf(key),
        ).map { r ->
            val id = r.long("id")!!
            val senses = query("SELECT id, ordinal, gloss_en, tags FROM sense WHERE headword_id = ? ORDER BY ordinal", listOf(id))
            val ordinalOf = senses.associate { it.long("id")!! to it.long("ordinal")!!.toInt() }
            Headword(
                id, r.str("text")!!, r.str("key")!!, r.str("pos")!!, r.long("freq_rank")?.toInt(), r.str("ipa"), r.long("is_phrase") == 1L,
                senses.map { Sense(it.long("ordinal")!!.toInt(), it.str("gloss_en")!!, it.str("tags")) },
                query("SELECT text, sense_id, rank FROM translation_ru WHERE headword_id = ? ORDER BY rank", listOf(id)).map {
                    Translation(it.str("text")!!, it.long("sense_id")?.let(ordinalOf::get), it.long("rank")!!.toInt())
                },
            )
        }
    }

    /** Base forms whose inflection or alternative has this key (`form.form_key`), in dictionary order. */
    fun baseForms(key: String): List<BaseForm> = query(
        """
        SELECT $SUMMARY, f.form_tags FROM form f JOIN headword h ON h.id = f.headword_id
        WHERE f.form_key = ? ORDER BY h.freq_rank IS NULL, h.freq_rank, h.key, h.id
        """,
        listOf(key),
    ).map { BaseForm(completion(it), it.str("form_tags")) }

    /** Exact hit; else the base-form offer (never for phrases); and dictionary phrases contained in a multi-word text. */
    fun resolve(text: String): Resolution {
        val key = TextKey.matchKey(text)
        if (key.isEmpty()) return Resolution(key, emptyList(), emptyList(), emptyList())
        val headwords = headwords(key)
        val isPhrase = ' ' in key
        val bases = if (headwords.isEmpty() && !isPhrase) baseForms(key) else emptyList()
        return Resolution(key, headwords, bases, if (isPhrase) containedPhrases(text) else emptyList())
    }

    /**
     * Dictionary phrases (2–6 words) found in the text, also through base forms of its words; the text's own key is
     * excluded. Ordered by first position in the text, then longer first.
     */
    fun containedPhrases(text: String, limit: Int = 8): List<Completion> = synchronized(this) {
        val tokens = TextKey.matchKey(text).split(' ').map(TextKey::matchKey).filter { it.isNotEmpty() }.take(MAX_TOKENS)
        if (tokens.size < 2) return emptyList()
        val whole = tokens.joinToString(" ")
        val unique = tokens.distinct()
        val options = HashMap<String, MutableList<String>>()
        for (r in query(
            """
            SELECT DISTINCT f.form_key, h.key FROM form f JOIN headword h ON h.id = f.headword_id
            WHERE f.form_key IN ${ph(unique.size)} AND h.is_phrase = 0 ORDER BY f.form_key, h.key
            """,
            unique,
        )) {
            options.getOrPut(r.str("form_key")!!) { ArrayList() }.add(r.str("key")!!)
        }
        val candidates = LinkedHashSet<String>()
        for (start in tokens.indices) {
            for (length in minOf(MAX_PHRASE_WORDS, tokens.size - start) downTo 2) {
                for (k in variants(tokens.subList(start, start + length), options)) if (k != whole) candidates.add(k)
            }
        }
        if (candidates.isEmpty()) return emptyList()
        val byKey = LinkedHashMap<String, Completion>()
        for (r in query(
            """
            SELECT $SUMMARY FROM headword h WHERE h.is_phrase = 1 AND h.key IN ${ph(candidates.size)}
            ORDER BY h.freq_rank IS NULL, h.freq_rank, h.key, h.id
            """,
            candidates.toList(),
        )) {
            byKey.putIfAbsent(r.str("key")!!, completion(r))
        }
        candidates.mapNotNull(byKey::get).take(limit)
    }

    // Reverse RU → EN

    /**
     * For input with Cyrillic, no Latin letters and at least 2 letters: prefix match of the search-folded input on
     * `ru_fts`; one row per headword, ordered by its best matching `translation_ru.rank`, then `freq_rank` (NULL last),
     * `key`, `id`.
     */
    fun reverse(input: String, limit: Int = 8): List<ReverseHit> {
        if (!isRussianInput(input) || input.codePoints().filter { Character.isLetter(it) }.count() < REVERSE_MIN_LETTERS.toLong()) return emptyList()
        val match = "\"" + TextKey.searchFold(input).replace("\"", "\"\"") + "\"*"
        return query(
            """
            SELECT h.id, h.text, h.key, h.pos, h.freq_rank, h.is_phrase, t.text AS primary_ru, MIN(t.rank) AS best
            FROM ru_fts JOIN translation_ru t ON t.id = ru_fts.rowid JOIN headword h ON h.id = t.headword_id
            WHERE ru_fts MATCH ? GROUP BY h.id
            ORDER BY best, h.freq_rank IS NULL, h.freq_rank, h.key, h.id LIMIT ?
            """,
            listOf(match, limit),
        ).map { ReverseHit(completion(it), it.str("primary_ru")!!) }
    }

    // Related words

    /**
     * Up to `limit` words related to any of `headwordIds`: kind (`synonym`, `related`, `derived`, `phrase`), then
     * `freq_rank` NULL last, then `related_headword_id`; a word related to several of them appears once, at its best
     * place. Empty when the build pruned `related`.
     */
    fun related(headwordIds: List<Long>, limit: Int = RELATED_LIMIT): List<RelatedWord> {
        if (headwordIds.isEmpty()) return emptyList()
        return query(
            """
            SELECT $SUMMARY, r.kind FROM related r JOIN headword h ON h.id = r.related_headword_id
            WHERE r.headword_id IN (${headwordIds.joinToString { "?" }})
            ORDER BY CASE r.kind WHEN 'synonym' THEN 0 WHEN 'related' THEN 1 WHEN 'derived' THEN 2 ELSE 3 END,
              h.freq_rank IS NULL, h.freq_rank, r.related_headword_id
            """,
            headwordIds,
        ).map { RelatedWord(completion(it), it.str("kind")!!) }.distinctBy { it.headword.id }.take(limit)
    }

    /**
     * Related words of all the word's headwords (every part of speech: relations hang on one of them, often not the
     * first), or else of its base form's headwords (single words only).
     */
    fun related(word: String, limit: Int = RELATED_LIMIT): List<RelatedWord> {
        val key = TextKey.matchKey(word)
        if (key.isEmpty()) return emptyList()
        val ids = headwords(key).ifEmpty {
            if (' ' in key) emptyList() else baseForms(key).firstOrNull()?.headword?.key?.let(::headwords).orEmpty()
        }.map { it.id }
        return related(ids, limit)
    }

    /** The RU variants for the text's exact headwords (capture-and-enrichment.md "Suggestions per sense"). */
    fun variants(text: String): List<Variant> = Variant.of(headwords(TextKey.matchKey(text)))

    /**
     * What a one-tap add of a listed headword saves: its rank-1 variant with that sense's gloss. Null when it has no
     * Russian variant.
     */
    fun primaryVariant(row: Completion): Variant? {
        val hws = headwords(row.key)
        return (hws.firstOrNull { it.partOfSpeech == row.partOfSpeech } ?: hws.firstOrNull())?.let(Variant::primary)
    }

    // SQL

    private class R(private val v: Map<String, Any?>) {
        fun str(c: String) = v[c] as String?
        fun long(c: String) = v[c] as Long?
    }

    private fun query(sql: String, args: List<Any> = emptyList()): List<R> = synchronized(this) {
        conn.prepare(sql).use { st ->
            args.forEachIndexed { i, a -> bind(st, i + 1, a) }
            val names = st.getColumnNames()
            val out = ArrayList<R>()
            while (st.step()) {
                out.add(R(names.indices.associate { i -> names[i] to if (st.isNull(i)) null else value(st, i) }))
            }
            out
        }
    }

    private fun value(st: SQLiteStatement, i: Int): Any = if (st.getColumnType(i) == SQLITE_DATA_INTEGER) st.getLong(i) else st.getText(i)

    private fun bind(st: SQLiteStatement, i: Int, a: Any) = when (a) {
        is String -> st.bindText(i, a)
        is Long -> st.bindLong(i, a)
        is Int -> st.bindLong(i, a.toLong())
        else -> throw IllegalArgumentException("cannot bind ${a::class}")
    }

    private fun completion(r: R) = Completion(
        r.long("id")!!,
        r.str("text")!!,
        r.str("key")!!,
        r.str("pos")!!,
        r.long("freq_rank")?.toInt(),
        r.long("is_phrase") == 1L,
        r.str("primary_ru"),
    )

    companion object {
        const val MAX_TOKENS = 64
        const val MAX_PHRASE_WORDS = 6
        const val MAX_VARIANTS = 16
        const val REVERSE_MIN_LETTERS = 2

        /** Related words shown for one word (product.md §5.13). */
        const val RELATED_LIMIT = 5

        /** Opens the file read-only and immutable (`file:…?immutable=1`), with a page cache of ≤ 2 MB. */
        fun open(file: File): BundledDictionary {
            val conn = BundledSQLiteDriver().open("file:${file.absolutePath}?immutable=1", SQLITE_OPEN_READONLY or SQLITE_OPEN_URI)
            try {
                conn.prepare("PRAGMA cache_size = -2000").use { it.step() }
            } catch (e: Exception) {
                conn.close()
                throw e
            }
            return BundledDictionary(conn)
        }

        /** Has a Cyrillic letter (U+0400–U+04FF) and no Latin letter. */
        fun isRussianInput(text: String): Boolean {
            var cyrillic = false
            for (c in text.codePoints().toArray()) {
                if (Capture.isLatinLetter(c)) return false
                if (c in 0x400..0x4FF && Character.isLetter(c)) cyrillic = true
            }
            return cyrillic
        }

        private const val SUMMARY = """h.id, h.text, h.key, h.pos, h.freq_rank, h.is_phrase,
            (SELECT t.text FROM translation_ru t WHERE t.headword_id = h.id ORDER BY t.rank LIMIT 1) AS primary_ru"""

        private fun ph(n: Int) = "(" + List(maxOf(n, 1)) { "?" }.joinToString(",") + ")"

        /** The words as typed, then with words replaced by their base forms (at most 16). */
        internal fun variants(words: List<String>, options: Map<String, List<String>>): List<String> {
            var out = listOf(emptyList<String>())
            for (w in words) {
                val choices = listOf(w) + options[w].orEmpty().filter { it != w }
                out = out.flatMap { prefix -> choices.map { prefix + it } }.take(MAX_VARIANTS)
            }
            return out.map { it.joinToString(" ") }
        }
    }
}

/** One headword row as listed (autocomplete, base forms, phrases, reverse, related). */
data class Completion(
    val id: Long,
    val text: String,
    val key: String,
    val partOfSpeech: String,
    val freqRank: Int?,
    val isPhrase: Boolean,
    /** The rank-1 RU variant; null when the headword has none. */
    val primaryTranslation: String?,
)

data class Headword(
    val id: Long,
    val text: String,
    val key: String,
    val partOfSpeech: String,
    val freqRank: Int?,
    val ipa: String?,
    val isPhrase: Boolean,
    /** By `ordinal`. */
    val senses: List<Sense>,
    /** All RU variants by `rank`; `senseOrdinal` null = not tied to a sense. */
    val translations: List<Translation>,
)

data class Sense(val ordinal: Int, val glossEn: String, val tags: String?)

data class Translation(val text: String, val senseOrdinal: Int?, val rank: Int)

data class BaseForm(val headword: Completion, val formTags: String?)

/** `matchedTranslation`: the best-ranked RU variant that matched the query. */
data class ReverseHit(val headword: Completion, val matchedTranslation: String)

/** `kind`: `synonym`, `related`, `derived` or `phrase`. */
data class RelatedWord(val headword: Completion, val kind: String)

data class Resolution(
    val key: String,
    /** Exact hits; empty = not in the dictionary. */
    val headwords: List<Headword>,
    /** Only when there is no exact hit and the input is a single word. */
    val baseForms: List<BaseForm>,
    /** Dictionary phrases inside a multi-word input. */
    val containedPhrases: List<Completion>,
)
