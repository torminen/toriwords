package com.toriwords.enrichment

import com.toriwords.enrichment.VoicePicker.Candidate
import com.toriwords.store.Accent
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.util.Locale

class VoicePickerTest {
    private fun v(name: String, locale: Locale, quality: Int = 300, latency: Int = 300, installed: Boolean = true, network: Boolean = false) = Candidate(name, locale, quality, latency, installed, network)

    @Test fun highestQualityThenLowestLatency() {
        val voices = listOf(v("a", Locale.US, 400, 300), v("b", Locale.US, 500, 400), v("c", Locale.US, 500, 200), v("uk", Locale.UK, 500, 100))
        assertEquals("c", VoicePicker.pick(Accent.US, voices, null)?.name)
        assertEquals("uk", VoicePicker.pick(Accent.UK, voices, null)?.name)
    }

    @Test fun networkAndNotInstalledVoicesAreNeverUsed() {
        val voices = listOf(v("net", Locale.US, 500, network = true), v("missing", Locale.US, 500, installed = false), v("ok", Locale.US, 300))
        assertEquals("ok", VoicePicker.pick(Accent.US, voices, null)?.name)
        assertNull(VoicePicker.pick(Accent.US, voices.take(2), null))
    }

    @Test fun defaultVoiceWinsBelowHighQuality() {
        val default = v("system", Locale.US, 300)
        assertEquals("system", VoicePicker.pick(Accent.US, listOf(v("novelty", Locale.US, 300, 100), default), default)?.name)
        // High quality keeps the best candidate.
        assertEquals("hq", VoicePicker.pick(Accent.US, listOf(v("hq", Locale.US, 400), default), default)?.name)
        // A default voice of another locale or needing the network is ignored.
        assertEquals("novelty", VoicePicker.pick(Accent.US, listOf(v("novelty", Locale.US)), v("uk", Locale.UK))?.name)
        assertEquals("novelty", VoicePicker.pick(Accent.US, listOf(v("novelty", Locale.US)), v("net", Locale.US, network = true))?.name)
    }

    @Test fun anyOfflineEnglishWhenAccentMissing() {
        val voices = listOf(v("au", Locale("en", "AU"), 300), v("in", Locale("en", "IN"), 400), v("de", Locale.GERMANY, 500))
        assertEquals("in", VoicePicker.pick(Accent.UK, voices, null)?.name)
        assertNull(VoicePicker.pick(Accent.UK, listOf(v("de", Locale.GERMANY)), null))
    }
}
