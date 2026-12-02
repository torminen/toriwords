package com.toriwords.app

import com.toriwords.core.CardDirection
import com.toriwords.core.Rating
import com.toriwords.core.ToriId
import com.toriwords.store.CaptureInput
import com.toriwords.store.NewSense
import com.toriwords.store.ProgressSummary
import com.toriwords.store.WordStage
import com.toriwords.store.capture
import com.toriwords.store.commitAnswer
import com.toriwords.store.deleteEntries
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class ProgressViewModelTest {
    @get:Rule val main = MainRule()

    private val s = TestStore()
    private val vm by lazy { main.track(ProgressViewModel(s.store, now = { s.ms }, utcOffsetMin = { 0 })) } // after setMain

    private suspend fun await(p: (ProgressSummary) -> Boolean): ProgressSummary = withTimeoutOrNull(5_000) { vm.state.first { it != null && p(it) }!! } ?: throw AssertionError("still ${vm.state.value}")

    @Test fun followsWritesAndEmptiesWithTheVocabulary(): Unit = runTimed {
        await { it.isEmpty }
        val run = s.store.capture(CaptureInput("run", T0, senses = listOf(NewSense("бежать"))))
        // Nothing answered yet: no practice offered (cards reviewed = 0).
        var p = await { !it.isEmpty }
        assertEquals(0, p.today.cardsReviewed)
        assertEquals(1, p.today.stillDue)
        assertEquals(1, p.vocabulary[WordStage.NEW])

        s.store.commitAnswer(ToriId.card(run, CardDirection.RECOGNITION), Rating.REMEMBERED, s.ms, 0, 1000)
        p = await { it.today.cardsReviewed == 1 }
        assertEquals(0, p.today.stillDue)
        assertEquals(1, p.today.newWordsIntroduced)

        // The last word deleted while Progress is open: the empty state.
        s.store.deleteEntries(listOf(run))
        await { it.isEmpty }
    }
}
