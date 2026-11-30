package com.toriwords.app

import android.net.Uri
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class CaptureInputsTest {
    @Test fun textWithTrailingUrl() =
        assertEquals(SendSplit("a nice word ).", "https://ex.com/a?b=1", "Page"), SendSplit.of("a nice word https://ex.com/a?b=1).", "Page", null))

    @Test fun urlFromTitle() =
        assertEquals(SendSplit("serendipity", "https://ex.com/p", "Read https://ex.com/p"), SendSplit.of("serendipity", null, "Read https://ex.com/p"))

    @Test fun wrappingQuotesRemovedOnce() =
        assertEquals(SendSplit("“quoted” text", "http://x.org", null), SendSplit.of("““quoted” text” http://x.org", null, null))

    @Test fun titleEqualToUrlDropped() =
        assertEquals(SendSplit("", "https://ex.com", null), SendSplit.of("https://ex.com", "https://ex.com", null))

    @Test fun linkOnlyShare() {
        val s = SendSplit.of("  https://ex.com/article#:~:text=word  ", "Article", "Other")
        assertEquals(SendSplit("", "https://ex.com/article#:~:text=word", "Article"), s)
    }

    @Test fun otherSchemesAreNotUrls() =
        assertEquals(SendSplit("ftp://ex.com word", null, null), SendSplit.of("ftp://ex.com word", null, null))

    private val labels = mapOf("com.android.chrome" to "Chrome")
    private fun app(calling: String?, referrer: String?) =
        sourceApp(calling, referrer?.let(Uri::parse), "com.toriwords") { labels[it] }

    @Test fun callingPackageWins() = assertEquals("Chrome", app("com.android.chrome", "android-app://other.app"))
    @Test fun referrerUsed() = assertEquals("Chrome", app(null, "android-app://com.android.chrome"))
    @Test fun httpReferrerIgnored() = assertNull(app(null, "https://com.android.chrome"))
    @Test fun selfAndSystemAreNull() {
        assertNull(app("com.toriwords", null))
        assertNull(app(null, "android-app://com.android.intentresolver"))
        assertNull(app("android", null))
    }
    @Test fun unresolvableIsNull() = assertNull(app("gone.app", null))
    @Test fun noCallerIsNull() = assertNull(app(null, null))
}
