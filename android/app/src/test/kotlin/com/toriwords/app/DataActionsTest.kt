package com.toriwords.app

import com.toriwords.store.CaptureInput
import com.toriwords.store.ExportFormat
import com.toriwords.store.RestoreSummary
import com.toriwords.store.activateDrive
import com.toriwords.store.capture
import com.toriwords.store.liveEntryCount
import com.toriwords.sync.DriveApi
import com.toriwords.sync.SyncController
import com.toriwords.sync.SyncPhase
import com.toriwords.sync.SyncStatus
import com.toriwords.sync.SyncTrigger
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File
import java.nio.file.Files
import java.time.LocalDate

/** A SyncController that records calls; Remove all forwards to the store like the engine does. */
class FakeSync : SyncController {
    override val status = MutableStateFlow(SyncStatus(SyncPhase.Off, null, null, null, 0))
    val syncs = mutableListOf<SyncTrigger>()
    var removeAll: suspend () -> Unit = {}

    override suspend fun sync(trigger: SyncTrigger, foreground: Boolean) {
        syncs += trigger
    }
    override suspend fun turnOn(api: DriveApi) {}
    override suspend fun turnOff() {}
    override suspend fun deleteDriveData() = true
    override suspend fun backUpAgain() {}
    override suspend fun removeAllDataFromDevice() = removeAll()
}

@RunWith(RobolectricTestRunner::class)
class DataActionsTest {
    private val dir: File = Files.createTempDirectory("exports").toFile()
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    private fun actions(s: TestStore, sync: FakeSync = FakeSync(), attribution: suspend () -> String = { "attr" }) = DataActions(s.store, sync, scope, dir, attribution, { 0 }, { LocalDate.of(2026, 11, 17) })

    private suspend fun DataActions.awaitResult(): RestoreResult = withTimeout(10_000) { restoreResult.first { it != null }!! }

    @Test fun exportThenRestoreMapsResults() = runBlocking {
        val a = TestStore()
        a.store.capture(CaptureInput("run", T0))
        val export = actions(a)
        export.startExport(ExportFormat.BACKUP)
        val ready = withTimeout(10_000) { export.export.first { it is ExportState.Ready } } as ExportState.Ready
        assertEquals("ToriWords-backup-2026-11-17.json", ready.file.name)
        export.dismissExport()
        assertEquals(ExportState.Idle, export.export.value)

        val b = TestStore()
        val restore = actions(b)
        restore.restore { ready.file.inputStream() }
        assertEquals(RestoreResult.Restored(RestoreSummary(imported = 1)), restore.awaitResult())
        assertEquals(1, b.store.liveEntryCount())
        restore.dismissRestoreResult()

        restore.restore { "{\"format\":\"other\"}".byteInputStream() }
        assertEquals(RestoreResult.NotABackup, restore.awaitResult())
        restore.dismissRestoreResult()

        val newer = ready.file.readText().replace("\"version\":1}", "\"version\":2}")
        restore.restore { newer.byteInputStream() }
        assertEquals(RestoreResult.UpdateRequired, restore.awaitResult())
        restore.dismissRestoreResult()

        restore.restore { throw java.io.IOException("gone") }
        assertEquals(RestoreResult.Failed, restore.awaitResult())
        assertEquals(false, restore.restoring.value)
    }

    @Test fun cancelledExportLeavesNoFile() = runBlocking {
        val s = TestStore()
        s.store.capture(CaptureInput("run", T0))
        val gate = CompletableDeferred<String>()
        val actions = actions(s, attribution = { gate.await() }) // export hangs until cancelled
        actions.startExport(ExportFormat.CSV)
        assertTrue(actions.export.value is ExportState.Preparing)
        actions.cancelExport()
        assertEquals(ExportState.Idle, actions.export.value)
        Thread.sleep(200)
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test fun exportAgainRightAfterCancelKeepsTheNewFileAndNeverShowsTheCancelledOne() = runBlocking {
        val s = TestStore()
        s.store.capture(CaptureInput("run", T0))
        var calls = 0
        // The first export ignores cancellation until it has written its file (same name as the second one).
        val actions = actions(s, attribution = { if (++calls == 1) Thread.sleep(500).let { "slow" } else "attr" })
        actions.startExport(ExportFormat.CSV)
        Thread.sleep(100)
        actions.cancelExport()
        actions.startExport(ExportFormat.CSV)
        val ready = withTimeout(10_000) { actions.export.first { it is ExportState.Ready } } as ExportState.Ready
        Thread.sleep(200)
        assertEquals(ready, actions.export.value)
        assertTrue(ready.file.exists())
        assertFalse(ready.file.readText().contains("slow"))

        actions.dismissExport()
        calls = 0
        actions.startExport(ExportFormat.CSV)
        Thread.sleep(100)
        actions.cancelExport()
        Thread.sleep(700) // the cancelled export finishes writing but must not show up or leave its file
        assertEquals(ExportState.Idle, actions.export.value)
        assertTrue(dir.listFiles().isNullOrEmpty())
    }

    @Test fun restorePreSyncsOnlyWhileSyncIsActive() = runBlocking {
        val s = TestStore()
        val sync = FakeSync()
        val actions = actions(s, sync)
        actions.restore { "[]".byteInputStream() }
        actions.awaitResult()
        assertTrue(sync.syncs.isEmpty())
        actions.dismissRestoreResult()

        s.store.activateDrive("account")
        actions.restore { "[]".byteInputStream() }
        actions.awaitResult()
        assertEquals(listOf(SyncTrigger.SyncNow), sync.syncs)
    }
}
