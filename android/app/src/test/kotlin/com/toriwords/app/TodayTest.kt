package com.toriwords.app

import android.app.AlarmManager
import android.app.Application
import android.app.NotificationManager
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.navigation3.runtime.NavKey
import androidx.test.core.app.ApplicationProvider
import com.toriwords.core.HomeState
import com.toriwords.core.Rating
import com.toriwords.store.CaptureInput
import com.toriwords.store.DeviceSettings
import com.toriwords.store.NewSense
import com.toriwords.store.capture
import com.toriwords.store.commitAnswer
import com.toriwords.store.dailyQueue
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config
import java.nio.file.Files
import java.time.ZoneOffset

/** A plain Application: ToriApp's own refresher would re-arm the same alarms from its own settings. */
@Config(application = Application::class)
@RunWith(RobolectricTestRunner::class)
class TodayTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val s = TestStore()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val dir = Files.createTempDirectory("today").toFile()
    private val settings = DeviceSettings(PreferenceDataStoreFactory.create(scope = scope) { java.io.File(dir, "device.preferences_pb") })
    private val reminders = Reminders(context)
    private var widgetUpdates = 0
    private val today = TodayRefresher(
        context, s.store, settings, reminders, scope, now = { s.ms }, zone = { ZoneOffset.UTC },
        updateWidget = { widgetUpdates++ }, file = SnapshotFile(dir),
    )
    private val notifications = shadowOf(context.getSystemService(NotificationManager::class.java))
    private val alarms = shadowOf(context.getSystemService(AlarmManager::class.java))

    @After fun tearDown() = scope.cancel()

    private fun word(text: String) = runBlocking {
        s.store.capture(CaptureInput(text, s.ms, senses = listOf(NewSense("перевод $text", null))))
    }

    private suspend fun awaitSnapshot(check: (com.toriwords.core.WidgetSnapshot) -> Boolean) = withTimeout(10_000) {
        while (today.file.read()?.let(check) != true) delay(20)
    }

    @Test fun aCommitRewritesTheSnapshotAndTheWidget() = runBlocking {
        today.start()
        awaitSnapshot { it.homeState == HomeState.EMPTY }
        val updates = widgetUpdates
        word("run")
        awaitSnapshot { it.today.newAvailable > 0 }
        assertTrue(widgetUpdates > updates)

        // A review: the count drops after the debounce.
        val before = today.file.read()!!.today.total
        val card = s.store.read { it.dailyQueue(s.ms, 0) }.sessionOrder.first()
        s.store.commitAnswer(card, Rating.REMEMBERED, s.ms, 0, 1000)
        awaitSnapshot { it.today.total == before - 1 }
    }

    @Test fun flushArmsTheRolloverAlarm() = runBlocking {
        today.flush()
        val rollover = alarms.scheduledAlarms.single { it.operation == AlarmReceiver.pending(context, AlarmReceiver.ROLLOVER) }
        assertEquals(AlarmManager.RTC, rollover.type)
        // T0 is 12:00 UTC; the next 04:00 is tomorrow.
        assertEquals(T0 + 16 * 3_600_000L, rollover.triggerAtTime)
    }

    @Test fun reminderAlarmFollowsTheSetting() = runBlocking {
        val pi = AlarmReceiver.pending(context, AlarmReceiver.REMINDER)
        reminders.arm(DeviceSettings.Reminder(true, 19 * 60), T0, ZoneOffset.UTC)
        val armed = alarms.scheduledAlarms.single { it.operation == pi }
        assertEquals(AlarmManager.RTC_WAKEUP, armed.type)
        assertEquals(T0 + 7 * 3_600_000L, armed.triggerAtTime)
        reminders.arm(DeviceSettings.Reminder(false, 19 * 60), T0, ZoneOffset.UTC)
        assertTrue(alarms.scheduledAlarms.none { it.operation == pi })
    }

    @Test fun reminderPostsOnlyWhenSomethingIsDue() = runBlocking {
        settings.setReminder(true, 19 * 60)
        today.remind()
        assertTrue(notifications.allNotifications.isEmpty())

        word("run")
        today.remind()
        val n = notifications.allNotifications.single()
        val due = today.file.read()!!.today.total
        assertEquals(context.getString(R.string.due_to_review, due), shadowOf(n).contentText)
        assertNotNull(n.contentIntent)
        // Re-armed for the next occurrence.
        assertTrue(alarms.scheduledAlarms.any { it.operation == AlarmReceiver.pending(context, AlarmReceiver.REMINDER) })
    }

    @Test fun reminderOffPostsNothing() = runBlocking {
        word("run")
        today.remind()
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test fun finishingTodaysQueueRemovesThePostedReminder() = runBlocking {
        settings.setReminder(true, 19 * 60)
        word("run")
        today.remind()
        assertEquals(1, notifications.allNotifications.size)
        for (card in s.store.read { it.dailyQueue(s.ms, 0) }.sessionOrder) s.store.commitAnswer(card, Rating.REMEMBERED, s.ms, 0, 1000)
        assertEquals(HomeState.ALL_DONE, today.flush().homeState)
        assertTrue(notifications.allNotifications.isEmpty())
    }

    @Test fun dayFollowsTheWallClock() {
        val day = today.day.value
        s.ms += DAY
        today.recomputeDay()
        assertEquals(day + 1, today.day.value)
    }

    @Test fun openReviewReusesANormalReview() {
        val home = mutableListOf<NavKey>(Route.Home)
        assertTrue(openReview(home))
        assertEquals(listOf(Route.Home, Route.Review()), home)

        val withEdit = mutableListOf<NavKey>(Route.Home, Route.Review(), Route.Entry("x", edit = true))
        assertFalse(openReview(withEdit))
        assertEquals(listOf(Route.Home, Route.Review()), withEdit)

        val practice = mutableListOf<NavKey>(Route.Home, Route.Progress, Route.Review(practice = true))
        assertTrue(openReview(practice))
        assertEquals(Route.Review(), practice.last())
    }

    @Test fun widgetHintSnoozesForADay() {
        val now = T0
        assertTrue(widgetHintVisible(placed = false, snoozedUntilEpochSec = 0, nowMs = now))
        assertFalse(widgetHintVisible(placed = false, snoozedUntilEpochSec = now / 1000 + 24 * 3600, nowMs = now + 23 * 3_600_000L))
        assertTrue(widgetHintVisible(placed = false, snoozedUntilEpochSec = now / 1000 + 24 * 3600, nowMs = now + 24 * 3_600_000L))
        assertFalse(widgetHintVisible(placed = true, snoozedUntilEpochSec = 0, nowMs = now))
    }

    @Test fun reminderOfferIsClaimedOnce() = runBlocking {
        assertTrue(settings.claimReminderOffer())
        assertFalse(settings.claimReminderOffer())
    }

}
