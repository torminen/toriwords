package com.toriwords.app

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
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
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.unit.dp
import com.toriwords.core.TextKey
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.ToriTopBar
import com.toriwords.store.EntryStatus

/** Typing and the preview on top of it; Back from the preview returns to typing with the text kept. */
@Composable
fun AddScreen(vm: AddViewModel, ui: AddViewModel.Ui, onBack: () -> Unit, openEntry: (String) -> Unit) {
    val preview = ui.preview
    BackHandler(enabled = preview != null, onBack = vm::closePreview)
    if (preview == null) Typing(vm, ui, onBack, openEntry) else Preview(vm, preview, openEntry)
    if (ui.failed) {
        AlertDialog(
            onDismissRequest = vm::dismissError,
            title = { Text(stringResource(R.string.something_went_wrong)) },
            confirmButton = { TextButton(onClick = vm::dismissError) { Text(stringResource(R.string.ok)) } },
        )
    }
}

@Composable
private fun Typing(vm: AddViewModel, ui: AddViewModel.Ui, onBack: () -> Unit, openEntry: (String) -> Unit) {
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { focus.requestFocus() }
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.add), onBack, stringResource(R.string.back)) }) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            OutlinedTextField(
                value = ui.text,
                onValueChange = vm::onText,
                placeholder = { Text(stringResource(R.string.add_a_word_field)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Next),
                keyboardActions = KeyboardActions(onNext = { vm.next() }),
                modifier = Modifier.fillMaxWidth().focusRequester(focus),
            )
            ui.saved?.takeIf { ui.text.isEmpty() }?.let {
                Text("✓ " + stringResource(R.string.saved), color = LocalToriColors.current.success)
            }
            ui.matches.forEach { row ->
                Row(
                    Modifier.fillMaxWidth().clickable { openEntry(row.id.toString()) }.padding(vertical = 8.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(row.text, fontWeight = FontWeight.SemiBold)
                        Text(translationLine(row.translation), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                    }
                    InVocabularyBadge()
                }
            }
            if (ui.text.isEmpty() && ui.saved == null) FirstRunCard(onAdd = null)
        }
    }
}

@Composable
private fun InVocabularyBadge() {
    val c = LocalToriColors.current
    Surface(shape = MaterialTheme.shapes.extraSmall, color = c.infoFill, contentColor = c.accent) {
        Text(stringResource(R.string.in_your_vocabulary), style = MaterialTheme.typography.labelMedium, modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp))
    }
}

@Composable
private fun Preview(vm: AddViewModel, p: AddViewModel.Preview, openEntry: (String) -> Unit) {
    Scaffold(
        topBar = {
            ToriTopBar(stringResource(R.string.add), vm::closePreview, stringResource(R.string.back)) {
                TextButton(onClick = vm::save) { Text(stringResource(R.string.save)) }
            }
        },
    ) { padding ->
        Column(
            Modifier.fillMaxSize().padding(padding).imePadding().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(p.term, style = MaterialTheme.typography.headlineMedium)
            p.existing?.let { ExistingBanner(it, p, vm, openEntry) }
            Section(R.string.translation)
            Field(p.translation, R.string.type_a_translation) { vm.edit(p.copy(translation = it)) }
            Section(R.string.definition)
            Field(p.definition, R.string.definition) { vm.edit(p.copy(definition = it)) }
            Field(p.sentence, R.string.sentence_optional, singleLine = false) { vm.edit(p.copy(sentence = it)) }
            Field(p.source, R.string.source_optional) { vm.edit(p.copy(source = it)) }
            Section(R.string.tags)
            TagEditor(p.tags) { vm.edit(p.copy(tags = it)) }
        }
    }
}

@Composable
private fun ExistingBanner(e: AddViewModel.Existing, p: AddViewModel.Preview, vm: AddViewModel, openEntry: (String) -> Unit) {
    val c = LocalToriColors.current
    Surface(shape = MaterialTheme.shapes.medium, color = c.infoFill) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            val excluded = e.status != EntryStatus.ACTIVE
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
            Text(
                stringResource(if (excluded) R.string.save_adds_sentence_and_meanings else R.string.save_adds_new_meanings),
                style = MaterialTheme.typography.bodyMedium,
            )
            if (excluded) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(stringResource(R.string.resume_learning), Modifier.weight(1f))
                    Switch(checked = p.resume, onCheckedChange = { vm.edit(p.copy(resume = it)) })
                }
            }
            TextButton(onClick = { openEntry(e.id.toString()) }) { Text(stringResource(R.string.open_word)) }
        }
    }
}

@Composable
private fun Section(title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 8.dp).semantics { heading() },
    )
}

@Composable
private fun Field(value: String, label: Int, singleLine: Boolean = true, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(stringResource(label)) }, singleLine = singleLine, modifier = Modifier.fillMaxWidth())
}

/** Tag editor (ui.md §4.6), M1 cut: input chips with ✕ and an "Add tag" field; no existing-tag suggestions yet. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagEditor(tags: List<String>, onChange: (List<String>) -> Unit) {
    var input by rememberSaveable { mutableStateOf("") }
    fun add() {
        val name = input.trim()
        if (TextKey.tagKey(name).isNotEmpty() && tags.none { TextKey.tagKey(it) == TextKey.tagKey(name) }) onChange(tags + name)
        input = ""
    }
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        tags.forEach { tag ->
            val remove = stringResource(R.string.remove_tag, tag)
            InputChip(
                selected = false,
                onClick = { onChange(tags - tag) },
                label = { Text(tag) },
                trailingIcon = { Icon(Icons.Filled.Close, contentDescription = remove) },
            )
        }
    }
    OutlinedTextField(
        value = input,
        onValueChange = { input = it },
        label = { Text(stringResource(R.string.add_tag)) },
        singleLine = true,
        keyboardOptions = KeyboardOptions(imeAction = ImeAction.Done),
        keyboardActions = KeyboardActions(onDone = { add() }),
        modifier = Modifier.fillMaxWidth(),
    )
}
