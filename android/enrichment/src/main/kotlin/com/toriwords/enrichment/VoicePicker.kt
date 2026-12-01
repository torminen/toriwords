package com.toriwords.enrichment

import com.toriwords.store.Accent
import java.util.Locale

internal val Accent.locale: Locale get() = when (this) {
    Accent.US -> Locale.US
    Accent.UK -> Locale.UK
}

/** Voice choice, free of `TextToSpeech` so it is unit-tested. */
object VoicePicker {
    /** `Voice.QUALITY_HIGH`. */
    const val QUALITY_HIGH = 400

    data class Candidate(
        val name: String,
        val locale: Locale,
        val quality: Int,
        val latency: Int,
        /** No `KEY_FEATURE_NOT_INSTALLED`. */
        val installed: Boolean,
        val needsNetwork: Boolean,
    ) {
        /** Network voices would send the spoken text to the engine's server: never used. */
        val usable: Boolean get() = installed && !needsNetwork
    }

    /**
     * Best usable voice with the accent's locale (highest quality, then lowest latency); below high quality the
     * engine's default voice wins when it has the accent's locale and is usable; else the best usable `en-*` voice.
     * Null = no usable English voice.
     */
    fun pick(accent: Accent, voices: List<Candidate>, default: Candidate?): Candidate? {
        val order = compareByDescending<Candidate> { it.quality }.thenBy { it.latency }.thenBy { it.name }
        val best = voices.filter { it.usable && it.locale.sameAs(accent.locale) }.minWithOrNull(order)
            ?: return voices.filter { it.usable && it.locale.language == "en" }.minWithOrNull(order)
        if (best.quality < QUALITY_HIGH && default != null && default.usable && default.locale.sameAs(accent.locale)) return default
        return best
    }

    private fun Locale.sameAs(other: Locale) = language == other.language && country == other.country
}
