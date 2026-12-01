package com.toriwords.app

import android.annotation.SuppressLint
import android.app.AlarmManager
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.glance.appwidget.updateAll
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.OutOfQuotaPolicy
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.toriwords.core.Alarms
import com.toriwords.core.DayModel
import com.toriwords.core.HomeState
import com.toriwords.core.WidgetSnapshot
import com.toriwords.store.DeviceSettings
import com.toriwords.store.ToriStore
import com.toriwords.store.widgetSnapshot
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.FlowPreview
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.debounce
import kotlinx.coroutines.flow.drop
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File
import java.time.ZoneId

/** `noBackupFilesDir/widget-snapshot.json`: written by the app, read by the widget (same process). */
class SnapshotFile(dir: File) {
    private val file = File(dir, "widget-snapshot.json")

    fun read(): WidgetSnapshot? = if (file.exists()) WidgetSnapshot.parse(file.readText()) else null

    /** Atomic: a temp file, then rename. */
    fun write(s: WidgetSnapshot) {
        val tmp = File(file.parentFile, "${file.name}.tmp")
        tmp.writeText(s.toJson())
        check(tmp.renameTo(file)) { "snapshot rename failed" }
    }
}

/**
 * Keeps everything derived from "today's counts" current (scheduler.md §After every commit, §04:00 rollover): the
 * snapshot file, the widget, the rollover and reminder alarms, a posted reminder, and the foreground [day].
 */
@OptIn(FlowPreview::class)
class TodayRefresher(
    private val context: Context,
    private val store: ToriStore,
    private val settings: DeviceSettings,
    private val reminders: Reminders,
    private val scope: CoroutineScope,
    private val now: () -> Long = System::currentTimeMillis,
    private val zone: () -> ZoneId = ZoneId::systemDefault,
    /** Redraws the widget; replaced in tests. */
    private val updateWidget: suspend () -> Unit = { TodayWidget().updateAll(context) },
    val file: SnapshotFile = SnapshotFile(context.noBackupFilesDir),
) {
    private val lock = Mutex()
    private val boundaryRestarts = MutableStateFlow(0)
    private val _day = MutableStateFlow(today())

    /** Today's review-day number; Home re-reads when it changes. */
    val day: StateFlow<Int> = _day.asStateFlow()

    /** After app start-up: one flush (re-arms every alarm), then the after-commit hook and the foreground boundary. */
    fun start() {
        scope.launch {
            flush()
            store.version.drop(1).debounce(DEBOUNCE_MS).collect { flush() }
        }
        scope.launch { settings.reminder.drop(1).collect { flush() } }
        scope.launch {
            boundaryRestarts.collectLatest {
                while (true) {
                    val t = now()
                    delay(Alarms.nextDayBoundary(t, zone()) - t)
                    flush()
                }
            }
        }
    }

    /** Process `ON_START`: the boundary coroutine's delay stalls in deep sleep, so recompute from the wall clock. */
    fun recomputeDay() {
        _day.value = today()
    }

    /** Time or time-zone change: rewrite everything and restart the foreground boundary wait. */
    suspend fun onTimeChanged() {
        boundaryRestarts.value++
        flush()
    }

    /** Rewrites the snapshot from the database, redraws the widget, re-arms both alarms. Returns the snapshot. */
    suspend fun flush(): WidgetSnapshot = lock.withLock {
        val t = now()
        val z = zone()
        val s = store.read { it.widgetSnapshot(t, offsetMin(t, z)) }
        withContext(Dispatchers.IO) { file.write(s) }
        _day.value = s.today.day
        updateWidget()
        armRollover(Alarms.nextDayBoundary(t, z))
        reminders.arm(settings.reminderNow(), t, z)
        if (s.homeState == HomeState.ALL_DONE) reminders.cancelPosted()
        s
    }

    /** Reminder fire time: a live count from a fresh snapshot; posts only when something is due today. */
    suspend fun remind() {
        val s = flush() // also arms the next day
        if (settings.reminderNow().enabled && s.today.total > 0) reminders.post(s.today.total)
    }

    private fun armRollover(at: Long) {
        // Inexact, non-wakeup: delivered when the device is next awake, which is when a widget can be seen.
        context.getSystemService(AlarmManager::class.java).set(AlarmManager.RTC, at, AlarmReceiver.pending(context, AlarmReceiver.ROLLOVER))
    }

    private fun today(): Int = now().let { DayModel.dayNumber(it, offsetMin(it, zone())) }

    companion object {
        const val DEBOUNCE_MS = 2_000L
        fun offsetMin(at: Long, zone: ZoneId): Int = zone.rules.getOffset(java.time.Instant.ofEpochMilli(at)).totalSeconds / 60
    }
}

