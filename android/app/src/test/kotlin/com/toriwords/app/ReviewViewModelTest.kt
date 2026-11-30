package com.toriwords.app

import com.toriwords.core.Rating
import com.toriwords.core.ReviewSession
import com.toriwords.core.ToriId
import com.toriwords.store.CaptureInput
import com.toriwords.store.NewSense
import com.toriwords.store.capture
import com.toriwords.store.deleteEntries
import com.toriwords.store.setNewWordsPerDay
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ReviewViewModelTest {
    private val s = TestStore()
    private val deletion = PendingDeletion(s.store, CoroutineScope(Dispatchers.Default))

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun words(vararg texts: String): List<ToriId> = runBlocking {
        texts.map { s.store.capture(CaptureInput(it, T0, senses = listOf(NewSense("перевод $it", null)))) }
    }

    private suspend fun open(): ReviewViewModel =
        ReviewViewModel(s.store, deletion, CoroutineScope(Dispatchers.Default), now = { s.ms }, utcOffsetMin = { 0 })
            .also { vm -> vm.ui.first { it.screen !is ReviewViewModel.Screen.Loading } }

    private val ReviewViewModel.card: ReviewSession.Card get() = (ui.value.screen as ReviewViewModel.Screen.Card).content.card

    /** Flips and grades the card on screen; returns the next screen once it is up. */
    private suspend fun ReviewViewModel.answer(rating: Rating): ReviewViewModel.Ui {
        val before = ui.value.position
        flip()
        grade(rating)
        return ui.first { it.position != before || it.screen is ReviewViewModel.Screen.AllDone }
    }

    private suspend fun awaitLogs(n: Long) = withTimeout(5_000) {
        while (s.store.read { it.sql.long("SELECT count(*) FROM review_log WHERE rating IS NOT NULL") } != n) delay(10)
    }

    private suspend fun logs(): Long = s.store.read { it.sql.long("SELECT count(*) FROM review_log WHERE rating IS NOT NULL")!! }

    @Test fun gradeHoldsTheAnswerUntilTheNextOne() = runBlocking {
        words("run", "walk", "swim")
        val vm = open()
        assertEquals(1, vm.ui.value.position)
        val ui = vm.answer(Rating.REMEMBERED)
        assertEquals(2, ui.position)
        assertTrue(ui.canUndo)
        assertFalse(ui.flipped)
        delay(100)
        assertEquals(0L, logs())

        vm.answer(Rating.REMEMBERED)
        awaitLogs(1)
    }

    @Test fun forgotComesBackThreeCardsLater() = runBlocking {
        words("a", "b", "c", "d", "e")
        val vm = open()
        val forgot = vm.card
        val total = vm.ui.value.total
        vm.answer(Rating.FORGOT)
        assertEquals(total + 1, vm.ui.value.total)
        repeat(3) {
            assertNotEquals(forgot, vm.card)
            vm.answer(Rating.REMEMBERED)
        }
        assertEquals(forgot, vm.card)
    }

    @Test fun undoBringsTheCardBackAndNothingIsStored() = runBlocking {
        words("run", "walk")
        val vm = open()
        val first = vm.card
        vm.answer(Rating.REMEMBERED)
        vm.undo()
        val ui = vm.ui.first { it.position == 1 }
        assertEquals(first, vm.card)
        assertFalse(ui.canUndo)
        vm.close()
        delay(100)
        assertEquals(0L, logs())
    }

    @Test fun stopCommitsThePendingAnswer() = runBlocking {
        words("run", "walk")
        val vm = open()
        vm.answer(Rating.REMEMBERED)
        vm.commitPending()
        assertFalse(vm.ui.value.canUndo)
        awaitLogs(1)
    }

    @Test fun closeCommitsThePendingAnswer() = runBlocking {
        words("run", "walk")
        val vm = open()
        vm.answer(Rating.FORGOT)
        vm.close()
        awaitLogs(1)
    }

    @Test fun reachingAllDoneCommitsAndSummarises() = runBlocking {
        words("run")
        val vm = open()
        var ui = vm.ui.value
        while (ui.screen is ReviewViewModel.Screen.Card) ui = vm.answer(Rating.REMEMBERED)
        val done = ui.screen as ReviewViewModel.Screen.AllDone
        awaitLogs(done.summary.reviewed.toLong())
        assertTrue(done.summary.reviewed > 0)
        assertEquals(done.summary.reviewed, done.summary.remembered)
        assertEquals(1, done.summary.newWords)
        assertFalse(ui.canUndo)
    }

    @Test fun learnMoreCommitsFirstAndAddsNewWords() = runBlocking {
        s.store.setNewWordsPerDay(1)
        words("run", "walk")
        val vm = open()
        var ui = vm.ui.value
        while (ui.screen is ReviewViewModel.Screen.Card) ui = vm.answer(Rating.REMEMBERED)
        val done = ui.screen as ReviewViewModel.Screen.AllDone
        assertTrue(done.canLearnMore)
        val answered = done.summary.reviewed.toLong()

        vm.learnMore()
        vm.ui.first { it.screen is ReviewViewModel.Screen.Card }
        awaitLogs(answered)
        // Undo after Learn more has nothing to take back.
        assertFalse(vm.ui.value.canUndo)
    }

    @Test fun entryDeletedMidSessionLeavesTheList() = runBlocking {
        val (run, walk, swim) = words("run", "walk", "swim")
        val vm = open()
        // ⋮ Delete: hidden at once, its cards leave.
        val shown = vm.card.entry
        vm.flip()
        vm.delete()
        vm.ui.first { (it.screen as? ReviewViewModel.Screen.Card)?.content?.card?.entry != shown }
        assertEquals(setOf(shown), deletion.hidden.value)

        // Deleted elsewhere (sync): skipped when its card comes up, or replaced at once if it's on screen.
        val other = listOf(run, walk, swim).first { it != shown && it != vm.card.entry }
        s.store.deleteEntries(listOf(other))
        var ui = vm.ui.value
        while (ui.screen is ReviewViewModel.Screen.Card) {
            assertTrue(vm.card.entry != other && vm.card.entry != shown)
            ui = vm.answer(Rating.REMEMBERED)
        }
    }
}
