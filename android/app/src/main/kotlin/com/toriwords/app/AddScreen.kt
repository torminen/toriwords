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
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.InputChip
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SegmentedButton
import androidx.compose.material3.SegmentedButtonDefaults
import androidx.compose.material3.SingleChoiceSegmentedButtonRow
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
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.toriwords.core.Capture
import com.toriwords.core.TextKey
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.ToriBadge
import com.toriwords.designsystem.ToriTopBar
import com.toriwords.store.EntryStatus
import com.toriwords.store.SenseSource

/** Typing and the preview on top of it; Back from the preview returns to typing with the text kept. */
@Composable
fun AddScreen(
    vm: AddViewModel,
    ui: AddViewModel.Ui,
    onBack: () -> Unit,
    openEntry: (String) -> Unit,
    /** Epoch seconds; the widget hint stays hidden until then. */
    hintSnoozedUntil: Long = Long.MAX_VALUE,
    onSnoozeHint: () -> Unit = {},
) {
    val preview = ui.preview
    BackHandler(enabled = preview != null, onBack = vm::closePreview)
    if (preview == null) Typing(vm, ui, onBack, openEntry, hintSnoozedUntil, onSnoozeHint) else Preview(vm, preview, openEntry)
    if (ui.failed) {
        AlertDialog(
            onDismissRequest = vm::dismissError,
            title = { Text(stringResource(R.string.something_went_wrong)) },
            confirmButton = { TextButton(onClick = vm::dismissError) { Text(stringResource(R.string.ok)) } },
        )
    }
}

@Composable
private fun Typing(
    vm: AddViewModel,
    ui: AddViewModel.Ui,
    onBack: () -> Unit,
    openEntry: (String) -> Unit,
    hintSnoozedUntil: Long,
    onSnoozeHint: () -> Unit,
) {
    val hint = rememberWidgetHintState()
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
            if (ui.chips.isNotEmpty()) {
                SentencePicker(ui, vm)
            } else {
                if (ui.russian) {
                    Section(if (ui.completions.isEmpty()) R.string.type_english_word else R.string.russian_to_english)
                }
                ui.completions.forEach { row ->
                    CompletionRow(row) { if (row.entry != null) openEntry(row.entry.toString()) else vm.pick(row) }
                }
            }
            if (ui.saved != null && ui.text.isEmpty()) {
                val related by vm.related.state.collectAsStateWithLifecycle()
                RelatedWordsSection(related, vm.related, stringResource(R.string.related_to, ui.saved))
                if (widgetHintVisible(hint.placed, hintSnoozedUntil, System.currentTimeMillis())) WidgetHint(hint, onNotNow = onSnoozeHint)
            }
            if (ui.text.isEmpty() && ui.saved == null) FirstRunCard(onAdd = null)
        }
    }
}

