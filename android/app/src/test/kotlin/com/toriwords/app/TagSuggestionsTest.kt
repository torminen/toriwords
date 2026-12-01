package com.toriwords.app

import com.toriwords.core.ToriId
import com.toriwords.store.TagRow
import org.junit.Assert.assertEquals
import org.junit.Test

class TagSuggestionsTest {
    private val work = TagRow(ToriId.v7(T0, kotlin.random.Random), "Work")
    private val homework = TagRow(ToriId.v7(T0, kotlin.random.Random), "homework")
    private val travel = TagRow(ToriId.v7(T0, kotlin.random.Random), "travel")
    private val all = listOf(homework, travel, work)

    @Test fun matchesIgnoreCaseAndSpacesSkipChosen() {
        assertEquals(TagSuggestions(listOf(homework, work), canCreate = false), tagSuggestions(" WORK ", emptyList(), all))
        assertEquals(TagSuggestions(listOf(homework), canCreate = false), tagSuggestions("work", listOf("work "), all))
    }

    @Test fun createOnlyForANewKey() {
        assertEquals(TagSuggestions(listOf(homework, work), canCreate = true), tagSuggestions("wor", emptyList(), all))
        assertEquals(TagSuggestions(emptyList(), canCreate = true), tagSuggestions("C#", emptyList(), all))
        assertEquals(TagSuggestions(emptyList(), canCreate = false), tagSuggestions("c#", listOf("C#"), all))
        assertEquals(TagSuggestions(emptyList(), canCreate = false), tagSuggestions("  ", emptyList(), all))
    }
}
