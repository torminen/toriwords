package com.toriwords.store

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class DeviceSettingsTest {
    @Test fun swipeDemoShownDefaultsToFalseAndSticks() = runBlocking {
        val file = Files.createTempDirectory("ds").resolve("device_settings.preferences_pb").toFile()
        val settings = DeviceSettings(PreferenceDataStoreFactory.create { file })
        assertFalse(settings.swipeDemoShown())
        settings.setSwipeDemoShown()
        assertTrue(settings.swipeDemoShown())
    }

    @Test fun accentAndAutoPlayDefaultsAndRoundTrip() = runBlocking {
        val scope = CoroutineScope(Dispatchers.IO + SupervisorJob())
        val file = File(Files.createTempDirectory("ds").toFile(), "device_settings.preferences_pb")
        val s = DeviceSettings(PreferenceDataStoreFactory.create(scope = scope) { file })
        assertEquals(Accent.US, s.accent.first())
        assertEquals(false, s.autoPlayOnReveal.first())
        s.setAccent(Accent.UK)
        s.setAutoPlayOnReveal(true)
        assertEquals(Accent.UK, s.accent.first())
        assertEquals(true, s.autoPlayOnReveal.first())
        scope.cancel()
    }
}
