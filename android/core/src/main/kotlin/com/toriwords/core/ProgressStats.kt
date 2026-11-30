package com.toriwords.core

/** Progress (scheduler.md "Stats (Progress)"). Pure functions over live data; the caller excludes deleted Entries and their logs. */
object ProgressStats {
    data class Today(val cardsReviewed: Int, val stillDue: Int, val newWordsIntroduced: Int)

    fun today(queue: DailyQueue) = Today(queue.answeredToday.size, queue.toReviewCount + queue.newCount, queue.introducedToday)

    /** Rated logs per review day for T−29…T, oldest first; each log counts on its own review day. */
    fun activity(logs: List<ReviewLogInput>, today: Int): List<Int> {
        val counts = IntArray(30)
        for (l in logs) {
            if (l.rating == null) continue
            val i = l.reviewDay - (today - 29)
            if (i in counts.indices) counts[i]++
        }
        return counts.toList()
    }

    /** Entries created per 7-day block of review days ending today (T−55…T), oldest first; `createdAt` uses the current offset. */
    fun capturedPerWeek(createdAt: List<Long>, today: Int, utcOffsetMin: Int): List<Int> {
        val weeks = IntArray(8)
        for (t in createdAt) {
            val back = today - DayModel.dayNumber(t, utcOffsetMin)
            if (back in 0 until 56) weeks[7 - back / 7]++
        }
        return weeks.toList()
    }

    data class SourceUsage(val id: ToriId, val title: String?, val url: String?, val isSuggested: Boolean, val entryCount: Int) {
        /** The title; without one, the URL host without a leading `www.`. */
        val label: String get() = title?.takeIf { it.isNotEmpty() } ?: url?.let(::host) ?: ""
    }

    /** Top 5 Sources by Entry count; ties by label (UTF-8 bytes), then ID. Suggested Sources and Sources without Entries are not counted. */
    fun topSources(sources: List<SourceUsage>): List<SourceUsage> = sources.filter { !it.isSuggested && it.entryCount > 0 }
        .sortedWith(
            compareByDescending<SourceUsage> { it.entryCount }
                .then { a, b -> compareBytes(a.label.encodeToByteArray(), b.label.encodeToByteArray()) }
                .thenBy { it.id },
        ).take(5)

    internal fun host(url: String): String {
        var s = url.substringAfter("://")
        s = s.takeWhile { it != '/' && it != '?' && it != '#' }
        s = s.substringAfterLast('@')
        if (!s.startsWith("[") && ':' in s) s = s.substringBeforeLast(':')
        return s.removePrefix("www.")
    }

    private fun compareBytes(a: ByteArray, b: ByteArray): Int {
        for (i in 0 until minOf(a.size, b.size)) {
            val c = (a[i].toInt() and 0xff) - (b[i].toInt() and 0xff)
            if (c != 0) return c
        }
        return a.size - b.size
    }
}
