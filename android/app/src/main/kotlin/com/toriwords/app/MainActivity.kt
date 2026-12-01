package com.toriwords.app

import android.animation.ValueAnimator
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.SystemClock
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.core.splashscreen.SplashScreen.Companion.installSplashScreen
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.lifecycle.viewmodel.initializer
import androidx.lifecycle.viewmodel.navigation3.rememberViewModelStoreNavEntryDecorator
import androidx.lifecycle.viewmodel.viewModelFactory
import androidx.navigation3.runtime.entryProvider
import androidx.navigation3.runtime.rememberNavBackStack
import androidx.navigation3.runtime.rememberSaveableStateHolderNavEntryDecorator
import androidx.navigation3.ui.NavDisplay
import com.toriwords.core.ToriId
import com.toriwords.designsystem.ToriTheme
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.launch

/** Single activity: all screens in one back stack; Back on Home leaves the app. */
class MainActivity : ComponentActivity() {
    private val app get() = application as ToriApp

    // Activity-scoped: Settings shows its status and the Drive sync screen drives it.
    private val driveSync: DriveSyncViewModel by viewModels {
        viewModelFactory {
            initializer {
                DriveSyncViewModel(
                    controller = app.syncController,
                    api = app.driveApi,
                    driveAvailable = app.authorizer.isAvailable(),
                    actions = app.appScope,
                    revokeAccess = { email -> app.authorizer.revoke(email) },
                    accountEmail = { app.syncEngine.accountEmail },
                )
            }
        }
    }

    /** Widget / reminder taps for the composition-owned back stack. */
    private val openReviewRequests = Channel<Unit>(Channel.CONFLATED)

