package com.toriwords.app

import androidx.annotation.StringRes
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AddCircle
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.CustomAccessibilityAction
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.customActions
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.AnnotatedString
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.toriwords.core.CardDirection
import com.toriwords.core.CardStage
import com.toriwords.core.Highlight
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.ToriTopBar
import com.toriwords.store.EntryDetail
import com.toriwords.store.EntryDraft
import com.toriwords.store.EntryStatus
import com.toriwords.store.NewSense
import com.toriwords.store.SenseSource
import com.toriwords.store.TranslationState
import java.net.URI

@Composable
fun EntryScreen(vm: EntryViewModel, ui: EntryViewModel.Ui, onBack: () -> Unit) {
    var confirmDelete by rememberSaveable { mutableStateOf(false) }
    LaunchedEffect(ui.closed) { if (ui.closed) onBack() }
    val e = ui.detail
    SpeechLifecycle()

    Scaffold(
        topBar = {
            ToriTopBar("", onBack, stringResource(R.string.back)) {
                if (e != null) {
                    IconButton(onClick = { vm.edit() }) { Icon(Icons.Filled.Edit, stringResource(R.string.edit)) }
                    StatusMenu(e.status, vm::setStatus) { confirmDelete = true }
                }
            }
        },
    ) { padding ->
        if (e != null) ReadMode(e, ui, vm, Modifier.padding(padding)) { vm.edit(addMeaning = true) }
    }

    if (e != null) ui.draft?.let { EditDialog(it, ui, vm) { confirmDelete = true } }
    if (confirmDelete && e != null) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text(stringResource(R.string.delete_word_title, e.text)) },
            text = { Text(stringResource(R.string.delete_word_body)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    vm.delete()
                }) {
                    Text(stringResource(R.string.delete), color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { confirmDelete = false }) { Text(stringResource(R.string.cancel)) } },
        )
    }
    if (ui.deletedElsewhere) {
        AlertDialog(
            onDismissRequest = onBack,
            title = { Text(stringResource(R.string.deleted_on_another_device)) },
            confirmButton = { TextButton(onClick = onBack) { Text(stringResource(R.string.ok)) } },
        )
    }
    if (ui.failed) {
        AlertDialog(
            onDismissRequest = vm::dismissError,
            title = { Text(stringResource(R.string.something_went_wrong)) },
            confirmButton = { TextButton(onClick = vm::dismissError) { Text(stringResource(R.string.ok)) } },
        )
    }
}

/** ⋮: I already know this / Pause, or Resume learning; then Delete. */
@Composable
private fun StatusMenu(status: EntryStatus, set: (EntryStatus) -> Unit, delete: () -> Unit) {
    var expanded by remember { mutableStateOf(false) }
    IconButton(onClick = { expanded = true }) { Icon(Icons.Filled.MoreVert, stringResource(R.string.more)) }
    DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
        @Composable
        fun item(@StringRes label: Int, action: () -> Unit) = DropdownMenuItem(text = { Text(stringResource(label)) }, onClick = {
            expanded = false
            action()
        })
        if (status == EntryStatus.ACTIVE) {
            item(R.string.i_already_know_this) { set(EntryStatus.KNOWN) }
            item(R.string.pause) { set(EntryStatus.PAUSED) }
        } else {
            item(R.string.resume_learning) { set(EntryStatus.ACTIVE) }
        }
        item(R.string.delete, delete)
    }
}

