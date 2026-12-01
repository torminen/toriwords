package com.toriwords.core

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.long
import kotlinx.serialization.json.put
import java.time.Instant
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZonedDateTime

/** `widget-snapshot.json` (scheduler.md §Widget snapshot). */
data class WidgetSnapshot(
    val generatedAt: Long,
    val utcOffsetMin: Int,
    val days: List<Day>,
    val nextDueDay: Int?,
    val homeState: HomeState,
) {
    data class Day(val day: Int, val dueReviews: Int, val newAvailable: Int) {
        val total: Int get() = dueReviews + newAvailable
    }

    val today: Day get() = days.first()

    fun toJson(): String = buildJsonObject {
        put("format", FORMAT)
        put("generatedAt", generatedAt)
        put("utcOffsetMin", utcOffsetMin)
        put(
            "days",
            buildJsonArray {
                for (d in days) {
                    add(
                        buildJsonObject {
                            put("day", d.day)
                            put("dueReviews", d.dueReviews)
                            put("newAvailable", d.newAvailable)
                        },
                    )
                }
            },
        )
        put("nextDueDay", nextDueDay)
        put("homeState", WIRE.getValue(homeState))
    }.toString()

    companion object {
        const val FORMAT = 1
        private val WIRE = mapOf(
            HomeState.DUE to "due",
            HomeState.ALL_DONE to "allDone",
            HomeState.NOTHING_DUE to "nothingDue",
            HomeState.NONE_REVIEWABLE to "noneReviewable",
            HomeState.EMPTY to "empty",
        )

        /** Today and the next 6 days; day T+k (k ≥ 1) applies the queue rules assuming no further answers. */
        fun compute(
            entries: List<QueueEntry>,
            logs: List<ReviewLogInput>,
            now: Long,
            utcOffsetMin: Int,
            newWordsPerDay: Int,
            p: FsrsParameters = FsrsParameters.DEFAULT,
        ): WidgetSnapshot {
            val today = DayModel.dayNumber(now, utcOffsetMin)
            var home = HomeState.EMPTY
            val days = (0 until 7).map { k ->
                val q = DailyQueue.build(entries, logs, today + k, newWordsPerDay, p = p)
                if (k == 0) home = q.homeState
                Day(today + k, q.toReviewCount, q.newCount)
            }
            return WidgetSnapshot(now, utcOffsetMin, days, days.firstOrNull { it.total > 0 }?.day, home)
        }

        /** Null for anything that is not a format-1 snapshot. */
        fun parse(json: String): WidgetSnapshot? = runCatching {
            val o: JsonObject = Json.parseToJsonElement(json).jsonObject
            if (o.getValue("format").jsonPrimitive.int != FORMAT) return null
            WidgetSnapshot(
                generatedAt = o.getValue("generatedAt").jsonPrimitive.long,
                utcOffsetMin = o.getValue("utcOffsetMin").jsonPrimitive.int,
                days = o.getValue("days").jsonArray.map {
                    val d = it.jsonObject
                    Day(d.getValue("day").jsonPrimitive.int, d.getValue("dueReviews").jsonPrimitive.int, d.getValue("newAvailable").jsonPrimitive.int)
                },
                nextDueDay = o["nextDueDay"]?.takeIf { it != JsonNull }?.jsonPrimitive?.intOrNull,
                homeState = WIRE.entries.first { it.value == o.getValue("homeState").jsonPrimitive.content }.key,
            )
        }.getOrNull()
    }
}

/** What the widget shows for a snapshot at a render instant (iOS `WidgetDisplay`). */
sealed interface WidgetDisplay {
    /** "12 to review · 5 new". */
    data class Due(val reviews: Int, val new: Int) : WidgetDisplay

    /** "Next review: tomorrow" or a date; `day` is a review-day number. */
    data class Next(val day: Int, val isTomorrow: Boolean) : WidgetDisplay

    /** Missing, stale (> 7 days), nothing scheduled, nothing reviewable, or past the snapshot's days: "Open ToriWords". */
    data object OpenApp : WidgetDisplay

    companion object {
        const val STALE_AFTER_MS = 7 * 86_400_000L

        /** `utcOffsetMin` is the device's offset at the render instant (the widget recomputes "today" itself). */
        fun of(s: WidgetSnapshot?, now: Long, utcOffsetMin: Int): WidgetDisplay {
            if (s == null || now - s.generatedAt > STALE_AFTER_MS) return OpenApp
            if (s.homeState == HomeState.EMPTY || s.homeState == HomeState.NONE_REVIEWABLE) return OpenApp
            val today = DayModel.dayNumber(now, utcOffsetMin)
            val i = s.days.indexOfFirst { it.day == today }
            if (i < 0) return OpenApp
            val d = s.days[i]
            if (d.total > 0) return Due(d.dueReviews, d.newAvailable)
            val next = s.days.drop(i + 1).firstOrNull { it.total > 0 } ?: return OpenApp
            return Next(next.day, next.day == today + 1)
        }
    }
}

/** Alarm instants in the device zone (scheduler.md §04:00 rollover, §Reminders). DST-safe via java.time. */
object Alarms {
    private val DAY_START = LocalTime.of(4, 0)

    /** The first 04:00 local instant strictly after [now]. */
    fun nextDayBoundary(now: Long, zone: ZoneId): Long = nextLocal(now, zone, DAY_START)

    /** The first occurrence of `minutes` after local midnight strictly after [now]. */
    fun nextReminderAt(now: Long, minutes: Int, zone: ZoneId): Long = nextLocal(now, zone, LocalTime.of(minutes / 60, minutes % 60))

    /** Calendar date of a review day (days start at 04:00): `day` is also the local date it starts on (epoch days). */
    fun reviewDayDate(day: Int): java.time.LocalDate = java.time.LocalDate.ofEpochDay(day.toLong())

    private fun nextLocal(now: Long, zone: ZoneId, time: LocalTime): Long {
        val at = Instant.ofEpochMilli(now).atZone(zone)
        // A time skipped by DST resolves to the instant after the gap (ZonedDateTime.of semantics).
        var candidate = ZonedDateTime.of(at.toLocalDate(), time, zone)
        if (!candidate.toInstant().isAfter(at.toInstant())) candidate = ZonedDateTime.of(at.toLocalDate().plusDays(1), time, zone)
        return candidate.toInstant().toEpochMilli()
    }
}
