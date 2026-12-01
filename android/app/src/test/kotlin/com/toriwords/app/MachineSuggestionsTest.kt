package com.toriwords.app

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.enrichment.EnrichmentOrchestrator
import com.toriwords.enrichment.MachineTranslator
import com.toriwords.store.CaptureInput
import com.toriwords.store.SenseSource
import com.toriwords.store.capture
import com.toriwords.store.entry
import com.toriwords.store.entryId
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** ML Kit's variant on Add and Entry, the sentence help, and the dictionary behind background fills. */
@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class MachineSuggestionsTest {
    private class Mt(var ready: Boolean = true, val answers: Map<String, String> = emptyMap()) : MachineTranslator {
        val asked = mutableListOf<String>()
        var gate: CompletableDeferred<Unit>? = null

        override suspend fun isReady() = ready

        override suspend fun translate(text: String): String? {
            asked += text
            gate?.await()
            return answers[text]
        }
    }

    private val s = TestStore()
    private val main = UnconfinedTestDispatcher()
    private var mt = Mt()
    private val vm by lazy { AddViewModel(s.store, CompletableDeferred(sampleDictionary), translator = mt, now = { s.ms }) } // after setMain

    private fun t(block: suspend () -> Unit) = runBlocking { withTimeout(15_000) { block() } }

    @Before fun setUp() = Dispatchers.setMain(main)

    @After fun tearDown() = Dispatchers.resetMain()

    private suspend fun preview(text: String): AddViewModel.Preview {
        vm.onText(text)
        vm.next()
        return vm.ui.first { p -> p.preview?.let { !it.loading && !it.machinePending } == true }.preview!!
    }

    @Test fun dictionaryMissMakesTheMachineVariantTheMainOneAndSavesItsSource() = t {
        mt = Mt(answers = mapOf("blorptastic" to "блорп"))
        val p = preview("blorptastic")
        val c = p.choices.single()
        assertEquals("блорп", c.sense.translation)
        assertEquals(SenseSource.MT_MLKIT, c.sense.source)
        assertTrue(c.checked)
        vm.save()
        vm.ui.first { it.saved != null }
        val e = s.store.read { r -> r.entry(r.entryId(matching = "blorptastic")!!) }!!
        assertEquals(SenseSource.MT_MLKIT, e.senses.single().translationSource)
    }

    @Test fun machineEqualToADictionaryVariantIsShownOnce() = t {
        val first = sampleDictionary.variants("look").first().translation
        mt = Mt(answers = mapOf("look" to first))
        val p = preview("look")
        assertEquals(1, p.choices.count { it.sense.translation == first })
        assertTrue(p.choices.none { it.sense.source == SenseSource.MT_MLKIT })
    }

    @Test fun differingMachineVariantIsAppendedLastUnchecked() = t {
        mt = Mt(answers = mapOf("look" to "зырить"))
        val p = preview("look")
        val last = p.choices.last()
        assertEquals("зырить", last.sense.translation)
        assertEquals(SenseSource.MT_MLKIT, last.sense.source)
        assertFalse(last.checked)
        assertTrue(p.choices.first().checked)
    }

    @Test fun modelNotDownloadedGivesNoMachineVariantAndNoCall() = t {
        mt = Mt(ready = false, answers = mapOf("blorptastic" to "блорп"))
        val p = preview("blorptastic")
        assertTrue(p.choices.isEmpty())
        assertTrue(mt.asked.isEmpty())
    }

    @Test fun dictionaryChoicesShowBeforeASlowMachineAndTheMissWaitsForIt() = t {
        mt = Mt(answers = mapOf("look" to "зырить", "blorptastic" to "блорп")).apply { gate = CompletableDeferred() }
        vm.onText("look")
        vm.next()
        val early = vm.ui.first { it.preview?.loading == false }.preview!!
        assertTrue(early.machinePending)
        assertTrue(early.choices.isNotEmpty())
        assertTrue(early.choices.none { it.sense.source == SenseSource.MT_MLKIT })

        // A miss keeps the progress (no "no suggestions" line) until ML Kit answers.
        vm.closePreview()
        vm.onText("blorptastic")
        vm.next()
        val miss = vm.ui.first { it.preview?.term == "blorptastic" && it.preview?.loading == false }.preview!!
        assertTrue(miss.machinePending && miss.choices.isEmpty())
        mt.gate!!.complete(Unit)
        assertEquals("блорп", vm.ui.first { it.preview?.machinePending == false }.preview!!.choices.single().sense.translation)
    }

    @Test fun sentenceHelpAfter600MsClearedOnEmptyCloseAndNewWord() = t {
        val sentence = "I took a look at it."
        mt = Mt(answers = mapOf(sentence to "Я взглянул на это."))
        val p = preview("look")
        vm.edit(p.copy(sentence = sentence))
        main.scheduler.advanceTimeBy(599)
        main.scheduler.runCurrent()
        assertNull(vm.ui.value.preview!!.sentenceHelp)
        main.scheduler.advanceTimeBy(2)
        main.scheduler.runCurrent()
        assertEquals("Я взглянул на это.", vm.ui.first { it.preview?.sentenceHelp != null }.preview!!.sentenceHelp)

        // A field edit keeps it; never part of what is saved.
        vm.edit(vm.ui.value.preview!!.copy(translation = "взгляд"))
        assertEquals("Я взглянул на это.", vm.ui.value.preview!!.sentenceHelp)
        assertNull(vm.ui.value.preview!!.captureInput(T0).senses.firstOrNull { it.translation == "Я взглянул на это." })

        vm.edit(vm.ui.value.preview!!.copy(sentence = ""))
        assertNull(vm.ui.value.preview!!.sentenceHelp)

        // Closing, or opening another word, cancels a pending translation: nothing arrives late.
        vm.edit(vm.ui.value.preview!!.copy(sentence = sentence))
        vm.closePreview()
        preview("look")
        main.scheduler.advanceTimeBy(1_000)
        main.scheduler.runCurrent()
        assertNull(vm.ui.value.preview!!.sentenceHelp)
        assertEquals(1, mt.asked.count { it == sentence })
    }

    @Test fun entrySuggestsTheMachineVariantAndAddSavesItsSource() = t {
        mt = Mt(answers = mapOf("look" to "зырить"))
        val id = s.store.capture(CaptureInput("look", T0))
        val entry = EntryViewModel(
            s.store,
            PendingDeletion(s.store, CoroutineScope(Dispatchers.Default)),
            id,
            CompletableDeferred(sampleDictionary),
            translator = mt,
            now = { s.ms },
        )
        val offered = entry.ui.first { it.suggestions.isNotEmpty() }.offered
        val machine = offered.last()
        assertEquals("зырить", machine.translation)
        assertEquals(SenseSource.MT_MLKIT, machine.source)
        entry.addSuggested(machine)
        val e = entry.ui.first { it.detail?.senses?.isNotEmpty() == true }.detail!!
        assertEquals(SenseSource.MT_MLKIT, e.senses.single().translationSource)
    }

    @Test fun backgroundFillUsesTheBundledDictionaryFirst() = t {
        val id = s.store.capture(CaptureInput("look", T0))
        val missing = s.store.capture(CaptureInput("blorptastic", T0))
        val o = EnrichmentOrchestrator(s.store, BundledLookup(CompletableDeferred(sampleDictionary)), Mt(answers = mapOf("look" to "зырить"))) { s.ms }
        o.runPending()
        val sense = s.store.read { it.entry(id) }!!.senses.single()
        assertEquals(sampleDictionary.variants("look").first().translation, sense.translation)
        assertEquals(SenseSource.WIKTIONARY, sense.translationSource)
        assertTrue(s.store.read { it.entry(missing) }!!.senses.isEmpty())

        // No dictionary at all: no hits, no crash.
        val none = EnrichmentOrchestrator(s.store, BundledLookup(CompletableDeferred<BundledDictionary?>().apply { complete(null) }), null) { s.ms }
        assertEquals(0, none.runPending().filled)
    }

    @Test fun newDictionaryVersionRetriesUnavailableOnce() = t {
        val prefs = ApplicationProvider.getApplicationContext<Context>().getSharedPreferences("enrichment-test", Context.MODE_PRIVATE)
        var retries = 0
        retryIfDictionaryChanged(prefs, "2026.11.1") { retries++ }
        retryIfDictionaryChanged(prefs, "2026.11.1") { retries++ }
        assertEquals(1, retries)
        retryIfDictionaryChanged(prefs, "2026.12.1") { retries++ }
        assertEquals(2, retries)
    }
}
