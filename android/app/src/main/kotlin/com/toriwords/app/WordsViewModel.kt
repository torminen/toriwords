package com.toriwords.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.toriwords.core.ToriId
import com.toriwords.store.EntryStatus
import com.toriwords.store.ToriStore
import com.toriwords.store.WordRow
import com.toriwords.store.WordStage
import com.toriwords.store.WordsQuery
import com.toriwords.store.setStatus
import com.toriwords.store.tag
import com.toriwords.store.words
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Words list (product.md §5.7): search, one filter chip plus the tag filter, sort; rows pending deletion are hidden.
 * Select mode with bulk actions: each action is one store transaction and ends select mode.
 */
class WordsViewModel(
    private val store: ToriStore,
    private val deletion: PendingDeletion,
    stage: WordStage? = null,
) : ViewModel() {
    private val _query = MutableStateFlow(
        WordsQuery(
            filter = when (stage) {
                null -> WordsQuery.Filter.All
                WordStage.NEEDS_TRANSLATION -> WordsQuery.Filter.NeedsTranslation
                else -> WordsQuery.Filter.Stage(stage)
            },
        ),
    )
    val query: StateFlow<WordsQuery> = _query

    /** Null until the first read. */
    val rows: StateFlow<List<WordRow>?> = combine(store.version, _query) { _, q -> q }
        .mapLatest { q -> store.read { it.words(q) } }
        .combine(deletion.hidden) { rows, hidden -> rows.filterNot { it.id in hidden } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Null until the first read. */
    val tags: StateFlow<TagChoices?> = store.tagChoices().stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** Null outside select mode. May hold IDs no longer listed; [selectedRows] is what actions apply to. */
    private val _selection = MutableStateFlow<Set<ToriId>?>(null)
    val selection: StateFlow<Set<ToriId>?> = _selection

    init {
        // A tag deleted or merged away (sync, Settings) leaves the filter.
        viewModelScope.launch { tags.filterNotNull().collect { c -> _query.update { it.copy(tags = it.tags intersect c.ids) } } }
    }

    fun search(text: String) = _query.update { it.copy(search = text) }
    fun filter(f: WordsQuery.Filter) = _query.update { it.copy(filter = f) }
    fun sort(s: WordsQuery.Sort) = _query.update { it.copy(sort = s) }
    fun filterTags(ids: Set<ToriId>) = _query.update { it.copy(tags = ids) }

    /** "Show N words" in Filter by tag: the current query with the sheet's tags. */
    suspend fun count(tags: Set<ToriId>): Int {
        val hidden = deletion.hidden.value
        return store.read { it.words(_query.value.copy(tags = tags)) }.count { it.id !in hidden }
    }

    fun setStatus(row: WordRow, status: EntryStatus) {
        viewModelScope.launch { store.setStatus(listOf(row.id), status) }
    }

    fun delete(row: WordRow) = deletion.schedule(listOf(row.id), row.text)

    // Select mode

    /** ⋮ Select (nothing selected) or a long-press (the pressed row selected). */
    fun startSelecting(first: ToriId? = null) {
        _selection.value = setOfNotNull(first)
    }

    fun stopSelecting() {
        _selection.value = null
    }

    fun toggle(id: ToriId) = _selection.update { s -> s?.let { if (id in it) it - id else it + id } }

    /** Select all listed rows, or deselect all when every listed row is selected. */
    fun toggleAll() {
        val listed = rows.value.orEmpty().map { it.id }.toSet()
        _selection.update { s -> s?.let { if (listed.isNotEmpty() && it.containsAll(listed)) emptySet() else listed } }
    }

    /** Selected rows still listed (a filter, search, sync or delete can drop some), in list order. */
    fun selectedRows(): List<WordRow> {
        val s = _selection.value ?: return emptyList()
        return rows.value.orEmpty().filter { it.id in s }
    }

    fun setSelectedStatus(status: EntryStatus) = bulk { ids -> viewModelScope.launch { store.setStatus(ids, status) } }

    /** Adds the tags; tags the words already have stay. */
    fun tagSelected(names: List<String>) = bulk { ids -> viewModelScope.launch { store.tag(ids, names) } }

    /** One Undo window for the whole batch. */
    fun deleteSelected() = bulk { ids -> deletion.schedule(ids, null) }

    private fun bulk(action: (List<ToriId>) -> Unit) {
        val ids = selectedRows().map { it.id }
        stopSelecting()
        if (ids.isNotEmpty()) action(ids)
    }
}
