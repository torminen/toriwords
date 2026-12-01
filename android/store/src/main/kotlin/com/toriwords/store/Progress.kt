package com.toriwords.store

import com.toriwords.core.DayModel
import com.toriwords.core.ProgressStats

/** Progress (product.md §5.15). Vocabulary counts are by [WordStage]; needs-translation Entries are in none of them. */
data class ProgressSummary(
    val today: ProgressStats.Today,
    val vocabulary: Map<WordStage, Int>,
    /** Rated logs per day, T−29…T, oldest first. */
    val activity: List<Int>,
    /** Entries added per week, last 8 weeks, oldest first. */
    val capturedPerWeek: List<Int>,
    val topSources: List<ProgressStats.SourceUsage>,
    /** No live Entry: Progress shows "Build your vocabulary". */
    val isEmpty: Boolean,
)

suspend fun StoreReader.progress(now: Long, utcOffsetMin: Int): ProgressSummary {
    val today = DayModel.dayNumber(now, utcOffsetMin)
    val queue = dailyQueue(now, utcOffsetMin)
    val rows = sql.rows(
        """SELECT e.status, e.excluded_reason, e.enrichment_status, e.created_at, $FIRST_TRANSLATION AS translation, $CARD_STAGES AS stages
        FROM entry e WHERE $LIVE_ENTRY""",
    )
    val vocabulary = rows.groupingBy { wordStage(it, translationState(it)) }.eachCount() - WordStage.NEEDS_TRANSLATION
    val sources = sql.rows(
        """SELECT so.id, so.title, so.url, so.kind, (SELECT COUNT(DISTINCT c.canonical_entry_id) FROM context c
          JOIN source s0 ON s0.id = c.source_id JOIN entry e ON e.id = c.canonical_entry_id
          WHERE s0.canonical_id = so.id AND c.deleted = 0 AND c.merged_into IS NULL AND $LIVE_ENTRY) AS n
        FROM source so WHERE so.deleted = 0 AND so.merged_into IS NULL""",
    ).map { ProgressStats.SourceUsage(it.id("id")!!, it.str("title"), it.str("url"), it.str("kind") == "suggested", it.int("n") ?: 0) }
    return ProgressSummary(
        ProgressStats.today(queue),
        vocabulary,
        ProgressStats.activity(queueInput().second, today),
        ProgressStats.capturedPerWeek(rows.mapNotNull { it.long("created_at") }, today, utcOffsetMin),
        ProgressStats.topSources(sources),
        rows.isEmpty(),
    )
}
