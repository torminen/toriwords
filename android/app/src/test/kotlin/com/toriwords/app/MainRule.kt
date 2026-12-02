package com.toriwords.app

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.cancelAndJoin
import kotlinx.coroutines.job
import kotlinx.coroutines.test.TestDispatcher
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.rules.TestWatcher
import org.junit.runner.Description

/**
 * Main is [dispatcher] for each test. ViewModel work (store reads, dictionary lookups) runs on IO and resumes on Main, so
 * every [track]ed ViewModel's scope is cancelled and joined before Main is swapped back; otherwise that resume races
 * `resetMain` ("Dispatchers.Main is used concurrently with setting it", #77).
 */
@OptIn(ExperimentalCoroutinesApi::class)
class MainRule(val dispatcher: TestDispatcher = UnconfinedTestDispatcher()) : TestWatcher() {
    private val vms = mutableListOf<ViewModel>()

    fun <V : ViewModel> track(vm: V): V = vm.also { vms += it }

    override fun starting(description: Description) = Dispatchers.setMain(dispatcher)

    override fun finished(description: Description) {
        try {
            runTimed { vms.forEach { it.viewModelScope.coroutineContext.job.cancelAndJoin() } }
        } finally {
            Dispatchers.resetMain()
        }
    }
}
