package com.toriwords.core

import com.toriwords.core.SchedulerFixtureTest.Companion.log
import com.toriwords.core.SchedulerFixtureTest.Companion.parameters
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class QueueFixtureTest {
    companion object {
        @JvmStatic fun queue() = Fixtures.cases(
            "scheduler/queue-basic.json",
            "scheduler/queue-catchup.json",
            "scheduler/queue-new-answered-today.json",
            "scheduler/queue-new-limit.json",
            "scheduler/queue-reshow.json",
        )

        fun build(c: FixtureCase, extraNewBatches: Int = 0): DailyQueue {
            val i = c["input"]
            val entries = i["entries"].array.map { e ->
                QueueEntry(
                    id(e["id"]),
                    e["createdAt"].long,
                    e["status"].str == "active",
                    e["cards"].array.map { QueueCard(id(it["id"]), CardDirection.fromWire(it["direction"].str!!)!!) },
                )
            }
            val logs = i["logs"].array.map { log(it, id(it["cardId"])) }
            val today = DayModel.dayNumber(i["now"].long, i["utcOffsetMin"].int)
            return DailyQueue.build(entries, logs, today, i["settings"]["newWordsPerDay"].int, extraNewBatches, parameters(c.file))
        }
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    fun queue(c: FixtureCase) {
        val q = build(c)
        val e = c["expected"]
        fun ids(key: String) = e[key].array.map { it.str }
        assertEquals(ids("reviews"), q.reviews.map { it.toString() }, "reviews")
        assertEquals(ids("new"), q.new.map { it.toString() }, "new")
        assertEquals(ids("reshow"), q.reshow.map { it.toString() }, "reshow")
        assertEquals(e["dueToday"]["toReview"].int, q.toReviewCount, "toReview")
        assertEquals(e["dueToday"]["new"].int, q.newCount, "new count")
        assertEquals(e["waiting"].int, q.waiting, "waiting")
        assertEquals(e["catchUp"].bool, q.catchUp, "catchUp")
        assertEquals(e["normalLoad"].int, q.normalLoad, "normalLoad")
        assertEquals(e["homeState"].str, homeWire(q.homeState), "homeState")
    }

    private fun homeWire(s: HomeState) = when (s) {
        HomeState.DUE -> "due"
        HomeState.ALL_DONE -> "allDone"
        HomeState.NOTHING_DUE -> "nothingDue"
        HomeState.NONE_REVIEWABLE -> "noneReviewable"
        HomeState.EMPTY -> "empty"
    }

    /** "Learn more": one extra batch continues the step-2 walk past the limit (qn-001: limit 2 of 5 New Entries). */
    @Test
    fun learnMoreAppendsOneBatch() {
        val c = queue().first { it.toString() == "qn-001" }
        val base = build(c)
        val more = build(c, extraNewBatches = 1)
        assertEquals(2, base.newCount)
        assertEquals(true, base.canLearnMore)
        assertEquals(base.new, more.new.take(2))
        assertEquals(4, more.newCount)
    }

    /** Practice set: today's answered Cards of active Entries only (scheduler.md §Practice). */
    @Test
    fun practiceSetIsTodaysCardsOfActiveEntries() {
        val day = 100
        val now = day * 86_400_000L + 12 * 3_600_000L
        fun card(n: Int) = ToriId.parse("00000000-0000-7000-8000-%012d".format(n))!!
        val active = QueueEntry(card(1), 0, true, listOf(QueueCard(card(11), CardDirection.RECOGNITION), QueueCard(card(12), CardDirection.RECALL)))
        val paused = QueueEntry(card(2), 0, false, listOf(QueueCard(card(21), CardDirection.RECOGNITION)))
        val logs = listOf(
            ReviewLogInput(card(91), card(11), now - 86_400_000L * 3, 0, Rating.REMEMBERED),
            ReviewLogInput(card(92), card(11), now, 0, Rating.HARD),
            ReviewLogInput(card(93), card(21), now, 0, Rating.REMEMBERED),
            ReviewLogInput(card(94), card(12), now, 0, null),
        )
        assertEquals(listOf(card(11)), DailyQueue.build(listOf(active, paused), logs, day, 10).answeredToday)
    }
}
