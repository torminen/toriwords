package com.toriwords.app

import android.content.Intent
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.content.FileProvider
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.toriwords.core.TextKey
import com.toriwords.core.ToriId
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.ToriTopBar
import com.toriwords.store.ExportFormat
import com.toriwords.store.KeyEditResult
import com.toriwords.store.ToriStore
import com.toriwords.store.allTags
import com.toriwords.store.deleteTag
import com.toriwords.store.isOutboxActive
import com.toriwords.store.liveEntryCount
import com.toriwords.store.pendingRecordCount
import com.toriwords.store.renameTag
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** The Remove-all confirmation body: sync on or off, and unsynced changes that would be lost. */
data class RemoveAllWarning(val syncOn: Boolean, val unsynced: Int)

data class DataCounts(val words: Int, val tags: Int)

/** Settings → Data and Export: counts follow every committed write; the actions live in [DataActions]. */
class DataViewModel(private val store: ToriStore, val actions: DataActions) : ViewModel() {
    val counts: StateFlow<DataCounts?> = store.version
        .map { DataCounts(store.liveEntryCount(), store.read { it.allTags() }.size) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _removeAll = MutableStateFlow<RemoveAllWarning?>(null)
    val removeAll: StateFlow<RemoveAllWarning?> = _removeAll

    fun onRemoveAllClicked() {
        viewModelScope.launch {
            val on = store.isOutboxActive()
            _removeAll.value = RemoveAllWarning(on, if (on) store.pendingRecordCount() else 0)
        }
    }

    fun onRemoveAllConfirmed() {
        _removeAll.value = null
        actions.removeAllData()
    }

    fun onRemoveAllDismissed() {
        _removeAll.value = null
    }
}

@Composable
fun DataScreen(vm: DataViewModel, onExport: () -> Unit, onTags: () -> Unit, onBack: () -> Unit) {
    val counts by vm.counts.collectAsStateWithLifecycle()
    val restoring by vm.actions.restoring.collectAsStateWithLifecycle()
    val result by vm.actions.restoreResult.collectAsStateWithLifecycle()
    val removeAll by vm.removeAll.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val pick = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        if (uri != null) vm.actions.restore { context.contentResolver.openInputStream(uri) ?: error("cannot open $uri") }
    }
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.data), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            ListItem(headlineContent = { Text(stringResource(R.string.export)) }, modifier = Modifier.clickable(onClick = onExport))
            ListItem(
                headlineContent = { Text(stringResource(R.string.restore_from_backup)) },
                supportingContent = if (restoring) {
                    { Text(stringResource(R.string.restoring)) }
                } else {
                    null
                },
                // Many providers label JSON as something else (data-model.md §9.3).
                modifier = Modifier.clickable(enabled = !restoring) { pick.launch(arrayOf("application/json", "*/*")) },
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.tags)) },
                supportingContent = { Text(counts?.tags?.toString().orEmpty()) },
                modifier = Modifier.clickable(onClick = onTags),
            )
            ListItem(
                headlineContent = { Text(stringResource(R.string.remove_all_data), color = LocalToriColors.current.danger) },
                modifier = Modifier.padding(top = 16.dp).clickable(onClick = vm::onRemoveAllClicked),
            )
        }
    }
    removeAll?.let { RemoveAllDialog(it, vm::onRemoveAllConfirmed, vm::onRemoveAllDismissed) }
    result?.let { RestoreResultAlert(it, vm.actions::dismissRestoreResult) }
    FailureAlert(vm.actions)
}

