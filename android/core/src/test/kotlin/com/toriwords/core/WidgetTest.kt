package com.toriwords.core

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

class WidgetTest {
    private fun id(n: Int) = ToriId.parse("00000000-0000-7000-8000-%012d".format(n))!!
    private val day = 20_000
    private val noon = day * 86_400_000L + 12 * 3_600_000L // UTC, offset 0

    private fun entry(n: Int) = QueueEntry(id(n), 0, true, listOf(QueueCard(id(100 + n), CardDirection.RECOGNITION)))

    @Test
    fun computeCoversSevenDaysAndNextDue() {
        // One reviewed card (Remembered yesterday → due a few days later) and two new words, limit 1.
        val logs = listOf(ReviewLogInput(id(900), id(101), noon - 86_400_000L, 0, Rating.REMEMBERED))
        val s = WidgetSnapshot.compute(listOf(entry(1), entry(2), entry(3)), logs, noon, 0, newWordsPerDay = 1)
        assertEquals((day until day + 7).toList(), s.days.map { it.day })
        assertEquals(1, s.today.newAvailable)
        assertEquals(HomeState.DUE, s.homeState)
        assertEquals(day, s.nextDueDay)
        assertEquals(s, WidgetSnapshot.parse(s.toJson()))
    }

    @Test
    fun emptyVocabulary() {
        val s = WidgetSnapshot.compute(emptyList(), emptyList(), noon, 0, 10)
        assertEquals(HomeState.EMPTY, s.homeState)
        assertNull(s.nextDueDay)
        assertEquals(WidgetDisplay.OpenApp, WidgetDisplay.of(s, noon, 0))
    }

    private fun snap(vararg totals: Pair<Int, Int>, home: HomeState = HomeState.DUE, at: Long = noon) = WidgetSnapshot(
        at,
        0,
        totals.mapIndexed { k, (r, n) -> WidgetSnapshot.Day(day + k, r, n) },
        totals.indexOfFirst { it.first + it.second > 0 }.takeIf { it >= 0 }?.let { day + it },
        home,
    )

    @Test
    fun displayStates() {
        assertEquals(WidgetDisplay.Due(12, 5), WidgetDisplay.of(snap(12 to 5), noon, 0))
        assertEquals(WidgetDisplay.Next(day + 1, true), WidgetDisplay.of(snap(0 to 0, 3 to 0, home = HomeState.ALL_DONE), noon, 0))
        assertEquals(WidgetDisplay.Next(day + 3, false), WidgetDisplay.of(snap(0 to 0, 0 to 0, 0 to 0, 2 to 0, home = HomeState.NOTHING_DUE), noon, 0))
        assertEquals(WidgetDisplay.OpenApp, WidgetDisplay.of(snap(0 to 0, home = HomeState.NOTHING_DUE), noon, 0))
        assertEquals(WidgetDisplay.OpenApp, WidgetDisplay.of(snap(0 to 0, home = HomeState.NONE_REVIEWABLE), noon, 0))
        assertEquals(WidgetDisplay.OpenApp, WidgetDisplay.of(null, noon, 0))
        // Rendered the next day: day T+1 is today.
        assertEquals(WidgetDisplay.Due(3, 0), WidgetDisplay.of(snap(0 to 0, 3 to 0), noon + 86_400_000L, 0))
        // Stale after 7 days.
        assertEquals(WidgetDisplay.OpenApp, WidgetDisplay.of(snap(12 to 0), noon + WidgetDisplay.STALE_AFTER_MS + 1, 0))
    }

    private fun ms(zone: ZoneId, y: Int, m: Int, d: Int, h: Int, min: Int = 0) = LocalDateTime.of(y, m, d, h, min).atZone(zone).toInstant().toEpochMilli()

    @Test
    fun nextBoundaryAcrossDst() {
        val berlin = ZoneId.of("Europe/Berlin")
        // 2026-03-29: clocks jump 02:00 → 03:00; next 04:00 is still local 04:00 (02:00 UTC).
        val before = ms(berlin, 2026, 3, 29, 1)
        assertEquals(ms(berlin, 2026, 3, 29, 4), Alarms.nextDayBoundary(before, berlin))
        assertEquals(LocalDateTime.of(2026, 3, 29, 2, 0).toInstant(ZoneOffset.UTC).toEpochMilli(), Alarms.nextDayBoundary(before, berlin))
        // At exactly 04:00 the next boundary is tomorrow.
        assertEquals(ms(berlin, 2026, 3, 30, 4), Alarms.nextDayBoundary(ms(berlin, 2026, 3, 29, 4), berlin))
        // 2026-10-25: clocks fall back 03:00 → 02:00; the day is 25 h long.
        val fall = ms(berlin, 2026, 10, 24, 20)
        assertEquals(ms(berlin, 2026, 10, 25, 4), Alarms.nextDayBoundary(fall, berlin))
    }

    @Test
    fun reminderFollowsTheCurrentZone() {
        val moscow = ZoneId.of("Europe/Moscow")
        val tokyo = ZoneId.of("Asia/Tokyo")
        val now = ms(moscow, 2026, 12, 1, 10)
        assertEquals(ms(moscow, 2026, 12, 1, 19), Alarms.nextReminderAt(now, 19 * 60, moscow))
        // Same instant, zone changed to Tokyo (16:00 there): 19:00 Tokyo today.
        assertEquals(ms(tokyo, 2026, 12, 1, 19), Alarms.nextReminderAt(now, 19 * 60, tokyo))
        // Past the time → tomorrow.
        assertEquals(ms(moscow, 2026, 12, 2, 19), Alarms.nextReminderAt(ms(moscow, 2026, 12, 1, 20), 19 * 60, moscow))
    }

    @Test
    fun reminderBefore4amBelongsToThePreviousReviewDay() {
        val zone = ZoneId.of("UTC")
        val fire = Alarms.nextReminderAt(ms(zone, 2026, 12, 1, 22), 1 * 60 + 30, zone)
        assertEquals(ms(zone, 2026, 12, 2, 1, 30), fire)
        // 01:30 on Dec 2 is still review day Dec 1.
        assertEquals(DayModel.dayNumber(ms(zone, 2026, 12, 1, 12), 0), DayModel.dayNumber(fire, 0))
    }

    @Test
    fun reminderInDstGap() {
        val berlin = ZoneId.of("Europe/Berlin")
        // 02:30 does not exist on 2026-03-29: fires right after the gap (03:30 local).
        assertEquals(ms(berlin, 2026, 3, 29, 3, 30), Alarms.nextReminderAt(ms(berlin, 2026, 3, 28, 23), 2 * 60 + 30, berlin))
    }
}
