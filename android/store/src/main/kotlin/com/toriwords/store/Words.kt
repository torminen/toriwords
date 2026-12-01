package com.toriwords.store

import com.toriwords.core.CardDirection
import com.toriwords.core.DailyQueue
import com.toriwords.core.DayModel
import com.toriwords.core.QueueCard
import com.toriwords.core.QueueEntry
import com.toriwords.core.Rating
import com.toriwords.core.ReviewLogInput
import com.toriwords.core.TextKey
import com.toriwords.core.ToriId
import com.toriwords.core.WidgetSnapshot

/** Translation state shown in the UI, first match wins. */
sealed interface TranslationState {
    data class Has(val text: String) : TranslationState
    data object NotFound : TranslationState
    data object Pending : TranslationState
    data object None : TranslationState

    val needsTranslation: Boolean get() = this !is Has
}

/** Entry-level stage marker (Words list, filters; domain.md#entry). */
enum class WordStage { NEEDS_TRANSLATION, NEW, LEARNING, KNOWN_WELL, KNOWN, PAUSED }

data class WordRow(
    val id: ToriId,
    val text: String,
    val translation: TranslationState,
    val stage: WordStage,
    val isPhrase: Boolean,
    val needsCheck: Boolean,
    val createdAt: Long,
    val nextDueDay: Int?,
)

data class WordsQuery(
    val filter: Filter = Filter.All,
    /** Any-of; IDs of live Tags. */
    val tags: Set<ToriId> = emptySet(),
    val search: String = "",
    val sort: Sort = Sort.NEWEST,
) {
    sealed interface Filter {
        data object All : Filter
        data object NeedsTranslation : Filter
        data object CheckTranslation : Filter
        data object Phrases : Filter
        data class Stage(val stage: WordStage) : Filter
    }

    enum class Sort { NEWEST, ALPHABETICAL, NEXT_DUE }
}

/** First live translation in display order, for `translation` in [wordColumns]. */
internal const val FIRST_TRANSLATION = """(SELECT s.translation FROM sense s WHERE s.canonical_entry_id = e.id AND $LIVE_SENSE
    AND s.translation <> '' ORDER BY $SENSE_ORDER LIMIT 1)"""
internal const val CARD_STAGES = "(SELECT group_concat(c.stage) FROM card c WHERE c.canonical_entry_id = e.id AND c.id = c.canonical_card_id)"

/** One row per Entry with the columns [wordRow] reads. */
private const val WORD_COLUMNS = """SELECT e.id, e.text, e.text_fold, e.deleted, e.merged_into, e.status, e.excluded_reason, e.enrichment_status,
    e.needs_check, e.created_at, e.match_key, $FIRST_TRANSLATION AS translation, $CARD_STAGES AS stages,
    (SELECT MIN(c.due_day) FROM card c WHERE c.canonical_entry_id = e.id AND c.id = c.canonical_card_id) AS next_due
    FROM entry e"""

// Queue

/** Live canonical Entries with their live canonical Cards (only while translated) and the rated logs of those Cards. */
suspend fun StoreReader.queueInput(): Pair<List<QueueEntry>, List<ReviewLogInput>> {
    val rows = sql.rows(
        """SELECT e.id AS entry, e.created_at, e.status, c.id AS card, c.direction FROM entry e
        LEFT JOIN card c ON c.canonical_entry_id = e.id AND c.id = c.canonical_card_id
          AND EXISTS (SELECT 1 FROM sense s WHERE s.canonical_entry_id = e.id AND $LIVE_SENSE AND s.translation <> '')
        WHERE $LIVE_ENTRY ORDER BY e.id""",
    )
    val entries = ArrayList<QueueEntry>()
    for (r in rows) {
        val id = r.id("entry")!!
        if (entries.lastOrNull()?.id != id) entries.add(QueueEntry(id, r.long("created_at") ?: 0, r.str("status") == "active", emptyList()))
        val card = r.id("card") ?: continue
        val d = CardDirection.fromWire(r.str("direction") ?: "") ?: continue
        entries[entries.lastIndex] = entries.last().let { it.copy(cards = it.cards + QueueCard(card, d)) }
    }
    val logs = sql.rows(
        """SELECT l.id, l.canonical_card_id, l.reviewed_at, l.utc_offset_min, l.rating FROM review_log l
        JOIN card c ON c.id = l.canonical_card_id JOIN entry e ON e.id = c.canonical_entry_id
        WHERE $LIVE_ENTRY AND l.deleted = 0 AND l.rating IS NOT NULL AND l.reviewed_at IS NOT NULL""",
    ).map { r ->
        ReviewLogInput(r.id("id")!!, r.id("canonical_card_id")!!, r.long("reviewed_at")!!, r.int("utc_offset_min") ?: 0, r.int("rating")?.let(Rating::of))
    }
    return entries to logs
}

suspend fun StoreReader.newWordsPerDay(): Int = sql.long("SELECT new_words_per_day FROM settings WHERE id = ?", ToriId.settings)?.toInt() ?: 10

/** Today's queue: Home counts and the session list. `extraNewBatches`: "Learn more new words" taps this session. */
suspend fun StoreReader.dailyQueue(now: Long, utcOffsetMin: Int, extraNewBatches: Int = 0): DailyQueue {
    val (entries, logs) = queueInput()
    return DailyQueue.build(
        entries,
        logs,
        DayModel.dayNumber(now, utcOffsetMin),
        newWordsPerDay(),
        extraNewBatches,
        Replay.parameters(sql).first,
    )
}