@Composable
private fun ReadMode(e: EntryDetail, ui: EntryViewModel.Ui, vm: EntryViewModel, modifier: Modifier, addMeaning: () -> Unit) {
    val c = LocalToriColors.current
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(e.text, style = MaterialTheme.typography.headlineMedium)
            SpeakerButton(e.text, e.contexts.firstNotNullOfOrNull { it.sentence })
            Spacer(Modifier.weight(1f))
            StageBadge(e.stage)
        }
        e.ipa?.let { Text(it, color = c.textSecondary) }
        if (ui.checkBanner) {
            Banner(c.infoFill) {
                Text(stringResource(R.string.check_translation), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.translation_added_check), style = MaterialTheme.typography.bodyMedium)
            }
        }

        Header(R.string.meanings)
        meaningRows(e.senses).forEach { m ->
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(m.translations.ifEmpty { listOf("—") }.joinToString(", "), fontWeight = FontWeight.SemiBold)
                    m.partOfSpeech?.let { Text(it, color = c.textSecondary) }
                }
                m.definition?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary) }
            }
        }
        if (ui.offered.isNotEmpty()) {
            Header(R.string.suggested_meanings)
            ui.offered.forEach { s ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.translation ?: "", Modifier.weight(1f))
                    if (s.source == SenseSource.MT_MLKIT) MachineBadge()
                    TextButton(onClick = { vm.addSuggested(s) }) { Text(stringResource(R.string.add)) }
                }
            }
        }
        when (e.translation) {
            TranslationState.NotFound -> Banner(c.warningFill) {
                Text(stringResource(R.string.no_translation_found_add_own), fontWeight = FontWeight.SemiBold)
                Text(stringResource(R.string.not_reviewed_until_translation), style = MaterialTheme.typography.bodyMedium)
                Row {
                    TextButton(onClick = addMeaning) { Text(stringResource(R.string.add_meaning)) }
                    TextButton(onClick = vm::tryAgain, enabled = !ui.retrying) { Text(stringResource(R.string.try_again)) }
                }
            }
            TranslationState.Pending -> {
                Text(stringResource(R.string.translation_pending), color = c.textSecondary)
                TextButton(onClick = addMeaning) { Text(stringResource(R.string.add_meaning)) }
            }
            TranslationState.None -> TextButton(onClick = addMeaning) { Text(stringResource(R.string.add_meaning)) }
            is TranslationState.Has -> {}
        }

        val sentences = e.contexts.filter { it.sentence != null || it.sourceTitle != null || it.sourceUrl != null }
        if (sentences.isNotEmpty()) {
            Header(R.string.sentences)
            sentences.forEach { SentenceRow(it) }
        }
        if (e.tags.isNotEmpty()) {
            Header(R.string.tags)
            Text(e.tags.joinToString(", ") { it.name })
        }
        e.note?.let {
            Header(R.string.note)
            Text(it)
        }
        if (e.cards.isNotEmpty() && e.status == EntryStatus.ACTIVE) {
            Header(R.string.settings_learning)
            e.cards.forEach { card ->
                Row {
                    Text(stringResource(directionLabel(card.direction)), Modifier.weight(1f))
                    Column(horizontalAlignment = Alignment.End) {
                        Text(stringResource(cardStageLabel(card.stage)))
                        nextReview(card.dueDay?.let { it - ui.today })?.let {
                            Text(it, style = MaterialTheme.typography.bodyMedium, color = c.textSecondary)
                        }
                    }
                }
            }
        }
        val related by vm.related.state.collectAsStateWithLifecycle()
        RelatedWordsSection(related, vm.related, stringResource(R.string.related_words))
    }
}

@Composable
private fun SentenceRow(ctx: EntryDetail.Context) {
    val c = LocalToriColors.current
    val uri = LocalUriHandler.current
    Column {
        ctx.sentence?.let {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Text(highlighted(it, ctx.highlight, c.accent), Modifier.weight(1f))
                SpeakerButton(it, label = R.string.play_sentence)
            }
        }
        val web = ctx.sourceUrl?.takeIf { it.startsWith("http") }
        val label = ctx.sourceTitle ?: web?.let { runCatching { URI(it).host }.getOrNull() } ?: ctx.sourceUrl
        label?.let {
            Text(
                "— $it",
                style = MaterialTheme.typography.bodyMedium,
                color = if (web != null) c.accent else c.textSecondary,
                modifier = if (web != null) Modifier.clickable { uri.openUri(web) } else Modifier,
            )
        }
    }
}

/** The highlighted word bold in the accent colour; a range outside the sentence (stale data) is ignored. */
private fun highlighted(sentence: String, h: Highlight?, color: androidx.compose.ui.graphics.Color): AnnotatedString = buildAnnotatedString {
    append(sentence)
    if (h != null && h.offset >= 0 && h.length > 0 && h.offset + h.length <= sentence.length) {
        addStyle(SpanStyle(fontWeight = FontWeight.SemiBold, color = color), h.offset, h.offset + h.length)
    }
}

@StringRes
private fun directionLabel(d: CardDirection): Int = when (d) {
    CardDirection.RECOGNITION -> R.string.english_to_russian
    CardDirection.RECALL -> R.string.russian_to_english
    CardDirection.CLOZE -> R.string.fill_in_the_blank
}

@StringRes
private fun cardStageLabel(s: CardStage): Int = when (s) {
    CardStage.NEW -> R.string.stage_new
    CardStage.LEARNING -> R.string.stage_learning
    CardStage.KNOWN_WELL -> R.string.stage_known_well
}

/** One read-mode meaning row: Senses with the same definition and part of speech merge; no definition keeps its own row. */
internal data class MeaningRow(val translations: List<String>, val partOfSpeech: String?, val definition: String?)

