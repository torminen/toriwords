package com.toriwords.store

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.datastore.preferences.core.longPreferencesKey
import androidx.datastore.preferences.core.stringPreferencesKey
import androidx.datastore.preferences.preferencesDataStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map

/** Pronunciation accent (per device); `key` is the stored value. */
enum class Accent(val key: String) { US("us"), UK("uk") }

private val Context.deviceSettingsStore: DataStore<Preferences> by preferencesDataStore("device_settings")

/**
 * Per-device settings, never synced (data-model.md §8.2). Exactly one instance per process (`ToriApp.deviceSettings`):
 * a second DataStore on the same file fails.
 */
class DeviceSettings(private val store: DataStore<Preferences>) {
    constructor(context: Context) : this(context.applicationContext.deviceSettingsStore)

    data class Reminder(val enabled: Boolean, val minutes: Int)

    val reminder: Flow<Reminder> = store.data.map { Reminder(it[REMINDER_ENABLED] ?: false, it[REMINDER_MINUTES] ?: DEFAULT_REMINDER_MINUTES) }

    /** Epoch seconds; the Add screen's widget hint stays hidden until then. */
    val widgetHintSnoozedUntil: Flow<Long> = store.data.map { it[WIDGET_HINT_SNOOZED_UNTIL] ?: 0 }

    val accent: Flow<Accent> = store.data.map { p -> Accent.entries.firstOrNull { it.key == p[ACCENT] } ?: Accent.US }

    val autoPlayOnReveal: Flow<Boolean> = store.data.map { it[AUTO_PLAY_ON_REVEAL] ?: false }

    suspend fun setAccent(accent: Accent) {
        store.edit { it[ACCENT] = accent.key }
    }

    suspend fun setAutoPlayOnReveal(on: Boolean) {
        store.edit { it[AUTO_PLAY_ON_REVEAL] = on }
    }

    suspend fun reminderNow(): Reminder = reminder.first()

    suspend fun setReminder(enabled: Boolean, minutes: Int) = store.edit {
        it[REMINDER_ENABLED] = enabled
        it[REMINDER_MINUTES] = minutes
    }

    /** True exactly once: marks the one-time reminder offer as shown. */
    suspend fun claimReminderOffer(): Boolean {
        var claimed = false
        store.edit {
            claimed = it[REMINDER_OFFER_SHOWN] != true
            it[REMINDER_OFFER_SHOWN] = true
        }
        return claimed
    }

    /** The Review swipe demo was played on this device (ui.md §5.3). */
    suspend fun swipeDemoShown(): Boolean = store.data.map { it[SWIPE_DEMO_SHOWN] ?: false }.first()

    suspend fun setSwipeDemoShown() {
        store.edit { it[SWIPE_DEMO_SHOWN] = true }
    }

    suspend fun snoozeWidgetHint(untilEpochSeconds: Long) = store.edit { it[WIDGET_HINT_SNOOZED_UNTIL] = untilEpochSeconds }

    companion object {
        const val DEFAULT_REMINDER_MINUTES = 19 * 60
        private val REMINDER_ENABLED = booleanPreferencesKey("reminderEnabled")
        private val REMINDER_MINUTES = intPreferencesKey("reminderMinutes")
        private val REMINDER_OFFER_SHOWN = booleanPreferencesKey("reminderOfferShown")
        private val SWIPE_DEMO_SHOWN = booleanPreferencesKey("swipeDemoShown")
        private val WIDGET_HINT_SNOOZED_UNTIL = longPreferencesKey("widgetHintSnoozedUntil")
        private val ACCENT = stringPreferencesKey("accent")
        private val AUTO_PLAY_ON_REVEAL = booleanPreferencesKey("autoPlayOnReveal")
    }
}
