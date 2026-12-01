package com.toriwords.store

import com.toriwords.core.CardDirection
import com.toriwords.core.Highlight
import com.toriwords.core.Rating
import com.toriwords.core.ToriId
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Assert.fail
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.ByteArrayOutputStream
import java.time.LocalDate

@RunWith(RobolectricTestRunner::class)
class BackupTest {
    private suspend fun backup(s: TestStore): ByteArray = ByteArrayOutputStream().also { s.store.exportBackup(it, "attr") }.toByteArray()
    private suspend fun ToriStore.restoreBytes(b: ByteArray) = restore { b.inputStream() }
    private suspend fun csv(s: TestStore): String = ByteArrayOutputStream().also { s.store.exportCsv(it, "Wiktionary, CC BY-SA", 0) }.toString(Charsets.UTF_8)

    private suspend fun vocabulary(): Pair<TestStore, ToriId> {
        val s = TestStore()
        val run = s.store.capture(
            CaptureInput(
                "run",
                T0,
                senses = listOf(tr("бежать")),
                sentence = "I run daily.",
                highlight = Highlight(2, 3),
                source = SourceInput(SourceInput.Kind.OTHER, title = "Book"),
                tags = listOf("Work"),
            ),
        )
        s.store.capture(CaptureInput("walk", T0, senses = listOf(NewSense("идти"))))
        s.store.commitAnswer(ToriId.card(run, CardDirection.RECOGNITION), Rating.REMEMBERED, T0 + 10, 0, 1000)
        return s to run
    }

    @Test fun exportThenRestoreIntoFreshStoreGivesSameLiveRecords() = runBlocking {
        val (a, _) = vocabulary()
        val file = backup(a)
        val b = TestStore()
        val summary = b.store.restoreBytes(file)
        assertEquals(RestoreSummary(imported = 2), summary)
        // Each device creates its own defaults (equal content, own clocks).
        fun List<String>.synced() = filter { !it.startsWith("settings") && !it.startsWith("language_pair") }
        assertEquals(a.dump().synced(), b.dump().synced())
        assertEquals(0, b.store.pendingRecordCount()) // sync off: no outbox
    }

    @Test fun restoringTwiceChangesNothing() = runBlocking {
        val (a, _) = vocabulary()
        val file = backup(a)
        val b = TestStore()
        b.activate()
        b.store.restoreBytes(file)
        val dump = b.dump()
        val pending = b.store.pendingRecordCount()
        assertTrue(pending > 0) // sync on: restored records are pushed
        b.store.restoreBytes(file)
        assertEquals(dump, b.dump())
        assertEquals(pending, b.store.pendingRecordCount())
    }

    @Test fun restoreIntoSameStoreCountsNothingNew() = runBlocking {
        val (a, _) = vocabulary()
        val before = a.dump()
        assertEquals(RestoreSummary(), a.store.restoreBytes(backup(a)))
        assertEquals(before, a.dump())
    }

    @Test fun deletedEarlierStaysDeletedAndMergedIsCounted() = runBlocking {
        val (a, run) = vocabulary()
        val file = backup(a)
        val b = TestStore()
        b.store.restoreBytes(file)
        b.store.deleteEntries(listOf(run))
        // An older "walk" here (smaller ID, so it survives) absorbs the backup's "walk".
        val c = TestStore(now = T0 - 60_000)
        c.store.capture(CaptureInput("walk", T0 - 60_000, senses = listOf(NewSense("гулять"))))
        assertEquals(RestoreSummary(imported = 1, merged = 1), c.store.restoreBytes(file))
        assertEquals(RestoreSummary(deletedEarlier = 1), b.store.restoreBytes(file))
        assertEquals(null, b.store.read { it.entry(run) })
    }

    @Test fun foreignOrBrokenFileIsNotABackupAndChangesNothing() = runBlocking {
        val s = TestStore()
        val before = s.dump()
        for (text in listOf("[]", "{\"format\":\"other\",\"version\":1,\"protocol\":1,\"records\":[]}", "{\"format\":\"toriwords-backup\",\"records\":[]}", "not json", "{\"format\":\"toriwords-backup\",\"version\":1,\"protocol\":1,\"records\":[{\"id\":1}]}")) {
            try {
                s.store.restoreBytes(text.toByteArray())
                fail(text)
            } catch (e: RestoreError) {
                assertEquals(text, RestoreError.Reason.NOT_A_BACKUP, e.reason)
            }
        }
        assertEquals(before, s.dump())
    }

