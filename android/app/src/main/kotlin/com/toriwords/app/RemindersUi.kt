package com.toriwords.app

import android.Manifest
import android.appwidget.AppWidgetManager
import android.content.ComponentName
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateFormat
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalBottomSheet
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TimePicker
import androidx.compose.material3.rememberTimePickerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.glance.appwidget.GlanceAppWidgetManager
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.ToriTopBar
import com.toriwords.store.DeviceSettings
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.util.Calendar

/** Settings → Reminders. The snapshot refresher re-arms the alarm on every setting change. */
class RemindersViewModel(
    private val settings: DeviceSettings,
    private val notificationsAllowed: () -> Boolean,
    /** App scope: a change survives leaving the screen. */
    private val actions: CoroutineScope,
) : ViewModel() {
    data class Ui(val enabled: Boolean, val minutes: Int, val notificationsOff: Boolean)

    private val allowed = MutableStateFlow(notificationsAllowed())

    val ui: StateFlow<Ui?> = combine(settings.reminder, allowed) { r, ok -> Ui(r.enabled, r.minutes, r.enabled && !ok) }
        .stateIn(viewModelScope, SharingStarted.Eagerly, null)

    /** On resume and after the permission dialog. */
    fun recheck() {
        allowed.value = notificationsAllowed()
    }

    fun setEnabled(on: Boolean) = save(on, ui.value?.minutes ?: DeviceSettings.DEFAULT_REMINDER_MINUTES)

    fun setMinutes(minutes: Int) = save(ui.value?.enabled ?: false, minutes)

    private fun save(on: Boolean, minutes: Int) {
        actions.launch {
            settings.setReminder(on, minutes)
            recheck()
        }
    }
}

/**
 * The one turn-on path (offer sheet and Settings switch): on Android 13+ the notification permission is requested each
 * time (the system shows it only while it still may); the reminder is turned on whatever the answer.
 */
@Composable
fun rememberReminderTurnOn(onEnable: () -> Unit): () -> Unit {
    val enable by rememberUpdatedState(onEnable)
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { enable() }
    return remember(launcher) {
        {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) launcher.launch(Manifest.permission.POST_NOTIFICATIONS) else enable()
        }
    }
}

/** The reminder time in the device's 12/24 h format. */
fun reminderTimeText(context: Context, minutes: Int): String {
    val c = Calendar.getInstance().apply {
        set(Calendar.HOUR_OF_DAY, minutes / 60)
        set(Calendar.MINUTE, minutes % 60)
    }
    return DateFormat.getTimeFormat(context).format(c.time)
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderTimeDialog(minutes: Int, onConfirm: (Int) -> Unit, onDismiss: () -> Unit) {
    val state = rememberTimePickerState(minutes / 60, minutes % 60, DateFormat.is24HourFormat(LocalContext.current))
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.reminder_time)) },
        text = { TimePicker(state) },
        confirmButton = { TextButton(onClick = { onConfirm(state.hour * 60 + state.minute) }) { Text(stringResource(R.string.ok)) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(stringResource(R.string.cancel)) } },
    )
}

/** Settings → Reminders section rows (ui.md §4.10). */
@Composable
fun RemindersSection(vm: RemindersViewModel, onWidget: () -> Unit) {
    val ui = vm.ui.collectAsStateWithLifecycle().value ?: return
    val context = LocalContext.current
    var picking by rememberSaveable { mutableStateOf(false) }
    val turnOn = rememberReminderTurnOn { vm.setEnabled(true) }
    LifecycleResumeEffect(vm) {
        vm.recheck()
        onPauseOrDispose { }
    }
    ListItem(
        headlineContent = { Text(stringResource(R.string.daily_reminder)) },
        trailingContent = { Switch(ui.enabled, onCheckedChange = null) },
        modifier = Modifier.toggleable(ui.enabled, role = Role.Switch) { if (it) turnOn() else vm.setEnabled(false) },
    )
    if (ui.enabled) {
        ListItem(
            headlineContent = { Text(stringResource(R.string.time)) },
            supportingContent = { Text(reminderTimeText(context, ui.minutes)) },
            modifier = Modifier.clickable { picking = true },
        )
    }
    if (ui.notificationsOff) {
        Column(Modifier.padding(horizontal = 16.dp)) {
            Text(stringResource(R.string.notifications_off), color = MaterialTheme.colorScheme.onSurfaceVariant)
            TextButton(onClick = {
                context.startActivity(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName))
            }) { Text(stringResource(R.string.open_system_settings)) }
        }
    }
    ListItem(headlineContent = { Text(stringResource(R.string.widget)) }, modifier = Modifier.clickable(onClick = onWidget))
    if (picking) {
        ReminderTimeDialog(ui.minutes, onConfirm = {
            vm.setMinutes(it)
            picking = false
        }, onDismiss = { picking = false })
    }
}

