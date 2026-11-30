package com.toriwords.app

import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.toriwords.designsystem.ToriTheme
import kotlinx.coroutines.CompletableDeferred
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class LaunchOverlayTest {
    @get:Rule val compose = createComposeRule()
    private val app get() = ApplicationProvider.getApplicationContext<ToriApp>()

    @Test fun coldStartShowsTheOverlayAndRecordsItsStart() {
        compose.mainClock.autoAdvance = false
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithTag("launchOverlay").assertExists()
            assertNotNull(app.launchStartedAt)
        }
    }

    @Test fun laterActivitiesSkipTheOverlay() {
        app.launchPlayed = true
        ActivityScenario.launch(MainActivity::class.java).use {
            compose.onNodeWithTag("launchOverlay").assertDoesNotExist()
        }
    }

    @Test fun leavesOnceDataIsReadyAndTheMarkHasHeld() {
        val ready = CompletableDeferred(Unit)
        var finished = 0
        compose.setContent { ToriTheme { LaunchOverlay(ready, android.os.SystemClock.uptimeMillis(), reduced = false) { finished++ } } }
        compose.onNodeWithContentDescription("ToriWords").assertExists()
        compose.mainClock.advanceTimeBy(2100 + 300 + 100)
        compose.waitForIdle()
        assertEquals(1, finished)
    }

    @Test fun failureShowsTheMessageAndStays() {
        val ready = CompletableDeferred<Unit>().apply { completeExceptionally(IllegalStateException("broken db")) }
        var finished = false
        compose.setContent { ToriTheme { LaunchOverlay(ready, android.os.SystemClock.uptimeMillis(), reduced = false) { finished = true } } }
        compose.mainClock.advanceTimeBy(5000)
        compose.onNodeWithText("ToriWords could not open its data").assertExists()
        assertTrue(!finished)
    }
}
