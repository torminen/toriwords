package com.toriwords.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class ReviewSessionTest {
    private fun id(n: Int) = ToriId.parse("00000000-0000-7000-8000-%012d".format(n))!!
    private fun card(n: Int, entry: Int = n) = ReviewSession.Card(id(n), id(100 + entry))
    private val cards = (1..5).map { card(it) }

    private fun ReviewSession.answer(r: Rating) = answer(r, now = 10_000, utcOffsetMin = 0, answerMs = 6_000)

    @Test
    fun forgotComesBackThreeCardsLater() {
        val s = ReviewSession(cards, emptySet())
        s.answer(Rating.FORGOT)
        assertEquals(listOf(2, 3, 4, 1, 5).map { id(it) }, s.remaining.map { it.id })
        assertEquals(6, s.total)
    }

    @Test
    fun forgotNearTheEndGoesLast() {
        val s = ReviewSession(cards.take(2), emptySet())
        s.answer(Rating.FORGOT)
        assertEquals(listOf(id(2), id(1)), s.remaining.map { it.id })
    }

    @Test
    fun practiceShowsEachCardOnce() {
        val s = ReviewSession(cards.take(2), emptySet(), reshowsForgot = false)
        s.answer(Rating.FORGOT)
        assertEquals(listOf(id(2)), s.remaining.map { it.id })
    }

    @Test
    fun nextAnswerCommitsThePendingOne() {
        val s = ReviewSession(cards, emptySet())
        assertNull(s.answer(Rating.REMEMBERED))
        val committed = s.answer(Rating.EASY)!!
        assertEquals(id(1), committed.card.id)
        assertEquals(Rating.REMEMBERED, committed.rating)
        assertEquals(6_000, committed.answerMs)
        assertEquals(id(2), s.pending!!.card.id)
    }

    @Test
    fun undoBringsTheCardBackAndOnlyTheUncommittedOne() {
        val s = ReviewSession(cards, emptySet())
        s.answer(Rating.REMEMBERED)
        s.answer(Rating.FORGOT)
        s.undo()
        assertFalse(s.canUndo)
        assertEquals(id(2), s.current!!.id)
        assertEquals(cards.drop(1), s.remaining)
        s.undo()
        assertEquals(id(2), s.current!!.id)
    }

    @Test
    fun flushEndsUndo() {
        val s = ReviewSession(cards, emptySet())
        s.answer(Rating.HARD)
        assertEquals(id(1), s.flush()!!.card.id)
        assertNull(s.flush())
        s.undo()
        assertEquals(id(2), s.current!!.id)
    }

    @Test
    fun removeDropsTheEntryAlsoFromUndo() {
        val s = ReviewSession(listOf(card(1), card(2, entry = 9), card(3, entry = 9), card(4)), emptySet())
        s.answer(Rating.REMEMBERED)
        s.remove(id(109))
        assertEquals(listOf(id(4)), s.remaining.map { it.id })
        s.undo()
        assertEquals(listOf(id(1), id(4)), s.remaining.map { it.id })
    }

    @Test
    fun appendSkipsCardsAlreadyWaiting() {
        val s = ReviewSession(cards.take(2), emptySet())
        s.append(listOf(card(2), card(6)))
        assertEquals(listOf(1, 2, 6).map { id(it) }, s.remaining.map { it.id })
    }

    @Test
    fun summaryCountsCommittedFirstAnswers() {
        val s = ReviewSession(cards.take(3), newEntries = setOf(id(102), id(103)))
        s.answer(Rating.FORGOT) // card 1, re-shown after 2 and 3
        s.answer(Rating.REMEMBERED) // card 2
        s.answer(Rating.HARD) // card 3
        s.answer(Rating.REMEMBERED) // card 1 again
        s.flush()
        assertTrue(s.isFinished)
        assertEquals(ReviewSession.Summary(reviewed = 3, remembered = 1, newWords = 2), s.summary)
    }

    @Test
    fun sentenceRotation() {
        val ctx = listOf(
            SentenceRotation.Context(id(3), 20, hasSentence = true, hasHighlight = true),
            SentenceRotation.Context(id(1), 10, hasSentence = true, hasHighlight = false),
            SentenceRotation.Context(id(2), 10, hasSentence = true, hasHighlight = true),
            SentenceRotation.Context(id(4), 5, hasSentence = false, hasHighlight = false),
        )
        assertEquals(listOf(id(1), id(2), id(3), id(1)), (0..3).map { SentenceRotation.pick(ctx, it, needsHighlight = false) })
        assertEquals(listOf(id(2), id(3), id(2)), (0..2).map { SentenceRotation.pick(ctx, it, needsHighlight = true) })
        assertNull(SentenceRotation.pick(ctx.take(0), 0, needsHighlight = false))
    }

    @Test
    fun answerMsIsCappedAndNeverNegative() {
        val s = ReviewSession(cards, emptySet())
        s.answer(Rating.REMEMBERED, now = 0, utcOffsetMin = 0, answerMs = 700_000)
        assertEquals(ReviewSession.MAX_ANSWER_MS, s.pending!!.answerMs)
        s.answer(Rating.REMEMBERED, now = 0, utcOffsetMin = 0, answerMs = -5)
        assertEquals(0, s.pending!!.answerMs)
    }
}
