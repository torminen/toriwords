package com.toriwords.app

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import androidx.navigation3.runtime.NavKey
import com.toriwords.designsystem.LocalToriColors
import com.toriwords.designsystem.LogoMark
import com.toriwords.designsystem.ToriTopBar
import kotlinx.serialization.Serializable

/** Back-stack keys; saved across recreation, so they are serializable. */
@Serializable
sealed interface Route : NavKey {
    @Serializable data object Home : Route
    @Serializable data object Add : Route
    @Serializable data object Words : Route
    /** `id` is the Entry's ToriId in text form. */
    @Serializable data class Entry(val id: String) : Route
    @Serializable data object Review : Route
    @Serializable data object Settings : Route
    @Serializable data object NewWordsPerDay : Route
    @Serializable data object DriveSync : Route
}

// ponytail: Home and the unbuilt screens are placeholders until S2b–S2d replace them.
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomePlaceholder(push: (Route) -> Unit) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        LogoMark(32.dp)
                        Text(stringResource(R.string.app_name), style = MaterialTheme.typography.titleLarge)
                    }
                },
                actions = { OutlinedButton(onClick = { push(Route.Words) }) { Text(stringResource(R.string.words)) } },
                colors = TopAppBarDefaults.topAppBarColors(containerColor = LocalToriColors.current.background),
            )
        },
    ) { padding ->
        Column(Modifier.fillMaxSize().padding(padding).padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Button(onClick = { push(Route.Review) }) { Text(stringResource(R.string.review)) }
            OutlinedButton(onClick = { push(Route.Add) }) { Text(stringResource(R.string.add_a_word)) }
            OutlinedButton(onClick = { push(Route.Settings) }) { Text(stringResource(R.string.settings)) }
        }
    }
}

@Composable
fun Placeholder(@StringRes title: Int, onBack: () -> Unit) {
    Scaffold(topBar = { ToriTopBar(stringResource(title), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.padding(padding)) {}
    }
}
