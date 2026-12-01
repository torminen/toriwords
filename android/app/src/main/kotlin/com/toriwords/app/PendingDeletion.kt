package com.toriwords.app

import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.toriwords.core.ToriId
import com.toriwords.store.ToriStore
import com.toriwords.store.deleteEntries
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Delete with Undo (product.md §5.7): the words are hidden at once and deleted only when the snackbar goes away, when
 * another delete starts, or when the app leaves the foreground. A crash inside the window keeps the words.
 */
class PendingDeletion(private val store: ToriStore, private val scope: CoroutineScope) {
    /** `word` names a single deleted word in the snackbar, null for a bulk delete ("N words deleted"); `seq` makes each delete a new snackbar. */
    data class Item(val ids: List<ToriId>, val word: String?, val seq: Long)

    private val _current = MutableStateFlow<Item?>(null)
    val current: StateFlow<Item?> = _current
    private val _hidden = MutableStateFlow<Set<ToriId>>(emptySet())
    val hidden: StateFlow<Set<ToriId>> = _hidden
    private var seq = 0L

    fun schedule(ids: List<ToriId>, word: String?) {
        commit()
        _current.value = Item(ids, word, ++seq)
        _hidden.update { it + ids }
    }

    fun undo() {
        val item = _current.value ?: return
        _current.value = null
        _hidden.update { it - item.ids.toSet() }
    }

    /** The ids stay hidden until the delete is written, so the rows don't flash back before the lists re-read. */
    fun commit() {
        val item = _current.value ?: return
        _current.value = null
        scope.launch {
            try {
                store.deleteEntries(item.ids)
            } finally {
                _hidden.update { it - item.ids.toSet() }
            }
        }
    }
}

/** Shows the "“word” deleted · Undo" snackbar for the pending delete; its dismissal applies the delete. */
@Composable
fun UndoSnackbar(deletion: PendingDeletion, host: SnackbarHostState) {
    val item by deletion.current.collectAsStateWithLifecycle()
    val message = item?.let { i -> i.word?.let { stringResource(R.string.word_deleted, it) } ?: pluralStringResource(R.plurals.words_deleted, i.ids.size, i.ids.size) }
    val undo = stringResource(R.string.undo)
    LaunchedEffect(item) {
        // A newer delete cancels this effect (and its snackbar); schedule() has already committed this one.
        if (message == null) return@LaunchedEffect host.currentSnackbarData?.dismiss() ?: Unit
        when (host.showSnackbar(message, actionLabel = undo, duration = SnackbarDuration.Short)) {
            SnackbarResult.ActionPerformed -> deletion.undo()
            SnackbarResult.Dismissed -> deletion.commit()
        }
    }
}
