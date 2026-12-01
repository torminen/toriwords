package com.toriwords.core

/** A live Entry as the queue sees it: its live canonical Cards and whether it is `active`. */
data class QueueEntry(val id: ToriId, val createdAt: Long, val isActive: Boolean, val cards: List<QueueCard>)

data class QueueCard(val id: ToriId, val direction: CardDirection)

/** Home "Due today" state (scheduler.md "Numbers shown"). */
enum class HomeState { DUE, ALL_DONE, NOTHING_DUE, NONE_REVIEWABLE, EMPTY }

/**
 * Today's queue. Nothing about it is stored; built from synced data and today's day number.
 * Android has no "Review all now": the catch-up quota cannot be lifted.
 */
data class DailyQueue(
    /** Step 1: waiting Cards taken, in session order. */
    val reviews: List<ToriId>,
    /** Step 2: New Cards taken, in session order. */
    val new: List<ToriId>,
    /** Step 3: Cards whose latest answer today leaves them due today, by Card ID. */
    val reshow: List<ToriId>,
    val waiting: Int,
    val catchUp: Boolean,
    val normalLoad: Int,
    val homeState: HomeState,
    /** Distinct Cards of active Entries with a rated log today (practice), in Entry order. */
    val answeredToday: List<ToriId>,
    /** |introducedToday|: Entries with no rated log before today and at least one today. */
    val introducedToday: Int,
    /** "Learn more new words" is offered: a New Entry is untaken and not answered today, and `newWordsPerDay > 0`. */
    val canLearnMore: Boolean,
    /** Smallest `due_day > today` of a started Card of an active Entry; null when none. */
    val nextDueDay: Int?,
) {
    /** "N to review" = steps 1 + 3. */
    val toReviewCount: Int get() = reviews.size + reshow.size

    /** "M new" = step 2. */
    val newCount: Int get() = new.size

    /** Session order when Review opens: reviews, re-shows, new Cards. */
    val sessionOrder: List<ToriId> get() = reviews + reshow + new

    companion object {
        /** `extraNewBatches`: "Learn more new words" taps this session (device-local, never stored). */
        fun build(
            entries: List<QueueEntry>,
            logs: List<ReviewLogInput>,
            today: Int,
            newWordsPerDay: Int,
            extraNewBatches: Int = 0,
            p: FsrsParameters = FsrsParameters.DEFAULT,
        ): DailyQueue {
            val active = entries.filter { it.isActive && it.cards.isNotEmpty() }
            val entryOf = HashMap<ToriId, ToriId>()
            for (e in active) for (c in e.cards) entryOf[c.id] = e.id

            // Rated logs per Card in replay order, with the state after each log.
            class History(val days: List<Int>, val states: List<CardState>)
            val history = logs.filter { it.rating != null && it.cardId in entryOf }.groupBy { it.cardId }.mapValues { (id, ls) ->
                val sorted = ls.sortedWith(ReviewLogInput.REPLAY_ORDER)
                val states = ArrayList<CardState>()
                for (l in sorted) states.add(Fsrs.step(states.lastOrNull(), id, l.reviewDay, l.rating!!, p))
                History(sorted.map { it.reviewDay }, states)
            }
            fun hasBefore(id: ToriId, day: Int) = history[id]?.days?.any { it < day } ?: false
            fun hasOn(id: ToriId, day: Int) = history[id]?.days?.contains(day) ?: false
            fun last(id: ToriId) = history.getValue(id).states.last()

            val cards = active.flatMap { it.cards }
            val started = cards.map { it.id }.filter { hasBefore(it, today) }.toSet()
            val reviewedToday = started.count { hasOn(it, today) }
            val waiting = cards.map { it.id }.filter { it in started && !hasOn(it, today) && last(it).dueDay <= today }
            val entryIsNew = active.associate { e -> e.id to e.cards.none { hasBefore(it.id, today) } }
            val introducedToday = active.count { e -> entryIsNew.getValue(e.id) && e.cards.any { hasOn(it.id, today) } }
            val answeredToday = cards.filter { hasOn(it.id, today) }

            val reshow = answeredToday.mapNotNull { c ->
                val h = history.getValue(c.id)
                if (h.states[h.days.lastIndexOf(today)].dueDay == today) c.id else null
            }.sorted()

            // Normal load and catch-up.
            val activeDays = history.values.flatMap { it.days }.filter { it < today }.distinct().sortedDescending().take(14).toSet()
            val pairCount = history.entries.sumOf { (id, h) -> h.days.filter { it in activeDays && hasBefore(id, it) }.toSet().size }
            val normalLoad = if (activeDays.isEmpty()) 50 else maxOf(50, ceilDiv(pairCount, activeDays.size))
            val load = waiting.size + reviewedToday
            val catchUp = load > 2 * normalLoad
            val quota = if (catchUp) normalLoad + ceilDiv(load - normalLoad, 3) else Int.MAX_VALUE

            // Sibling filter: one Card per Entry per day.
            val takenEntries = HashSet<ToriId>()
            val entriesWithLogToday = answeredToday.map { entryOf.getValue(it.id) }.toSet()
            fun passes(card: ToriId): Boolean = entryOf.getValue(card).let { it !in entriesWithLogToday && it !in takenEntries }

            // Step 1.
            val reviews = ArrayList<ToriId>()
            val limit = if (quota == Int.MAX_VALUE) Int.MAX_VALUE else maxOf(0, quota - reviewedToday)
            val ranked = waiting.sortedWith(
                compareBy<ToriId> { last(it).let { s -> Fsrs.retrievability(today - s.lastReviewDay, s.stability, p) } }
                    .thenBy { last(it).dueDay }.thenBy { it },
            )
            for (id in ranked) {
                if (reviews.size >= limit) break
                if (passes(id)) {
                    takenEntries.add(entryOf.getValue(id))
                    reviews.add(id)
                }
            }

            // Step 2. In catch-up only the extra batches are walked, so they start from zero.
            val new = ArrayList<ToriId>()
            if (!catchUp || extraNewBatches > 0) {
                val alreadyIntroduced = if (catchUp) 0 else introducedToday
                val newLimit = newWordsPerDay * (extraNewBatches + if (catchUp) 0 else 1)
                var newEntriesTaken = 0
                val candidates = active.flatMap { e -> e.cards.map { e to it } }
                    .filter { (_, c) -> !hasBefore(c.id, today) && !hasOn(c.id, today) }
                    .sortedWith(compareBy<Pair<QueueEntry, QueueCard>> { it.first.createdAt }.thenBy { it.second.direction }.thenBy { it.second.id })
                for ((e, c) in candidates) {
                    if (!passes(c.id)) continue
                    if (entryIsNew.getValue(e.id)) {
                        if (alreadyIntroduced + newEntriesTaken >= newLimit) continue
                        newEntriesTaken++
                    }
                    takenEntries.add(e.id)
                    new.add(c.id)
                }
            }
            val newEntryLeft = active.any { entryIsNew.getValue(it.id) && it.id !in takenEntries && it.id !in entriesWithLogToday }

            val home = when {
                entries.isEmpty() -> HomeState.EMPTY
                reviews.isNotEmpty() || new.isNotEmpty() || reshow.isNotEmpty() -> HomeState.DUE
                answeredToday.isNotEmpty() -> HomeState.ALL_DONE
                // An Entry without Cards is one that needs a translation (Cards exist only for translated Entries).
                active.isEmpty() && entries.any { it.cards.isEmpty() } -> HomeState.NONE_REVIEWABLE
                else -> HomeState.NOTHING_DUE
            }
            val nextDue = history.values.mapNotNull { h -> h.states.last().dueDay.takeIf { it > today } }.minOrNull()
            return DailyQueue(
                reviews, new, reshow, waiting.size, catchUp, normalLoad, home, answeredToday.map { it.id }, introducedToday,
                newEntryLeft && newWordsPerDay > 0, nextDue,
            )
        }

        private fun ceilDiv(a: Int, b: Int): Int = -Math.floorDiv(-a, b)
    }
}
