package com.toriwords.app

import com.toriwords.dictionary.BundledDictionary
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@RunWith(RobolectricTestRunner::class)
class SuggestionsTest {
    @Test fun aReadErrorMeansNoHits() = runBlocking {
        val file = File(Files.createTempDirectory("dict").toFile(), "d.sqlite")
        File(System.getProperty("sampleDictionary")!!).copyTo(file)
        val broken = BundledDictionary.open(file).apply { close() }
        assertEquals(emptyList<String>(), CompletableDeferred<BundledDictionary?>(broken).query(emptyList()) { it.related("look").map { r -> r.headword.text } })
        assertEquals(emptyList<Any>(), CompletableDeferred<BundledDictionary?>(broken).suggestions("look"))
    }
}
