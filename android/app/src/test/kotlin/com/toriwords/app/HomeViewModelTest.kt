package com.toriwords.app

import com.toriwords.core.HomeState
import com.toriwords.core.Rating
import com.toriwords.store.CaptureInput
import com.toriwords.store.EntryStatus
import com.toriwords.store.NewSense
import com.toriwords.store.TranslationState
import com.toriwords.store.capture
import com.toriwords.store.commitAnswer
import com.toriwords.store.dailyQueue
import com.toriwords.store.setStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Every Due today block state; the catch-up flag itself is computed and tested in core (DailyQueue). */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class HomeViewModelTest {
    private val s = TestStore()
    private val vm by lazy { HomeViewModel(s.store, now = { s.ms }, utcOffsetMin = { 0 }) } // after setMain

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private suspend fun await(p: (HomeUi) -> Boolean): HomeUi =
        withTimeoutOrNull(5_000) { vm.state.first { it != null && p(it) }!! } ?: throw AssertionError("still ${vm.state.value}")

    @Test fun everyDueTodayState() = runBlocking {
        assertTrue(await { it.state == HomeState.EMPTY }.recent.isEmpty())

        // Every word paused: nothing due, nothing scheduled.
        val run = s.store.capture(CaptureInput("run", T0, senses = listOf(NewSense("бежать"))))
        s.store.setStatus(listOf(run), EntryStatus.PAUSED)
        assertNull(await { it.state == HomeState.NOTHING_DUE }.nextDueInDays)

        // Nothing reviewable and a word without a translation: "1 word needs a translation".
        s.store.capture(CaptureInput("walk", T0 + 1))
        var ui = await { it.state == HomeState.NONE_REVIEWABLE }
        assertEquals(1, ui.needsTranslation)
        assertEquals(TranslationState.Pending, ui.recent.first().translation)

        // Two new translated words: "2 new".
        s.store.capture(CaptureInput("swim", T0 + 2, senses = listOf(NewSense("плавать"))))
        s.store.capture(CaptureInput("jump", T0 + 3, senses = listOf(NewSense("прыгать"))))
        ui = await { it.state == HomeState.DUE && it.new == 2 }
        assertEquals(0, ui.toReview)
        assertEquals(listOf("jump", "swim", "walk", "run"), ui.recent.map { it.text })

        // Answer today's session: all done, with the next review on a later day.
        repeat(10) {
            val card = s.store.read { it.dailyQueue(s.ms, 0).sessionOrder.firstOrNull() } ?: return@repeat
            s.store.commitAnswer(card, Rating.REMEMBERED, s.ms, 0, 1000)
        }
        assertTrue(await { it.state == HomeState.ALL_DONE }.nextDueInDays!! >= 1)

        // A month later the answered cards are due again: refresh re-reads the clock without a write.
        s.ms += 30 * DAY
        vm.refresh()
        assertTrue(await { it.state == HomeState.DUE }.toReview > 0)
    }
}