/** The one optional daily local reminder (scheduler.md §Reminders). */
class Reminders(private val context: Context) {
    private val alarms get() = context.getSystemService(AlarmManager::class.java)
    private val notifications = NotificationManagerCompat.from(context)

    /** Arms the next occurrence of the reminder time, or cancels it when off. Idempotent (fixed request code). */
    fun arm(r: DeviceSettings.Reminder, now: Long, zone: ZoneId) {
        val pi = AlarmReceiver.pending(context, AlarmReceiver.REMINDER)
        if (!r.enabled) return alarms.cancel(pi)
        alarms.setAndAllowWhileIdle(AlarmManager.RTC_WAKEUP, Alarms.nextReminderAt(now, r.minutes, zone), pi)
    }

    /** "N to review"; a tap opens Review straight in MainActivity (no trampoline). */
    @SuppressLint("MissingPermission") // notificationsAllowed() covers POST_NOTIFICATIONS
    fun post(count: Int) {
        if (!notificationsAllowed()) return
        ensureChannel()
        val open = PendingIntent.getActivity(
            context,
            0,
            MainActivity.openReviewIntent(context),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        val n = NotificationCompat.Builder(context, CHANNEL)
            .setSmallIcon(R.drawable.ic_stat_tori)
            .setContentText(context.getString(R.string.due_to_review, count))
            .setContentIntent(open)
            .setAutoCancel(true)
            .build()
        notifications.notify(NOTIFICATION_ID, n)
    }

    fun cancelPosted() = notifications.cancel(NOTIFICATION_ID)

    /** False when the permission is denied, the app's notifications are off, or the channel is blocked. */
    fun notificationsAllowed(): Boolean {
        // Also false on Android 13+ while POST_NOTIFICATIONS is not granted.
        if (!notifications.areNotificationsEnabled()) return false
        val channel = notifications.getNotificationChannel(CHANNEL) ?: return true
        return channel.importance != NotificationManager.IMPORTANCE_NONE
    }

    private fun ensureChannel() {
        if (notifications.getNotificationChannel(CHANNEL) != null) return
        val channel = NotificationChannel(CHANNEL, context.getString(R.string.daily_reminder), NotificationManager.IMPORTANCE_DEFAULT)
        channel.description = context.getString(R.string.reminder_channel_description)
        notifications.createNotificationChannel(channel)
    }

    companion object {
        const val CHANNEL = "reminders"
        const val NOTIFICATION_ID = 1
    }
}

/** Day-rollover and reminder alarms. Not exported: only our own PendingIntents reach it. */
class AlarmReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        when (intent.action) {
            ROLLOVER -> refreshAsync(context) { it.today.flush() }
            REMINDER -> WorkManager.getInstance(context).enqueueUniqueWork(
                ReminderWorker.NAME,
                ExistingWorkPolicy.REPLACE,
                OneTimeWorkRequestBuilder<ReminderWorker>().setExpedited(OutOfQuotaPolicy.RUN_AS_NON_EXPEDITED_WORK_REQUEST).build(),
            )
        }
    }

    companion object {
        const val ROLLOVER = "com.toriwords.app.ROLLOVER"
        const val REMINDER = "com.toriwords.app.REMINDER"

        fun pending(context: Context, action: String): PendingIntent = PendingIntent.getBroadcast(
            context,
            if (action == ROLLOVER) 1 else 2,
            Intent(context, AlarmReceiver::class.java).setAction(action),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
    }
}

/** Runs [block] after app start-up inside the receiver's `goAsync()` window. */
internal fun BroadcastReceiver.refreshAsync(context: Context, block: suspend (ToriApp) -> Unit) {
    val app = context.applicationContext as ToriApp
    val result = goAsync()
    app.appScope.launch {
        try {
            app.ready.await()
            block(app)
        } finally {
            result.finish()
        }
    }
}

/** At reminder time: a live count from a fresh snapshot; posts only when something is due today. */
class ReminderWorker(context: Context, params: WorkerParameters) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val app = applicationContext as ToriApp
        app.ready.await()
        app.today.remind()
        return Result.success()
    }

    companion object {
        const val NAME = "reminder"
    }
}
