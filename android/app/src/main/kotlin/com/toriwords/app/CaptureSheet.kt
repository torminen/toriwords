package com.toriwords.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.KeyboardArrowDown
import androidx.compose.material.icons.filled.KeyboardArrowUp
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.toriwords.core.TextKey
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.store.EntryStatus
import com.toriwords.store.SenseSource
import kotlinx.coroutines.delay

/** The capture sheet (ui.md §4.3). */
@OptIn(ExperimentalMaterial3Api::class, ExperimentalLayoutApi::class)
@Composable
fun CaptureSheet(vm: CaptureViewModel, ui: CaptureViewModel.Ui, onClose: () -> Unit) {
    val colors = LocalToriColors.current
    LaunchedEffect(ui.saved) {
        if (ui.saved) {
            delay(700)
            onClose()
        }
    }
    ModalBottomSheet(onDismissRequest = onClose, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Box {
            Column(
                Modifier.fillMaxWidth().verticalScroll(rememberScrollState()).imePadding().navigationBarsPadding()
                    .padding(horizontal = 20.dp).padding(bottom = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (ui.chips != null) {
                    Text(stringResource(R.string.tap_word_to_save), style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        ui.chips.forEachIndexed { i, word ->
                            FilterChip(selected = ui.chosen?.contains(i) == true, onClick = { vm.tapChip(i) }, label = { Text(word) })
                        }
                    }
                    Help(ui.help)
                } else {
                    val focus = remember { FocusRequester() }
                    if (ui.linkOnly) LaunchedEffect(Unit) { focus.requestFocus() }
                    OutlinedTextField(
                        value = ui.term,
                        onValueChange = vm::onTerm,
                        label = { Text(stringResource(R.string.word_or_phrase)) },
                        isError = !ui.latin && ui.term.isNotBlank(),
                        supportingText = if (!ui.latin && ui.term.isNotBlank()) {
                            { Text(stringResource(R.string.saves_english_only), color = colors.danger) }
                        } else {
                            null
                        },
                        modifier = Modifier.fillMaxWidth().focusRequester(focus),
                    )
                    OutlinedTextField(
                        value = ui.sentence,
                        onValueChange = vm::onSentence,
                        label = { Text(stringResource(R.string.sentence_optional)) },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Help(ui.help)
                }
                ui.ipa?.takeIf { ui.entryText != null }?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.textSecondary) }
                Offers(vm, ui)
                ui.existing?.let { ExistingBanner(vm, ui, it) }
                Heading(R.string.translation)
                if (ui.loading) LinearProgressIndicator(Modifier.fillMaxWidth())
                ui.choices.forEach { c ->
                    Row(
                        Modifier.fillMaxWidth().toggleable(c.checked, role = Role.Checkbox) { vm.toggle(c) },
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Checkbox(checked = c.checked, onCheckedChange = null)
                        Column(Modifier.padding(start = 8.dp)) {
                            Text(c.sense.translation ?: "")
                            if (c.sense.source == SenseSource.MT_MLKIT) {
                                Text(stringResource(R.string.machine_translation), style = MaterialTheme.typography.labelSmall, color = colors.textSecondary)
                            } else {
                                listOfNotNull(c.sense.partOfSpeech, c.sense.definition).takeIf { it.isNotEmpty() }?.let {
                                    Text(it.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = colors.textSecondary, maxLines = 2)
                                }
                            }
                        }
                    }
                }
                OutlinedTextField(
                    value = ui.translation,
                    onValueChange = vm::onTranslation,
                    label = { Text(stringResource(R.string.translation_optional)) },
                    supportingText = if (ui.pending && !ui.loading) {
                        { Text(stringResource(R.string.saved_as_pending)) }
                    } else {
                        null
                    },
                    modifier = Modifier.fillMaxWidth(),
                )
                OutlinedTextField(
                    value = ui.sourceTitle,
                    onValueChange = vm::onSourceTitle,
                    label = { Text(stringResource(R.string.source_title)) },
                    supportingText = ui.sourceLabel?.let { { Text(it) } },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Tags(vm, ui)
                Button(onClick = vm::save, enabled = ui.canSave, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(R.string.save))
                }
            }
            if (ui.saved) {
                Surface(Modifier.align(Alignment.Center), shape = RoundedCornerShape(50), color = colors.successFill) {
                    Row(Modifier.padding(horizontal = 16.dp, vertical = 10.dp), verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Filled.Check, contentDescription = null, tint = colors.success)
                        Text(stringResource(R.string.saved), Modifier.padding(start = 6.dp))
                    }
                }
            }
        }
    }
    if (ui.failed) {
        AlertDialog(
            onDismissRequest = vm::dismissError,
            title = { Text(stringResource(R.string.something_went_wrong)) },
            confirmButton = { TextButton(onClick = vm::dismissError) { Text(stringResource(R.string.ok)) } },
        )
    }
}