    @Test fun newerVersionWithRecordsBeforeVersionWritesNothing() = runBlocking {
        val (a, _) = vocabulary()
        // iOS writes sorted keys: `records` comes before `version`.
        val text = backup(a).toString(Charsets.UTF_8).replace("\"version\":1}", "\"version\":2}")
        assertTrue(text.indexOf("\"records\"") < text.indexOf("\"version\""))
        val b = TestStore()
        val before = b.dump()
        try {
            b.store.restoreBytes(text.toByteArray())
            fail()
        } catch (e: RestoreError) {
            assertEquals(RestoreError.Reason.UPDATE_REQUIRED, e.reason)
        }
        assertEquals(before, b.dump())
        val newerProtocol = backup(a).toString(Charsets.UTF_8).replace("\"protocol\":1", "\"protocol\":2")
        try {
            b.store.restoreBytes(newerProtocol.toByteArray())
            fail()
        } catch (e: RestoreError) {
            assertEquals(RestoreError.Reason.UPDATE_REQUIRED, e.reason)
        }
    }

    @Test fun csvRowsQuotingOrderAndAttribution() = runBlocking {
        val (s, _) = vocabulary()
        s.store.capture(CaptureInput("a \"quoted\", word", T0, senses = listOf(NewSense("раз"), NewSense("два"))))
        val lines = csv(s).split("\r\n")
        assertEquals("text,translations,definitions,sentence,source,tags,stage,created", lines[0])
        assertEquals("\"a \"\"quoted\"\", word\",раз; два,,,,,new,2025-11-10", lines[1])
        assertEquals("run,бежать,,I run daily.,Book,Work,learning,2025-11-10", lines[2])
        assertEquals("walk,идти,,,,,new,2025-11-10", lines[3])
        assertEquals("\"Wiktionary, CC BY-SA\"", lines[4]) // "run" has a Wiktionary translation
        assertEquals("", lines[5])

        val plain = TestStore()
        plain.store.capture(CaptureInput("walk", T0, senses = listOf(NewSense("идти"))))
        assertFalse(csv(plain).contains("Wiktionary"))
    }

    @Test fun fileNames() {
        val day = LocalDate.of(2026, 11, 17)
        assertEquals("ToriWords-backup-2026-11-17.json", ExportFile.name(ExportFormat.BACKUP, day))
        assertEquals("ToriWords-2026-11-17.csv", ExportFile.name(ExportFormat.CSV, day))
    }

    @Test fun tagCountsRenameMergeDelete() = runBlocking {
        val s = TestStore()
        val run = s.store.capture(CaptureInput("run", T0, tags = listOf("Work", "travel")))
        s.store.capture(CaptureInput("walk", T0, tags = listOf("work")))
        val tags = s.store.read { it.allTags() }
        assertEquals(listOf("travel", "Work"), tags.map { it.name })
        val travel = tags[0].id
        val work = tags[1].id
        assertEquals(mapOf(travel to 1, work to 2), s.store.read { it.tagCounts() })

        assertEquals(KeyEditResult.Saved, s.store.renameTag(travel, "Trips"))
        assertEquals(listOf("Trips", "Work"), s.store.read { it.allTags() }.map { it.name })

        assertEquals(KeyEditResult.Duplicate(work), s.store.renameTag(travel, " WORK "))
        assertEquals(listOf("Trips", "Work"), s.store.read { it.allTags() }.map { it.name })
        assertEquals(KeyEditResult.Saved, s.store.renameTag(travel, "work", mergeIfDuplicate = true))
        assertEquals(listOf(2), s.store.read { it.tagCounts() }.values.toList())

        val survivor = s.store.read { it.allTags() }.single().id
        s.store.deleteTag(survivor)
        assertTrue(s.store.read { it.allTags() }.isEmpty())
        assertTrue(s.store.read { it.entry(run) }!!.tags.isEmpty())
        assertEquals(2, s.store.liveEntryCount())
    }
}
