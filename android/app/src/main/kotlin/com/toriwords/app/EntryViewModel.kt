package com.toriwords.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.toriwords.core.Capture
import com.toriwords.core.DayModel
import com.toriwords.core.ToriId
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.enrichment.MachineTranslator
import com.toriwords.enrichment.Suggestions
import com.toriwords.store.EntryDetail
import com.toriwords.store.EntryDraft
import com.toriwords.store.EntryStatus
import com.toriwords.store.KeyEditResult
import com.toriwords.store.NewSense
import com.toriwords.store.ToriStore
import com.toriwords.store.addSense
import com.toriwords.store.entry
import com.toriwords.store.markChecked
import com.toriwords.store.save
import com.toriwords.store.setStatus
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Entry read and edit mode (product.md §5.7). `editOnly` (Review ⋮ Edit) opens straight into edit mode, and closing the
 * editor closes the screen.
 */
class EntryViewModel(
    private val store: ToriStore,
    private val deletion: PendingDeletion,
    private val id: ToriId,
    private val dictionary: Deferred<BundledDictionary?>,
    private val editOnly: Boolean = false,
    /** Entries whose Try again is running, and the action itself (enrichment, app scope). */
    private val retrying: StateFlow<Set<ToriId>> = MutableStateFlow(emptySet()),
    private val tryAgain: (ToriId) -> Unit = {},
    /** ML Kit; its variant joins the suggestions once the model is downloaded. */
    private val translator: MachineTranslator? = null,
    private val now: () -> Long = System::currentTimeMillis,
) : ViewModel() {
    data class Ui(
        /** Null until read, and while the word is pending deletion (hidden). */
        val detail: EntryDetail? = null,
        /** Day number of today, for "Next review: …". */
        val today: Int = 0,
        /** "Check translation" stays for this visit after opening clears the flag. */
        val checkBanner: Boolean = false,
        val draft: EntryDraft? = null,
        val confirmDiscard: Boolean = false,
        /** The cleaned text that collides with another word: the Merge dialog. */
        val mergeTarget: String? = null,
        val deletedElsewhere: Boolean = false,
        /** The screen should leave (delete, or the editor closed in `editOnly`). */
        val closed: Boolean = false,
        val failed: Boolean = false,
        /** Dictionary variants of the word, then ML Kit's if new; offered where the word (or the draft) lacks their translation. */
        val suggestions: List<NewSense> = emptyList(),
        /** Try again is running: the button is disabled. */
        val retrying: Boolean = false,
    ) {
        /** Read mode "Suggested meanings". */
        val offered: List<NewSense> get() = suggestions.notIn(detail?.senses.orEmpty().mapNotNull { it.translation })

        /** Edit mode ⊕ rows: removing a meaning offers its variant again. */
        val unused: List<NewSense> get() = suggestions.notIn(draft?.meanings.orEmpty().map { it.translation })
    }

    private val _ui = MutableStateFlow(Ui())
    val ui: StateFlow<Ui> = _ui
    val related = RelatedWords(store, dictionary, viewModelScope, now)
    private var loaded = false
    private var suggestedFor: String? = null
    private var deletedHere = false

    init {
        viewModelScope.launch {
            combine(store.version, deletion.hidden) { _, hidden -> id in hidden }
                .mapLatest { hidden -> hidden to if (hidden) null else store.read { it.entry(id) } }
                .collect { (hidden, detail) -> if (hidden) _ui.update { it.copy(detail = null) } else onRead(detail) }
        }
        viewModelScope.launch { retrying.collect { ids -> _ui.update { it.copy(retrying = id in ids) } } }
    }

    private suspend fun onRead(detail: EntryDetail?) {
        if (detail == null) {
            if (loaded && !deletedHere) _ui.update { it.copy(detail = null, draft = null, deletedElsewhere = true) }
            return
        }
        val t = now()
        val first = !loaded
        loaded = true
        _ui.update {
            val today = DayModel.dayNumber(t, localOffsetMin(t))
            if (!first) {
                it.copy(detail = detail, today = today)
            } else {
                it.copy(detail = detail, today = today, checkBanner = detail.needsCheck, draft = if (editOnly) EntryDraft(detail) else null)
            }
        }
        if (detail.text != suggestedFor) {
            suggestedFor = detail.text
            related.load(detail.text)
            viewModelScope.launch {
                val machine = async { translator.machine(detail.text) }
                val suggestions = Suggestions.withMachine(dictionary.suggestions(detail.text), machine.await())
                _ui.update { it.copy(suggestions = suggestions) }
            }
        } else {
            related.refresh()
        }
        if (first && detail.needsCheck) store.markChecked(detail.id)
    }

    /** ✎, or Add meaning: suggestions come first, so a blank row only when the form has none to offer. */
    fun edit(addMeaning: Boolean = false) {
        val d = EntryDraft(_ui.value.detail ?: return)
        _ui.update { it.copy(draft = d) }
        if (addMeaning && _ui.value.unused.isEmpty()) _ui.update { it.copy(draft = d.copy(meanings = d.meanings + EntryDraft.Meaning())) }
    }

    /** Read mode Add on a suggested meaning: saved at once with its provenance. */
    fun addSuggested(s: NewSense) = run { store.addSense(id, s) }

    /** Try again on "No translation found". */
    fun tryAgain() {
        if (!_ui.value.retrying) tryAgain(id)
    }

    fun change(d: EntryDraft) = _ui.update { it.copy(draft = d) }

    /** ✕ or Back in edit mode: asks first only when something changed. */
    fun cancelEdit() {
        val u = _ui.value
        val d = u.draft ?: return
        if (u.detail != null && d.hasChanges(u.detail)) _ui.update { it.copy(confirmDiscard = true) } else endEditing()
    }

    fun keepEditing() = _ui.update { it.copy(confirmDiscard = false) }

    fun discard() = endEditing()

    fun save(merge: Boolean = false) {
        val u = _ui.value
        val d = u.draft ?: return
        val detail = u.detail ?: return
        if (!d.canSave) return
        _ui.update { it.copy(mergeTarget = null) }
        run {
            when (store.save(d, detail, mergeIfDuplicate = merge)) {
                KeyEditResult.Saved -> endEditing()
                is KeyEditResult.Duplicate -> _ui.update { it.copy(mergeTarget = Capture.clean(d.text).text) }
            }
        }
    }

    /** Cancel on the Merge dialog: stays in edit. */
    fun cancelMerge() = _ui.update { it.copy(mergeTarget = null) }

    fun setStatus(status: EntryStatus) = run { store.setStatus(listOf(id), status) }

    /** After the confirm dialog: hidden at once, applied when the Undo snackbar goes away. */
    fun delete() {
        val detail = _ui.value.detail ?: return
        deletedHere = true
        deletion.schedule(listOf(detail.id), detail.text)
        _ui.update { it.copy(draft = null, confirmDiscard = false, closed = true) }
    }

    fun dismissError() = _ui.update { it.copy(failed = false) }

    private fun endEditing() = _ui.update { it.copy(draft = null, confirmDiscard = false, closed = editOnly) }

    private fun run(block: suspend () -> Unit) {
        viewModelScope.launch {
            try {
                block()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _ui.update { it.copy(failed = true) }
            }
        }
    }
}