    override fun onCreate(savedInstanceState: Bundle?) {
        // The system splash shows only the background colour and leaves at once; LaunchOverlay draws the mark.
        installSplashScreen().setOnExitAnimationListener { it.remove() }
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        // Only a fresh start: a recreated activity or a launch from Recents carries the old intent again.
        if (savedInstanceState == null && intent.flags and Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY == 0) handleOpenReview(intent)
        setContent {
            ToriTheme {
                CompositionLocalProvider(LocalTts provides app.tts, LocalTagChoices provides app.tagChoices.collectAsStateWithLifecycle().value) {
                    val stack = rememberNavBackStack(Route.Home)
                    val back: () -> Unit = { stack.removeLastOrNull() }
                    val push: (Route) -> Unit = { stack.add(it) }
                    val snackbars = remember { SnackbarHostState() }
                    UndoSnackbar(app.deletion, snackbars)
                    LaunchedEffect(stack) {
                        for (request in openReviewRequests) {
                            if (!openReview(stack)) app.activeReview?.restartIfFinished()
                        }
                    }
                    Box(Modifier.fillMaxSize()) {
                        // Screens exist only once the data has opened: until then (and after a failed launch) the launch overlay is
                        // all there is, also for TalkBack and keyboard focus.
                        val dataReady by produceState(app.launchPlayed) { value = runCatching { app.ready.await() }.isSuccess }
                        if (dataReady) {
                            NavDisplay(
                                backStack = stack,
                                onBack = back,
                                entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
                                entryProvider = entryProvider {
                                    entry<Route.Home> {
                                        val home = viewModel { HomeViewModel(app.store, app.today.day) }
                                        LifecycleResumeEffect(home) {
                                            home.refresh()
                                            onPauseOrDispose { }
                                        }
                                        val hidden by app.deletion.hidden.collectAsStateWithLifecycle()
                                        HomeScreen(home.state.collectAsStateWithLifecycle().value, hidden, push)
                                    }
                                    entry<Route.Add> { route ->
                                        val add = viewModel { AddViewModel(app.store, app.dictionary, route.text, app.enrichmentTriggers::fillPending) }
                                        AddScreen(
                                            add,
                                            add.ui.collectAsStateWithLifecycle().value,
                                            back,
                                            openEntry = { push(Route.Entry(it)) },
                                            hintSnoozedUntil = app.deviceSettings.widgetHintSnoozedUntil.collectAsStateWithLifecycle(Long.MAX_VALUE).value,
                                            onSnoozeHint = {
                                                app.appScope.launch { app.deviceSettings.snoozeWidgetHint(System.currentTimeMillis() / 1000 + 24 * 3600) }
                                            },
                                        )
                                    }
                                    entry<Route.Words> { route ->
                                        val words = viewModel { WordsViewModel(app.store, app.deletion, route.stage) }
                                        WordsScreen(
                                            words,
                                            words.query.collectAsStateWithLifecycle().value,
                                            words.rows.collectAsStateWithLifecycle().value,
                                            words.selection.collectAsStateWithLifecycle().value,
                                            words.tags.collectAsStateWithLifecycle().value,
                                            back,
                                            push,
                                        )
                                    }
                                    entry<Route.Entry> { route ->
                                        val entry = viewModel {
                                            EntryViewModel(
                                                app.store,
                                                app.deletion,
                                                ToriId.parse(route.id)!!,
                                                app.dictionary,
                                                route.edit,
                                                app.enrichment.retrying,
                                                app.enrichmentTriggers::tryAgain,
                                            )
                                        }
                                        EntryScreen(entry, entry.ui.collectAsStateWithLifecycle().value, back)
                                    }
                                    entry<Route.Review> { route ->
                                        val review = viewModel {
                                            val tori = app // not the activity: the closeable outlives it
                                            ReviewViewModel(
                                                tori.store,
                                                tori.deletion,
                                                tori.appScope,
                                                route.practice,
                                                claimReminderOffer = tori.deviceSettings::claimReminderOffer,
                                                swipeDemoShown = tori.deviceSettings::swipeDemoShown,
                                                markSwipeDemoShown = tori.deviceSettings::setSwipeDemoShown,
                                            ).also { vm ->
                                                // Outlives the activity like the ViewModel (rotation, ⋮ Edit on top); cleared when popped.
                                                tori.activeReview = vm
                                                vm.addCloseable { if (tori.activeReview === vm) tori.activeReview = null }
                                            }
                                        }
                                        ReviewScreen(
                                            review,
                                            review.ui.collectAsStateWithLifecycle().value,
                                            onClose = back,
                                            onEdit = { push(Route.Entry(it, edit = true)) },
                                            onAddWord = {
                                                back()
                                                push(Route.Add())
                                            },
                                            onTurnOnReminder = { minutes -> app.appScope.launch { app.deviceSettings.setReminder(true, minutes) } },
                                        )
                                    }
                                    entry<Route.Progress> {
                                        val progress = viewModel { ProgressViewModel(app.store) }
                                        LifecycleResumeEffect(progress) {
                                            progress.refresh()
                                            onPauseOrDispose { }
                                        }
                                        ProgressScreen(progress.state.collectAsStateWithLifecycle().value, push, onPractice = { push(Route.Review(practice = true)) }, onBack = back)
                                    }
                                    entry<Route.Settings> {
                                        val words = newWordsPerDay()
                                        SettingsScreen(
                                            newWordsPerDay = words.value.collectAsStateWithLifecycle().value,
                                            drive = driveSync.state.collectAsStateWithLifecycle().value,
                                            reminders = viewModel { RemindersViewModel(app.deviceSettings, app.reminders::notificationsAllowed, app.appScope) },
                                            onNewWordsPerDay = { push(Route.NewWordsPerDay) },
                                            onDriveSync = { push(Route.DriveSync) },
                                            onWidget = { push(Route.Widget) },
                                            onBack = back,
                                        )
                                    }
                                    entry<Route.NewWordsPerDay> {
                                        val words = newWordsPerDay()
                                        NewWordsPerDayScreen(words.value.collectAsStateWithLifecycle().value, words::set, back)
                                    }
                                    entry<Route.Widget> { WidgetScreen(back) }
                                    entry<Route.DriveSync> {
                                        DriveSyncScreen(
                                            driveSync.state.collectAsStateWithLifecycle().value,
                                            driveSync,
                                            onTurnOn = rememberDriveTurnOn(app.authorizer, driveSync::onAuthorized),
                                            onBack = back,
                                        )
                                    }
                                },
                            )
                        }
                        SnackbarHost(snackbars, Modifier.align(Alignment.BottomCenter).navigationBarsPadding().imePadding())
                        var launching by remember { mutableStateOf(!app.launchPlayed) }
                        if (launching) {
                            val startedAt = remember { app.launchStartedAt ?: SystemClock.uptimeMillis().also { app.launchStartedAt = it } }
                            LaunchOverlay(app.ready, startedAt, reduced = !ValueAnimator.areAnimatorsEnabled()) {
                                app.launchPlayed = true
                                launching = false
                            }
                        }
                    }
                }
            }
        }
    }

    /**
     * Leaving the foreground applies a pending delete (product.md §5.7) and commits the undoable review answer, even
     * with ⋮ Edit open over Review (scheduler.md §Undo and commit); rotation does neither.
     */
    override fun onStop() {
        super.onStop()
        if (isChangingConfigurations) return
        app.deletion.commit()
        app.activeReview?.commitPending()
        app.appScope.launch {
            app.ready.await()
            app.today.flush()
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleOpenReview(intent)
    }

    private fun handleOpenReview(intent: Intent) {
        if (intent.getBooleanExtra(EXTRA_OPEN_REVIEW, false)) openReviewRequests.trySend(Unit)
    }

    companion object {
        private const val EXTRA_OPEN_REVIEW = "open_review"

        /** The widget's and the reminder's explicit intent (no URL scheme, architecture.md §3). */
        fun openReviewIntent(context: Context): Intent = Intent(context, MainActivity::class.java).putExtra(EXTRA_OPEN_REVIEW, true)
    }

    @Composable
    private fun newWordsPerDay(): NewWordsPerDayViewModel = viewModel { NewWordsPerDayViewModel(app.store) }
}
