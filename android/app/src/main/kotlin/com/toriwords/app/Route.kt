package com.toriwords.app

import androidx.navigation3.runtime.NavKey
import com.toriwords.store.WordStage
import kotlinx.serialization.Serializable

/** Back-stack keys; saved across recreation, so they are serializable. */
@Serializable
sealed interface Route : NavKey {
    @Serializable data object Home : Route

    /** `text`: prefilled typing text (Words "Add “…”"). */
    @Serializable data class Add(val text: String = "") : Route

    /**
     * `stage`: the initial filter. NEEDS_TRANSLATION (Home's "N words need a translation") is the Needs translation chip;
     * the others are Progress → Vocabulary rows.
     */
    @Serializable data class Words(val stage: WordStage? = null) : Route

    @Serializable data object Progress : Route

    /** `id` is the Entry's ToriId in text form. `edit` (Review ⋮ Edit) opens the Edit dialog, and closing it leaves. */
    @Serializable data class Entry(val id: String, val edit: Boolean = false) : Route

    /** `practice`: Progress → "Practice today's words" (scheduler.md §Practice). */
    @Serializable data class Review(val practice: Boolean = false) : Route

    @Serializable data object Settings : Route

    @Serializable data object NewWordsPerDay : Route

    @Serializable data object DriveSync : Route

    @Serializable data object Widget : Route

    @Serializable data object Accent : Route

    @Serializable data object Translation : Route

    @Serializable data object Language : Route

    @Serializable data object Data : Route

    @Serializable data object Export : Route

    @Serializable data object Tags : Route

    @Serializable data object About : Route

    @Serializable data object Licences : Route
}

/**
 * Widget or reminder tap: back to the top-most normal Review if there is one (everything above it is popped; returns
 * false so the caller can restart a finished session), else a new Review on top (returns true).
 */
fun openReview(stack: MutableList<androidx.navigation3.runtime.NavKey>): Boolean {
    val i = stack.indexOfLast { it is Route.Review }
    if (i >= 0 && !(stack[i] as Route.Review).practice) {
        while (stack.size > i + 1) stack.removeAt(stack.lastIndex)
        return false
    }
    stack.add(Route.Review())
    return true
}
