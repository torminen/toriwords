package com.toriwords.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.toriwords.store.ProgressSummary
import com.toriwords.store.ToriStore
import com.toriwords.store.progress
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/** Progress (product.md §5.15): re-read on every committed write and on [refresh] (day rollover). */
class ProgressViewModel(
    private val store: ToriStore,
    private val now: () -> Long = System::currentTimeMillis,
    private val utcOffsetMin: (Long) -> Int = ::localOffsetMin,
) : ViewModel() {
    private val resumes = MutableStateFlow(0)

    /** Null until the first read. */
    val state: StateFlow<ProgressSummary?> = combine(store.version, resumes) { _, _ -> }
        .mapLatest {
            val t = now()
            store.read { it.progress(t, utcOffsetMin(t)) }
        }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun refresh() {
        resumes.value++
    }
}
