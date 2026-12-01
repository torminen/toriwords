package com.toriwords.store

import android.util.JsonReader
import android.util.JsonToken
import com.toriwords.core.DayModel
import com.toriwords.core.SyncRecord
import com.toriwords.core.ToriId
import com.toriwords.core.WireJson
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.serialization.ExperimentalSerializationApi
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.JsonUnquotedLiteral
import java.io.Closeable
import java.io.InputStream
import java.io.InputStreamReader
import java.io.OutputStream
import java.time.Instant
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** Settings → Data → Export: the two formats (data-model.md §9.1). */
enum class ExportFormat(val mime: String) {
    /** "Backup (JSON)": everything, restorable. */
    BACKUP("application/json"),

    /** "Spreadsheet (CSV)": one row per word, lossy. */
    CSV("text/csv"),
}

object ExportFile {
    const val FORMAT_NAME = "toriwords-backup"
    const val SUPPORTED_VERSION = 1
    const val SUPPORTED_PROTOCOL = 1

    /** Used when the installed dictionary has no `meta.licence_text`. Same text as iOS. */
    const val DEFAULT_ATTRIBUTION = "Dictionary data from Wiktionary (en.wiktionary.org, ru.wiktionary.org), Wiktionary contributors, " +
        "CC BY-SA 4.0 (https://creativecommons.org/licenses/by-sa/4.0/), extracted with wiktextract (kaikki.org). " +
        "Modified: filtered, merged, normalised."

    /** `ToriWords-backup-2026-11-17.json` / `ToriWords-2026-11-17.csv`, dated in the device's time zone. */
    fun name(format: ExportFormat, day: LocalDate): String = when (format) {
        ExportFormat.BACKUP -> "ToriWords-backup-$day.json"
        ExportFormat.CSV -> "ToriWords-$day.csv"
    }

    /** Writes the file to `out` (not closed). */
    suspend fun write(format: ExportFormat, store: ToriStore, out: OutputStream, attribution: String, utcOffsetMin: Int) {
        when (format) {
            ExportFormat.BACKUP -> store.exportBackup(out, attribution)
            ExportFormat.CSV -> store.exportCsv(out, attribution, utcOffsetMin)
        }
    }
}

/** Restore refused before anything changed. */
class RestoreError(val reason: Reason) : Exception(reason.name) {
    enum class Reason { NOT_A_BACKUP, UPDATE_REQUIRED }
}

data class RestoreSummary(
    /** Entries new to this device that stayed separate words. */
    val imported: Int = 0,
    /** Entries new to this device that merged with an existing word. */
    val merged: Int = 0,
    /** Entries deleted earlier on this device (tombstoned), not restored. */
    val deletedEarlier: Int = 0,
)

/**
 * JSON backup: every live record (children of deleted Entries left out), parents first, streamed. Top-level keys sorted,
 * as the iOS encoder writes them.
 */
suspend fun ToriStore.exportBackup(out: OutputStream, attribution: String) {
    val w = out.bufferedWriter()
    read { r ->
        w.write("{\"attribution\":${JsonPrimitive(attribution)},\"exportedAt\":${JsonPrimitive(isoSeconds(now))},")
        w.write("\"format\":${JsonPrimitive(ExportFile.FORMAT_NAME)},\"protocol\":${ExportFile.SUPPORTED_PROTOCOL},\"records\":[")
        var first = true
        for (type in RecordType.ALL) {
            val ownerFilter = type.ownerColumn?.let { " AND NOT EXISTS (SELECT 1 FROM entry o WHERE o.id = t.$it AND o.deleted = 1)" } ?: ""
            var after: ToriId? = null
            while (true) {
                currentCoroutineContext().ensureActive()
                val page = r.sql.rows(
                    "SELECT * FROM ${type.name} t WHERE deleted = 0$ownerFilter AND (? IS NULL OR id > ?) ORDER BY id LIMIT $PAGE",
                    after,
                    after,
                )
                for (row in page) {
                    if (!first) w.write(",")
                    first = false
                    w.write(WireJson.encodeToString(RecordIO.envelope(type, row)))
                }
                if (page.size < PAGE) break
                after = page.last().id("id")
            }
        }
        w.write("],\"version\":${ExportFile.SUPPORTED_VERSION}}")
    }
    w.flush()
}

