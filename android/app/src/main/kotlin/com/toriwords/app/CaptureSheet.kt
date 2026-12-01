package com.toriwords.app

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
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.rememberModalBottomSheetState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.toriwords.designsystem.LocalToriColors
import kotlinx.coroutines.delay

/** The capture sheet (ui.md §4.3) without dictionary, machine translation, duplicates and tags. */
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
                }
                OutlinedTextField(
                    value = ui.translation,
                    onValueChange = vm::onTranslation,
                    label = { Text(stringResource(R.string.translation_optional)) },
                    supportingText = if (ui.translation.isBlank()) {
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
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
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
