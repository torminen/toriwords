package com.toriwords.app

import android.content.Intent
import android.net.Uri
import android.os.Build
import android.provider.Settings
import androidx.appcompat.app.AppCompatDelegate
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.selectable
import androidx.compose.foundation.selection.selectableGroup
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.RadioButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import androidx.core.os.LocaleListCompat
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.toriwords.designsystem.ToriTopBar
import com.toriwords.store.Accent
import com.toriwords.store.DeviceSettings
import com.toriwords.store.ToriStore
import com.toriwords.store.newWordsPerDay
import com.toriwords.store.setNewWordsPerDay
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/** Runs settings writes; a failed one shows "Something went wrong" (as iOS `SettingsView` does). */
class SettingsWrites(private val scope: CoroutineScope) {
    private val _failed = MutableStateFlow(false)
    val failed: StateFlow<Boolean> = _failed

    fun run(write: suspend () -> Unit) {
        scope.launch {
            try {
                write()
            } catch (e: CancellationException) {
                throw e
            } catch (_: Exception) {
                _failed.value = true
            }
        }
    }

    fun dismiss() {
        _failed.value = false
    }
}

@Composable
fun WriteErrorAlert(writes: SettingsWrites) {
    val failed by writes.failed.collectAsStateWithLifecycle()
    if (failed) SomethingWentWrongAlert(writes::dismiss)
}

@Composable
fun SomethingWentWrongAlert(onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.something_went_wrong)) },
        confirmButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.ok)) } },
    )
}

/** New words per day (a synced setting): re-read after every committed write, so a pulled change shows too. */
class NewWordsPerDayViewModel(private val store: ToriStore) : ViewModel() {
    val value: StateFlow<Int?> = store.version
        .map { store.read { it.newWordsPerDay() } }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val writes = SettingsWrites(viewModelScope)

    fun set(n: Int) = writes.run { store.setNewWordsPerDay(n) }
}

/** Accent and auto-play on reveal: per device, in [DeviceSettings]. */
class PronunciationViewModel(private val settings: DeviceSettings) : ViewModel() {
    val accent: StateFlow<Accent?> = settings.accent.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val autoPlay: StateFlow<Boolean?> = settings.autoPlayOnReveal.stateIn(viewModelScope, SharingStarted.Eagerly, null)
    val writes = SettingsWrites(viewModelScope)

    fun setAccent(accent: Accent) = writes.run { settings.setAccent(accent) }

    fun setAutoPlay(on: Boolean) = writes.run { settings.setAutoPlayOnReveal(on) }
}

data class SettingsUi(
    val newWordsPerDay: Int?,
    val accent: Accent?,
    val autoPlay: Boolean?,
    val translation: TranslationModelStatus?,
    val language: AppLanguage,
    val drive: DriveSyncUiState,
)

@Composable
fun SettingsScreen(
    ui: SettingsUi,
    pronunciation: PronunciationViewModel,
    words: NewWordsPerDayViewModel,
    reminders: RemindersViewModel,
    push: (Route) -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.settings), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SectionHeader(stringResource(R.string.settings_learning))
            NavRow(R.string.new_words_per_day, ui.newWordsPerDay?.toString().orEmpty()) { push(Route.NewWordsPerDay) }

            SectionHeader(stringResource(R.string.reminders))
            RemindersSection(reminders) { push(Route.Widget) }

            SectionHeader(stringResource(R.string.settings_pronunciation))
            NavRow(R.string.accent, ui.accent?.let { stringResource(if (it == Accent.UK) R.string.accent_uk else R.string.accent_us) }.orEmpty()) {
                push(Route.Accent)
            }
            if (ui.autoPlay != null) {
                ListItem(
                    headlineContent = { Text(stringResource(R.string.auto_play_on_reveal)) },
                    trailingContent = { Switch(checked = ui.autoPlay, onCheckedChange = null) },
                    modifier = Modifier.toggleable(ui.autoPlay, role = Role.Switch, onValueChange = pronunciation::setAutoPlay),
                )
            }

            Column(Modifier.padding(top = 16.dp)) {
                val translation = when (ui.translation) {
                    null -> ""
                    TranslationModelStatus.Ready -> stringResource(R.string.translation_ready)
                    else -> stringResource(R.string.built_in_dictionary)
                }
                NavRow(R.string.translation, translation) { push(Route.Translation) }
                NavRow(R.string.language, languageLabel(ui.language)) { push(Route.Language) }
                NavRow(
                    R.string.drive_sync_title,
                    when (ui.drive.mode) {
                        DriveSyncMode.NotAvailable -> stringResource(R.string.drive_sync_not_available)
                        DriveSyncMode.Off -> stringResource(R.string.off)
                        else -> statusText(ui.drive)
                    },
                ) { push(Route.DriveSync) }
                NavRow(R.string.data, null) { push(Route.Data) }
                NavRow(R.string.about, null) { push(Route.About) }
            }
        }
    }
    WriteErrorAlert(pronunciation.writes)
    WriteErrorAlert(words.writes)
}

