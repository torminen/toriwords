package com.toriwords.app

import androidx.test.core.app.ApplicationProvider
import com.toriwords.store.ToriStore
import com.toriwords.store.launch
import com.toriwords.store.setNewWordsPerDay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NewWordsPerDayViewModelTest {
    private val store = ToriStore.inMemory(ApplicationProvider.getApplicationContext())

    // viewModelScope runs on Main; Robolectric's paused main looper would never run it under runBlocking.
    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())
    @After fun tearDown() = Dispatchers.resetMain()

    private suspend fun NewWordsPerDayViewModel.awaitValue(n: Int) = value.first { it == n }

    @Test fun readsSetsClampsAndFollowsOtherWrites() = runBlocking {
        store.launch(File(Files.createTempDirectory("vm").toFile(), "marker"), "Pixel")
        val vm = NewWordsPerDayViewModel(store)
        vm.awaitValue(10) // the default

        vm.set(11)
        vm.awaitValue(11)
        vm.set(51)
        vm.awaitValue(50)
        vm.set(-1)
        vm.awaitValue(0)

        store.setNewWordsPerDay(7) // a write from elsewhere (another screen, a pulled change)
        vm.awaitValue(7)
        assertEquals(7, vm.value.value)
    }
}
