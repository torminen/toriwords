package com.toriwords.store

import com.toriwords.core.CardDirection
import com.toriwords.core.Highlight
import com.toriwords.core.HomeState
import com.toriwords.core.Rating
import com.toriwords.core.ToriId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** Queue, Words list, Add matches, Entry edit operations and the change signal. */
@RunWith(RobolectricTestRunner::class)
class ReadsTest {
    private suspend fun TestStore.queue(extra: Int = 0) = store.read { it.dailyQueue(ms, 0, extra) }
    private suspend fun TestStore.words(q: WordsQuery) = store.read { it.words(q) }.map { it.text }
    private suspend fun TestStore.entry(id: ToriId) = store.read { it.entry(id) }!!

    @Test fun dailyQueueFromStore() = runBlocking {
        val s = TestStore()
        assertEquals(HomeState.EMPTY, s.queue().homeState)
        s.store.capture(CaptureInput("walk", T0))
        assertEquals(HomeState.NONE_REVIEWABLE, s.queue().homeState)

        val run = s.store.capture(CaptureInput("run", T0 + 1, senses = listOf(tr("бежать"))))
        val swim = s.store.capture(CaptureInput("swim", T0 + 2, senses = listOf(tr("плавать"))))
        var q = s.queue()
        assertEquals(HomeState.DUE, q.homeState)
        // One Card per Entry (sibling filter), oldest Entry first.
        assertEquals(listOf(ToriId.card(run, CardDirection.RECOGNITION), ToriId.card(swim, CardDirection.RECOGNITION)), q.new)

        s.store.commitAnswer(q.new[0], Rating.REMEMBERED, s.ms, 0, 1000)
        q = s.queue()
        assertEquals(listOf(ToriId.card(swim, CardDirection.RECOGNITION)), q.new)
        assertEquals(listOf(q.answeredToday.single()), listOf(ToriId.card(run, CardDirection.RECOGNITION)))
        assertEquals(1, q.introducedToday)

        s.store.setNewWordsPerDay(1)
        q = s.queue()
        assertEquals(0, q.newCount)
        assertTrue(q.canLearnMore)
        assertEquals(listOf(ToriId.card(swim, CardDirection.RECOGNITION)), s.queue(extra = 1).new)
        assertEquals(1, s.store.read { it.newWordsPerDay() })
        assertEquals(run, s.store.read { it.cardEntry(ToriId.card(run, CardDirection.RECALL)) })

        s.store.setStatus(listOf(swim), EntryStatus.PAUSED)
        s.ms += 86_400_000L * 30
        assertEquals(listOf(ToriId.card(run, CardDirection.RECOGNITION)), s.queue().reviews)
    }

    @Test fun progressCountsLiveData() = runBlocking {
        val s = TestStore()
        assertTrue(s.store.read { it.progress(s.ms, 0) }.isEmpty)
        val show = SourceInput(SourceInput.Kind.OTHER, title = "The Bear")
        val run = s.store.capture(CaptureInput("run", T0, senses = listOf(tr("бежать")), sentence = "Run!", source = show))
        s.store.capture(CaptureInput("swim", T0 + 1, senses = listOf(tr("плавать")), sentence = "Swim!", source = show))
        val known = s.store.capture(CaptureInput("go", T0 + 2, senses = listOf(tr("идти"))))
        val paused = s.store.capture(CaptureInput("eat", T0 + 3, senses = listOf(tr("есть"))))
        s.store.capture(CaptureInput("walk", T0 + 4))
        s.store.setStatus(listOf(known), EntryStatus.KNOWN)
        s.store.setStatus(listOf(paused), EntryStatus.PAUSED)
        s.store.commitAnswer(ToriId.card(run, CardDirection.RECOGNITION), Rating.REMEMBERED, s.ms, 0, 1000)
        s.store.setStatus(listOf(run), EntryStatus.ACTIVE) // a second write so the card cache is read back

        var p = s.store.read { it.progress(s.ms, 0) }
        assertFalse(p.isEmpty)
        assertEquals(1, p.today.cardsReviewed)
        assertEquals(1, p.today.newWordsIntroduced)
        // "walk" needs a translation: counted in no row.
        assertEquals(mapOf(WordStage.LEARNING to 1, WordStage.NEW to 1, WordStage.KNOWN to 1, WordStage.PAUSED to 1), p.vocabulary)
        assertEquals(1, p.activity.last())
        assertEquals(5, p.capturedPerWeek.last())
        assertEquals(listOf("The Bear" to 2), p.topSources.map { it.label to it.entryCount })

        // Deleted Entries and their reviews disappear from all numbers.
        s.store.deleteEntries(listOf(run))
        p = s.store.read { it.progress(s.ms, 0) }
        assertEquals(0, p.today.cardsReviewed)
        assertEquals(0, p.activity.sum())
        assertEquals(4, p.capturedPerWeek.sum())
        assertEquals(listOf("The Bear" to 1), p.topSources.map { it.label to it.entryCount })
        assertNull(p.vocabulary[WordStage.LEARNING])
    }

