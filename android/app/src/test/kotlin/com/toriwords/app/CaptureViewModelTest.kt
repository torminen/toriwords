package com.toriwords.app

import androidx.lifecycle.SavedStateHandle
import com.toriwords.store.Row
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CaptureViewModelTest {
    private val s = TestStore()

    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    private var fills = 0
    private fun vm(r: CaptureRequest, handle: SavedStateHandle = SavedStateHandle()) = CaptureViewModel(s.store, r, handle, fillPending = { fills++ }, now = { s.ms })

    private suspend fun save(vm: CaptureViewModel) {
        vm.save()
        vm.ui.first { it.saved }
    }

    /** The one Entry with its Context and Source. */
    private suspend fun saved(): Row = s.store.read {
        it.sql.rows(
            """SELECT e.text, e.origin, e.enrichment_status, c.sentence, c.highlight_offset, c.highlight_length,
                      so.kind, so.url, so.title, so.app
               FROM entry e LEFT JOIN context c ON c.entry_id = e.id LEFT JOIN source so ON so.id = c.source_id""",
        ).single()
    }

    @Test fun selectedSentenceSavesChosenChipsWithSentenceAndApp() = runBlocking {
        val vm = vm(CaptureRequest("text_selection", "I was running late.\nThen the bus broke down and we had to walk.", app = "Chrome"))
        val ui = vm.ui.value
        assertEquals(listOf("I", "was", "running", "late", "Then", "the", "bus", "broke", "down", "and", "we", "had", "to", "walk"), ui.chips)
        assertEquals("Chrome", ui.sourceTitle)
        assertFalse(ui.canSave)
        vm.tapChip(7)
        vm.tapChip(8)
        assertEquals(7..8, vm.ui.value.chosen)
        save(vm)
        val r = saved()
        assertEquals("broke down", r.str("text"))
        assertEquals("text_selection", r.str("origin"))
        assertEquals("pending", r.str("enrichment_status"))
        assertEquals(1, fills)
        assertEquals("Then the bus broke down and we had to walk.", r.str("sentence"))
        assertEquals(13L, r.long("highlight_offset"))
        assertEquals(10L, r.long("highlight_length"))
        assertEquals("app", r.str("kind"))
        assertEquals("Chrome", r.str("app"))
        assertEquals("Chrome", r.str("title"))
    }

    @Test fun chipTaps() {
        val vm = vm(CaptureRequest("text_selection", "one two three four five six seven"))
        vm.tapChip(2)
        vm.tapChip(3)
        vm.tapChip(4)
        assertEquals(2..4, vm.ui.value.chosen)
        vm.tapChip(2)
        assertEquals(3..4, vm.ui.value.chosen)
        vm.tapChip(0)
        assertEquals(0..0, vm.ui.value.chosen)
        vm.tapChip(0)
        assertNull(vm.ui.value.chosen)
    }

    @Test fun shortSelectionIsTheTermWithTranslationAndTypedSentence() = runBlocking {
        val vm = vm(CaptureRequest("text_selection", " <i>serendipity</i> "))
        assertNull(vm.ui.value.chips)
        assertEquals("serendipity", vm.ui.value.term)
        vm.onTranslation("счастливая случайность")
        vm.onSentence("Pure serendipity, really.")
        save(vm)
        val r = saved()
        assertEquals("serendipity", r.str("text"))
        assertEquals("done", r.str("enrichment_status"))
        assertEquals(0, fills)
        assertEquals(5L, r.long("highlight_offset"))
        assertNull(r.str("kind")) // no app, no title: no Source
    }

    @Test fun linkOnlyShareKeepsWebSourceAndSourceOnlyContext() = runBlocking {
        val vm = vm(CaptureRequest("shared", "", url = "https://ex.com/a", title = null, app = "Chrome"))
        val ui = vm.ui.value
        assertTrue(ui.linkOnly)
        assertEquals("", ui.sourceTitle) // a URL share never stores the app name as the page title
        assertFalse(ui.canSave)
        vm.onTerm("hang")
        save(vm)
        val r = saved()
        assertEquals("shared", r.str("origin"))
        assertNull(r.str("sentence"))
        assertEquals("web", r.str("kind"))
        assertEquals("https://ex.com/a", r.str("url"))
        assertNull(r.str("title"))
        assertEquals("Chrome", r.str("app"))
    }

    @Test fun nonLatinCannotBeSavedUntilEdited() {
        val vm = vm(CaptureRequest("text_selection", "привет мир"))
        assertFalse(vm.ui.value.latin)
        assertFalse(vm.ui.value.canSave)
        vm.onTerm("hello")
        assertTrue(vm.ui.value.canSave)
    }

    @Test fun draftSurvivesRecreation() {
        val handle = SavedStateHandle()
        val r = CaptureRequest("text_selection", "one two three four five six seven")
        vm(r, handle).apply {
            tapChip(1)
            onTranslation("два")
        }
        val again = vm(r, handle).ui.value
        assertEquals(1..1, again.chosen)
        assertEquals("два", again.translation)
    }
}
