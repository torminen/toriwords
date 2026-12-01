package com.toriwords.app

import androidx.compose.ui.semantics.SemanticsActions
import androidx.compose.ui.semantics.SemanticsProperties
import androidx.compose.ui.test.SemanticsMatcher
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.toriwords.store.CaptureInput
import com.toriwords.store.NewSense
import com.toriwords.store.capture
import kotlinx.coroutines.delay
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** scheduler.md §Undo and commit, trigger 5: onStop commits the undoable answer even with ⋮ Edit open over Review. */
@RunWith(RobolectricTestRunner::class)
class ReviewBackgroundTest {
    @get:Rule val compose = createEmptyComposeRule()
    private lateinit var scenario: ActivityScenario<MainActivity>
    private val app get() = ApplicationProvider.getApplicationContext<ToriApp>()

    /** Enabled only: a flipped card keeps the label on its disabled click, so the next card may not be on screen yet. */
    private val tapToShow = SemanticsMatcher("tap to show answer") {
        SemanticsActions.OnClick in it.config &&
            it.config[SemanticsActions.OnClick].label == "Tap to show answer" &&
            SemanticsProperties.Disabled !in it.config
    }

    /** Home's first read is async (store dispatcher, not Compose idling): wait for the button. */
    private fun openReview() {
        compose.waitUntil(5_000) { compose.onAllNodesWithText("Review").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithText("Review").performClick()
    }

    private fun flipCard() {
        compose.waitUntil(5_000) { compose.onAllNodes(tapToShow).fetchSemanticsNodes().isNotEmpty() }
        compose.onNode(tapToShow).performClick()
    }

    private fun logs(): Long = runBlocking {
        app.store.read { it.sql.long("SELECT count(*) FROM review_log WHERE rating IS NOT NULL")!! }
    }

    /** Words first, then the activity: Home's first read already shows Review. */
    @Before fun words() {
        runBlocking {
            app.ready.await()
            listOf("run", "walk").forEach { app.store.capture(CaptureInput(it, T0, senses = listOf(NewSense("перевод $it", null)))) }
        }
        app.launchPlayed = true // no launch overlay over Home
        scenario = ActivityScenario.launch(MainActivity::class.java)
    }

    @After fun close() = scenario.close()

    @Test fun backgroundingWithEditOpenCommitsTheAnswer() {
        openReview()
        flipCard()
        compose.onNodeWithText("Remembered").performClick()
        compose.waitForIdle()
        flipCard()
        compose.onNodeWithContentDescription("More").performClick()
        compose.onNodeWithText("Edit").performClick()
        compose.waitForIdle()
        assertEquals(0L, logs()) // still undoable

        scenario.moveToState(Lifecycle.State.CREATED)
        runBlocking { withTimeout(5_000) { while (logs() != 1L) delay(10) } }
    }

    /** Validation 127/1: after a rotation the new activity still commits on onStop. */
    @Test fun backgroundingAfterRotationCommitsTheAnswer() {
        openReview()
        flipCard()
        compose.onNodeWithText("Remembered").performClick()
        compose.waitForIdle()
        scenario.recreate()
        compose.waitForIdle()
        assertEquals(0L, logs()) // rotation does not commit

        scenario.moveToState(Lifecycle.State.CREATED)
        runBlocking { withTimeout(5_000) { while (logs() != 1L) delay(10) } }
    }
}
