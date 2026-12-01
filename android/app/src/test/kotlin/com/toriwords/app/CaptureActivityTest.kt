package com.toriwords.app

import android.content.Intent
import androidx.compose.ui.test.junit4.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkManager
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CaptureActivityTest {
    @get:Rule val compose = createEmptyComposeRule()

    private val app = ApplicationProvider.getApplicationContext<ToriApp>()

    /** Save without a translation enqueues the enrichment work. */
    @Before fun setUp() = WorkManager.initialize(app, Configuration.Builder().setExecutor { it.run() }.build())

    @Test fun processTextSavesTheChosenWordWithItsSentence() {
        val intent = Intent(app, CaptureActivity::class.java)
            .setAction(Intent.ACTION_PROCESS_TEXT)
            .setType("text/plain")
            .putExtra(Intent.EXTRA_PROCESS_TEXT, "We finally got the hang of it.")
        ActivityScenario.launch<CaptureActivity>(intent).use { scenario ->
            compose.onNodeWithText("Tap the word to save").assertExists()
            compose.onNodeWithText("hang").performClick()
            compose.onNodeWithText("Save").performScrollTo().performClick()
            compose.waitUntil(5_000) { runBlocking { app.store.read { it.sql.long("SELECT count(*) FROM entry") } } == 1L }
            val row = runBlocking {
                app.store.read { it.sql.rows("SELECT e.text, c.sentence FROM entry e JOIN context c ON c.entry_id = e.id").single() }
            }
            assertEquals("hang", row.str("text"))
            assertEquals("We finally got the hang of it.", row.str("sentence"))
            compose.waitUntil(5_000) {
                var finishing = false
                scenario.onActivity { finishing = it.isFinishing }
                finishing
            }
        }
    }
}