@Composable
private fun CompletionRow(row: Completion, onClick: () -> Unit) {
    Row(Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(
                buildAnnotatedString {
                    withStyle(SpanStyle(fontWeight = FontWeight.SemiBold)) { append(row.text) }
                    row.partOfSpeech?.let {
                        append("  ")
                        withStyle(SpanStyle(color = MaterialTheme.colorScheme.onSurfaceVariant)) { append(it) }
                    }
                },
            )
            row.translation?.let {
                Text(it, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        if (row.entry != null) {
            ToriBadge(stringResource(R.string.in_your_vocabulary), LocalToriColors.current.infoFill, LocalToriColors.current.accent)
        }
    }
}

/** First tap picks a word; a tap next to the selection extends it; any other tap starts again. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SentencePicker(ui: AddViewModel.Ui, vm: AddViewModel) {
    var range by remember(ui.text) { mutableStateOf<IntRange?>(null) }
    fun tap(i: Int) {
        val r = range
        range = when {
            r == null -> i..i
            i == r.first - 1 -> i..r.last
            i == r.last + 1 -> r.first..i
            r == i..i -> null
            else -> i..i
        }
    }
    if (ui.phrases.isNotEmpty()) {
        Section(R.string.phrases)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            ui.phrases.forEach { phrase -> FilterChip(selected = false, onClick = { vm.pickPhrase(phrase) }, label = { Text(phrase) }) }
        }
    }
    Section(R.string.tap_word_to_save)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        ui.chips.forEachIndexed { i, word ->
            FilterChip(selected = range?.contains(i) == true, onClick = { tap(i) }, label = { Text(word) })
        }
    }
    range?.let { r ->
        Button(onClick = { vm.pickChips(r.first, r.last) }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.continue_)) }
    }
    Text(stringResource(R.string.text_kept_as_sentence), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
}

@Composable
private fun Preview(vm: AddViewModel, p: AddViewModel.Preview, openEntry: (String) -> Unit) {
    SpeechLifecycle()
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
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(p.term, style = MaterialTheme.typography.headlineMedium)
                SpeakerButton(p.term, Capture.clean(p.sentence).text.ifEmpty { null })
            }
            listOfNotNull(p.ipa, p.partOfSpeech).takeIf { it.isNotEmpty() }?.let {
                Text(it.joinToString(" · "), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            p.forms?.let { f ->
                Section(R.string.save_as)
                SingleChoiceSegmentedButtonRow(Modifier.fillMaxWidth()) {
                    listOf(f.base, f.typed).forEachIndexed { i, w ->
                        SegmentedButton(selected = p.term == w, onClick = { vm.useForm(w) }, shape = SegmentedButtonDefaults.itemShape(i, 2)) { Text(w) }
                    }
                }
            }
            if (p.phrases.isNotEmpty()) PhraseChips(p, vm)
            p.existing?.let { ExistingBanner(it, p, vm, openEntry) }
            Section(R.string.translation)
            if (p.loading || p.machinePending) LinearProgressIndicator(Modifier.fillMaxWidth())
            p.choices.forEach { c ->
                Row(
                    Modifier.fillMaxWidth().toggleable(c.checked, enabled = !c.existing, role = Role.Checkbox) { vm.toggle(c) },
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Checkbox(checked = c.checked, onCheckedChange = null, enabled = !c.existing)
                    Text(c.sense.translation ?: "", Modifier.padding(start = 8.dp).weight(1f))
                    if (c.sense.source == SenseSource.MT_MLKIT) MachineBadge()
                }
            }
            if (!p.loading && !p.machinePending && p.choices.isEmpty()) {
                Text(stringResource(R.string.no_suggestions), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Field(p.translation, R.string.type_a_translation) { vm.edit(p.copy(translation = it)) }
            Section(R.string.definition)
            p.definitions.forEach { Text(it, style = MaterialTheme.typography.bodyMedium) }
            Field(p.definition, R.string.definition) { vm.edit(p.copy(definition = it)) }
            Field(p.sentence, R.string.sentence_optional, singleLine = false) { vm.edit(p.copy(sentence = it)) }
            p.sentenceHelp?.let {
                Text(stringResource(R.string.in_this_sentence, it), style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
            Field(p.source, R.string.source_optional) { vm.edit(p.copy(source = it)) }
            Section(R.string.tags)
            TagEditor(p.tags) { vm.edit(p.copy(tags = it)) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun PhraseChips(p: AddViewModel.Preview, vm: AddViewModel) {
    Section(R.string.phrases)
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        p.phrases.forEach { phrase ->
            FilterChip(selected = p.phraseOf != null && p.term == phrase, onClick = { vm.togglePhrase(phrase) }, label = { Text(phrase) })
        }
    }
}

@Composable
private fun ExistingBanner(e: PreviewLookup.Existing, p: AddViewModel.Preview, vm: AddViewModel, openEntry: (String) -> Unit) {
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

/**
 * Tag editor (ui.md §4.6): input chips with ✕, an "Add tag" field, and while typing the matching existing tags with their
 * counts plus Create tag "…". Suggestions come from [LocalTagChoices].
 */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun TagEditor(tags: List<String>, onChange: (List<String>) -> Unit) {
    val choices = LocalTagChoices.current
    var input by rememberSaveable { mutableStateOf("") }
    fun add(text: String) {
        val name = text.trim()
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
        keyboardActions = KeyboardActions(onDone = { add(input) }),
        modifier = Modifier.fillMaxWidth(),
    )
    val suggestions = tagSuggestions(input, tags, choices.tags)
    suggestions.matches.forEach { tag ->
        ListItem(
            headlineContent = { Text(tag.name) },
            trailingContent = { Text((choices.counts[tag.id] ?: 0).toString()) },
            modifier = Modifier.clickable { add(tag.name) },
        )
    }
    if (suggestions.canCreate) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.create_tag, input.trim())) },
            leadingContent = { Icon(Icons.Filled.Add, contentDescription = null) },
            modifier = Modifier.clickable { add(input) },
        )
    }
}

/** The "Machine translation" label on an ML Kit variant (Add choices, Entry suggested meanings). */
@Composable
internal fun MachineBadge() = ToriBadge(stringResource(R.string.machine_translation), LocalToriColors.current.infoFill, LocalToriColors.current.accent)
