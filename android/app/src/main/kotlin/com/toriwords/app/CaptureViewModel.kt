package com.toriwords.app

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.toriwords.core.Capture
import com.toriwords.core.Highlight
import com.toriwords.core.TextKey
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.enrichment.MachineTranslator
import com.toriwords.store.CaptureInput
import com.toriwords.store.NewSense
import com.toriwords.store.SourceInput
import com.toriwords.store.ToriStore
import com.toriwords.store.allTags
import com.toriwords.store.capture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.flow.updateAndGet
import kotlinx.coroutines.launch
import java.net.URI

/** What the intent delivered (capture-and-enrichment.md#captureactivity). */
data class CaptureRequest(
    /** `text_selection` (PROCESS_TEXT) or `shared` (SEND). */
    val origin: String,
    val text: String,
    val url: String? = null,
    val title: String? = null,
    val app: String? = null,
)

/**
 * The capture sheet (ui.md §4.3): chips for a sentence source, otherwise the "Word or phrase" field; dictionary offers,
 * the duplicate banner, translation variants (dictionary, then machine), source title, tags; Save runs the capture use
 * case and updates the sticky fields. The user's draft lives in [handle], so rotation and process death keep it
 * (title and tags only once the user edits them, so the sticky values can still arrive).
 */
class CaptureViewModel(
    private val store: ToriStore,
    private val request: CaptureRequest,
    private val handle: SavedStateHandle,
    dictionary: Deferred<BundledDictionary?>,
    translator: MachineTranslator?,
    private val sticky: CaptureSticky,
    /** Awaits app start-up (store launched). */
    private val ready: suspend () -> Unit = {},
    /** Enrichment fill for a word saved without a translation. */
    private val fillPending: () -> Unit = {},
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    data class Ui(
        /** Word chips of a saveable sentence source; null shows the "Word or phrase" field. */
        val chips: List<String>?,
        /** Chosen chips `first..last`, or null. */
        val chosen: IntRange?,
        val term: String,
        val sentence: String,
        val translation: String,
        val sourceTitle: String,
        /** Under the source title for a link share: "<app> · <domain>" or the domain. */
        val sourceLabel: String?,
        val linkOnly: Boolean,
        /** The captured word or phrase (chosen chips or the cleaned field), null while there is none. */
        val captured: String? = null,
        /** The chosen "Save as" / phrase text (may equal [captured]); null = [captured] with no choice made yet. */
        val savedAs: String? = null,
        val forms: PreviewLookup.Forms? = null,
        val phrases: List<String> = emptyList(),
        val existing: PreviewLookup.Existing? = null,
        /** New translation variants (the saved Entry's meanings show in the banner instead). */
        val choices: List<PreviewLookup.Choice> = emptyList(),
        val ipa: String? = null,
        val loading: Boolean = false,
        /** "In this sentence: …": machine translation of the sentence, not saved. */
        val help: String? = null,
        val resume: Boolean = false,
        val tags: List<String> = emptyList(),
        /** Sticky tags first, then the live tags. */
        val tagSuggestions: List<String> = emptyList(),
        val saved: Boolean = false,
        val failed: Boolean = false,
    ) {
        /** The text Save stores. */
        val entryText: String? get() = savedAs ?: captured
        val latin: Boolean get() = chips != null || Capture.clean(term).isSaveable
        val canSave: Boolean get() = !saved && entryText != null

        /** Nothing picked and nothing typed: saved as "Translation pending". */
        val pending: Boolean get() = choices.none { it.checked } && translation.isBlank()
    }

    private val lookup = PreviewLookup(store, dictionary, translator)
    private val cleaned = Capture.clean(request.text)
    private val chipRanges = if (cleaned.kind == Capture.Kind.SENTENCE && cleaned.isSaveable) Capture.chips(cleaned.text) else null

    /** Without a shared or sticky title: the source app's name for a text selection. */
    private val fallbackTitle = request.app?.takeIf { request.url == null } ?: ""

    private val _ui = MutableStateFlow(
        Ui(
            chips = chipRanges?.map { cleaned.text.codePointSlice(it.start, it.end) },
            chosen = handle.get<IntArray>(CHOSEN)?.let { it[0]..it[1] },
            term = handle[TERM] ?: if (chipRanges == null) cleaned.text else "",
            sentence = handle[SENTENCE] ?: "",
            translation = handle[TRANSLATION] ?: "",
            sourceTitle = handle[SOURCE_TITLE] ?: request.title ?: fallbackTitle,
            sourceLabel = request.url?.let(::domain)?.let { d -> request.app?.let { "$it · $d" } ?: d },
            linkOnly = request.text.isBlank() && request.url != null,
            savedAs = handle[SAVED_AS],
            tags = handle.get<Array<String>>(TAGS)?.toList() ?: emptyList(),
            resume = handle[RESUME] ?: false,
        ),
    )
    val ui: StateFlow<Ui> = _ui

    private var looking: Job? = null
    private var helping: Job? = null

    init {
        viewModelScope.launch {
            val offered = sticky.offered(now())
            val live = try {
                ready()
                store.read { it.allTags() }.map { it.name }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                emptyList()
            }
            _ui.update { u ->
                u.copy(
                    sourceTitle = if (handle.get<String>(SOURCE_TITLE) == null && request.title == null) offered.sourceTitle ?: u.sourceTitle else u.sourceTitle,
                    tags = if (handle.get<Array<String>>(TAGS) == null) offered.tags else u.tags,
                    tagSuggestions = (offered.tags + live).distinctBy(TextKey::tagKey),
                )
            }
        }
        refresh(debounce = false, restoring = true)
        if (chipRanges != null) {
            help(cleaned.text, debounce = false)
        } else if (_ui.value.sentence.isNotBlank()) {
            help(_ui.value.sentence, debounce = false)
        }
    }

    fun onTerm(v: String) {
        edit { it.copy(term = v) }
        refresh(debounce = true)
    }

    fun onSentence(v: String) {
        edit { it.copy(sentence = v) }
        help(v, debounce = true)
    }

    fun onTranslation(v: String) = edit { it.copy(translation = v) }

    // The handle key is written first: the sticky-offer coroutine reads it to decide whether the user has edited.
    fun onSourceTitle(v: String) {
        handle[SOURCE_TITLE] = v
        edit { it.copy(sourceTitle = v) }
    }

    fun onTags(v: List<String>) {
        handle[TAGS] = v.toTypedArray()
        edit { it.copy(tags = v) }
    }
    fun onResume(v: Boolean) = edit { it.copy(resume = v) }

    fun toggle(choice: PreviewLookup.Choice) = _ui.update { u -> u.copy(choices = u.choices.map { if (it == choice) it.copy(checked = !it.checked) else it }) }

    /** One chip, or adjacent chips for a phrase: adjacent extends, an end chip shrinks, the only chip clears. */
    fun tapChip(i: Int) {
        edit {
            val c = it.chosen
            it.copy(
                chosen = when {
                    c == null -> i..i
                    c.first == i && c.last == i -> null
                    i == c.first - 1 -> i..c.last
                    i == c.last + 1 -> c.first..i
                    i == c.first -> i + 1..c.last
                    i == c.last -> c.first..i - 1
                    else -> i..i
                },
            )
        }
        refresh(debounce = false)
    }

    /** "Save as": the base form or the captured form. */
    fun useForm(word: String) {
        edit { it.copy(savedAs = word) }
        reload()
    }

    /** A Phrases chip: the phrase becomes the saved text; tapping it again reverts to the default offer. */
    fun togglePhrase(phrase: String) {
        edit { it.copy(savedAs = if (it.entryText == phrase) it.forms?.base ?: it.captured else phrase) }
        reload()
    }

    fun dismissError() = _ui.update { it.copy(failed = false) }

    /** New captured text: dictionary offers (base form preselected), then the variants and the duplicate banner. */
    private fun refresh(debounce: Boolean, restoring: Boolean = false) {
        val u = _ui.value
        val captured = if (u.chips != null) {
            u.chosen?.let { Capture.extract(cleaned, it.first, it.last).entryText }
        } else {
            Capture.clean(u.term).takeIf { it.isSaveable }?.text
        }
        val keep = restoring && u.savedAs != null
        _ui.value = u.copy(
            captured = captured,
            forms = if (keep) u.forms else null,
            phrases = if (keep) u.phrases else emptyList(),
            savedAs = if (keep) u.savedAs else null,
            existing = null,
            choices = emptyList(),
            ipa = null,
            loading = captured != null,
        )
        if (!keep) handle[SAVED_AS] = null
        looking?.cancel()
        if (captured == null) return
        looking = viewModelScope.launch {
            if (debounce) delay(TERM_DEBOUNCE_MS)
            val offers = lookup.offers(captured)
            _ui.update { it.copy(forms = offers.forms, phrases = offers.phrases, savedAs = if (keep) it.savedAs else offers.forms?.base) }
            handle[SAVED_AS] = _ui.value.savedAs
            load(keepResume = restoring)
        }
    }

    private fun reload() {
        looking?.cancel()
        looking = viewModelScope.launch { load() }
    }

    /** [keepResume]: a restored draft keeps its Resume learning choice; a new term starts with it off. */
    private suspend fun load(keepResume: Boolean = false) {
        val term = _ui.value.entryText ?: return
        _ui.update { it.copy(loading = true) }
        val l = lookup.load(term)
        _ui.update {
            it.copy(
                existing = l.existing,
                choices = l.choices.filterNot { c -> c.existing },
                ipa = l.ipa,
                resume = keepResume && it.resume,
                loading = false,
            )
        }
        handle[RESUME] = _ui.value.resume
    }

    private fun help(sentence: String, debounce: Boolean) {
        helping?.cancel()
        _ui.update { it.copy(help = null) }
        val text = Capture.clean(sentence).text
        if (text.isEmpty()) return
        helping = viewModelScope.launch {
            if (debounce) delay(HELP_DEBOUNCE_MS)
            val mt = lookup.machine(text)
            _ui.update { it.copy(help = mt) }
        }
    }

    fun save() {
        val u = _ui.value
        if (!u.canSave) return
        val at = now()
        val input = input(u, at)
        viewModelScope.launch {
            try {
                ready()
                store.capture(input)
                sticky.save(at, u.sourceTitle.trim().ifEmpty { null }, input.tags)
                if (input.senses.none { it.translation != null }) fillPending()
                _ui.update { it.copy(saved = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(failed = true) }
            }
        }
    }

    private fun input(u: Ui, at: Long): CaptureInput {
        val term = u.entryText!!
        val sentence: String?
        val highlight: Highlight?
        if (u.chips != null) {
            val e = Capture.extract(cleaned, u.chosen!!.first, u.chosen.last)
            sentence = e.sentence
            // The sentence keeps the captured words highlighted; a picked phrase is highlighted where it occurs.
            highlight = if (term in u.phrases) Capture.typedHighlight(e.sentence, term) ?: e.highlight else e.highlight
        } else {
            sentence = Capture.clean(u.sentence).text.ifEmpty { null }
            highlight = sentence?.let { Capture.typedHighlight(it, term, u.captured) }
        }
        val title = u.sourceTitle.trim().ifEmpty { null }
        val source = when {
            request.url != null -> SourceInput(SourceInput.Kind.WEB, url = request.url, title = title, app = request.app)
            request.app != null -> SourceInput(SourceInput.Kind.APP, title = title, app = request.app)
            title != null -> SourceInput(SourceInput.Kind.OTHER, title = title)
            else -> null
        }
        val translation = u.translation.trim().ifEmpty { null }
        return CaptureInput(
            term = term,
            capturedAt = at,
            origin = request.origin,
            senses = u.choices.filter { it.checked }.map { it.sense } + listOfNotNull(translation?.let { NewSense(it) }),
            sentence = sentence,
            highlight = highlight,
            source = source,
            tags = u.tags,
            resume = u.resume,
            ipa = u.ipa,
        )
    }

    private fun edit(f: (Ui) -> Ui) {
        val u = _ui.updateAndGet(f)
        handle[TERM] = u.term
        handle[SENTENCE] = u.sentence
        handle[TRANSLATION] = u.translation
        handle[CHOSEN] = u.chosen?.let { intArrayOf(it.first, it.last) }
        handle[SAVED_AS] = u.savedAs
        handle[RESUME] = u.resume
    }

    private companion object {
        const val TERM = "term"
        const val SENTENCE = "sentence"
        const val TRANSLATION = "translation"
        const val SOURCE_TITLE = "sourceTitle"
        const val CHOSEN = "chosen"
        const val SAVED_AS = "savedAs"
        const val TAGS = "tags"
        const val RESUME = "resume"
        const val TERM_DEBOUNCE_MS = 300L
        const val HELP_DEBOUNCE_MS = 600L

        fun String.codePointSlice(start: Int, end: Int): String = substring(offsetByCodePoints(0, start), offsetByCodePoints(0, end))

        fun domain(url: String): String? = runCatching { URI(url).host }.getOrNull()?.removePrefix("www.")?.ifEmpty { null }
    }
}
