package com.toriwords.app

import com.toriwords.store.CaptureInput
import com.toriwords.store.NewSense
import com.toriwords.store.WordRow
import com.toriwords.store.WordStage
import com.toriwords.store.WordsQuery
import com.toriwords.store.capture
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class WordsViewModelTest {
    private val s = TestStore()
    private val deletion by lazy { PendingDeletion(s.store, CoroutineScope(Dispatchers.Default)) }
    private fun vm(stage: WordStage? = null) = WordsViewModel(s.store, deletion, stage) // after setMain

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private suspend fun WordsViewModel.await(texts: List<String>): List<WordRow> =
        withTimeoutOrNull(5_000) { rows.first { r -> r?.map { it.text } == texts }!! } ?: throw AssertionError("still ${rows.value?.map { it.text }}")

    @Test fun queryFilterSortAndHiddenRows(): Unit = runBlocking {
        s.store.capture(CaptureInput("banana", T0, senses = listOf(NewSense("банан"))))
        s.store.capture(CaptureInput("apple", T0 + 1))
        val cherry = s.store.capture(CaptureInput("cherry", T0 + 2, senses = listOf(NewSense("вишня"))))

        // The Home "needs a translation" link opens Words filtered.
        val filtered = vm(WordStage.NEEDS_TRANSLATION)
        assertEquals(WordsQuery.Filter.NeedsTranslation, filtered.query.value.filter)
        filtered.await(listOf("apple"))
        // Progress → Vocabulary "New" opens Words with that stage filter.
        assertEquals(WordsQuery.Filter.Stage(WordStage.NEW), vm(WordStage.NEW).query.value.filter)

        val vm = vm()
        vm.await(listOf("cherry", "apple", "banana"))
        vm.sort(WordsQuery.Sort.ALPHABETICAL)
        vm.await(listOf("apple", "banana", "cherry"))
        vm.search("an")
        vm.await(listOf("banana"))
        vm.search("")
        vm.filter(WordsQuery.Filter.NeedsTranslation)
        vm.await(listOf("apple"))
        vm.filter(WordsQuery.Filter.All)
        vm.await(listOf("apple", "banana", "cherry"))

        // A pending delete hides the row at once; Undo brings it back.
        deletion.schedule(listOf(cherry), "cherry")
        vm.await(listOf("apple", "banana"))
        deletion.undo()
        vm.await(listOf("apple", "banana", "cherry"))
    }
}
