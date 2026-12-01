package com.toriwords.enrichment

import androidx.test.core.app.ApplicationProvider
import com.toriwords.core.ToriId
import com.toriwords.store.CaptureInput
import com.toriwords.store.EntryDetail
import com.toriwords.store.NewSense
import com.toriwords.store.SenseSource
import com.toriwords.store.ToriStore
import com.toriwords.store.TranslationState
import com.toriwords.store.capture
import com.toriwords.store.editSense
import com.toriwords.store.entry
import com.toriwords.store.launch
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class EnrichmentOrchestratorTest {
    private var ms = 1_762_776_000_000L
    private val store = ToriStore.inMemory(ApplicationProvider.getApplicationContext()) { ms }.also {
        runBlocking { it.launch(Files.createTempDirectory("enrich").resolve("marker").toFile(), "Pixel") }
    }

    private class Dict(val hits: Map<String, List<DictionaryHeadword>>) : DictionaryLookup {
        override suspend fun version() = "2026.11.1"
        override suspend fun lookup(key: String) = hits[key].orEmpty()
    }

    private class Mt(var ready: Boolean = true, var answer: () -> String? = { "перевод" }) : MachineTranslator {
        var calls = 0
        var gate: CompletableDeferred<Unit>? = null
        override suspend fun isReady() = ready
        override suspend fun translate(text: String): String? {
            calls++
            gate?.await()
            return answer()
        }
    }

    private val run = DictionaryHeadword(
        "run",
        "run",
        "verb",
        "/rʌn/",
        listOf(DictionarySense(0, "move fast", listOf("бежать", "бегать")), DictionarySense(1, "manage", listOf("управлять"))),
    )

    private fun save(text: String) = runBlocking { store.capture(CaptureInput(text, ms)) }
    private fun entry(id: ToriId): EntryDetail = runBlocking { store.read { it.entry(id) }!! }
    private fun status(id: ToriId) = runBlocking { store.read { it.sql.text("SELECT enrichment_status FROM entry WHERE id = ?", id) } }
    private fun attempts(id: ToriId) = runBlocking { store.read { it.sql.long("SELECT enrich_attempts FROM entry WHERE id = ?", id) } }

    @Test fun dictionaryFillIsAutomaticAndFlagged() = runBlocking {
        val e = save("run")
        val o = EnrichmentOrchestrator(store, Dict(mapOf("run" to listOf(run))), Mt()) { ms }
        assertEquals(1, o.runPending().filled)
        val d = entry(e)
        val s = d.senses.single()
        assertEquals(ToriId.autoSense(e, 0), s.id)
        assertEquals("бежать", s.translation)
        assertEquals(SenseSource.WIKTIONARY, s.translationSource)
        assertEquals(false, s.translationByUser)
        assertTrue(d.needsCheck)
        assertEquals("done", status(e))
        assertEquals("/rʌn/", d.ipa)
        assertEquals("2026.11.1", store.read { it.sql.text("SELECT dict_version FROM sense WHERE id = ?", s.id) })
    }

    @Test fun machineFillWhenNoHit() = runBlocking {
        val e = save("thorough")
        val mt = Mt()
        EnrichmentOrchestrator(store, null, mt) { ms }.runPending()
        val s = entry(e).senses.single()
        assertEquals("перевод", s.translation)
        assertEquals(SenseSource.MT_MLKIT, s.translationSource)
        assertTrue(entry(e).needsCheck)
    }

    @Test fun modelMissingStaysPendingWithoutAttempt() = runBlocking {
        val e = save("thorough")
        val mt = Mt(ready = false)
        val r = EnrichmentOrchestrator(store, null, mt) { ms }.runPending()
        assertEquals(1, r.deferred)
        assertEquals(0, mt.calls)
        assertEquals("pending", status(e))
        assertEquals(0L, attempts(e))
        assertEquals(TranslationState.Pending, entry(e).translation)
    }

    @Test fun threeFailuresWithBackoffThenTryAgain() = runBlocking {
        val e = save("thorough")
        val mt = Mt(answer = { "" })
        val o = EnrichmentOrchestrator(store, null, mt) { ms }
        o.runPending()
        assertEquals(1L, attempts(e))
        // A second foreground trigger inside the backoff does not use up an attempt.
        o.runPending()
        assertEquals(1, mt.calls)
        ms += 60_000
        o.runPending()
        assertEquals(2L, attempts(e))
        ms += 119_000
        o.runPending()
        assertEquals(2, mt.calls)
        ms += 1_000
        o.runPending()
        assertEquals("unavailable", status(e))
        assertEquals(TranslationState.NotFound, entry(e).translation)
        mt.answer = { "тщательный" }
        assertEquals(1, o.tryAgain(e).filled)
        assertEquals("тщательный", entry(e).senses.single().translation)
        assertEquals("done", status(e))
        assertEquals(emptySet<ToriId>(), o.retrying.value)
    }

    @Test fun retryUnavailableAfterModelDownload() = runBlocking {
        val e = save("thorough")
        val mt = Mt(ready = true, answer = { null })
        val o = EnrichmentOrchestrator(store, null, mt) { ms }
        repeat(3) {
            o.runPending()
            ms += 3_600_000
        }
        assertEquals("unavailable", status(e))
        mt.answer = { "тщательный" }
        o.retryUnavailable()
        assertEquals("тщательный", entry(e).senses.single().translation)
    }

    @Test fun noPlayServicesGoesUnavailableAtOnceButDictionaryStillFills() = runBlocking {
        val a = save("thorough")
        val b = save("run")
        EnrichmentOrchestrator(store, Dict(mapOf("run" to listOf(run))), translator = null) { ms }.runPending()
        assertEquals("unavailable", status(a))
        assertEquals("done", status(b))
    }

    @Test fun userClearedTranslationStaysEmpty() = runBlocking {
        val e = save("run")
        val o = EnrichmentOrchestrator(store, Dict(mapOf("run" to listOf(run))), Mt()) { ms }
        o.runPending()
        store.editSense(ToriId.autoSense(e, 0), "", null, null)
        o.tryAgain(e)
        assertEquals("", entry(e).senses.single().translation)
    }

    @Test fun triggerDuringRunningPassRerunsIt() = runBlocking {
        val a = save("thorough")
        val mt = Mt()
        val gate = CompletableDeferred<Unit>()
        mt.gate = gate
        val o = EnrichmentOrchestrator(store, null, mt) { ms }
        val first = async { o.runPending() }
        while (mt.calls == 0) kotlinx.coroutines.yield()
        val b = save("meticulous")
        assertEquals(EnrichmentOrchestrator.RunSummary(), o.runPending()) // coalesced into the running pass
        gate.complete(Unit)
        assertEquals(2, first.await().filled)
        assertEquals("done", status(a))
        assertEquals("done", status(b))
    }

    @Test fun waitingCallerReturnsAfterTheRunningPass() = runBlocking {
        val a = save("thorough")
        val mt = Mt()
        val gate = CompletableDeferred<Unit>()
        mt.gate = gate
        val o = EnrichmentOrchestrator(store, null, mt) { ms }
        val first = async { o.runPending() }
        while (mt.calls == 0) kotlinx.coroutines.yield()
        val b = save("meticulous")
        val waiting = async { o.runPending(wait = true) }
        kotlinx.coroutines.yield()
        assertEquals(false, waiting.isCompleted)
        gate.complete(Unit)
        first.await()
        waiting.await()
        assertEquals("done", status(a))
        assertEquals("done", status(b))
    }

    @Test fun suggestionsDedupeAndAppendNewMachineVariant() {
        val hw = run.copy(senses = run.senses + DictionarySense(null, null, listOf("Бежать ", "мчаться")))
        val list = Suggestions.build(listOf(hw), "v", machine = " бегать ")
        assertEquals(listOf("бежать", "бегать", "управлять", "мчаться"), list.map { it.translation })
        assertEquals(listOf(0, 0, 1, null), list.map { it.dictSenseOrdinal })
        assertEquals(NewSense("новое", source = SenseSource.MT_MLKIT), Suggestions.build(listOf(hw), "v", "новое").last())
    }
}