@Composable
private fun RemoveAllDialog(warning: RemoveAllWarning, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    val body = if (warning.syncOn) {
        stringResource(R.string.remove_all_data_body_on) +
            if (warning.unsynced > 0) " " + pluralStringResource(R.plurals.unsynced_changes_lost, warning.unsynced, warning.unsynced) else ""
    } else {
        stringResource(R.string.remove_all_data_body_off)
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.remove_all_data_title)) },
        text = { Text(body) },
        confirmButton = {
            TextButton(onClick = onConfirm) { Text(stringResource(R.string.remove), color = LocalToriColors.current.danger) }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

@Composable
private fun RestoreResultAlert(result: RestoreResult, onDismiss: () -> Unit) {
    val (title, body) = when (result) {
        is RestoreResult.Restored -> {
            val s = result.summary
            val deleted = if (s.deletedEarlier > 0) " " + pluralStringResource(R.plurals.words_deleted_earlier, s.deletedEarlier, s.deletedEarlier) else ""
            stringResource(R.string.backup_restored) to stringResource(R.string.restore_imported, s.imported + s.merged, s.merged) + deleted
        }
        RestoreResult.NotABackup -> stringResource(R.string.not_a_backup_title) to stringResource(R.string.not_a_backup_body)
        RestoreResult.UpdateRequired -> stringResource(R.string.update_the_app) to stringResource(R.string.update_the_app_body)
        RestoreResult.Failed -> stringResource(R.string.something_went_wrong) to null
    }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(title) },
        text = body?.let { { Text(it) } },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

@Composable
private fun FailureAlert(actions: DataActions) {
    val failed by actions.failed.collectAsStateWithLifecycle()
    if (failed) SomethingWentWrongAlert(actions::dismissFailure)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ExportScreen(vm: DataViewModel, onBack: () -> Unit) {
    val counts by vm.counts.collectAsStateWithLifecycle()
    val state by vm.actions.export.collectAsStateWithLifecycle()
    var format by rememberSaveable { mutableStateOf(ExportFormat.BACKUP) }
    val words = counts?.words ?: 0
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.export), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            Column(Modifier.selectableGroup()) {
                FormatRow(R.string.export_backup_json, R.string.export_backup_json_body, format == ExportFormat.BACKUP) { format = ExportFormat.BACKUP }
                FormatRow(R.string.export_csv, R.string.export_csv_body, format == ExportFormat.CSV) { format = ExportFormat.CSV }
            }
            when (val s = state) {
                is ExportState.Preparing -> Row(
                    Modifier.fillMaxWidth().padding(16.dp),
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    CircularProgressIndicator()
                    Text(
                        stringResource(if (s.format == ExportFormat.BACKUP) R.string.preparing_backup else R.string.preparing_spreadsheet),
                        Modifier.weight(1f),
                    )
                    TextButton(onClick = vm.actions::cancelExport) { Text(stringResource(R.string.cancel)) }
                }
                else -> Column(Modifier.padding(16.dp)) {
                    Button(onClick = { vm.actions.startExport(format) }, enabled = words > 0, modifier = Modifier.fillMaxWidth()) {
                        Text(pluralStringResource(R.plurals.export_n_words, words, words))
                    }
                    if (counts != null && words == 0) Text(stringResource(R.string.export_empty), Modifier.padding(top = 8.dp))
                }
            }
            Footer(stringResource(R.string.export_footer))
        }
    }
    (state as? ExportState.Ready)?.let { ReadySheet(it, vm.actions) }
    FailureAlert(vm.actions)
}

@Composable
private fun FormatRow(title: Int, body: Int, selected: Boolean, onSelect: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = { Text(stringResource(body)) },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
        modifier = Modifier.selectable(selected = selected, onClick = onSelect, role = Role.RadioButton),
    )
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ReadySheet(ready: ExportState.Ready, actions: DataActions) {
    val context = LocalContext.current
    val save = rememberLauncherForActivityResult(ActivityResultContracts.CreateDocument(ready.format.mime)) { uri ->
        if (uri != null) actions.save(ready.file) { context.contentResolver.openOutputStream(uri) }
        actions.dismissExport()
    }
    ModalBottomSheet(onDismissRequest = actions::dismissExport, sheetState = rememberModalBottomSheetState(skipPartiallyExpanded = true)) {
        Column(Modifier.fillMaxWidth().padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(ready.file.name, style = MaterialTheme.typography.titleMedium)
            Button(
                onClick = {
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", ready.file)
                    val send = Intent(Intent.ACTION_SEND).setType(ready.format.mime).putExtra(Intent.EXTRA_STREAM, uri)
                        .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
                    context.startActivity(Intent.createChooser(send, null))
                    actions.dismissExport()
                },
                modifier = Modifier.fillMaxWidth(),
            ) { Text(stringResource(R.string.share)) }
            OutlinedButton(onClick = { save.launch(ready.file.name) }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.save_to_device))
            }
        }
    }
}

// Tags

/** A Tags screen row. */
data class TagCount(val id: ToriId, val name: String, val words: Int)

sealed interface TagsDialog {
    data class Rename(val tag: TagCount) : TagsDialog

    /** Renaming [tag] to [name] collides with the existing tag [into]. */
    data class Merge(val tag: TagCount, val name: String, val into: String) : TagsDialog

    data class Delete(val tag: TagCount) : TagsDialog
}