/**
 * Restore (data-model.md §9.3). Pass 1 validates the header in any key order and every record, before anything is
 * written; pass 2 applies the records as if pulled, in pages of [PAGE], one transaction each. Idempotent. While sync is
 * active, applied records get a `*` outbox row. `open` is called twice.
 */
suspend fun ToriStore.restore(open: () -> InputStream): RestoreSummary {
    val entryIds = ArrayList<ToriId>()
    BackupReader(open()).use { reader ->
        val header = reader.header { if (it.type == RecordType.ENTRY.name) entryIds.add(it.id) }
        if (header.format != ExportFile.FORMAT_NAME || header.version == null || header.protocol == null) throw RestoreError(RestoreError.Reason.NOT_A_BACKUP)
        if (header.version > ExportFile.SUPPORTED_VERSION || header.protocol > ExportFile.SUPPORTED_PROTOCOL) throw RestoreError(RestoreError.Reason.UPDATE_REQUIRED)
        if (!header.recordsValid) throw RestoreError(RestoreError.Reason.NOT_A_BACKUP)
    }
    val before: Map<ToriId, Boolean> = read { r ->
        entryIds.mapNotNull { id -> r.sql.long("SELECT deleted FROM entry WHERE id = ?", id)?.let { id to (it != 0L) } }.toMap()
    }
    BackupReader(open()).use { reader ->
        val page = ArrayList<SyncRecord>(PAGE)
        suspend fun flush() {
            if (page.isEmpty()) return
            write { tx ->
                for (record in page) {
                    val type = RecordType.BY_NAME[record.type] ?: continue
                    val outcome = Apply.record(tx, type, record)
                    if (outcome == Apply.Outcome.INSERTED || outcome == Apply.Outcome.UPDATED) tx.outbox(type, record.id, "*", tx.stamp())
                }
            }
            page.clear()
        }
        reader.records { record ->
            page.add(record)
            if (page.size == PAGE) flush()
        }
        flush()
    }
    return read { r ->
        var summary = RestoreSummary()
        for (id in entryIds) {
            if (before[id] == true) {
                summary = summary.copy(deletedEarlier = summary.deletedEarlier + 1)
                continue
            }
            if (id in before) continue
            val row = r.sql.row("SELECT canonical_id, deleted FROM entry WHERE id = ?", id) ?: continue
            if (row.long("deleted") != 0L) continue
            summary = if (row.id("canonical_id") == id) summary.copy(imported = summary.imported + 1) else summary.copy(merged = summary.merged + 1)
        }
        summary
    }
}

/** CSV export (data-model.md §9.1): one row per live canonical Entry, A–Z; attribution row only with Wiktionary text. */
suspend fun ToriStore.exportCsv(out: OutputStream, attribution: String, utcOffsetMin: Int) {
    val w = out.bufferedWriter()
    read { r ->
        w.write("text,translations,definitions,sentence,source,tags,stage,created\r\n")
        for (word in r.words(WordsQuery(sort = WordsQuery.Sort.ALPHABETICAL))) {
            currentCoroutineContext().ensureActive()
            val senses = r.sql.rows(
                "SELECT s.translation, s.definition FROM sense s WHERE s.canonical_entry_id = ? AND $LIVE_SENSE ORDER BY $SENSE_ORDER",
                word.id,
            )
            val context = r.sql.row(
                """SELECT c.sentence, so.title, so.url FROM context c LEFT JOIN source s0 ON s0.id = c.source_id
                LEFT JOIN source so ON so.id = s0.canonical_id
                WHERE c.canonical_entry_id = ? AND c.deleted = 0 AND c.merged_into IS NULL ORDER BY c.captured_at, c.id LIMIT 1""",
                word.id,
            )
            val fields = listOf(
                word.text,
                senses.mapNotNull { it.str("translation") }.filter { it.isNotEmpty() }.joinToString("; "),
                senses.mapNotNull { it.str("definition") }.filter { it.isNotEmpty() }.joinToString("; "),
                context?.str("sentence") ?: "",
                context?.str("title") ?: context?.str("url") ?: "",
                r.tags(word.id).joinToString("; ") { it.name },
                csvStage(word.stage),
                LocalDate.ofEpochDay(DayModel.dayNumber(word.createdAt, utcOffsetMin).toLong()).toString(),
            )
            w.write(fields.joinToString(",", transform = ::csvField) + "\r\n")
        }
        val wiktionary = r.sql.bool(
            """SELECT EXISTS (SELECT 1 FROM sense s JOIN entry e ON e.id = s.canonical_entry_id WHERE $LIVE_SENSE AND $LIVE_ENTRY
            AND 'wiktionary' IN (s.translation_src, s.definition_src, s.pos_src))""",
        )
        // Attribution as a trailing one-cell row; spreadsheets show it last.
        if (wiktionary) w.write(csvField(attribution) + "\r\n")
    }
    w.flush()
}

