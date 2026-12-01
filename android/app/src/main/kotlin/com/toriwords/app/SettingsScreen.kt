package com.toriwords.app

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.toriwords.designsystem.ToriTopBar
import com.toriwords.store.ToriStore
import com.toriwords.store.newWordsPerDay
import com.toriwords.store.setNewWordsPerDay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** New words per day (a synced setting): re-read after every committed write, so a pulled change shows too. */
class NewWordsPerDayViewModel(private val store: ToriStore) : ViewModel() {
    val value: StateFlow<Int?> = store.version
        .map { store.read { it.newWordsPerDay() } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    fun set(n: Int) {
        viewModelScope.launch { store.setNewWordsPerDay(n) }
    }
}

@Composable
fun SettingsScreen(
    newWordsPerDay: Int?,
    drive: DriveSyncUiState,
    reminders: RemindersViewModel,
    onNewWordsPerDay: () -> Unit,
    onDriveSync: () -> Unit,
    onWidget: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.settings), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SectionHeader(stringResource(R.string.settings_learning))
            ListItem(
                headlineContent = { Text(stringResource(R.string.new_words_per_day)) },
                supportingContent = { Text(newWordsPerDay?.toString().orEmpty()) },
                modifier = Modifier.clickable(onClick = onNewWordsPerDay),
            )
            SectionHeader(stringResource(R.string.reminders))
            RemindersSection(reminders, onWidget)
            ListItem(
                headlineContent = { Text(stringResource(R.string.drive_sync_title)) },
                supportingContent = {
                    Text(
                        when (drive.mode) {
                            DriveSyncMode.NotAvailable -> stringResource(R.string.drive_sync_not_available)
                            DriveSyncMode.Off -> stringResource(R.string.off)
                            else -> statusText(drive)
                        },
                    )
                },
                modifier = Modifier.padding(top = 16.dp).clickable(onClick = onDriveSync),
            )
        }
    }
}

@Composable
fun NewWordsPerDayScreen(value: Int?, onChange: (Int) -> Unit, onBack: () -> Unit) {
    val range = ToriStore.NEW_WORDS_PER_DAY_RANGE
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.new_words_per_day), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (value != null) {
                ListItem(
                    headlineContent = { Text(pluralStringResource(R.plurals.new_words_a_day, value, value)) },
                    trailingContent = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { onChange(value - 1) }, enabled = value > range.first) { Text("−") }
                            OutlinedButton(onClick = { onChange(value + 1) }, enabled = value < range.last) { Text("+") }
                        }
                    },
                )
            }
            Text(
                stringResource(R.string.new_words_per_day_footer),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
            )
        }
    }
}

@Composable
private fun SectionHeader(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 8.dp),
    )
}
