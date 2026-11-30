package com.toriwords.app

import com.toriwords.core.ToriId
import com.toriwords.store.CaptureInput
import com.toriwords.store.EntryDraft
import com.toriwords.store.EntryStatus
import com.toriwords.store.NewSense
import com.toriwords.store.capture
import com.toriwords.store.entry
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

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private fun word(text: String, translation: String? = null): ToriId = runBlocking {
        s.store.capture(CaptureInput(text, T0, senses = listOfNotNull(translation?.let { NewSense(it, null) })))
    }

    private suspend fun open(id: ToriId, editOnly: Boolean = false): EntryViewModel =
        EntryViewModel(s.store, deletion, id, editOnly, now = { s.ms }).also { vm -> vm.ui.first { it.detail != null } }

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
        assertNull(vm.ui.value.detail)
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
}
