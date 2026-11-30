package com.toriwords.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.toriwords.core.Capture
import com.toriwords.core.ToriId
import com.toriwords.store.CaptureInput
import com.toriwords.store.EntryStatus
import com.toriwords.store.NewSense
import com.toriwords.store.SourceInput
import com.toriwords.store.ToriStore
import com.toriwords.store.WordRow
import com.toriwords.store.capture
import com.toriwords.store.entry
import com.toriwords.store.entryId
import com.toriwords.store.vocabularyMatches
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Add (ui.md §4.2): typing with vocabulary matches, then the preview, then Save and clear for the next word. */
class AddViewModel(
    private val store: ToriStore,
    initialText: String = "",
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    /** The saved Entry with the same key (it may be known or paused). */
    data class Existing(val id: ToriId, val status: EntryStatus)

    data class Preview(
        val term: String,
        val existing: Existing?,
        val translation: String = "",
        val definition: String = "",
        val sentence: String = "",
        val source: String = "",
        val tags: List<String> = emptyList(),
        /** "Resume learning" for a known or paused word; applied on Save. */
        val resume: Boolean = false,
    )

    data class Ui(
        val text: String = "",
        /** Saved words matching the typed prefix ("In your vocabulary"), from the second character. */
        val matches: List<WordRow> = emptyList(),
        val preview: Preview? = null,
        /** The last saved word: "✓ Saved" under the cleared field. */
        val saved: String? = null,
        val failed: Boolean = false,
    ) {
        val canOpenPreview: Boolean get() = Capture.clean(text).isSaveable
    }

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui
    private var matching: Job? = null

    init {
        if (initialText.isNotEmpty()) onText(initialText)
    }

    fun onText(text: String) {
        _ui.update { it.copy(text = text) }
        matching?.cancel()
        matching = viewModelScope.launch {
            val matches = if (text.trim().length < 2) emptyList() else store.read { it.vocabularyMatches(text) }
            _ui.update { it.copy(matches = matches) }
        }
    }

    /** Keyboard Next: the preview for the typed text. */
    fun next() {
        val term = Capture.clean(_ui.value.text)
        if (!term.isSaveable) return
        viewModelScope.launch {
            val existing = store.read { r -> r.entryId(matching = term.text)?.let { r.entry(it) } }?.let { Existing(it.id, it.status) }
            _ui.update { it.copy(preview = Preview(term.text, existing)) }
        }
    }

    fun edit(p: Preview) = _ui.update { it.copy(preview = p) }

    /** ← from the preview: back to typing with the text kept. */
    fun closePreview() = _ui.update { it.copy(preview = null) }

    fun dismissError() = _ui.update { it.copy(failed = false) }

    fun save() {
        val p = _ui.value.preview ?: return
        viewModelScope.launch {
            try {
                store.capture(p.captureInput(now()))
                _ui.value = Ui(saved = p.term)
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(failed = true) }
            }
        }
    }
}

/** One meaning from the typed translation and definition; none when both are empty (the word then needs a translation). */
internal fun AddViewModel.Preview.captureInput(at: Long): CaptureInput {
    val translation = translation.trim().ifEmpty { null }
    val definition = definition.trim().ifEmpty { null }
    val sentence = Capture.clean(sentence).text.ifEmpty { null }
    val source = source.trim().ifEmpty { null }
    return CaptureInput(
        term = term,
        capturedAt = at,
        senses = if (translation == null && definition == null) emptyList() else listOf(NewSense(translation, definition)),
        sentence = sentence,
        highlight = sentence?.let { Capture.typedHighlight(it, term) },
        source = source?.let { SourceInput(SourceInput.Kind.OTHER, title = it) },
        tags = tags,
        resume = resume,
    )
}