    @Test fun wordsSearchFiltersSortsAndStates() = runBlocking {
        val s = TestStore()
        val run = s.store.capture(CaptureInput("run", T0, senses = listOf(tr("бежать"))))
        s.store.capture(CaptureInput("take off", T0 + 1, senses = listOf(tr("снимать")), sentence = "She took off her coat."))
        s.store.capture(CaptureInput("fir", T0 + 2, senses = listOf(NewSense("ёлка", definition = "An evergreen tree"))))
        s.store.capture(CaptureInput("walk", T0 + 3))

        assertEquals(listOf("walk", "fir", "take off", "run"), s.words(WordsQuery()))
        assertEquals(listOf("fir", "run", "take off", "walk"), s.words(WordsQuery(sort = WordsQuery.Sort.ALPHABETICAL)))
        // Search: text, translation with ё → е, definition, sentence; case-insensitive.
        assertEquals(listOf("fir"), s.words(WordsQuery(search = "ЕЛКА")))
        assertEquals(listOf("fir"), s.words(WordsQuery(search = "evergreen")))
        assertEquals(listOf("take off"), s.words(WordsQuery(search = "COAT")))
        assertEquals(emptyList<String>(), s.words(WordsQuery(search = "%")))
        assertEquals(listOf("walk"), s.words(WordsQuery(filter = WordsQuery.Filter.NeedsTranslation)))
        assertEquals(listOf("take off"), s.words(WordsQuery(filter = WordsQuery.Filter.Phrases)))

        s.store.commitAnswer(ToriId.card(run, CardDirection.RECOGNITION), Rating.REMEMBERED, T0 + 10, 0, 1000)
        s.store.setStatus(listOf(run), EntryStatus.ACTIVE) // a second write so the card cache is read back
        assertEquals(listOf("run"), s.words(WordsQuery(filter = WordsQuery.Filter.Stage(WordStage.LEARNING))))
        assertEquals(listOf("fir", "take off"), s.words(WordsQuery(filter = WordsQuery.Filter.Stage(WordStage.NEW))))
        assertEquals("run", s.words(WordsQuery(sort = WordsQuery.Sort.NEXT_DUE)).first())
        assertEquals("walk", s.words(WordsQuery(sort = WordsQuery.Sort.NEXT_DUE)).last())

        val rows = s.store.read { it.words(WordsQuery()) }.associateBy { it.text }
        assertEquals(TranslationState.Pending, rows.getValue("walk").translation)
        assertEquals(WordStage.NEEDS_TRANSLATION, rows.getValue("walk").stage)
        assertEquals(TranslationState.Has("бежать"), rows.getValue("run").translation)
        assertTrue(rows.getValue("take off").isPhrase)

        val e = s.store.capture(CaptureInput("rest", T0, senses = listOf(tr("отдых")), tags = listOf("Home")))
        s.store.setStatus(listOf(e), EntryStatus.KNOWN)
        val home = s.store.read { it.allTags() }.single()
        assertEquals(listOf("rest"), s.words(WordsQuery(tags = setOf(home.id))))
        assertEquals(listOf("rest"), s.words(WordsQuery(filter = WordsQuery.Filter.Stage(WordStage.KNOWN))))
    }

    @Test fun tagCountsLiveEntriesPerTag() = runBlocking {
        val s = TestStore()
        val a = s.store.capture(CaptureInput("a", T0, tags = listOf("work", "home")))
        s.store.capture(CaptureInput("b", T0, tags = listOf("Work ")))
        val c = s.store.capture(CaptureInput("c", T0, tags = listOf("home")))
        s.store.deleteEntries(listOf(c))
        val tags = s.store.read { it.allTags() }.associate { it.name to it.id }
        s.store.untag(a, tags.getValue("home"))
        assertEquals(mapOf(tags.getValue("work") to 2), s.store.read { it.tagCounts() })
    }

    @Test fun addMatches() = runBlocking {
        val s = TestStore()
        val run = s.store.capture(CaptureInput("run", T0, senses = listOf(tr("бежать"))))
        s.store.capture(CaptureInput("run out", T0 + 1))
        s.store.capture(CaptureInput("rush", T0 + 2))
        assertEquals(listOf("run", "run out"), s.store.read { it.vocabularyMatches("RUN") }.map { it.text })
        assertEquals(run, s.store.read { it.entryId(matching = " RUN! ") })
        assertNull(s.store.read { it.entryId(matching = "ru") })
    }