internal fun meaningRows(senses: List<EntryDetail.Sense>): List<MeaningRow> {
    val rows = ArrayList<MeaningRow>()
    for (s in senses) {
        val definition = s.definition?.ifEmpty { null }
        val translation = s.translation?.ifEmpty { null }
        val i = if (definition == null) -1 else rows.indexOfFirst { it.definition == definition && it.partOfSpeech == s.partOfSpeech }
        if (i >= 0) {
            if (translation != null && translation !in rows[i].translations) rows[i] = rows[i].copy(translations = rows[i].translations + translation)
        } else {
            rows.add(MeaningRow(listOfNotNull(translation), s.partOfSpeech, definition))
        }
    }
    return rows
}

@Composable
private fun Header(@StringRes title: Int) {
    Text(
        stringResource(title),
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(top = 12.dp).semantics { heading() },
    )
}

@Composable
private fun Banner(fill: androidx.compose.ui.graphics.Color, content: @Composable ColumnScope.() -> Unit) {
    Surface(shape = MaterialTheme.shapes.medium, color = fill) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp), content = content)
    }
}

/** Edit mode (ui.md §4.5): a full-screen dialog with ✕ / Save. Back is ✕. */
@Composable
private fun EditDialog(d: EntryDraft, ui: EntryViewModel.Ui, vm: EntryViewModel, onDelete: () -> Unit) {
    Dialog(onDismissRequest = vm::cancelEdit, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Scaffold(
            topBar = {
                ToriTopBar(stringResource(R.string.edit), vm::cancelEdit, stringResource(R.string.close), Icons.Filled.Close) {
                    TextButton(onClick = { vm.save() }, enabled = d.canSave) { Text(stringResource(R.string.save)) }
                }
            },
        ) { padding ->
            EditForm(d, ui.unused, vm::change, onDelete, Modifier.padding(padding).imePadding())
        }
    }
    if (ui.confirmDiscard) {
        AlertDialog(
            onDismissRequest = vm::keepEditing,
            title = { Text(stringResource(R.string.discard_changes)) },
            confirmButton = { TextButton(onClick = vm::discard) { Text(stringResource(R.string.discard)) } },
            dismissButton = { TextButton(onClick = vm::keepEditing) { Text(stringResource(R.string.keep_editing)) } },
        )
    }
    ui.mergeTarget?.let { text ->
        AlertDialog(
            onDismissRequest = vm::cancelMerge,
            title = { Text(stringResource(R.string.already_in_vocabulary_named, text)) },
            text = { Text(stringResource(R.string.merge_body)) },
            confirmButton = { TextButton(onClick = { vm.save(merge = true) }) { Text(stringResource(R.string.merge)) } },
            dismissButton = { TextButton(onClick = vm::cancelMerge) { Text(stringResource(R.string.cancel)) } },
        )
    }
}

