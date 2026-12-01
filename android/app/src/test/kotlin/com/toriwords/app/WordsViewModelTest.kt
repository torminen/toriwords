package com.toriwords.app

import com.toriwords.core.ToriId
import com.toriwords.store.CaptureInput
import com.toriwords.store.EntryStatus
import com.toriwords.store.NewSense
import com.toriwords.store.WordRow
import com.toriwords.store.WordStage
import com.toriwords.store.WordsQuery
import com.toriwords.store.capture
import com.toriwords.store.tags
import com.toriwords.store.words
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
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

    private suspend fun WordsViewModel.await(texts: List<String>): List<WordRow> = withTimeoutOrNull(5_000) { rows.first { r -> r?.map { it.text } == texts }!! } ?: throw AssertionError("still ${rows.value?.map { it.text }}")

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

    private suspend fun until(what: String, check: suspend () -> Boolean) {
        withTimeoutOrNull(5_000) { while (!check()) delay(10) } ?: throw AssertionError(what)
    }

    private suspend fun stage(text: String) = s.store.read { r -> r.words(WordsQuery()).single { it.text == text }.stage }

    @Test fun selectModeAndBulkActions(): Unit = runBlocking {
        val a = s.store.capture(CaptureInput("a", T0, senses = listOf(NewSense("а")), tags = listOf("old")))
        val b = s.store.capture(CaptureInput("b", T0 + 1, senses = listOf(NewSense("б"))))
        val c = s.store.capture(CaptureInput("c", T0 + 2, senses = listOf(NewSense("в"))))
        val vm = vm()
        vm.await(listOf("c", "b", "a"))
        assertNull(vm.selection.value)

        // ⋮ Select starts empty: actions do nothing and leave select mode.
        vm.startSelecting()
        assertEquals(emptySet<ToriId>(), vm.selection.value)
        vm.deleteSelected()
        assertNull(vm.selection.value)
        assertNull(deletion.current.value)

        // A long-press selects the pressed row; toggle, select all / deselect all.
        vm.startSelecting(a)
        assertEquals(setOf(a), vm.selection.value)
        vm.toggle(b)
        vm.toggle(a)
        assertEquals(setOf(b), vm.selection.value)
        vm.toggleAll()
        assertEquals(setOf(a, b, c), vm.selection.value)
        vm.toggleAll()
        assertEquals(emptySet<ToriId>(), vm.selection.value)
        vm.stopSelecting()
        assertNull(vm.selection.value)

        // Known, then Resume learning; select mode ends after each.
        vm.startSelecting(a)
        vm.toggle(b)
        vm.setSelectedStatus(EntryStatus.KNOWN)
        assertNull(vm.selection.value)
        until("a, b known") { stage("a") == WordStage.KNOWN && stage("b") == WordStage.KNOWN }
        vm.startSelecting(a)
        vm.setSelectedStatus(EntryStatus.ACTIVE)
        until("a resumed") { stage("a") == WordStage.NEW }

        // Tag only adds tags; existing ones stay.
        vm.startSelecting(a)
        vm.toggle(c)
        vm.tagSelected(listOf("new"))
        assertNull(vm.selection.value)
        until("tagged") { s.store.read { it.tags(a) }.map { it.name } == listOf("new", "old") && s.store.read { it.tags(c) }.map { it.name } == listOf("new") }

        // Delete: one pending item for the batch, rows hidden at once.
        vm.startSelecting(a)
        vm.toggle(b)
        vm.deleteSelected()
        assertNull(vm.selection.value)
        assertEquals(setOf(a, b), deletion.current.value!!.ids.toSet())
        assertNull(deletion.current.value!!.word)
        vm.await(listOf("c"))
    }

    @Test fun tagFilterAnyOfAndDroppedTags(): Unit = runBlocking {
        s.store.capture(CaptureInput("a", T0, tags = listOf("work")))
        s.store.capture(CaptureInput("b", T0 + 1, tags = listOf("home")))
        s.store.capture(CaptureInput("c", T0 + 2))
        val vm = vm()
        vm.await(listOf("c", "b", "a"))
        until("tags read") { vm.tags.value?.tags?.size == 2 }
        val ids = vm.tags.value!!.tags.associate { it.name to it.id }
        assertEquals(mapOf(ids.getValue("home") to 1, ids.getValue("work") to 1), vm.tags.value!!.counts)

        assertEquals(2, vm.count(ids.values.toSet()))
        vm.filterTags(setOf(ids.getValue("work")))
        vm.await(listOf("a"))
        vm.filterTags(ids.values.toSet())
        vm.await(listOf("b", "a"))

        // An ID that is no longer a live Tag (deleted, merged away by sync) leaves the filter on the next change.
        val gone = s.store.read { r -> r.words(WordsQuery()).single { it.text == "c" }.id }
        vm.filterTags(setOf(gone, ids.getValue("home")))
        s.store.capture(CaptureInput("d", T0 + 3, tags = listOf("other")))
        until("gone dropped") { vm.query.value.tags == setOf(ids.getValue("home")) }
        vm.await(listOf("b"))
    }
}