@Composable
private fun NavRow(title: Int, value: String?, onClick: () -> Unit) {
    ListItem(
        headlineContent = { Text(stringResource(title)) },
        supportingContent = value?.let { { Text(it) } },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@Composable
fun NewWordsPerDayScreen(vm: NewWordsPerDayViewModel, onBack: () -> Unit) {
    val value by vm.value.collectAsStateWithLifecycle()
    val range = ToriStore.NEW_WORDS_PER_DAY_RANGE
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.new_words_per_day), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            value?.let { n ->
                ListItem(
                    headlineContent = { Text(pluralStringResource(R.plurals.new_words_a_day, n, n)) },
                    trailingContent = {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                            OutlinedButton(onClick = { vm.set(n - 1) }, enabled = n > range.first) { Text("−") }
                            OutlinedButton(onClick = { vm.set(n + 1) }, enabled = n < range.last) { Text("+") }
                        }
                    },
                )
            }
            Footer(stringResource(R.string.new_words_per_day_footer))
        }
    }
    WriteErrorAlert(vm.writes)
}

@Composable
fun AccentScreen(vm: PronunciationViewModel, onBack: () -> Unit) {
    val accent by vm.accent.collectAsStateWithLifecycle()
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.accent), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            Column(Modifier.selectableGroup()) {
                RadioRow(stringResource(R.string.accent_us_english), accent == Accent.US) { vm.setAccent(Accent.US) }
                RadioRow(stringResource(R.string.accent_uk_english), accent == Accent.UK) { vm.setAccent(Accent.UK) }
            }
            Footer(stringResource(R.string.accent_footer))
        }
    }
    WriteErrorAlert(vm.writes)
}

@Composable
private fun RadioRow(label: String, selected: Boolean, onSelect: () -> Unit) {
    ListItem(
        headlineContent = { Text(label) },
        leadingContent = { RadioButton(selected = selected, onClick = null) },
        modifier = Modifier.selectable(selected = selected, onClick = onSelect, role = Role.RadioButton),
    )
}

@Composable
fun TranslationScreen(
    status: TranslationModelStatus?,
    dictionaryVersion: String?,
    onDownloadOnMobile: () -> Unit,
    onTryAgain: () -> Unit,
    onBack: () -> Unit,
) {
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.translation), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            if (status != null) {
                Card(Modifier.fillMaxWidth().padding(16.dp)) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        Text(stringResource(R.string.english_to_russian), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(modelStatusLabel(status)))
                        when (status) {
                            TranslationModelStatus.Downloading -> LinearProgressIndicator(Modifier.fillMaxWidth())
                            TranslationModelStatus.WaitingForWifi -> OutlinedButton(onClick = onDownloadOnMobile) {
                                Text(stringResource(R.string.model_download_on_mobile))
                            }
                            TranslationModelStatus.Failed -> Button(onClick = onTryAgain) { Text(stringResource(R.string.try_again)) }
                            else -> Unit
                        }
                        Text(
                            stringResource(
                                if (status == TranslationModelStatus.NotAvailable) R.string.translation_not_available_explainer else R.string.translation_explainer,
                            ),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                }
            }
            ListItem(
                headlineContent = { Text(stringResource(R.string.dictionary_wiktionary)) },
                supportingContent = { Text(stringResource(R.string.bundled)) },
                trailingContent = dictionaryVersion?.let { { Text(it) } },
            )
            Footer(stringResource(R.string.translation_footer))
        }
    }
}

private fun modelStatusLabel(status: TranslationModelStatus): Int = when (status) {
    TranslationModelStatus.Ready -> R.string.translation_ready
    TranslationModelStatus.Downloading -> R.string.model_downloading
    TranslationModelStatus.WaitingForWifi -> R.string.model_waiting_for_wifi
    TranslationModelStatus.WaitingForNetwork -> R.string.drive_sync_status_waiting
    TranslationModelStatus.Failed -> R.string.model_download_failed
    TranslationModelStatus.NotAvailable -> R.string.drive_sync_not_available
}

/** The per-app interface language (architecture.md §12); System follows the device. */
enum class AppLanguage(val tag: String?) {
    System(null),
    English("en"),
    Russian("ru"),
    ;

