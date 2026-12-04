package com.toriwords.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.params.ParameterizedTest
import org.junit.jupiter.params.provider.MethodSource

class CaptureFixtureTest {
    companion object {
        @JvmStatic fun clean() = Fixtures.cases("capture/clean.json")

        @JvmStatic fun typedHighlight() = Fixtures.cases("capture/typed-highlight.json")

        @JvmStatic fun extract() = Fixtures.cases("capture/extract.json")
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    fun clean(c: FixtureCase) {
        val r = Capture.clean(c["input"].str!!)
        val e = c["expected"]
        assertEquals(e["text"].str, r.text)
        assertEquals(e["kind"].str, r.kind.name.lowercase())
        assertEquals(e["saveable"].bool, r.isSaveable)
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    fun typedHighlight(c: FixtureCase) {
        val e = c["expected"]
        val expected = if (e.isNull) null else Highlight(e["offset"].int, e["length"].int)
        assertEquals(expected, Capture.typedHighlight(c["sentence"].str!!, c["entryText"].str!!, c["capturedText"].str))
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource
    fun extract(c: FixtureCase) {
        val chosen = c["chosenChips"]
        val x = Capture.extract(Capture.clean(c["input"].str!!), chosen[0].int, chosen[1].int)
        val e = c["expected"]
        assertEquals(e["entryText"].str, x.entryText)
        assertEquals(e["sentence"].str, x.sentence)
        assertEquals(Highlight(e["highlight"]["offset"].int, e["highlight"]["length"].int), x.highlight)
    }
}