@Composable
private fun EditForm(d: EntryDraft, suggestions: List<NewSense>, change: (EntryDraft) -> Unit, onDelete: () -> Unit, modifier: Modifier) {
    val c = LocalToriColors.current
    Column(
        modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(horizontal = 20.dp, vertical = 8.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Field(d.text, R.string.word_or_phrase) { change(d.copy(text = it)) }
        Field(d.ipa, R.string.ipa) { change(d.copy(ipa = it)) }

        Header(R.string.meanings)
        MeaningsEditor(d.meanings) { change(d.copy(meanings = it)) }
        suggestions.forEach { s ->
            val label = stringResource(R.string.add_meaning_named, s.translation ?: "")
            Row(
                Modifier.fillMaxWidth().heightIn(min = 48.dp).clickable { change(d.copy(meanings = d.meanings + EntryDraft.Meaning(s))) }
                    .semantics(mergeDescendants = true) { contentDescription = label },
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(Icons.Filled.AddCircle, contentDescription = null, tint = c.success)
                Text(s.translation ?: "", Modifier.padding(start = 12.dp).weight(1f))
                if (s.source == SenseSource.MT_MLKIT) MachineBadge()
            }
        }
        AddRow(R.string.add_meaning) { change(d.copy(meanings = d.meanings + EntryDraft.Meaning())) }

        Header(R.string.sentences)
        d.sentences.forEachIndexed { i, s ->
            Row(verticalAlignment = Alignment.CenterVertically) {
                RemoveButton { change(d.copy(sentences = d.sentences.filterIndexed { j, _ -> j != i })) }
                Column(Modifier.weight(1f)) {
                    if (s.context == null) {
                        val set = { n: EntryDraft.Sentence -> change(d.copy(sentences = d.sentences.mapIndexed { j, o -> if (j == i) n else o })) }
                        Field(s.text, R.string.sentence, singleLine = false) { set(s.copy(text = it)) }
                        Field(s.source ?: "", R.string.source_optional) { set(s.copy(source = it)) }
                    } else {
                        Text(s.text)
                        s.source?.let { Text("— $it", style = MaterialTheme.typography.bodyMedium, color = c.textSecondary) }
                    }
                }
            }
        }
        AddRow(R.string.add_sentence) { change(d.copy(sentences = d.sentences + EntryDraft.Sentence())) }

        Header(R.string.tags)
        TagEditor(d.tags) { change(d.copy(tags = it)) }

        Header(R.string.note)
        Field(d.note, R.string.note, singleLine = false) { change(d.copy(note = it)) }

        TextButton(onClick = onDelete, modifier = Modifier.fillMaxWidth().padding(vertical = 16.dp)) {
            Text(stringResource(R.string.delete_word), color = c.danger)
        }
    }
}

/** Meanings with ⊖ and a ≡ handle: dragging past a row's height moves it one place; TalkBack gets Move up / Move down. */
@Composable
private fun MeaningsEditor(meanings: List<EntryDraft.Meaning>, change: (List<EntryDraft.Meaning>) -> Unit) {
    val current by rememberUpdatedState(meanings)
    val onChange by rememberUpdatedState(change)
    var dragging by remember { mutableStateOf<Int?>(null) }
    var offset by remember { mutableFloatStateOf(0f) }
    val step = with(LocalDensity.current) { 160.dp.toPx() }
    val up = stringResource(R.string.move_up)
    val down = stringResource(R.string.move_down)

    fun move(from: Int, to: Int) {
        if (to !in current.indices) return
        onChange(current.toMutableList().apply { add(to, removeAt(from)) })
    }

    meanings.forEachIndexed { i, m ->
        val set = { n: EntryDraft.Meaning -> change(meanings.mapIndexed { j, o -> if (j == i) n else o }) }
        Row(
            Modifier
                .graphicsLayer { translationY = if (dragging == i) offset else 0f }
                .semantics {
                    customActions = buildList {
                        if (i > 0) {
                            add(
                                CustomAccessibilityAction(up) {
                                    move(i, i - 1)
                                    true
                                },
                            )
                        }
                        if (i < meanings.lastIndex) {
                            add(
                                CustomAccessibilityAction(down) {
                                    move(i, i + 1)
                                    true
                                },
                            )
                        }
                    }
                },
            verticalAlignment = Alignment.CenterVertically,
        ) {
            RemoveButton { change(meanings.filterIndexed { j, _ -> j != i }) }
            Column(Modifier.weight(1f)) {
                Field(m.translation, R.string.translation) { set(m.copy(translation = it)) }
                Field(m.partOfSpeech, R.string.part_of_speech) { set(m.copy(partOfSpeech = it)) }
                Field(m.definition, R.string.definition, singleLine = false) { set(m.copy(definition = it)) }
            }
            // The gesture keeps running in this slot while the meaning moves, so it tracks the parent's `dragging` index.
            Icon(
                Icons.Filled.Menu,
                contentDescription = null,
                tint = LocalToriColors.current.textSecondary,
                modifier = Modifier.padding(12.dp).pointerInput(Unit) {
                    detectVerticalDragGestures(
                        onDragStart = {
                            dragging = i
                            offset = 0f
                        },
                        onDragEnd = { dragging = null },
                        onDragCancel = { dragging = null },
                    ) { _, dy ->
                        val from = dragging ?: return@detectVerticalDragGestures
                        offset += dy
                        val to = if (offset > step / 2) {
                            from + 1
                        } else if (offset < -step / 2) {
                            from - 1
                        } else {
                            return@detectVerticalDragGestures
                        }
                        if (to !in current.indices) return@detectVerticalDragGestures
                        move(from, to)
                        dragging = to
                        offset -= (to - from) * step
                    }
                },
            )
        }
    }
}

@Composable
private fun RemoveButton(onClick: () -> Unit) {
    IconButton(onClick = onClick) { Icon(Icons.Filled.Delete, stringResource(R.string.remove), tint = LocalToriColors.current.danger) }
}

@Composable
private fun AddRow(@StringRes label: Int, onClick: () -> Unit) {
    TextButton(onClick = onClick) {
        Icon(Icons.Filled.AddCircle, contentDescription = null, tint = LocalToriColors.current.success)
        Text(stringResource(label), Modifier.padding(start = 8.dp))
    }
}

@Composable
private fun Field(value: String, @StringRes label: Int, singleLine: Boolean = true, onChange: (String) -> Unit) {
    OutlinedTextField(value, onChange, label = { Text(stringResource(label)) }, singleLine = singleLine, modifier = Modifier.fillMaxWidth())
}
