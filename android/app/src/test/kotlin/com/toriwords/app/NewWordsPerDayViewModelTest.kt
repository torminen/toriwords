package com.toriwords.app

import com.toriwords.store.setNewWordsPerDay
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.first
import org.junit.Assert.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class NewWordsPerDayViewModelTest {
    @get:Rule val main = MainRule()

    private val store = TestStore().store

    private suspend fun NewWordsPerDayViewModel.awaitValue(n: Int) = value.first { it == n }

    @Test fun readsSetsClampsAndFollowsOtherWrites() = runTimed {
        val vm = main.track(NewWordsPerDayViewModel(store))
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