@Composable
private fun Help(help: String?) {
    help ?: return
    Text(stringResource(R.string.in_this_sentence, help), style = MaterialTheme.typography.bodySmall, color = LocalToriColors.current.textSecondary)
}

@Composable
private fun Heading(title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 4.dp).semantics { heading() },
    )
}

/** "Save as" base form / captured form, and the dictionary phrases in the captured text. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Offers(vm: CaptureViewModel, ui: CaptureViewModel.Ui) {
    ui.forms?.let { f ->
        Heading(R.string.save_as)
        SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
            listOf(f.base, f.typed).forEachIndexed { i, w ->
                SegmentedButton(selected = ui.entryText == w, onClick = { vm.useForm(w) }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(w) }
            }
        }
    }
    if (ui.phrases.isNotEmpty()) {
        Heading(R.string.phrases)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.phrases.forEach { p -> FilterChip(selected = ui.entryText == p, onClick = { vm.togglePhrase(p) }, label = { Text(p) }) }
        }
    }
}

/** "Already in your vocabulary", or the known/paused banner with Resume learning. */
@Composable
private fun ExistingBanner(vm: CaptureViewModel, ui: CaptureViewModel.Ui, e: PreviewLookup.Existing) {
    val c = LocalToriColors.current
    Surface(shape = MaterialTheme.shapes.medium, color = c.infoFill) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                stringResource(
                    when (e.status) {
                        EntryStatus.ACTIVE -> R.string.already_in_vocabulary
                        EntryStatus.KNOWN -> R.string.marked_as_known
                        EntryStatus.PAUSED -> R.string.paused_this_word
                    },
                ),
                fontWeight = FontWeight.SemiBold,
            )
            if (e.translations.isNotEmpty()) {
                Text(e.translations.take(3).joinToString(", "), style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
            }
            if (e.status != EntryStatus.ACTIVE) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.resume_learning), Modifier.weight(1f))
                    Switch(checked = ui.resume, onCheckedChange = vm::onResume)
                }
            }
            Text(stringResource(R.string.save_adds_sentence_and_source), style = MaterialTheme.typography.bodySmall)
        }
    }
}

/** Collapsed "Tags" row with the chosen tags; expanded: the tag editor and the suggestions not chosen yet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun Tags(vm: CaptureViewModel, ui: CaptureViewModel.Ui) {
    var open by rememberSaveable { mutableStateOf(false) }
    Row(
        Modifier.fillMaxWidth().clickable { open = !open }.padding(vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(stringResource(R.string.tags), Modifier.semantics { heading() }, style = MaterialTheme.typography.titleSmall)
        Text(
            ui.tags.joinToString(", "),
            Modifier.weight(1f).padding(horizontal = 12.dp),
            color = LocalToriColors.current.textSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Icon(if (open) Icons.Filled.KeyboardArrowUp else Icons.Filled.KeyboardArrowDown, contentDescription = null)
    }
    if (!open) return
    TagEditor(ui.tags, vm::onTags)
    val chosen = ui.tags.map(TextKey::tagKey).toSet()
    val offered = ui.tagSuggestions.filter { TextKey.tagKey(it) !in chosen }
    if (offered.isNotEmpty()) {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            offered.forEach { name -> SuggestionChip(onClick = { vm.onTags(ui.tags + name) }, label = { Text(name) }) }
        }
    }
}
