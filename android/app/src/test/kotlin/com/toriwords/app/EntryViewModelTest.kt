package com.toriwords.app

import androidx.lifecycle.viewModelScope
import com.toriwords.core.ToriId
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.store.CaptureInput
import com.toriwords.store.EntryDraft
import com.toriwords.store.EntryStatus
import com.toriwords.store.NewSense
import com.toriwords.store.SenseSource
import com.toriwords.store.capture
import com.toriwords.store.entry
import com.toriwords.store.entryId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class EntryViewModelTest {
    private val s = TestStore()
    private val deletion = PendingDeletion(s.store, CoroutineScope(Dispatchers.Default))

    private val vms = mutableListOf<EntryViewModel>()

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    /** VM work (store reads, dictionary lookups) resumes on Main: finish it before Main is swapped back. */
    @After fun tearDown() {
        runBlocking { vms.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        Dispatchers.resetMain()
    }

    private fun EntryViewModel.tracked() = also { vms += it }

    private fun word(text: String, translation: String? = null): ToriId = runBlocking {
        s.store.capture(CaptureInput(text, T0, senses = listOfNotNull(translation?.let { NewSense(it, null) })))
    }

    /** No dictionary unless a test needs it: its lookups run on IO and could outlive the test. */
    private suspend fun open(id: ToriId, editOnly: Boolean = false, dictionary: BundledDictionary? = null): EntryViewModel = EntryViewModel(s.store, deletion, id, CompletableDeferred(dictionary), editOnly, now = { s.ms }).tracked().also { vm -> vm.ui.first { it.detail != null } }

    private suspend fun EntryViewModel.edit(f: (EntryDraft) -> EntryDraft) {
        edit()
        change(f(ui.value.draft!!))
        save()
    }

    @Test fun editSavesTextMeaningsSentenceAndTags() = runBlocking {
        val run = word("run", "бежать")
        val vm = open(run)
        vm.edit { d ->
            d.copy(
                text = "Run away",
                meanings = listOf(EntryDraft.Meaning(translation = "убегать")) + d.meanings.map { it.copy(definition = "move fast") },
                sentences = listOf(EntryDraft.Sentence(text = "Don't run away.", source = "Film")),
                tags = listOf("verbs"),
            )
        }
        val e = vm.ui.first { it.draft == null && it.detail?.text == "Run away" }.detail!!
        assertEquals(listOf("убегать", "бежать"), e.senses.map { it.translation })
        assertEquals(listOf(null, "move fast"), e.senses.map { it.definition })
        assertEquals("Don't run away.", e.contexts.single().sentence)
        assertEquals("Film", e.contexts.single().sourceTitle)
        assertEquals(listOf("verbs"), e.tags.map { it.name })
        assertTrue(!vm.ui.value.closed)
    }

    @Test fun duplicateTextAsksToMerge() = runBlocking {
        val run = word("run", "бежать")
        word("walk", "ходить")
        val vm = open(run)
        vm.edit { it.copy(text = " WALK ") }
        assertEquals("WALK", vm.ui.first { it.mergeTarget != null }.mergeTarget)
        assertNotNull(vm.ui.value.draft)
        assertEquals("run", s.store.read { it.entry(run) }!!.text)

        vm.save(merge = true)
        val e = vm.ui.first { it.draft == null && it.detail?.senses?.size == 2 }.detail!!
        assertEquals(setOf("бежать", "ходить"), e.senses.map { it.translation }.toSet())
        assertNull(vm.ui.value.mergeTarget)
    }

    @Test fun tryAgainRunsOnceAndFollowsRetrying() = runBlocking {
        val walk = word("walk")
        val retrying = MutableStateFlow(emptySet<ToriId>())
        val calls = mutableListOf<ToriId>()
        val vm = EntryViewModel(s.store, deletion, walk, CompletableDeferred(null), retrying = retrying, tryAgain = {
            calls += it
            retrying.value = setOf(it)
        }, now = { s.ms }).tracked()
        vm.ui.first { it.detail != null }
        vm.tryAgain()
        vm.ui.first { it.retrying }
        vm.tryAgain() // disabled while running
        assertEquals(listOf(walk), calls)
        retrying.value = emptySet()
        vm.ui.first { !it.retrying }
        Unit
    }

    @Test fun statusChanges() = runBlocking {
        val run = word("run", "бежать")
        val vm = open(run)
        vm.setStatus(EntryStatus.KNOWN)
        vm.ui.first { it.detail?.status == EntryStatus.KNOWN }
        vm.setStatus(EntryStatus.PAUSED)
        vm.ui.first { it.detail?.status == EntryStatus.PAUSED }
        vm.setStatus(EntryStatus.ACTIVE)
        vm.ui.first { it.detail?.status == EntryStatus.ACTIVE }
        Unit
    }

    @Test fun deleteHidesClosesAndUndoKeeps() = runBlocking {
        val run = word("run")
        val vm = open(run)
        vm.delete()
        assertTrue(vm.ui.value.closed)
        // The read pipeline resumes on Room's thread, so the hidden state lands asynchronously.
        withTimeout(5_000) { vm.ui.first { it.detail == null } }
        assertEquals(setOf(run), deletion.hidden.value)

        deletion.undo()
        vm.ui.first { it.detail != null }
        assertTrue(!vm.ui.value.deletedElsewhere)

        vm.delete()
        deletion.commit()
        withTimeout(5_000) { while (s.store.read { it.entry(run) } != null) delay(10) }
        assertTrue(!vm.ui.value.deletedElsewhere)
    }

    @Test fun editOnlyOpensInEditAndClosesOnCancel() = runBlocking {
        val vm = open(word("run"), editOnly = true)
        assertNotNull(vm.ui.value.draft)
        vm.change(vm.ui.value.draft!!.copy(note = "x"))
        vm.cancelEdit()
        assertTrue(vm.ui.value.confirmDiscard)
        vm.discard()
        assertTrue(vm.ui.value.closed)
    }

    @Test fun suggestedMeaningsAreOfferedUntilTheWordHasThem() = runBlocking {
        val look = word("look")
        val vm = open(look, dictionary = sampleDictionary)
        val offered = vm.ui.first { it.suggestions.isNotEmpty() }.offered
        assertEquals(vm.ui.value.suggestions, offered)

        // Read mode Add: saved at once with its provenance, then no longer offered.
        vm.addSuggested(offered[0])
        val e = vm.ui.first { it.detail!!.senses.isNotEmpty() }
        assertEquals(SenseSource.WIKTIONARY, e.detail!!.senses.single().translationSource)
        assertEquals(offered.drop(1), e.offered)

        // Add meaning opens edit without a blank row while suggestions remain; ⊕ / ⊖ move a variant in and out.
        vm.edit(addMeaning = true)
        val d = vm.ui.value.draft!!
        assertEquals(1, d.meanings.size)
        vm.change(d.copy(meanings = d.meanings + EntryDraft.Meaning(offered[1])))
        assertEquals(offered.drop(2), vm.ui.value.unused)
        vm.change(d)
        assertEquals(offered.drop(1), vm.ui.value.unused)
    }

    @Test fun addMeaningAddsABlankRowWithoutSuggestions() = runBlocking {
        val vm = open(word("walk"), dictionary = sampleDictionary)
        vm.edit(addMeaning = true)
        assertEquals(listOf(EntryDraft.Meaning()), vm.ui.value.draft!!.meanings)
    }

    @Test fun relatedWordsAddAndHide() = runBlocking {
        val vm = open(word("look"), dictionary = sampleDictionary)
        val related = vm.related
        val items = related.state.first { it.items.isNotEmpty() }.items
        assertEquals(listOf("so", "see", "well", "look after", "look for"), items.map { it.text })
        related.hide(items[0])
        assertEquals(listOf("see", "well", "look after", "look for"), related.state.value.visible.map { it.text })
        related.add(items[1])
        related.state.first { st -> st.items.single { it.text == "see" }.saved }
        val see = s.store.read { r -> r.entry(r.entryId(matching = "see")!!) }!!
        assertEquals(items[1].variant!!.translation, see.senses.single().translation)
        assertEquals(SenseSource.WIKTIONARY, see.senses.single().translationSource)
        assertEquals("look", see.contexts.single().sourceTitle)
        assertNull(see.contexts.single().sentence)
        assertFalse(related.state.value.allSaved)
        items.drop(2).forEach(related::add)
        assertTrue(related.state.first { it.allSaved }.allSaved)
    }
}
