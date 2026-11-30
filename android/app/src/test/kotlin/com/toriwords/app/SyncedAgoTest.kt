package com.toriwords.app

import org.junit.Assert.assertEquals
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.util.Locale

/** "Synced {time ago}" buckets, named like iOS `.relative(presentation: .named)`. */
@RunWith(RobolectricTestRunner::class)
class SyncedAgoTest {
    private fun ago(millis: Long, locale: Locale = Locale.ENGLISH) = syncedAgo(NOW - millis, NOW, locale)

    @Test fun buckets() {
        assertEquals("now", ago(40 * SECOND))
        assertEquals("now", ago(-5 * MINUTE)) // clock skew: a sync "in the future" is now
        assertEquals("1 minute ago", ago(MINUTE))
        assertEquals("3 minutes ago", ago(3 * MINUTE + 5 * SECOND))
        assertEquals("2 hours ago", ago(2 * HOUR + 10 * MINUTE))
        assertEquals("yesterday", ago(DAY + HOUR))
        assertEquals("5 days ago", ago(5 * DAY))
        assertEquals("last week", ago(10 * DAY))
        assertEquals("2 months ago", ago(60 * DAY))
        assertEquals("last year", ago(400 * DAY))
    }

    @Test fun russianIsLowercaseMidSentence() {
        assertEquals("вчера", ago(DAY + HOUR, Locale.forLanguageTag("ru")))
        assertEquals("3 минуты назад", ago(3 * MINUTE, Locale.forLanguageTag("ru")))
    }

    private companion object {
        const val NOW = 1_800_000_000_000L
        const val SECOND = 1_000L
        const val MINUTE = 60 * SECOND
        const val HOUR = 60 * MINUTE
        const val DAY = 24 * HOUR
    }
}
