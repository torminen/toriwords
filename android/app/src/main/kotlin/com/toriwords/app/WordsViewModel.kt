package com.toriwords.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.toriwords.store.EntryStatus
import com.toriwords.store.ToriStore
import com.toriwords.store.WordRow
import com.toriwords.store.WordStage
import com.toriwords.store.WordsQuery
import com.toriwords.store.setStatus
import com.toriwords.store.words
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/** Words list (product.md §5.7): search, one filter chip, sort; rows pending deletion are hidden. */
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

    fun search(text: String) = _query.update { it.copy(search = text) }
    fun filter(f: WordsQuery.Filter) = _query.update { it.copy(filter = f) }
    fun sort(s: WordsQuery.Sort) = _query.update { it.copy(sort = s) }

    fun setStatus(row: WordRow, status: EntryStatus) {
        viewModelScope.launch { store.setStatus(listOf(row.id), status) }
    }

    fun delete(row: WordRow) = deletion.schedule(listOf(row.id), row.text)
}