    companion object {
        fun current(): AppLanguage = when (AppCompatDelegate.getApplicationLocales()[0]?.language) {
            "en" -> English
            "ru" -> Russian
            else -> System
        }
    }
}

@Composable
private fun languageLabel(language: AppLanguage): String = stringResource(
    when (language) {
        AppLanguage.System -> R.string.language_system
        AppLanguage.English -> R.string.language_english
        AppLanguage.Russian -> R.string.language_russian
    },
)

@Composable
fun LanguageScreen(onBack: () -> Unit) {
    val context = LocalContext.current
    var current by remember { mutableStateOf(AppLanguage.current()) }
    var failed by remember { mutableStateOf(false) }
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.language), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding)) {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                // Android keeps the choice; the system screen is the one place to change it.
                ListItem(headlineContent = { Text(stringResource(R.string.app_language)) }, supportingContent = { Text(languageLabel(current)) })
                TextButton(
                    onClick = {
                        context.startActivity(Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", context.packageName, null)))
                    },
                    modifier = Modifier.padding(horizontal = 8.dp),
                ) { Text(stringResource(R.string.change_in_system_settings)) }
            } else {
                Column(Modifier.selectableGroup()) {
                    for (language in AppLanguage.entries) {
                        RadioRow(languageLabel(language), current == language) {
                            try {
                                // Applies at once; the activity is recreated in the new language.
                                AppCompatDelegate.setApplicationLocales(
                                    language.tag?.let(LocaleListCompat::forLanguageTags) ?: LocaleListCompat.getEmptyLocaleList(),
                                )
                                current = language
                            } catch (_: Exception) {
                                failed = true
                            }
                        }
                    }
                }
            }
            Footer(stringResource(R.string.language_footer))
        }
    }
    if (failed) SomethingWentWrongAlert { failed = false }
}

private const val SOURCE_URL = "https://github.com/torminen/toriwords"
private const val CC_BY_SA_URL = "https://creativecommons.org/licenses/by-sa/4.0/"

@Composable
fun AboutScreen(version: String, onLicences: () -> Unit, onBack: () -> Unit) {
    val uri = LocalUriHandler.current
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.about), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            ListItem(headlineContent = { Text(stringResource(R.string.version)) }, trailingContent = { Text(version) })
            ListItem(
                headlineContent = { Text(stringResource(R.string.source_code)) },
                trailingContent = { Text(stringResource(R.string.github_link)) },
                modifier = Modifier.clickable { uri.openUri(SOURCE_URL) },
            )
            ListItem(headlineContent = { Text(stringResource(R.string.licences)) }, modifier = Modifier.clickable(onClick = onLicences))
            SectionHeader(stringResource(R.string.attribution))
            ListItem(
                headlineContent = { Text(stringResource(R.string.wiktionary_attribution), color = MaterialTheme.colorScheme.primary) },
                modifier = Modifier.clickable { uri.openUri(CC_BY_SA_URL) },
            )
            SectionHeader(stringResource(R.string.privacy))
            Text(stringResource(R.string.privacy_note), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
        }
    }
}

/** Licence texts and names stay in English (legal text), as on iOS. */
@Composable
fun LicencesScreen(dictionaryLicence: String, onBack: () -> Unit) {
    val uri = LocalUriHandler.current
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.licences), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).verticalScroll(rememberScrollState())) {
            SectionHeader(stringResource(R.string.dictionary_data))
            Text(dictionaryLicence, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp))
            for ((label, url) in DICTIONARY_LINKS) {
                ListItem(headlineContent = { Text(label, color = MaterialTheme.colorScheme.primary) }, modifier = Modifier.clickable { uri.openUri(url) })
            }
            SectionHeader(stringResource(R.string.libraries))
            for ((name, licence) in LIBRARIES) ListItem(headlineContent = { Text(name) }, trailingContent = { Text(licence) })
            ListItem(headlineContent = { Text("ToriWords") }, trailingContent = { Text("Apache 2.0") })
            Footer(stringResource(R.string.trademark_note))
        }
    }
}

private val DICTIONARY_LINKS = listOf(
    "Wiktionary" to "https://en.wiktionary.org/",
    "kaikki.org (wiktextract)" to "https://kaikki.org/",
    "CC BY-SA 4.0" to CC_BY_SA_URL,
)

private val LIBRARIES = listOf(
    "Android Jetpack (AndroidX)" to "Apache 2.0",
    "Kotlin, kotlinx.coroutines, kotlinx.serialization" to "Apache 2.0",
    "OkHttp" to "Apache 2.0",
    "SQLite" to "Public domain",
    "Google ML Kit Translation" to "ML Kit Terms",
    "Google Play services" to "Google APIs Terms",
)

@Composable
internal fun Footer(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp),
    )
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
