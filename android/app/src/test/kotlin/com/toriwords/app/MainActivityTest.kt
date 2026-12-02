package com.toriwords.app

import androidx.compose.ui.test.junit4.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MainActivityTest {
    @get:Rule val compose = createAndroidComposeRule<MainActivity>()

    @Test fun launchesOnHomeAndOpensSettings() {
        compose.onNodeWithContentDescription("ToriWords").assertExists()
        // Empty vocabulary: the first-run card, once Home's snapshot loads (off the main thread).
        compose.waitUntil(10_000) { compose.onAllNodesWithText("Build your vocabulary").fetchSemanticsNodes().isNotEmpty() }
        compose.onNodeWithContentDescription("Settings").performClick()
        compose.onNodeWithText("New words per day").assertExists()
        compose.onNodeWithText("Google Drive sync").performScrollTo().performClick()
        compose.onNodeWithText("Data").assertDoesNotExist() // left Settings for the sync screen
        compose.onNodeWithText("Status").assertDoesNotExist() // sync is off: the explainer, no status row
        compose.activityRule.scenario.onActivity { it.onBackPressedDispatcher.onBackPressed() }
        compose.onNodeWithText("New words per day").assertExists()
    }
}
