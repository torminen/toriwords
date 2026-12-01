package com.toriwords.store

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.nio.file.Files

class DeviceSettingsTest {
    @Test fun swipeDemoShownDefaultsToFalseAndSticks() = runBlocking {
        val file = Files.createTempDirectory("ds").resolve("device_settings.preferences_pb").toFile()
        val settings = DeviceSettings(PreferenceDataStoreFactory.create { file })
        assertFalse(settings.swipeDemoShown())
        settings.setSwipeDemoShown()
        assertTrue(settings.swipeDemoShown())
    }
}