/**
 * The one-time offer after the first finished review session (ui.md §4.12). Dismissing it counts as Not now. [onTurnOn]
 * must come from a caller that outlives the sheet ([rememberReminderTurnOn]), since the sheet closes at once.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReminderOfferSheet(onTurnOn: (minutes: Int) -> Unit, onDismiss: () -> Unit) {
    val context = LocalContext.current
    var minutes by rememberSaveable { mutableStateOf(DeviceSettings.DEFAULT_REMINDER_MINUTES) }
    var picking by rememberSaveable { mutableStateOf(false) }
    ModalBottomSheet(onDismissRequest = onDismiss) {
        Column(Modifier.fillMaxWidth().padding(horizontal = 24.dp).padding(bottom = 24.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Text(stringResource(R.string.reminder_offer_title), style = MaterialTheme.typography.titleLarge)
            Text(stringResource(R.string.reminder_offer_body), color = MaterialTheme.colorScheme.onSurfaceVariant)
            ListItem(
                headlineContent = { Text(stringResource(R.string.reminder_time)) },
                supportingContent = { Text(reminderTimeText(context, minutes)) },
                modifier = Modifier.clickable { picking = true },
            )
            Text(stringResource(R.string.reminder_arrives_around), style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            Button(onClick = {
                onTurnOn(minutes)
                onDismiss()
            }, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.turn_on_reminder)) }
            TextButton(onClick = onDismiss, modifier = Modifier.fillMaxWidth()) { Text(stringResource(R.string.not_now)) }
        }
    }
    if (picking) {
        ReminderTimeDialog(minutes, onConfirm = {
            minutes = it
            picking = false
        }, onDismiss = { picking = false })
    }
}

/** Whether the Add screen shows the widget hint after a save. */
fun widgetHintVisible(placed: Boolean, snoozedUntilEpochSec: Long, nowMs: Long): Boolean = !placed && nowMs / 1000 >= snoozedUntilEpochSec

/** Placed / pin-support state, re-checked on every resume (a confirmed placement hides the hint and the button). */
class WidgetHintState(private val context: Context) {
    var placed by mutableStateOf(true)
        private set
    var pinSupported by mutableStateOf(false)
        private set

    /** The launcher refused a request: no button for the rest of this visit. */
    var refused by mutableStateOf(false)
        private set

    val showAddButton: Boolean get() = pinSupported && !placed && !refused

    suspend fun recheck() {
        placed = GlanceAppWidgetManager(context).getGlanceIds(TodayWidget::class.java).isNotEmpty()
        pinSupported = context.getSystemService(AppWidgetManager::class.java).isRequestPinAppWidgetSupported
    }

    fun requestPin() {
        val ok = context.getSystemService(AppWidgetManager::class.java)
            .requestPinAppWidget(ComponentName(context, TodayWidgetReceiver::class.java), null, null)
        if (!ok) refused = true
    }
}

@Composable
fun rememberWidgetHintState(): WidgetHintState {
    val context = LocalContext.current
    val state = remember { WidgetHintState(context.applicationContext) }
    val scope = rememberCoroutineScope()
    LifecycleResumeEffect(state) {
        scope.launch { state.recheck() }
        onPauseOrDispose { }
    }
    return state
}

/** The widget hint card (tip colour): title → Add widget → steps → Not now (only on Add). */
@Composable
fun WidgetHint(state: WidgetHintState, onNotNow: (() -> Unit)?) {
    val a11y = stringResource(R.string.add_widget_a11y)
    Surface(Modifier.fillMaxWidth(), shape = MaterialTheme.shapes.medium, color = LocalToriColors.current.tip) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(stringResource(R.string.widget_hint_title), style = MaterialTheme.typography.titleMedium)
            if (state.showAddButton) {
                Button(
                    onClick = state::requestPin,
                    modifier = Modifier.semantics {
                        onClick(label = a11y) {
                            state.requestPin()
                            true
                        }
                    },
                ) {
                    Text(stringResource(R.string.add_widget))
                }
            }
            Text(stringResource(R.string.widget_hint_text))
            onNotNow?.let { TextButton(onClick = it) { Text(stringResource(R.string.not_now)) } }
        }
    }
}

/** Settings → Widget: the same tip, no Not now. */
@Composable
fun WidgetScreen(onBack: () -> Unit) {
    val state = rememberWidgetHintState()
    Scaffold(topBar = { ToriTopBar(stringResource(R.string.widget), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp)) { WidgetHint(state, onNotNow = null) }
    }
}
