package com.toriwords.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.ToriBadge
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.dictionary.Variant
import com.toriwords.store.CaptureInput
import com.toriwords.store.SourceInput
import com.toriwords.store.ToriStore
import com.toriwords.store.capture
import com.toriwords.store.entryId
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * Related words (product.md §5.13) for one word, for the screen visit that owns it: up to 8 rows, one-tap Add with the
 * rank-1 variant and its provenance, ✕ hides a row for this visit only (nothing stored).
 */
class RelatedWords(
    private val store: ToriStore,
    private val dictionary: Deferred<BundledDictionary?>,
    private val scope: CoroutineScope,
    private val now: () -> Long,
) {
    data class Item(
        val text: String,
        val partOfSpeech: String,
        /** What + Add saves; null when the word has no Russian variant (it is then saved for enrichment). */
        val variant: Variant?,
        val saved: Boolean,
    )

    data class State(
        val word: String? = null,
        val items: List<Item> = emptyList(),
        val hidden: Set<String> = emptySet(),
        /** + Add failed: "Something went wrong". */
        val failed: Boolean = false,
    ) {
        val visible: List<Item> get() = items.filter { it.text !in hidden }
        val allSaved: Boolean get() = visible.isNotEmpty() && visible.all { it.saved }
    }

    private val _state = MutableStateFlow(State())
    val state: StateFlow<State> = _state
    private var dictVersion = ""
    private var loading: Job? = null

    /** Shows the related words of `word` (no-op when already shown). */
    fun load(word: String) {
        if (_state.value.word == word) return
        _state.value = State(word)
        loading?.cancel()
        loading = scope.launch {
            val rows = dictionary.query(emptyList()) { d ->
                dictVersion = d.version
                d.related(word).map { r -> r.headword to d.primaryVariant(r.headword) }
            }
            val items = rows.map { (h, v) -> Item(h.text, h.partOfSpeech, v, saved = false) }
            _state.update { it.copy(items = withSaved(items)) }
        }
    }

    /** Re-reads which rows are already saved (after a change elsewhere). */
    fun refresh() {
        scope.launch { _state.update { s -> s.copy(items = withSaved(s.items)) } }
    }

    fun dismissError() = _state.update { it.copy(failed = false) }

    fun hide(item: Item) = _state.update { it.copy(hidden = it.hidden + item.text) }

    /** + Add: no sentence; Source `suggested` titled with the origin word. */
    fun add(item: Item) {
        val word = _state.value.word ?: return
        scope.launch {
            try {
                store.capture(
                    CaptureInput(
                        term = item.text,
                        capturedAt = now(),
                        senses = listOfNotNull(item.variant?.newSense(dictVersion)),
                        source = SourceInput(SourceInput.Kind.SUGGESTED, title = word),
                    ),
                )
                _state.update { s -> s.copy(items = withSaved(s.items)) }
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _state.update { it.copy(failed = true) }
            }
        }
    }

    private suspend fun withSaved(items: List<Item>): List<Item> = store.read { r ->
        items.map { it.copy(saved = r.entryId(matching = it.text) != null) }
    }
}

/** The section (ui.md §4.7); hidden when there are no rows. */
@Composable
fun RelatedWordsSection(state: RelatedWords.State, related: RelatedWords, title: String) {
    if (state.failed) {
        AlertDialog(
            onDismissRequest = related::dismissError,
            title = { Text(stringResource(R.string.something_went_wrong)) },
            confirmButton = { TextButton(onClick = related::dismissError) { Text(stringResource(R.string.ok)) } },
        )
    }
    val visible = state.visible
    if (visible.isEmpty()) return
    var preview by remember { mutableStateOf<RelatedWords.Item?>(null) }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text(title, style = MaterialTheme.typography.titleSmall, color = MaterialTheme.colorScheme.primary, modifier = Modifier.semantics { heading() })
        if (state.allSaved) {
            Text(stringResource(R.string.all_related_saved), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        visible.forEach { item ->
            Row(Modifier.fillMaxWidth().heightIn(min = 48.dp), verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f).clickable { preview = item }.padding(vertical = 6.dp)) {
                    Text(item.text, fontWeight = FontWeight.SemiBold)
                    item.variant?.let {
                        Text(it.translation, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                }
                if (item.saved) {
                    ToriBadge(stringResource(R.string.in_vocabulary), LocalToriColors.current.successFill, LocalToriColors.current.success)
                } else {
                    TextButton(onClick = { related.add(item) }) { Text("+ " + stringResource(R.string.add)) }
                    IconButton(onClick = { related.hide(item) }) {
                        Icon(Icons.Filled.Close, contentDescription = stringResource(R.string.hide_word, item.text))
                    }
                }
            }
        }
    }
    preview?.let { item ->
        RelatedPreviewSheet(state.items.firstOrNull { it.text == item.text } ?: item, onAdd = { related.add(item) }, onClose = { preview = null })
    }
}

/** A tap on a row: word, part of speech, translation, definition, Add to my words, Close. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun RelatedPreviewSheet(item: RelatedWords.Item, onAdd: () -> Unit, onClose: () -> Unit) {
    ModalBottomSheet(onDismissRequest = onClose) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(item.text, style = MaterialTheme.typography.headlineMedium)
            Text(item.partOfSpeech, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            item.variant?.let { v ->
                Text(v.translation, style = MaterialTheme.typography.titleMedium)
                v.gloss?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            }
            if (item.saved) {
                ToriBadge(stringResource(R.string.in_vocabulary), LocalToriColors.current.successFill, LocalToriColors.current.success)
            } else {
                Button(onClick = {
                    onAdd()
                    onClose()
                }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.add_to_my_words)) }
            }
            TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.close)) }
        }
    }
}
