package com.toriwords.app

import com.toriwords.core.Highlight
import com.toriwords.core.HomeState
import com.toriwords.core.TextKey
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.store.CaptureInput
import com.toriwords.store.EntryStatus
import com.toriwords.store.NewSense
import com.toriwords.store.SenseSource
import com.toriwords.store.capture
import com.toriwords.store.entry
import com.toriwords.store.entryId
import com.toriwords.store.setStatus
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AddViewModelTest {
    @get:Rule val main = MainRule()

    private val s = TestStore()
    private var fills = 0
    private val vm by lazy { main.track(AddViewModel(s.store, CompletableDeferred(sampleDictionary), fillPending = { fills++ }, now = { s.ms })) } // after setMain

    private suspend fun preview(text: String): AddViewModel.Preview {
        vm.onText(text)
        vm.next()
        return vm.ui.first { it.preview?.loading == false }.preview!!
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

    @Test fun saveWithTranslationCreatesCards() = runTimed {
        save(preview("  Take off ").copy(translation = "взлетать", sentence = "The plane took off.", source = "News", tags = listOf("Travel")))
        val ui = vm.ui.value
        assertEquals("Take off", ui.saved)
        assertEquals("", ui.text)
        val e = s.store.read { r -> r.entry(r.entryId(matching = "take off")!!) }!!
        assertEquals(listOf("взлетать"), e.senses.map { it.translation })
        assertEquals("News", e.contexts.single().sourceTitle)
        assertEquals(listOf("Travel"), e.tags.map { it.name })
        assertTrue(cards("take off") > 0)
        assertEquals(0, fills)
    }

    @Test fun saveWithoutTranslationNeedsOne() = runTimed {
        save(preview("walk").copy(definition = "move on foot"))
        assertEquals(1, fills)
        assertEquals(0L, cards("walk"))
        val home = main.track(HomeViewModel(s.store, now = { s.ms }, utcOffsetMin = { 0 }))
        val ui = home.state.first { it != null }!!
        assertEquals(HomeState.NONE_REVIEWABLE, ui.state)
        assertEquals(1, ui.needsTranslation)
    }

    @Test fun duplicateShowsTheExistingWord() = runTimed {
        val run = s.store.capture(CaptureInput("run", T0))
        vm.onText("ru")
        assertEquals(run, vm.ui.first { it.completions.isNotEmpty() }.completions.first().entry)

        assertNull(preview("walk").existing)
        vm.closePreview()
        assertEquals("walk", vm.ui.value.text)

        s.store.setStatus(listOf(run), EntryStatus.KNOWN)
        val p = preview("RUN")
        assertEquals(PreviewLookup.Existing(run, EntryStatus.KNOWN), p.existing)
        save(p.copy(resume = true))
        assertEquals(EntryStatus.ACTIVE, s.store.read { it.entry(run) }!!.status)
    }

    @Test fun dictionaryReadyAfterTheViewModelStillSuggests() = runTimed {
        val late = CompletableDeferred<BundledDictionary?>()
        val vm = main.track(AddViewModel(s.store, late, now = { s.ms }))
        vm.onText("run")
        vm.next()
        assertTrue(vm.ui.value.preview!!.loading)
        assertTrue(vm.ui.value.completions.isEmpty())
        late.complete(sampleDictionary)
        val p = vm.ui.first { it.preview?.loading == false }.preview!!
        assertTrue(p.choices.size > 1)
        assertEquals(listOf(true) + List(p.choices.size - 1) { false }, p.choices.map { it.checked })
        assertEquals("/ɹʌn/", p.ipa)
        assertTrue(vm.ui.first { it.completions.isNotEmpty() }.completions.any { it.text == "run" })
    }

    @Test fun englishAutocompleteListsVocabularyFirst() = runTimed {
        val look = s.store.capture(CaptureInput("look", T0, senses = listOf(NewSense("смотреть"))))
        vm.onText("lo")
        val rows = vm.ui.first { it.completions.size > 1 }.completions
        assertEquals(look, rows.first().entry)
        assertEquals("смотреть", rows.first().translation)
        assertEquals(AddViewModel.TOTAL, rows.size)
        assertEquals(rows.size, rows.map { TextKey.matchKey(it.text) }.toSet().size)
        assertTrue(rows.drop(1).all { it.entry == null && it.partOfSpeech != null })
    }

    @Test fun russianInputGivesReverseRows() = runTimed {
        vm.onText("жжжж")
        val none = vm.ui.first { it.russian }
        assertTrue(none.completions.isEmpty())
        vm.onText("дом")
        val rows = vm.ui.first { it.russian && it.completions.isNotEmpty() }.completions
        assertTrue(rows.any { it.text == "house" && it.translation!!.lowercase().contains("дом") })
    }

    @Test fun sentenceChipsPickTheWordAndKeepTheSentence() = runTimed {
        val text = "She looked after her little brother yesterday."
        vm.onText(text)
        val ui = vm.ui.first { it.phrases.isNotEmpty() }
        assertEquals(listOf("She", "looked", "after", "her", "little", "brother", "yesterday"), ui.chips)
        assertEquals(listOf("look after"), ui.phrases)
        assertTrue(ui.completions.isEmpty())
        vm.pickChips(1, 2)
        val p = vm.ui.first { it.preview?.loading == false }.preview!!
        assertEquals("looked after", p.term)
        assertEquals(text, p.sentence)
        assertEquals(listOf("look after"), p.phrases)
        vm.togglePhrase("look after")
        val picked = vm.ui.first { it.preview?.let { q -> q.term == "look after" && !q.loading } == true }.preview!!
        assertTrue(picked.choices.isNotEmpty())
        // Saved as the phrase, the sentence is highlighted where the picked words occur.
        assertEquals(Highlight(4, 12), picked.captureInput(T0).highlight)
        vm.togglePhrase("look after")
        assertEquals("looked after", vm.ui.first { it.preview?.let { q -> q.term == "looked after" && !q.loading } == true }.preview!!.term)
    }

    @Test fun baseFormIsPreselectedAndTypedFormAvailable() = runTimed {
        val p = preview("ran")
        assertEquals(PreviewLookup.Forms("run", "ran"), p.forms)
        assertEquals("run", p.term)
        assertTrue(p.choices.isNotEmpty())
        // Saved as the base form, a typed sentence is highlighted where the typed form occurs.
        assertEquals(Highlight(4, 3), p.copy(sentence = "She ran home.").captureInput(T0).highlight)
        vm.useForm("ran")
        val typed = vm.ui.first { it.preview?.let { q -> q.term == "ran" && !q.loading } == true }.preview!!
        assertTrue(typed.choices.isEmpty())
    }

    @Test fun savedVariantKeepsProvenanceIpaAndShowsRelated() = runTimed {
        val p = preview("look")
        val checked = p.choices.single { it.checked }
        vm.toggle(p.choices[1])
        save(vm.ui.value.preview!!.copy(translation = "глядеть"))
        val e = s.store.read { r -> r.entry(r.entryId(matching = "look")!!) }!!
        assertEquals(listOf(checked.sense.translation, p.choices[1].sense.translation, "глядеть"), e.senses.map { it.translation })
        assertEquals(listOf(SenseSource.WIKTIONARY, SenseSource.WIKTIONARY, SenseSource.USER), e.senses.map { it.translationSource })
        assertEquals("/lʊk/", e.ipa)
        val related = vm.related.state.first { it.items.isNotEmpty() }
        assertEquals("look", related.word)
        assertEquals(listOf("so", "see", "well", "look after", "look for"), related.items.map { it.text })

        // A saved word: existing meanings checked and disabled, nothing new preselected.
        val again = preview("look")
        assertEquals(3, again.choices.count { it.existing && it.checked })
        assertTrue(again.choices.none { !it.existing && it.checked })
    }
}
