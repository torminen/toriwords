package com.toriwords.app

import android.Manifest
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.test.platform.app.InstrumentationRegistry
import com.toriwords.store.CaptureInput
import com.toriwords.store.NewSense
import com.toriwords.store.capture
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
class OpenReviewTest {
    @get:Rule val compose = createEmptyComposeRule()
    private val context: Context = ApplicationProvider.getApplicationContext()
    private val reviewText = "Add words to start reviewing" // empty vocabulary: Review's "nothing added" state
    private val homeText = "Build your vocabulary"

    /** No launch overlay over the screens under test. */
    @Before fun skipLaunchOverlay() {
        (context as ToriApp).launchPlayed = true
    }

    /** Screens render before their snapshot loads (off the main thread), so wait for the text instead of asserting it. */
    private fun waitFor(text: String) = compose.waitUntil(10_000) { compose.onAllNodesWithText(text).fetchSemanticsNodes().isNotEmpty() }

    private fun back(scenario: ActivityScenario<MainActivity>) {
        scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.waitForIdle()
    }

    @Test fun reminderIntentOpensReviewOnceEvenAfterRecreation() {
        ActivityScenario.launch<MainActivity>(MainActivity.openReviewIntent(context)).use { scenario ->
            waitFor(reviewText)
            scenario.recreate()
            waitFor(reviewText)
            back(scenario)
            waitFor(homeText) // one Review on the stack, not two
        }
    }

    @Test fun aSecondTapReusesTheOpenReview() {
        ActivityScenario.launch<MainActivity>(MainActivity.openReviewIntent(context)).use { scenario ->
            waitFor(reviewText)
            scenario.onActivity { InstrumentationRegistry.getInstrumentation().callActivityOnNewIntent(it, MainActivity.openReviewIntent(context)) }
            compose.waitForIdle()
            back(scenario)
            waitFor(homeText)
        }
    }

    @Test fun plainLaunchStaysOnHome() {
        ActivityScenario.launch(MainActivity::class.java).use {
            waitFor(homeText)
            compose.onNodeWithText(reviewText).assertDoesNotExist()
        }
    }

    @Config(sdk = [33])
    @Test
    fun settingsSwitchAsksForNotificationsAndTurnsTheReminderOn() {
        // What Android 13+ reports while POST_NOTIFICATIONS is not granted.
        shadowOf(context.getSystemService(NotificationManager::class.java)).setNotificationsEnabled(false)
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            compose.onNodeWithContentDescription("Settings").performClick()
            compose.onNodeWithText("Daily reminder").performScrollTo().performClick()
            compose.waitForIdle()
            scenario.onActivity { activity ->
                val request = shadowOf(activity).lastRequestedPermission
                assertTrue(request.requestedPermissions.contains(Manifest.permission.POST_NOTIFICATIONS))
                activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(PackageManager.PERMISSION_DENIED))
            }
            compose.waitForIdle()
            val app = context as ToriApp
            // Denied: the switch is on anyway, and the notice shows.
            assertEquals(true, runTimed { app.deviceSettings.reminder.first { it.enabled }.enabled })
            compose.onNodeWithText("Notifications are off for ToriWords").assertExists()
        }
    }

    @Config(sdk = [33])
    @Test
    fun offerSheetTurnsTheReminderOnAfterThePermissionAnswer() {
        val app = context as ToriApp
        runTimed {
            app.ready.await()
            app.store.capture(CaptureInput("run", System.currentTimeMillis(), senses = listOf(NewSense("бежать", null))))
        }
        ActivityScenario.launch<MainActivity>(MainActivity.openReviewIntent(context)).use { scenario ->
            waitFor("Tap to show answer")
            while (compose.onAllNodesWithText("Tap to show answer").fetchSemanticsNodes().isNotEmpty()) {
                compose.onNodeWithText("Tap to show answer").performClick()
                compose.onNodeWithText("Remembered").performClick()
                compose.waitForIdle()
            }
            waitFor("Turn on reminder")
            compose.onNodeWithText("Turn on reminder").performClick()
            compose.waitForIdle()
            // The sheet is gone by now; the result must still reach the launcher.
            scenario.onActivity { activity ->
                val request = shadowOf(activity).lastRequestedPermission
                assertTrue(request.requestedPermissions.contains(Manifest.permission.POST_NOTIFICATIONS))
                activity.onRequestPermissionsResult(request.requestCode, request.requestedPermissions, intArrayOf(PackageManager.PERMISSION_GRANTED))
            }
            compose.waitForIdle()
            assertEquals(true, runTimed { withTimeout(5_000) { app.deviceSettings.reminder.first { it.enabled }.enabled } })
        }
    }
}