/** The live canonical Entry a canonical Card belongs to; null when the Card or its Entry is gone (Review). */
suspend fun StoreReader.cardEntry(card: ToriId): ToriId? = sql.id("SELECT e.id FROM card c JOIN entry e ON e.id = c.canonical_entry_id WHERE c.id = ? AND $LIVE_ENTRY", card)

// Words list and search

suspend fun StoreReader.words(q: WordsQuery): List<WordRow> {
    val conditions = mutableListOf(LIVE_ENTRY)
    val args = ArrayList<Any?>()
    when (q.filter) {
        WordsQuery.Filter.NeedsTranslation -> conditions.add("translation IS NULL")
        WordsQuery.Filter.CheckTranslation -> conditions.add("e.needs_check = 1")
        WordsQuery.Filter.Phrases -> conditions.add("instr(e.match_key, ' ') > 0")
        WordsQuery.Filter.All, is WordsQuery.Filter.Stage -> {}
    }
    if (q.tags.isNotEmpty()) {
        conditions.add(
            """EXISTS (SELECT 1 FROM entry_tag et JOIN tag t ON t.id = et.canonical_tag_id
            WHERE et.canonical_entry_id = e.id AND et.present = 1 AND t.deleted = 0 AND t.merged_into IS NULL AND t.id IN ${Sql.ph(q.tags.size)})""",
        )
        args.add(q.tags)
    }
    val fold = TextKey.searchFold(q.search)
    if (fold.isNotEmpty()) {
        conditions.add(
            """(e.text_fold LIKE ? ESCAPE '\'
            OR EXISTS (SELECT 1 FROM sense s WHERE s.canonical_entry_id = e.id AND $LIVE_SENSE
              AND (s.translation_fold LIKE ? ESCAPE '\' OR s.definition_fold LIKE ? ESCAPE '\'))
            OR EXISTS (SELECT 1 FROM context c WHERE c.canonical_entry_id = e.id AND c.deleted = 0 AND c.merged_into IS NULL
              AND c.sentence_fold LIKE ? ESCAPE '\'))""",
        )
        repeat(4) { args.add(likePattern(fold)) }
    }
    val order = when (q.sort) {
        WordsQuery.Sort.NEWEST -> "e.created_at DESC, e.id"
        WordsQuery.Sort.ALPHABETICAL -> "e.match_key, e.id"
        // Only New Cards (no due day yet) after scheduled ones; no Cards / excluded last, by Newest.
        WordsQuery.Sort.NEXT_DUE -> "(e.status <> 'active' OR stages IS NULL), next_due IS NULL, next_due, e.created_at DESC, e.id"
    }
    val rows = sql.rows("SELECT * FROM ($WORD_COLUMNS) e WHERE ${conditions.joinToString(" AND ")} ORDER BY $order", *args.toTypedArray())
        .map(::wordRow)
    val f = q.filter
    return if (f is WordsQuery.Filter.Stage) rows.filter { it.stage == f.stage } else rows
}

/** Add autocomplete: live Entries whose match key starts with the typed key, by key then ID. */
suspend fun StoreReader.vocabularyMatches(prefix: String, limit: Int = 3): List<WordRow> {
    val key = TextKey.matchKey(prefix)
    if (key.isEmpty()) return emptyList()
    return sql.rows(
        "SELECT * FROM ($WORD_COLUMNS) e WHERE $LIVE_ENTRY AND substr(e.match_key, 1, length(?)) = ? ORDER BY e.match_key, e.id LIMIT ?",
        key,
        key,
        limit,
    ).map(::wordRow)
}

/** The live Entry with exactly this match key ("Already in your vocabulary"). */
suspend fun StoreReader.entryId(matching: String): ToriId? = sql.id("SELECT id FROM entry e WHERE $LIVE_ENTRY AND e.match_key = ? ORDER BY e.id LIMIT 1", TextKey.matchKey(matching))

private fun likePattern(fold: String) = "%" + fold.replace("\\", "\\\\").replace("%", "\\%").replace("_", "\\_") + "%"

internal fun translationState(row: Row): TranslationState = row.str("translation")?.let(TranslationState::Has) ?: when (row.str("enrichment_status")) {
    "unavailable" -> TranslationState.NotFound
    "pending" -> TranslationState.Pending
    else -> TranslationState.None
}

internal fun wordStage(row: Row, translation: TranslationState): WordStage {
    if (row.str("status") == "excluded") return if (row.str("excluded_reason") == "paused") WordStage.PAUSED else WordStage.KNOWN
    if (translation.needsTranslation) return WordStage.NEEDS_TRANSLATION
    val stages = row.str("stages")?.split(',').orEmpty()
    if (stages.all { it == "new" }) return WordStage.NEW
    return if (stages.all { it == "known_well" }) WordStage.KNOWN_WELL else WordStage.LEARNING
}

private fun wordRow(row: Row): WordRow {
    val t = translationState(row)
    val text = row.str("text") ?: ""
    return WordRow(
        row.id("id")!!,
        text,
        t,
        wordStage(row, t),
        TextKey.isPhrase(text),
        row.long("needs_check") == 1L,
        row.long("created_at") ?: 0,
        row.int("next_due"),
    )
}

/** The widget snapshot: today and the next 6 days (scheduler.md §Widget snapshot). */
suspend fun StoreReader.widgetSnapshot(now: Long, utcOffsetMin: Int): WidgetSnapshot {
    val (entries, logs) = queueInput()
    return WidgetSnapshot.compute(entries, logs, now, utcOffsetMin, newWordsPerDay(), Replay.parameters(sql).first)
}
