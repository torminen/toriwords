package com.toriwords.app

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.lifecycle.SavedStateHandle
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.enrichment.MachineTranslator
import com.toriwords.store.CaptureInput
import com.toriwords.store.EntryStatus
import com.toriwords.store.NewSense
import com.toriwords.store.Row
import com.toriwords.store.SenseSource
import com.toriwords.store.capture
import com.toriwords.store.entry
import com.toriwords.store.entryId
import com.toriwords.store.setStatus
import kotlinx.coroutines.CompletableDeferred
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
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class CaptureViewModelTest {
    private val s = TestStore()

    private val main = UnconfinedTestDispatcher()

    @Before fun setUp() = Dispatchers.setMain(main)

    @After fun tearDown() = Dispatchers.resetMain()

    @get:Rule val tmp = TemporaryFolder()
    private val sticky by lazy { CaptureSticky(PreferenceDataStoreFactory.create { File(tmp.root, "capture_sticky.preferences_pb") }) }

    /** ML Kit stand-in: [answer] for every text; [fail] throws from both calls. */
    private class Mt(var ready: Boolean = true, var fail: Boolean = false, var answer: (String) -> String? = { "перевод" }) : MachineTranslator {
        override suspend fun isReady(): Boolean = if (fail) error("ML Kit failed") else ready
        override suspend fun translate(text: String): String? = if (fail) error("ML Kit failed") else answer(text)
    }

    private var fills = 0
    private fun vm(
        r: CaptureRequest,
        handle: SavedStateHandle = SavedStateHandle(),
        dictionary: BundledDictionary? = null,
        mt: MachineTranslator? = null,
    ) = CaptureViewModel(s.store, r, handle, CompletableDeferred(dictionary), mt, sticky, fillPending = { fills++ }, now = { s.ms })

    private suspend fun loaded(vm: CaptureViewModel) = vm.ui.first { it.entryText != null && !it.loading }

    private suspend fun entry(word: String) = s.store.read { r -> r.entry(r.entryId(matching = word)!!) }!!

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

    @Test fun dictionaryVariantIsPreselectedAndSavedWithProvenance() = runBlocking {
        val vm = vm(CaptureRequest("text_selection", "look"), dictionary = sampleDictionary)
        val ui = loaded(vm)
        assertTrue(ui.choices.size > 1)
        assertEquals(listOf(true) + List(ui.choices.size - 1) { false }, ui.choices.map { it.checked })
        assertFalse(ui.pending)
        save(vm)
        val e = entry("look")
        assertEquals(listOf(ui.choices.first().sense.translation), e.senses.map { it.translation })
        assertEquals(listOf(SenseSource.WIKTIONARY), e.senses.map { it.translationSource })
        assertEquals("/lʊk/", e.ipa)
        assertEquals(0, fills)
    }

    @Test fun machineVariantIsTheMainSuggestionOnAMiss() = runBlocking {
        val vm = vm(CaptureRequest("text_selection", "flibbertigibbet"), dictionary = sampleDictionary, mt = Mt())
        val ui = loaded(vm)
        assertEquals(listOf("перевод"), ui.choices.map { it.sense.translation })
        assertTrue(ui.choices.single().checked)
        save(vm)
        assertEquals(listOf(SenseSource.MT_MLKIT), entry("flibbertigibbet").senses.map { it.translationSource })
    }

    @Test fun machineVariantOnAHitOnlyWhenItDiffers() = runBlocking {
        val first = loaded(vm(CaptureRequest("text_selection", "look"), dictionary = sampleDictionary)).choices
        val extra = loaded(vm(CaptureRequest("text_selection", "look"), dictionary = sampleDictionary, mt = Mt(answer = { "новое" }))).choices
        assertEquals(first.map { it.sense } + NewSense("новое", source = SenseSource.MT_MLKIT), extra.map { it.sense })
        assertFalse(extra.last().checked)
        val same = first.first().sense.translation!!
        assertEquals(first, loaded(vm(CaptureRequest("text_selection", "look"), dictionary = sampleDictionary, mt = Mt(answer = { same }))).choices)
    }

    @Test fun noMachineTranslationWhenTheModelIsMissingOrFails() = runBlocking {
        s.store.capture(CaptureInput("look", T0))
        for (mt in listOf(Mt(ready = false), Mt(fail = true))) {
            val vm = vm(CaptureRequest("text_selection", "I look at the sea every morning."), dictionary = sampleDictionary, mt = mt)
            vm.tapChip(1)
            val ui = loaded(vm)
            assertTrue(ui.choices.isNotEmpty())
            assertTrue(ui.choices.none { it.sense.translationSource() == SenseSource.MT_MLKIT })
            assertEquals(EntryStatus.ACTIVE, ui.existing!!.status)
            assertNull(ui.help)
        }
    }

    @Test fun sentenceHelpForChipsAndTypedSentence() = runBlocking {
        val chips = vm(CaptureRequest("text_selection", "I look at the sea every morning."), mt = Mt(answer = { "помощь: $it" }))
        assertEquals("помощь: I look at the sea every morning.", chips.ui.first { it.help != null }.help)
        val field = vm(CaptureRequest("text_selection", "look"), mt = Mt(answer = { "помощь: $it" }))
        field.onSentence("Look at me.")
        main.scheduler.advanceUntilIdle() // the 600 ms debounce
        assertEquals("помощь: Look at me.", field.ui.first { it.help != null }.help)
    }

    @Test fun saveAsBaseFormKeepsTheSentenceHighlight() = runBlocking {
        val vm = vm(CaptureRequest("text_selection", "She ran to the station yesterday."), dictionary = sampleDictionary)
        vm.tapChip(1)
        val ui = loaded(vm)
        assertEquals(PreviewLookup.Forms("run", "ran"), ui.forms)
        assertEquals("run", ui.entryText)
        save(vm)
        val r = saved()
        assertEquals("run", r.str("text"))
        assertEquals(4L, r.long("highlight_offset"))
        assertEquals(3L, r.long("highlight_length"))

        val typed = vm(CaptureRequest("text_selection", "ran"), dictionary = sampleDictionary)
        loaded(typed)
        typed.useForm("ran")
        assertEquals("ran", typed.ui.first { it.entryText == "ran" && !it.loading }.entryText)
    }

    @Test fun existingWordShowsTheBannerAndSaveAddsTheSentence() = runBlocking {
        val look = s.store.capture(CaptureInput("look", T0, senses = listOf(NewSense("смотреть"))))
        val vm = vm(CaptureRequest("text_selection", "Look"), dictionary = sampleDictionary)
        val ui = loaded(vm)
        assertEquals(PreviewLookup.Existing(look, EntryStatus.ACTIVE, listOf("смотреть")), ui.existing)
        assertTrue(ui.choices.none { it.checked || it.existing })
        vm.onSentence("Look at this.")
        save(vm)
        val e = entry("look")
        assertEquals(listOf("смотреть"), e.senses.map { it.translation })
        assertEquals("Look at this.", e.contexts.single { it.sentence != null }.sentence)
        assertEquals(1L, s.store.read { it.sql.long("SELECT count(*) FROM entry") })

        s.store.setStatus(listOf(look), EntryStatus.PAUSED)
        val paused = vm(CaptureRequest("text_selection", "look"), dictionary = sampleDictionary)
        assertEquals(EntryStatus.PAUSED, loaded(paused).existing!!.status)
        paused.onResume(true)
        save(paused)
        assertEquals(EntryStatus.ACTIVE, entry("look").status)
    }

    @Test fun stickyTitleAndTagsAreOfferedFor30Minutes() = runBlocking {
        val first = vm(CaptureRequest("text_selection", "serendipity", app = "Netflix"))
        first.onSourceTitle("The Bear S2E3")
        first.onTags(listOf("tv"))
        save(first)
        assertEquals(listOf("tv"), entry("serendipity").tags.map { it.name })

        s.ms += 29 * 60_000L
        val soon = vm(CaptureRequest("text_selection", "hello", app = "Netflix"))
        val offered = soon.ui.first { it.tags.isNotEmpty() }
        assertEquals("The Bear S2E3", offered.sourceTitle)
        assertEquals(listOf("tv"), offered.tagSuggestions)
        val shared = vm(CaptureRequest("shared", "hello", url = "https://ex.com/a", title = "Page"))
        assertEquals("Page", shared.ui.first { it.tags.isNotEmpty() }.sourceTitle)

        s.ms += 2 * 60_000L
        val late = vm(CaptureRequest("text_selection", "hello", app = "Netflix"))
        val expired = late.ui.first { it.tagSuggestions.isNotEmpty() }
        assertEquals("Netflix", expired.sourceTitle)
        assertTrue(expired.tags.isEmpty())
    }

    @Test fun tagSuggestionsIncludeLiveTags() = runBlocking {
        s.store.capture(CaptureInput("walk", T0, tags = listOf("Work")))
        val vm = vm(CaptureRequest("text_selection", "hello"))
        assertEquals(listOf("Work"), vm.ui.first { it.tagSuggestions.isNotEmpty() }.tagSuggestions)
    }

    @Test fun linkShareShowsAppAndDomainUnderTheTitle() {
        val ui = vm(CaptureRequest("shared", "", url = "https://www.ex.com/a", app = "Chrome")).ui.value
        assertEquals("Chrome · ex.com", ui.sourceLabel)
        assertEquals("", ui.sourceTitle)
        assertNull(vm(CaptureRequest("text_selection", "hello", app = "Chrome")).ui.value.sourceLabel)
    }

    @Test fun saveAsAndResumeSurviveRecreation() = runBlocking {
        val handle = SavedStateHandle()
        val typed = vm(CaptureRequest("text_selection", "ran"), handle, sampleDictionary)
        assertEquals("run", loaded(typed).entryText)
        typed.useForm("ran")
        typed.ui.first { it.entryText == "ran" && !it.loading }
        val again = vm(CaptureRequest("text_selection", "ran"), handle, sampleDictionary)
        val restored = again.ui.first { it.forms != null && !it.loading }
        assertEquals("ran", restored.entryText)

        val look = s.store.capture(CaptureInput("look", T0))
        s.store.setStatus(listOf(look), EntryStatus.PAUSED)
        val h2 = SavedStateHandle()
        val paused = vm(CaptureRequest("text_selection", "look"), h2, sampleDictionary)
        loaded(paused)
        paused.onResume(true)
        val back = vm(CaptureRequest("text_selection", "look"), h2, sampleDictionary)
        assertTrue(back.ui.first { it.existing != null && !it.loading }.resume)
        save(back)
        assertEquals(EntryStatus.ACTIVE, entry("look").status)
    }

    private fun NewSense.translationSource() = source
}
