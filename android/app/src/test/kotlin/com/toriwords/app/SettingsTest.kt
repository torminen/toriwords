package com.toriwords.app

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.emptyPreferences
import androidx.work.NetworkType
import androidx.work.WorkInfo
import com.toriwords.store.Accent
import com.toriwords.store.CaptureInput
import com.toriwords.store.DeviceSettings
import com.toriwords.store.activateDrive
import com.toriwords.store.capture
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.IOException
import java.nio.file.Files

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SettingsTest {
    @Before fun setUp() = Dispatchers.setMain(UnconfinedTestDispatcher())

    @After fun tearDown() = Dispatchers.resetMain()

    @Test fun modelStatusForEveryState() {
        fun status(available: Boolean = true, ready: Boolean = false, state: WorkInfo.State? = null, wifiOnly: Boolean = true) = translationModelStatus(available, ready, state, wifiOnly)
        assertEquals(TranslationModelStatus.NotAvailable, status(available = false))
        assertEquals(TranslationModelStatus.Ready, status(ready = true, state = WorkInfo.State.FAILED))
        assertEquals(TranslationModelStatus.Downloading, status(state = WorkInfo.State.RUNNING))
        assertEquals(TranslationModelStatus.WaitingForWifi, status(state = WorkInfo.State.ENQUEUED))
        assertEquals(TranslationModelStatus.WaitingForWifi, status(state = null))
        assertEquals(TranslationModelStatus.WaitingForNetwork, status(state = WorkInfo.State.ENQUEUED, wifiOnly = false))
        assertEquals(TranslationModelStatus.Failed, status(state = WorkInfo.State.FAILED))
        assertEquals(TranslationModelStatus.Failed, status(state = WorkInfo.State.SUCCEEDED)) // finished, yet no model
    }

    @Test fun modelDownloadVariants() {
        val wifi = EnrichmentTriggers.modelDownloadRequest(wifiOnly = true)
        assertEquals(NetworkType.UNMETERED, wifi.workSpec.constraints.requiredNetworkType)
        assertTrue(wifi.workSpec.input.getBoolean(EnrichmentTriggers.WIFI_ONLY, false))
        assertFalse(EnrichmentTriggers.TAG_ANY_NETWORK in wifi.tags)

        val mobile = EnrichmentTriggers.modelDownloadRequest(wifiOnly = false)
        assertEquals(NetworkType.CONNECTED, mobile.workSpec.constraints.requiredNetworkType)
        assertFalse(mobile.workSpec.input.getBoolean(EnrichmentTriggers.WIFI_ONLY, true))
        assertTrue(EnrichmentTriggers.TAG_ANY_NETWORK in mobile.tags)
    }

    @Test fun failedSettingsWriteShowsTheError() = runBlocking {
        val broken = object : DataStore<Preferences> {
            override val data: Flow<Preferences> = flowOf(emptyPreferences())
            override suspend fun updateData(transform: suspend (t: Preferences) -> Preferences): Preferences = throw IOException("disk full")
        }
        val vm = PronunciationViewModel(DeviceSettings(broken))
        assertEquals(Accent.US, vm.accent.first { it != null })
        assertFalse(vm.writes.failed.value)
        vm.setAccent(Accent.UK)
        vm.writes.failed.first { it }
        vm.writes.dismiss()
        assertFalse(vm.writes.failed.value)
    }

    @Test fun removeAllWarningVariants() = runBlocking {
        val s = TestStore()
        val vm = DataViewModel(s.store, dataActions(s))
        suspend fun warning(): RemoveAllWarning {
            vm.onRemoveAllClicked()
            return vm.removeAll.first { it != null }!!.also { vm.onRemoveAllDismissed() }
        }
        assertEquals(RemoveAllWarning(syncOn = false, unsynced = 0), warning())
        s.store.activateDrive("account")
        val synced = warning()
        assertTrue(synced.syncOn)
        s.store.capture(CaptureInput("run", T0))
        val unsynced = warning()
        assertTrue(unsynced.syncOn)
        assertTrue(unsynced.unsynced > synced.unsynced)
    }

    private fun dataActions(s: TestStore) = DataActions(
        s.store,
        FakeSync(),
        kotlinx.coroutines.CoroutineScope(Dispatchers.Unconfined),
        Files.createTempDirectory("exports").toFile(),
        attribution = { "attr" },
        utcOffsetMin = { 0 },
        today = { java.time.LocalDate.of(2026, 11, 17) },
    )
}