internal fun csvField(s: String): String = if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s

private fun csvStage(stage: WordStage): String = when (stage) {
    WordStage.NEEDS_TRANSLATION -> "needsTranslation"
    WordStage.NEW -> "new"
    WordStage.LEARNING -> "learning"
    WordStage.KNOWN_WELL -> "knownWell"
    WordStage.KNOWN -> "known"
    WordStage.PAUSED -> "paused"
}

private fun isoSeconds(ms: Long): String = Instant.ofEpochMilli(ms).truncatedTo(ChronoUnit.SECONDS).toString()

private const val PAGE = 1000

/** Streaming reader of a backup file (`android.util.JsonReader`): the whole file is never in memory. */
private class BackupReader(input: InputStream) : Closeable {
    private val json = JsonReader(InputStreamReader(input, Charsets.UTF_8))

    class Header(val format: String?, val version: Int?, val protocol: Int?, val recordsValid: Boolean)

    /** Pass 1: the header fields and a validity check of every record; malformed JSON is not a backup. */
    fun header(each: (SyncRecord) -> Unit): Header = notABackupOnError {
        var format: String? = null
        var version: Int? = null
        var protocol: Int? = null
        var recordsSeen = false
        var recordsValid = true
        json.beginObject()
        while (json.hasNext()) {
            when (json.nextName()) {
                "format" -> format = if (json.peek() == JsonToken.STRING) json.nextString() else null.also { json.skipValue() }
                "version" -> version = intOrNull()
                "protocol" -> protocol = intOrNull()
                "records" -> {
                    recordsSeen = true
                    if (json.peek() != JsonToken.BEGIN_ARRAY) {
                        recordsValid = false
                        json.skipValue()
                    } else {
                        json.beginArray()
                        while (json.hasNext()) {
                            val record = runCatching { WireJson.decode(element()) }.getOrNull()
                            if (record == null) recordsValid = false else each(record)
                        }
                        json.endArray()
                    }
                }
                else -> json.skipValue()
            }
        }
        json.endObject()
        Header(format, version, protocol, recordsSeen && recordsValid)
    }

    /** Pass 2: every record of an already validated file, in file order. */
    suspend fun records(each: suspend (SyncRecord) -> Unit) {
        json.beginObject()
        while (json.hasNext()) {
            if (json.nextName() != "records") {
                json.skipValue()
                continue
            }
            json.beginArray()
            while (json.hasNext()) each(WireJson.decode(element()))
            json.endArray()
        }
    }

    override fun close() = json.close()

    private fun intOrNull(): Int? = if (json.peek() == JsonToken.NUMBER) json.nextString().toIntOrNull() else null.also { json.skipValue() }

    /** One JSON value as a `JsonElement`; numbers keep their literal text, as `parseToJsonElement` does. */
    @OptIn(ExperimentalSerializationApi::class)
    private fun element(): JsonElement = when (json.peek()) {
        JsonToken.BEGIN_OBJECT -> {
            val m = LinkedHashMap<String, JsonElement>()
            json.beginObject()
            while (json.hasNext()) m[json.nextName()] = element()
            json.endObject()
            JsonObject(m)
        }
        JsonToken.BEGIN_ARRAY -> {
            val l = ArrayList<JsonElement>()
            json.beginArray()
            while (json.hasNext()) l.add(element())
            json.endArray()
            JsonArray(l)
        }
        JsonToken.STRING -> JsonPrimitive(json.nextString())
        JsonToken.NUMBER -> JsonUnquotedLiteral(json.nextString())
        JsonToken.BOOLEAN -> JsonPrimitive(json.nextBoolean())
        JsonToken.NULL -> JsonNull.also { json.nextNull() }
        else -> throw IllegalStateException("unexpected ${json.peek()}")
    }

    private inline fun <T> notABackupOnError(body: () -> T): T = try {
        body()
    } catch (e: RestoreError) {
        throw e
    } catch (e: Exception) {
        throw RestoreError(RestoreError.Reason.NOT_A_BACKUP)
    }
}
