package com.toriwords.app

import com.toriwords.core.HomeState
import com.toriwords.store.CaptureInput
import com.toriwords.store.EntryStatus
import com.toriwords.store.capture
import com.toriwords.store.entry
import com.toriwords.store.entryId
import com.toriwords.store.setStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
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

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AddViewModelTest {
    private val s = TestStore()
    private val vm by lazy { AddViewModel(s.store, now = { s.ms }) } // after setMain

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private suspend fun preview(text: String): AddViewModel.Preview {
        vm.onText(text)
        vm.next()
        return vm.ui.first { it.preview != null }.preview!!
    }

    private suspend fun save(p: AddViewModel.Preview) {
        vm.edit(p)
        vm.save()
        vm.ui.first { it.preview == null && it.saved != null }
    }

    private suspend fun cards(word: String): Long = s.store.read { r ->
        val id = r.entryId(matching = word)!!
        r.sql.long("SELECT count(*) FROM card WHERE entry_id = ?", id)!!
    }

    @Test fun saveWithTranslationCreatesCards() = runBlocking {
        save(preview("  Take off ").copy(translation = "взлетать", sentence = "The plane took off.", source = "News", tags = listOf("Travel")))
        val ui = vm.ui.value
        assertEquals("Take off", ui.saved)
        assertEquals("", ui.text)
        val e = s.store.read { r -> r.entry(r.entryId(matching = "take off")!!) }!!
        assertEquals(listOf("взлетать"), e.senses.map { it.translation })
        assertEquals("News", e.contexts.single().sourceTitle)
        assertEquals(listOf("Travel"), e.tags.map { it.name })
        assertTrue(cards("take off") > 0)
    }

    @Test fun saveWithoutTranslationNeedsOne() = runBlocking {
        save(preview("walk"))
        assertEquals(0L, cards("walk"))
        val home = HomeViewModel(s.store, now = { s.ms }, utcOffsetMin = { 0 })
        val ui = home.state.first { it != null }!!
        assertEquals(HomeState.NONE_REVIEWABLE, ui.state)
        assertEquals(1, ui.needsTranslation)
    }

    @Test fun duplicateShowsTheExistingWord() = runBlocking {
        val run = s.store.capture(CaptureInput("run", T0))
        vm.onText("ru")
        assertEquals(listOf(run), vm.ui.first { it.matches.isNotEmpty() }.matches.map { it.id })

        assertNull(preview("walk").existing)
        vm.closePreview()
        assertEquals("walk", vm.ui.value.text)

        s.store.setStatus(listOf(run), EntryStatus.KNOWN)
        val p = preview("RUN")
        assertEquals(AddViewModel.Existing(run, EntryStatus.KNOWN), p.existing)
        save(p.copy(resume = true))
        assertEquals(EntryStatus.ACTIVE, s.store.read { it.entry(run) }!!.status)
    }
}