/** Settings → Data → Tags (ui.md §4.6): A–Z with word counts; rename, merge on a name collision, delete. */
class TagsViewModel(private val store: ToriStore) : ViewModel() {
    val tags: StateFlow<List<TagCount>?> = store.tagChoices()
        .map { c -> c.tags.map { TagCount(it.id, it.name, c.counts[it.id] ?: 0) } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    private val _dialog = MutableStateFlow<TagsDialog?>(null)
    val dialog: StateFlow<TagsDialog?> = _dialog
    val writes = SettingsWrites(viewModelScope)

    fun onTap(tag: TagCount) {
        _dialog.value = TagsDialog.Rename(tag)
    }

    fun onDeleteClicked(tag: TagCount) {
        _dialog.value = TagsDialog.Delete(tag)
    }

    fun dismiss() {
        _dialog.value = null
    }

    fun rename(tag: TagCount, name: String, merge: Boolean = false) {
        val trimmed = name.trim()
        _dialog.value = null
        if (TextKey.tagKey(trimmed).isEmpty()) return
        writes.run {
            when (val r = store.renameTag(tag.id, trimmed, mergeIfDuplicate = merge)) {
                is KeyEditResult.Duplicate -> _dialog.value = TagsDialog.Merge(tag, trimmed, nameOf(r.of) ?: trimmed)
                else -> Unit
            }
        }
    }

    fun delete(tag: TagCount) {
        _dialog.value = null
        writes.run { store.deleteTag(tag.id) }
    }

    private fun nameOf(id: ToriId): String? = tags.value?.firstOrNull { it.id == id }?.name
}

@Composable
fun TagsScreen(vm: TagsViewModel, onBack: () -> Unit) {
    val tags by vm.tags.collectAsStateWithLifecycle()
    val dialog by vm.dialog.collectAsStateWithLifecycle()
    var open by remember { mutableStateOf<ToriId?>(null) }
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.tags), onBack, stringResource(R.string.back)) }) { padding ->
        val list = tags
        if (list != null && list.isEmpty()) {
            Box(Modifier.fillMaxSize().padding(padding).padding(32.dp), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(stringResource(R.string.no_tags_yet), style = MaterialTheme.typography.titleMedium)
                    Text(stringResource(R.string.no_tags_yet_body), textAlign = TextAlign.Center, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        } else {
            val danger = LocalToriColors.current.danger
            val renames = stringResource(R.string.renames_the_tag)
            val deleteLabel = stringResource(R.string.delete)
            LazyColumn(Modifier.fillMaxSize().padding(padding)) {
                items(list.orEmpty(), key = { it.id.toString() }) { tag ->
                    SwipeActionsRow(
                        actions = listOf(
                            SwipeAction(deleteLabel, danger) {
                                open = null
                                vm.onDeleteClicked(tag)
                            },
                        ),
                        open = open == tag.id,
                        onOpen = { open = if (it) tag.id else null },
                        onTap = { vm.onTap(tag) },
                        onTapLabel = renames,
                    ) {
                        Text(tag.name, Modifier.weight(1f))
                        Text(
                            pluralStringResource(R.plurals.n_words, tag.words, tag.words),
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
        }
    }
    when (val d = dialog) {
        is TagsDialog.Rename -> RenameDialog(d.tag, onSave = { vm.rename(d.tag, it) }, onDismiss = vm::dismiss)
        is TagsDialog.Merge -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text(stringResource(R.string.tag_already_exists, d.into)) },
            text = { Text(stringResource(R.string.merge_tag_into, d.tag.name, d.into)) },
            confirmButton = { TextButton(onClick = { vm.rename(d.tag, d.name, merge = true) }) { Text(stringResource(R.string.merge)) } },
            dismissButton = { TextButton(onClick = vm::dismiss) { Text(stringResource(R.string.cancel)) } },
        )
        is TagsDialog.Delete -> AlertDialog(
            onDismissRequest = vm::dismiss,
            title = { Text(stringResource(R.string.delete_tag_title, d.tag.name)) },
            text = { Text(pluralStringResource(R.plurals.tag_removed_from_words, d.tag.words, d.tag.words)) },
            confirmButton = {
                TextButton(onClick = { vm.delete(d.tag) }) { Text(stringResource(R.string.delete), color = LocalToriColors.current.danger) }
            },
            dismissButton = { TextButton(onClick = vm::dismiss) { Text(stringResource(R.string.cancel)) } },
        )
        null -> Unit
    }
    WriteErrorAlert(vm.writes)
}

@Composable
private fun RenameDialog(tag: TagCount, onSave: (String) -> Unit, onDismiss: () -> Unit) {
    var name by rememberSaveable(tag.id.toString()) { mutableStateOf(tag.name) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.rename_tag)) },
        text = { OutlinedTextField(name, { name = it }, label = { Text(stringResource(R.string.name)) }, singleLine = true) },
        confirmButton = { TextButton(onClick = { onSave(name) }) { Text(stringResource(R.string.save)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}
