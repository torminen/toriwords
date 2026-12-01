package com.toriwords.app

import androidx.compose.runtime.compositionLocalOf
import com.toriwords.core.TextKey
import com.toriwords.core.ToriId
import com.toriwords.store.TagRow
import com.toriwords.store.ToriStore
import com.toriwords.store.allTags
import com.toriwords.store.tagCounts
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.mapLatest

/** Live Tags by tag key with their live-word counts (tag editor suggestions, Filter by tag). */
data class TagChoices(val tags: List<TagRow> = emptyList(), val counts: Map<ToriId, Int> = emptyMap()) {
    val ids: Set<ToriId> get() = tags.mapTo(HashSet()) { it.id }
}

@OptIn(ExperimentalCoroutinesApi::class)
fun ToriStore.tagChoices(): Flow<TagChoices> = version.mapLatest { read { TagChoices(it.allTags(), it.tagCounts()) } }

/** The tag editor's suggestions; empty where no provider is set. */
val LocalTagChoices = compositionLocalOf { TagChoices() }

/**
 * What typing `query` in the tag editor offers (ui.md §4.6): existing tags whose key contains the typed key and that are
 * not chosen yet, and whether to offer Create tag "…" (no tag with that key exists or is chosen). Keys ignore case and
 * surrounding spaces.
 */
data class TagSuggestions(val matches: List<TagRow>, val canCreate: Boolean)

fun tagSuggestions(query: String, chosen: List<String>, available: List<TagRow>): TagSuggestions {
    val key = TextKey.tagKey(query)
    if (key.isEmpty()) return TagSuggestions(emptyList(), false)
    val chosenKeys = chosen.mapTo(HashSet(), TextKey::tagKey)
    return TagSuggestions(
        available.filter { TextKey.tagKey(it.name).let { k -> key in k && k !in chosenKeys } },
        key !in chosenKeys && available.none { TextKey.tagKey(it.name) == key },
    )
}
