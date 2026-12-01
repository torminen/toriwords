package com.toriwords.core

/**
 * In-memory review session: the card list, the one uncommitted answer (undo), Forgot re-shows and the summary. Pure: the
 * caller commits each [Answer] it gets back and passes the clock in.
 *
 * `newEntries`: Entries with no rated log before the session started. `reshowsForgot = false` is practice: every card is
 * shown once.
 */
class ReviewSession(cards: List<Card>, private val newEntries: Set<ToriId>, private val reshowsForgot: Boolean = true) {
    data class Card(val id: ToriId, val entry: ToriId)

    data class Answer(val card: Card, val rating: Rating, val reviewedAt: Long, val utcOffsetMin: Int, val answerMs: Int)

    data class Summary(
        /** Distinct Cards answered. */
        val reviewed: Int,
        /** Distinct Cards whose first answer in the session was Remembered. */
        val remembered: Int,
        /** Entries introduced in this session. */
        val newWords: Int,
    )

    var remaining: List<Card> = cards
        private set

    /** Held for ↶; committed by the next answer, [flush] or the session end. */
    var pending: Answer? = null
        private set
    private var beforePending: List<Card> = emptyList()
    private val committed = ArrayList<Answer>()

    val current: Card? get() = remaining.firstOrNull()
    val canUndo: Boolean get() = pending != null
    val isFinished: Boolean get() = remaining.isEmpty()

    /** "2 / 17": 1-based position of the current card; the total grows with re-shows. */
    val position: Int get() = answeredCount + 1
    val total: Int get() = answeredCount + remaining.size
    private val answeredCount: Int get() = committed.size + if (pending == null) 0 else 1

    /**
     * Answers the current card; [answerMs] is measured by the caller on a monotonic clock and capped here. Returns the
     * previously pending answer, which the caller must commit now.
     */
    fun answer(rating: Rating, now: Long, utcOffsetMin: Int, answerMs: Long): Answer? {
        val card = remaining.firstOrNull() ?: return null
        val toCommit = flush()
        beforePending = remaining
        val rest = remaining.drop(1).toMutableList()
        if (rating == Rating.FORGOT && reshowsForgot) rest.add(minOf(RESHOW_GAP, rest.size), card)
        remaining = rest
        pending = Answer(card, rating, now, utcOffsetMin, answerMs.coerceIn(0, MAX_ANSWER_MS.toLong()).toInt())
        return toCommit
    }

    /** ↶: drops the uncommitted answer and brings its card back in front. */
    fun undo() {
        if (pending == null) return
        pending = null
        remaining = beforePending
    }

    /** Session end, background, Learn more: returns the pending answer to commit; nothing is undoable afterwards. */
    fun flush(): Answer? {
        val p = pending ?: return null
        committed.add(p)
        pending = null
        return p
    }

    /** Entry deleted or excluded mid-session: its cards leave the list. */
    fun remove(entry: ToriId) {
        remaining = remaining.filter { it.entry != entry }
        beforePending = beforePending.filter { it.entry != entry }
    }

    /** "Learn more new words": appends Cards not already waiting. */
    fun append(cards: List<Card>) {
        val waiting = remaining.map { it.id }.toSet()
        remaining = remaining + cards.filter { it.id !in waiting }
    }

    /** Counts committed answers only (call [flush] first at the end). */
    val summary: Summary
        get() {
            val first = LinkedHashMap<ToriId, Rating>()
            for (a in committed) first.putIfAbsent(a.card.id, a.rating)
            return Summary(first.size, first.values.count { it == Rating.REMEMBERED }, committed.map { it.card.entry }.toSet().intersect(newEntries).size)
        }

    companion object {
        /** A Forgot card comes back this many cards later (or last when fewer remain). */
        const val RESHOW_GAP = 3
        const val MAX_ANSWER_MS = 600_000
    }
}

/**
 * Which sentence a card shows: index `reps mod count` over the eligible Contexts ordered by (`captured_at`, `id`).
 * Recall and cloze use only Contexts with a highlight.
 */
object SentenceRotation {
    data class Context(val id: ToriId, val capturedAt: Long, val hasSentence: Boolean, val hasHighlight: Boolean)

    fun pick(contexts: List<Context>, reps: Int, needsHighlight: Boolean): ToriId? {
        val eligible = contexts.filter { it.hasSentence && (!needsHighlight || it.hasHighlight) }
            .sortedWith(compareBy<Context> { it.capturedAt }.thenBy { it.id })
        if (eligible.isEmpty()) return null
        return eligible[maxOf(reps, 0) % eligible.size].id
    }
}
