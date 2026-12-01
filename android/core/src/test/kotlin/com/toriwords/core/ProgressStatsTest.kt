package com.toriwords.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/** Mirrors iOS `ProgressAndQueueTests` progress cases. */
class ProgressStatsTest {
    private val offset = 180
    private val today = 20774

    /** Unix ms of `hour`:00 local on `day` (UTC+3). */
    private fun at(day: Int, hour: Int = 10) = (day * 86_400L + hour * 3_600L - offset * 60L) * 1000
    private fun id(n: Int) = ToriId.parse("00000000-0000-7000-8000-%012d".format(n))!!
    private fun review(card: QueueCard, day: Int, r: Rating, n: Int) = ReviewLogInput(id(1000 + n), card.id, at(day), offset, r)
    private fun entry(n: Int, vararg dirs: CardDirection = arrayOf(CardDirection.RECOGNITION)) = QueueEntry(id(n), at(today - 5), true, dirs.mapIndexed { i, d -> QueueCard(id(n * 10 + i), d) })

    @Test
    fun today() {
        val e1 = entry(1)
        val e2 = entry(2, CardDirection.RECOGNITION, CardDirection.RECALL)
        val logs = listOf(
            review(e1.cards[0], today - 3, Rating.REMEMBERED, 1),
            review(e1.cards[0], today, Rating.REMEMBERED, 2),
            review(e2.cards[0], today, Rating.FORGOT, 3),
        )
        val t = ProgressStats.today(DailyQueue.build(listOf(e1, e2), logs, today, 10))
        // e2's Forgot card re-shows today: still due 1; e2 was introduced today.
        assertEquals(ProgressStats.Today(cardsReviewed = 2, stillDue = 1, newWordsIntroduced = 1), t)
    }

    @Test
    fun activityUsesEachLogsOwnReviewDay() {
        val card = QueueCard(id(1), CardDirection.RECOGNITION)
        val logs = listOf(
            review(card, today, Rating.REMEMBERED, 1),
            review(card, today - 29, Rating.HARD, 2),
            review(card, today - 30, Rating.EASY, 3),
            // 02:00 UTC on `today` is still yesterday at UTC+0 (before 04:00), but today at UTC+3.
            ReviewLogInput(id(9), card.id, at(today, hour = 5), 0, Rating.REMEMBERED),
            ReviewLogInput(id(10), card.id, at(today), offset, null),
        )
        val a = ProgressStats.activity(logs, today)
        assertEquals(30, a.size)
        assertEquals(listOf(1, 1, 1, 3), listOf(a[29], a[28], a[0], a.sum()))
    }

    @Test
    fun capturedPerWeek() {
        val created = listOf(at(today), at(today - 6), at(today - 7), at(today - 55), at(today - 56), at(today, hour = 3))
        assertEquals(listOf(1, 0, 0, 0, 0, 0, 1, 3), ProgressStats.capturedPerWeek(created, today, offset))
    }

    @Test
    fun topSources() {
        fun s(n: Int, title: String?, url: String?, count: Int, suggested: Boolean = false) = ProgressStats.SourceUsage(id(n), title, url, suggested, count)
        val top = ProgressStats.topSources(
            listOf(
                s(1, "The Bear S2", null, 3),
                s(2, null, "https://www.nytimes.com/2026/x", 5),
                s(3, "Suggested", null, 9, suggested = true),
                s(5, "b", null, 3),
                s(4, "b", null, 3),
                s(6, "z", null, 1),
                s(7, "zz", null, 1),
                s(8, "none", null, 0),
            ),
        )
        assertEquals(listOf("nytimes.com", "The Bear S2", "b", "b", "z"), top.map { it.label })
        assertEquals(id(4), top[2].id)
    }

    @Test
    fun hostLabel() {
        assertEquals("example.org", ProgressStats.host("http://user@www.example.org:8080/a?b#c"))
    }
}