    @Test fun contextAndSenseOperations() = runBlocking {
        val s = TestStore()
        val e = s.store.capture(CaptureInput("run", T0, senses = listOf(tr("бежать"), tr("управлять"))))
        val c = s.store.addContext(e, "I run daily.", Highlight(2, 3), SourceInput(SourceInput.Kind.OTHER, title = "Book"), T0)!!
        assertEquals("Book", s.entry(e).contexts.single().sourceTitle)
        s.store.deleteContext(c)
        assertTrue(s.entry(e).contexts.isEmpty())

        val (a, b) = s.entry(e).senses.map { it.id }
        s.store.moveSense(b, 0.5)
        assertEquals(listOf(b, a), s.entry(e).senses.map { it.id })
        s.store.deleteSense(b)
        assertEquals(listOf(a), s.entry(e).senses.map { it.id })
    }

    @Test fun entryDraftSavesInOneTransaction() = runBlocking {
        val s = TestStore()
        val e = s.store.capture(
            CaptureInput("run", T0, senses = listOf(tr("бежать"), tr("управлять")), sentence = "Old one.", tags = listOf("Work")),
        )
        s.store.capture(CaptureInput("walk", T0))
        val before = s.entry(e)
        val draft = EntryDraft(before)
        assertFalse(draft.copy(meanings = draft.meanings + EntryDraft.Meaning()).hasChanges(before))
        assertFalse(draft.copy(text = "бег").canSave)

        // Duplicate text: nothing written.
        val v = s.store.version.value
        assertTrue(s.store.save(draft.copy(text = "Walk", note = "x"), before) is KeyEditResult.Duplicate)
        assertNull(s.entry(e).note)

        val (first, second) = draft.meanings
        val edited = draft.copy(
            text = "  runs ",
            note = " fast ",
            meanings = listOf(EntryDraft.Meaning(translation = "мчаться"), first.copy(translation = "бегать")),
            sentences = listOf(EntryDraft.Sentence(text = "He runs fast.", source = "Story")),
            tags = listOf("Sport"),
        )
        assertTrue(edited.hasChanges(before))
        assertEquals(KeyEditResult.Saved, s.store.save(edited, before))
        assertEquals(v + 2, s.store.version.value) // the duplicate attempt and the save: one write each
        val after = s.entry(e)
        assertEquals("runs", after.text)
        assertEquals("fast", after.note)
        assertEquals(listOf("мчаться", "бегать"), after.senses.map { it.translation })
        assertFalse(second.sense in after.senses.map { it.id })
        val ctx = after.contexts.single()
        assertEquals("He runs fast.", ctx.sentence)
        assertEquals(Highlight(3, 4), ctx.highlight)
        assertEquals("Story", ctx.sourceTitle)
        assertEquals(listOf("Sport"), after.tags.map { it.name })
    }

    @Test fun pickedSuggestionKeepsProvenanceUnlessEdited() = runBlocking {
        val s = TestStore()
        val e = s.store.capture(CaptureInput("run", T0, ipa = "/ɹʌn/"))
        val before = s.entry(e)
        val dict = NewSense("бежать", "to move fast", "verb", SenseSource.WIKTIONARY, "2026.11.2", "run", 1)
        val draft = EntryDraft(before)
        s.store.save(
            draft.copy(meanings = listOf(EntryDraft.Meaning(dict), EntryDraft.Meaning(dict.copy(translation = "бегать")).copy(translation = "мчаться"))),
            before,
        )
        val rows = s.rows("SELECT translation, translation_src, definition_src, dict_version, dict_headword_key, dict_sense_ordinal FROM sense ORDER BY position")
        assertEquals(listOf("бежать", "wiktionary", "wiktionary", "2026.11.2", "run", 1L), rows[0].values.values.toList())
        assertEquals(listOf("мчаться", "user", "user", null, null, null), rows[1].values.values.toList())
        // Dictionary IPA: automatic, and only for a new Entry.
        assertEquals("/ɹʌn/", s.entry(e).ipa)
        s.store.capture(CaptureInput("run", T0, ipa = "/other/"))
        assertEquals("/ɹʌn/", s.entry(e).ipa)
    }

    @Test fun versionBumpsAfterLocalAndPulledWrites() = runBlocking {
        val a = TestStore()
        val b = TestStore()
        a.store.capture(CaptureInput("run", T0, senses = listOf(tr("бежать"))))
        val v = b.store.version.value
        b.store.capture(CaptureInput("walk", T0))
        assertEquals(v + 1, b.store.version.value)
        b.store.applyCloudChanges(a.records(), token = "1")
        assertEquals(v + 2, b.store.version.value)
        b.store.read { it.words(WordsQuery()) }
        assertEquals("reads do not bump", v + 2, b.store.version.value)
    }
}
