package com.toriwords.enrichment

import com.toriwords.store.NewSense
import com.toriwords.store.SenseSource
import org.junit.Assert.assertEquals
import org.junit.Test

class SuggestionsTest {
    private val dict = listOf(NewSense(translation = "Банк", source = SenseSource.WIKTIONARY))

    @Test fun machineEqualToAVariantIsDropped() {
        assertEquals(dict, Suggestions.withMachine(dict, " банк "))
    }

    @Test fun differingMachineIsAppendedLast() {
        val out = Suggestions.withMachine(dict, " берег ")
        assertEquals(listOf("Банк", "берег"), out.map { it.translation })
        assertEquals(SenseSource.MT_MLKIT, out.last().source)
    }

    @Test fun blankMachineIsIgnored() {
        assertEquals(dict, Suggestions.withMachine(dict, "  "))
        assertEquals(dict, Suggestions.withMachine(dict, null))
    }
}
