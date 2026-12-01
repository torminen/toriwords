package com.toriwords.app

import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.remember
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.Lifecycle
import androidx.test.core.app.ActivityScenario
import androidx.test.core.app.ApplicationProvider
import com.toriwords.core.ToriId
import com.toriwords.store.CaptureInput
import com.toriwords.store.ToriStore
import com.toriwords.store.WordsQuery
import com.toriwords.store.capture
import com.toriwords.store.words
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class PendingDeletionTest {
    @get:Rule val compose = createComposeRule()
    private val s = TestStore()
    private val deletion = PendingDeletion(s.store, CoroutineScope(Dispatchers.Default))

    private fun capture(store: ToriStore, text: String): ToriId = runBlocking { store.capture(CaptureInput(text, T0)) }

    private fun awaitWords(store: ToriStore, texts: Set<String>) = runBlocking {
        withTimeoutOrNull(5_000) {
            while (store.read { r -> r.words(WordsQuery()).map { it.text }.toSet() } != texts) kotlinx.coroutines.delay(10)
        } ?: throw AssertionError("words never became $texts")
    }

    private fun awaitHidden(ids: Set<ToriId>, d: PendingDeletion = deletion) = runBlocking {
        withTimeoutOrNull(5_000) { while (d.hidden.value != ids) kotlinx.coroutines.delay(10) }
            ?: throw AssertionError("hidden never became $ids")
    }

    private fun showSnackbars() = compose.setContent {
        val host = remember { SnackbarHostState() }
        UndoSnackbar(deletion, host)
        SnackbarHost(host)
    }

    @Test fun undoKeepsTheWord() {
        val run = capture(s.store, "run")
        showSnackbars()
        deletion.schedule(listOf(run), "run")
        compose.onNodeWithText("“run” deleted").assertExists()
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        assertEquals(emptySet<ToriId>(), deletion.hidden.value)
        awaitWords(s.store, setOf("run"))
    }

    @Test fun snackbarCloseApplies() {
        val run = capture(s.store, "run")
        showSnackbars()
        deletion.schedule(listOf(run), "run")
        compose.onNodeWithText("“run” deleted").assertExists()
        compose.mainClock.advanceTimeBy(10_000)
        compose.onNodeWithText("“run” deleted").assertDoesNotExist()
        awaitWords(s.store, emptySet())
    }

    @Test fun bulkDeleteIsOneUndo() {
        val run = capture(s.store, "run")
        val walk = capture(s.store, "walk")
        capture(s.store, "swim")
        showSnackbars()
        deletion.schedule(listOf(run, walk), null)
        assertEquals(setOf(run, walk), deletion.hidden.value)
        compose.onNodeWithText("2 words deleted").assertExists()
        compose.onNodeWithText("Undo").performClick()
        compose.waitForIdle()
        assertEquals(emptySet<ToriId>(), deletion.hidden.value)
        deletion.schedule(listOf(run, walk), null)
        deletion.commit()
        awaitWords(s.store, setOf("swim"))
    }

    @Test fun secondDeleteCommitsTheFirst() {
        val run = capture(s.store, "run")
        val walk = capture(s.store, "walk")
        deletion.schedule(listOf(run), "run")
        deletion.schedule(listOf(walk), "walk")
        assertEquals(walk, deletion.current.value?.ids?.single())
        awaitWords(s.store, setOf("walk"))
        awaitHidden(setOf(walk))
        deletion.undo()
        awaitWords(s.store, setOf("walk"))
    }

    @Test fun leavingTheForegroundAppliesButRotationDoesNot() {
        val app = ApplicationProvider.getApplicationContext<ToriApp>()
        runBlocking { app.ready.await() }
        val run = capture(app.store, "run")
        ActivityScenario.launch(MainActivity::class.java).use { scenario ->
            app.deletion.schedule(listOf(run), "run")
            scenario.recreate()
            assertEquals(setOf(run), app.deletion.hidden.value)
            scenario.moveToState(Lifecycle.State.CREATED)
            awaitWords(app.store, emptySet())
            awaitHidden(emptySet(), app.deletion)
        }
    }

    /** Validation 127/2: the row must not reappear between commit and the delete being written. */
    @Test fun committedWordStaysHiddenUntilDeleted() = runBlocking {
        val run = capture(s.store, "run")
        deletion.schedule(listOf(run), "run")
        deletion.commit()
        withTimeoutOrNull(5_000) {
            while (true) {
                val hidden = run in deletion.hidden.value
                val present = s.store.read { r -> r.words(WordsQuery()).any { it.id == run } }
                if (!hidden) {
                    // Once un-hidden, the store must already have it deleted.
                    assertEquals(false, present)
                    break
                }
                kotlinx.coroutines.delay(1)
            }
        } ?: throw AssertionError("never un-hidden")
    }
}
