package com.toriwords.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.toriwords.core.Capture
import com.toriwords.core.TextKey
import com.toriwords.core.ToriId
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.dictionary.Variant
import com.toriwords.store.CaptureInput
import com.toriwords.store.EntryStatus
import com.toriwords.store.NewSense
import com.toriwords.store.SourceInput
import com.toriwords.store.ToriStore
import com.toriwords.store.TranslationState
import com.toriwords.store.capture
import com.toriwords.store.entry
import com.toriwords.store.entryId
import com.toriwords.store.vocabularyMatches
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Add (ui.md §4.2): typing with vocabulary and dictionary autocomplete (RU→EN, sentence chips), then the preview with
 * dictionary variants, then Save and clear for the next word with its related words.
 */
class AddViewModel(
    private val store: ToriStore,
    private val dictionary: Deferred<BundledDictionary?>,
    initialText: String = "",
    /** A word saved without a translation: the background fill picks it up. */
    private val fillPending: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    /** The saved Entry with the same key (it may be known or paused). */
    data class Existing(val id: ToriId, val status: EntryStatus)

    /** A translation row: a dictionary variant, or a meaning the saved Entry already has (checked, disabled). */
    data class Choice(val sense: NewSense, val checked: Boolean, val existing: Boolean = false)

    /** "Save as": the base form (preselected) or the typed inflected form. */
    data class Forms(val base: String, val typed: String)

    data class Preview(
        val term: String,
        val existing: Existing? = null,
        /** The own translation and definition (a user Sense). */
        val translation: String = "",
        val definition: String = "",
        val sentence: String = "",
        val source: String = "",
        val tags: List<String> = emptyList(),
        /** "Resume learning" for a known or paused word; applied on Save. */
        val resume: Boolean = false,
        /** Until the dictionary and the saved Entry are read. */
        val loading: Boolean = true,
        val choices: List<Choice> = emptyList(),
        val ipa: String? = null,
        val partOfSpeech: String? = null,
        val forms: Forms? = null,
        /** Dictionary phrases contained in the typed multi-word term; `phraseOf` is that term while one is picked. */
        val phrases: List<String> = emptyList(),
        val phraseOf: String? = null,
    ) {
        /** Definitions of the checked variants, each once. */
        val definitions: List<String> get() = choices.filter { it.checked }.mapNotNull { it.sense.definition }.distinct()
    }

    data class Ui(
        val text: String = "",
        /** Up to 3 saved words ("In your vocabulary") then dictionary rows, 8 in total; reverse hits for Russian. */
        val completions: List<Completion> = emptyList(),
        /** The input is Russian: "Russian → English" over `completions`, or "Type the English word or phrase". */
        val russian: Boolean = false,
        /** A typed sentence: its word chips and the dictionary phrases in it. */
        val chips: List<String> = emptyList(),
        val phrases: List<String> = emptyList(),
        val preview: Preview? = null,
        /** The last saved word: "✓ Saved" and its related words under the cleared field. */
        val saved: String? = null,
        val failed: Boolean = false,
    )

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui
    val related = RelatedWords(store, dictionary, viewModelScope, now)
    private var typing: Job? = null
    private var loading: Job? = null

    init {
        if (initialText.isNotEmpty()) onText(initialText)
    }

    fun onText(text: String) {
        _ui.update { it.copy(text = text) }
        typing?.cancel()
        typing = viewModelScope.launch {
            val cleaned = Capture.clean(text)
            val trimmed = text.trim()
            when {
                cleaned.isSaveable && cleaned.kind == Capture.Kind.SENTENCE -> {
                    _ui.update { it.copy(completions = emptyList(), russian = false, chips = Capture.chipTexts(cleaned.text), phrases = emptyList()) }
                    val phrases = dictionary.query(emptyList()) { d -> d.containedPhrases(text).map { it.text } }
                    _ui.update { it.copy(phrases = phrases) }
                }
                trimmed.length < MIN_CHARACTERS -> _ui.update { it.copy(completions = emptyList(), russian = false, chips = emptyList(), phrases = emptyList()) }
                BundledDictionary.isRussianInput(trimmed) -> {
                    _ui.update { it.copy(russian = true, chips = emptyList(), phrases = emptyList()) }
                    val hits = dictionary.query(emptyList()) { d ->
                        d.reverse(trimmed, TOTAL).map { Completion(it.headword.text, it.headword.partOfSpeech, it.matchedTranslation) }
                    }
                    _ui.update { it.copy(completions = hits) }
                }
                else -> {
                    val saved = store.read { it.vocabularyMatches(trimmed, VOCABULARY) }.map {
                        Completion(it.text, translation = (it.translation as? TranslationState.Has)?.text, entry = it.id)
                    }
                    _ui.update { it.copy(completions = saved, russian = false, chips = emptyList(), phrases = emptyList()) }
                    val keys = saved.map { TextKey.matchKey(it.text) }.toSet()
                    // One row per word: a key has a headword per part of speech, so read a wider window before deduping.
                    val rows = dictionary.query(emptyList()) { d -> d.autocomplete(TextKey.matchKey(trimmed), keys, TOTAL * 4) }
                        .distinctBy { it.key }.take(TOTAL - saved.size)
                        .map { Completion(it.text, it.partOfSpeech, it.primaryTranslation) }
                    _ui.update { it.copy(completions = saved + rows) }
                }
            }
        }
    }

    /** Keyboard Next: the preview for the typed text. */
    fun next() {
        val term = Capture.clean(_ui.value.text)
        if (term.isSaveable) open(term.text)
    }

    /** A dictionary or reverse row (saved rows open the Entry instead). */
    fun pick(row: Completion) = open(row.text)

    /** "Tap the word to save": chips `first..last` become the word, the typed text its sentence. */
    fun pickChips(first: Int, last: Int) {
        val x = Capture.extract(Capture.clean(_ui.value.text), first, last)
        open(x.entryText, x.sentence)
    }

    /** A dictionary phrase found in the typed sentence: saved as the phrase, with the sentence kept. */
    fun pickPhrase(phrase: String) = open(phrase, Capture.clean(_ui.value.text).text)

    private fun open(word: String, sentence: String = "") {
        _ui.update { it.copy(preview = Preview(word, sentence = sentence)) }
        loading?.cancel()
        loading = viewModelScope.launch {
            val (base, phrases) = dictionary.query(null to emptyList<String>()) { d ->
                val r = d.resolve(word)
                r.baseForms.firstOrNull()?.headword?.text?.takeIf { TextKey.matchKey(it) != r.key } to r.containedPhrases.map { it.text }
            }
            _ui.update { u -> u.copy(preview = u.preview?.copy(forms = base?.let { Forms(it, word) }, phrases = phrases)) }
            load(base ?: word)
        }
    }

    /** "Save as": switches between the base and the typed form (keeps sentence, source, tags and the own translation). */
    fun useForm(word: String) = reload(word)

    /** A Phrases chip: the phrase becomes the term; tapping it again reverts to the typed term. */
    fun togglePhrase(phrase: String) {
        val p = _ui.value.preview ?: return
        val back = p.phraseOf?.takeIf { p.term == phrase }
        _ui.update { it.copy(preview = p.copy(phraseOf = if (back != null) null else p.phraseOf ?: p.term)) }
        reload(back ?: phrase)
    }

    private fun reload(term: String) {
        loading?.cancel()
        loading = viewModelScope.launch { load(term) }
    }

    private suspend fun load(term: String) {
        _ui.update { u -> u.copy(preview = u.preview?.copy(term = term, loading = true)) }
        val saved = store.read { r -> r.entryId(matching = term)?.let { r.entry(it) } }
        val found = dictionary.query(Found()) { d ->
            val hws = d.headwords(TextKey.matchKey(term))
            Found(Variant.of(hws).map { it.newSense(d.version) }, hws.firstOrNull()?.ipa, hws.firstOrNull()?.partOfSpeech)
        }
        // Existing meanings first (checked, disabled); the first new variant is preselected only for a new word.
        val have = saved?.senses.orEmpty().mapNotNull { it.translation }.distinctBy(TextKey::translationKey)
        val fresh = found.variants.notIn(have)
        val choices = have.map { Choice(NewSense(it), checked = true, existing = true) } +
            fresh.mapIndexed { i, s -> Choice(s, checked = saved == null && i == 0) }
        _ui.update { u ->
            u.copy(
                preview = u.preview?.copy(
                    existing = saved?.let { Existing(it.id, it.status) },
                    resume = false,
                    loading = false,
                    choices = choices,
                    ipa = saved?.ipa ?: found.ipa,
                    partOfSpeech = found.partOfSpeech,
                ),
            )
        }
    }

    private data class Found(val variants: List<NewSense> = emptyList(), val ipa: String? = null, val partOfSpeech: String? = null)

    fun toggle(choice: Choice) {
        if (choice.existing) return
        _ui.update { u -> u.copy(preview = u.preview?.let { p -> p.copy(choices = p.choices.map { if (it == choice) it.copy(checked = !it.checked) else it }) }) }
    }

    fun edit(p: Preview) = _ui.update { it.copy(preview = p) }

    /** ← from the preview: back to typing with the text kept. */
    fun closePreview() {
        loading?.cancel()
        _ui.update { it.copy(preview = null) }
    }

    fun dismissError() = _ui.update { it.copy(failed = false) }

    fun save() {
        val p = _ui.value.preview ?: return
        viewModelScope.launch {
            try {
                val input = p.captureInput(now())
                store.capture(input)
                if (input.senses.none { it.translation != null }) fillPending()
                _ui.value = Ui(saved = p.term)
                related.load(p.term)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(failed = true) }
            }
        }
    }

    companion object {
        const val MIN_CHARACTERS = 2
        const val VOCABULARY = 3
        const val TOTAL = 8
    }
}

/**
 * Checked new variants (with their dictionary provenance), then one user meaning from the own translation and definition;
 * no meanings at all leaves the word needing a translation. The IPA is stored only when the Entry is new.
 */
internal fun AddViewModel.Preview.captureInput(at: Long): CaptureInput {
    val translation = translation.trim().ifEmpty { null }
    val definition = definition.trim().ifEmpty { null }
    val sentence = Capture.clean(sentence).text.ifEmpty { null }
    val source = source.trim().ifEmpty { null }
    return CaptureInput(
        term = term,
        capturedAt = at,
        senses = choices.filter { it.checked && !it.existing }.map { it.sense } +
            if (translation == null && definition == null) emptyList() else listOf(NewSense(translation, definition)),
        sentence = sentence,
        highlight = sentence?.let { Capture.typedHighlight(it, term) },
        source = source?.let { SourceInput(SourceInput.Kind.OTHER, title = it) },
        tags = tags,
        resume = resume,
        ipa = ipa,
    )
}
