package com.toriwords.app

import androidx.navigation3.runtime.NavKey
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
