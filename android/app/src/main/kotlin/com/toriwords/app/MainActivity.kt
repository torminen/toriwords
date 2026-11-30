package com.toriwords.app

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.runtime.Composable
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
import com.toriwords.designsystem.ToriTheme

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

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setContent {
            ToriTheme {
                val stack = rememberNavBackStack(Route.Home)
                val back: () -> Unit = { stack.removeLastOrNull() }
                val push: (Route) -> Unit = { stack.add(it) }
                NavDisplay(
                    backStack = stack,
                    onBack = back,
                    entryDecorators = listOf(rememberSaveableStateHolderNavEntryDecorator(), rememberViewModelStoreNavEntryDecorator()),
                    entryProvider = entryProvider {
                        entry<Route.Home> {
                            val home = viewModel { HomeViewModel(app.store) }
                            LifecycleResumeEffect(home) {
                                home.refresh()
                                onPauseOrDispose { }
                            }
                            HomeScreen(home.state.collectAsStateWithLifecycle().value, push)
                        }
                        entry<Route.Add> {
                            val add = viewModel { AddViewModel(app.store) }
                            AddScreen(add, add.ui.collectAsStateWithLifecycle().value, back, openEntry = { push(Route.Entry(it)) })
                        }
                        entry<Route.Words> { Placeholder(R.string.words, back) }
                        entry<Route.Entry> { Placeholder(R.string.words, back) }
                        entry<Route.Review> { Placeholder(R.string.review, back) }
                        entry<Route.Settings> {
                            val words = newWordsPerDay()
                            SettingsScreen(
                                newWordsPerDay = words.value.collectAsStateWithLifecycle().value,
                                drive = driveSync.state.collectAsStateWithLifecycle().value,
                                onNewWordsPerDay = { push(Route.NewWordsPerDay) },
                                onDriveSync = { push(Route.DriveSync) },
                                onBack = back,
                            )
                        }
                        entry<Route.NewWordsPerDay> {
                            val words = newWordsPerDay()
                            NewWordsPerDayScreen(words.value.collectAsStateWithLifecycle().value, words::set, back)
                        }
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
        }
    }

    @Composable
    private fun newWordsPerDay(): NewWordsPerDayViewModel = viewModel { NewWordsPerDayViewModel(app.store) }
}
