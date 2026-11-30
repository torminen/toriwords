package com.toriwords.app

import androidx.test.core.app.ApplicationProvider
import com.toriwords.dictionary.BundledDictionary
import com.toriwords.store.ToriStore
import com.toriwords.store.launch
import kotlinx.coroutines.runBlocking
import java.io.File
import java.nio.file.Files

const val T0 = 1_762_776_000_000L
const val DAY = 86_400_000L

/** A launched in-memory store whose clock is [ms]. */
class TestStore {
    var ms = T0
    val store: ToriStore = ToriStore.inMemory(ApplicationProvider.getApplicationContext()) { ms }

    init {
        runBlocking { store.launch(File(Files.createTempDirectory("app").toFile(), "marker"), "Pixel") }
    }
}

/** The committed sample dictionary (same schema as the full build), opened once. */
val sampleDictionary: BundledDictionary by lazy { BundledDictionary.open(File(System.getProperty("sampleDictionary")!!)) }
