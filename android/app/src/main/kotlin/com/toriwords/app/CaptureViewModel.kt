package com.toriwords.app

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.toriwords.core.Capture
import com.toriwords.store.CaptureInput
import com.toriwords.store.NewSense
import com.toriwords.store.SourceInput
import com.toriwords.store.ToriStore
import com.toriwords.store.capture
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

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
 * The capture sheet (ui.md §4.3): chips for a sentence source, otherwise the "Word or phrase" field; Save runs the
 * capture use case. The draft lives in [handle], so rotation and process death keep it.
 */
class CaptureViewModel(
    private val store: ToriStore,
    private val request: CaptureRequest,
    private val handle: SavedStateHandle,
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
        val linkOnly: Boolean,
        val saved: Boolean = false,
        val failed: Boolean = false,
    ) {
        val latin: Boolean get() = chips != null || Capture.clean(term).isSaveable
        val canSave: Boolean get() = !saved && if (chips != null) chosen != null else Capture.clean(term).isSaveable
    }

    private val cleaned = Capture.clean(request.text)
    private val chipRanges = if (cleaned.kind == Capture.Kind.SENTENCE && cleaned.isSaveable) Capture.chips(cleaned.text) else null

    private val _ui = MutableStateFlow(
        Ui(
            chips = chipRanges?.map { cleaned.text.codePointSlice(it.start, it.end) },
            chosen = handle.get<IntArray>(CHOSEN)?.let { it[0]..it[1] },
            term = handle[TERM] ?: if (chipRanges == null) cleaned.text else "",
            sentence = handle[SENTENCE] ?: "",
            translation = handle[TRANSLATION] ?: "",
            sourceTitle = handle[SOURCE_TITLE] ?: request.title ?: request.app?.takeIf { request.url == null } ?: "",
            linkOnly = request.text.isBlank() && request.url != null,
        ),
    )
    val ui: StateFlow<Ui> = _ui

    fun onTerm(v: String) = edit { it.copy(term = v) }
    fun onSentence(v: String) = edit { it.copy(sentence = v) }
    fun onTranslation(v: String) = edit { it.copy(translation = v) }
    fun onSourceTitle(v: String) = edit { it.copy(sourceTitle = v) }

    /** One chip, or adjacent chips for a phrase: adjacent extends, an end chip shrinks, the only chip clears. */
    fun tapChip(i: Int) = edit {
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

    fun dismissError() = _ui.update { it.copy(failed = false) }

    fun save() {
        val u = _ui.value
        if (!u.canSave) return
        val input = input(u, now())
        viewModelScope.launch {
            try {
                ready()
                store.capture(input)
                if (input.senses.isEmpty()) fillPending()
                _ui.update { it.copy(saved = true) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(failed = true) }
            }
        }
    }

    private fun input(u: Ui, at: Long): CaptureInput {
        val term: String
        val sentence: String?
        val highlight: com.toriwords.core.Highlight?
        if (u.chips != null) {
            val e = Capture.extract(cleaned, u.chosen!!.first, u.chosen.last)
            term = e.entryText
            sentence = e.sentence
            highlight = e.highlight
        } else {
            term = Capture.clean(u.term).text
            sentence = Capture.clean(u.sentence).text.ifEmpty { null }
            highlight = sentence?.let { Capture.typedHighlight(it, term) }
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
            senses = listOfNotNull(translation?.let { NewSense(it) }),
            sentence = sentence,
            highlight = highlight,
            source = source,
        )
    }

    private fun edit(f: (Ui) -> Ui) {
        val u = f(_ui.value)
        _ui.value = u
        handle[TERM] = u.term
        handle[SENTENCE] = u.sentence
        handle[TRANSLATION] = u.translation
        handle[SOURCE_TITLE] = u.sourceTitle
        handle[CHOSEN] = u.chosen?.let { intArrayOf(it.first, it.last) }
    }

    private companion object {
        const val TERM = "term"
        const val SENTENCE = "sentence"
        const val TRANSLATION = "translation"
        const val SOURCE_TITLE = "sourceTitle"
        const val CHOSEN = "chosen"

        fun String.codePointSlice(start: Int, end: Int): String =
            substring(offsetByCodePoints(0, start), offsetByCodePoints(0, end))
    }
}
