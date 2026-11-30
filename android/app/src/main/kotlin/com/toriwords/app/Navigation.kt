package com.toriwords.app

import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.navigation3.runtime.NavKey
import com.toriwords.designsystem.ToriTopBar
import kotlinx.serialization.Serializable

/** Back-stack keys; saved across recreation, so they are serializable. */
@Serializable
sealed interface Route : NavKey {
    @Serializable data object Home : Route
    /** `text`: prefilled typing text (Words "Add “…”"). */
    @Serializable data class Add(val text: String = "") : Route
    /** `needsTranslation`: opened from Home's "N words need a translation", with that filter on. */
    @Serializable data class Words(val needsTranslation: Boolean = false) : Route
    /** `id` is the Entry's ToriId in text form. `edit` (Review ⋮ Edit) opens the Edit dialog, and closing it leaves. */
    @Serializable data class Entry(val id: String, val edit: Boolean = false) : Route
    @Serializable data object Review : Route
    @Serializable data object Settings : Route
    @Serializable data object NewWordsPerDay : Route
    @Serializable data object DriveSync : Route
}

// ponytail: the unbuilt screens are placeholders until S2c–S2d replace them.
@Composable
fun Placeholder(@StringRes title: Int, onBack: () -> Unit) {
    Scaffold(topBar = { ToriTopBar(stringResource(title), onBack, stringResource(R.string.back)) }) { padding ->
        Column(Modifier.padding(padding)) {}
    }
}
